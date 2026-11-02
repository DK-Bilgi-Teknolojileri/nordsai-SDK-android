package ai.nords.sdk

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import org.json.JSONObject
import java.io.File
import java.io.RandomAccessFile
import java.nio.channels.FileLock

/** Single writer per app/environment, including across Android processes. All calls run on the client worker. */
internal class SQLiteStore(private val directory: File, private val scope: String) : AutoCloseable {
    private var file: RandomAccessFile? = null
    private var lock: FileLock? = null
    private var handle: SQLiteDatabase? = null
    private val db: SQLiteDatabase get() = handle ?: error("store_closed")
    fun open() {
        if (handle != null) return
        check(directory.isDirectory || directory.mkdirs()) { "storage_directory" }
        try {
            file = RandomAccessFile(File(directory, "writer.lock"), "rw")
            lock = file!!.channel.tryLock(); check(lock != null) { "scope_in_use" }
            handle = SQLiteDatabase.openDatabase(File(directory, "telemetry.sqlite").path, null, SQLiteDatabase.CREATE_IF_NECESSARY or SQLiteDatabase.NO_LOCALIZED_COLLATORS)
            db.enableWriteAheadLogging()
            db.execSQL("PRAGMA synchronous=FULL")
            db.rawQuery("PRAGMA secure_delete=ON", null).use { check(it.moveToFirst() && it.getInt(0) == 1) }
            db.execSQL("CREATE TABLE IF NOT EXISTS metadata (key TEXT PRIMARY KEY, value TEXT NOT NULL)")
            db.execSQL("CREATE TABLE IF NOT EXISTS events (ordinal INTEGER PRIMARY KEY AUTOINCREMENT, id TEXT UNIQUE NOT NULL, payload TEXT NOT NULL, checksum TEXT NOT NULL)")
            db.execSQL("CREATE TABLE IF NOT EXISTS configs (binding TEXT PRIMARY KEY, payload TEXT NOT NULL, checksum TEXT NOT NULL)")
            check(metadata("schema_version") in listOf(null, "1")) { "unsupported_store_version" }
            check(metadata("scope") in listOf(null, scope)) { "scope_mismatch" }
            tx { setMetadata("scope", scope); setMetadata("schema_version", "1") }
            if (metadata("purge_pending") == "1") finishPurge()
        } catch (e: Exception) { close(); throw e }
    }
    internal fun synchronousMode(): Long = tx { db.rawQuery("PRAGMA synchronous", null).use { it.moveToFirst(); it.getLong(0) } }
    fun identity(): String {
        open()
        val saved = metadata("identity")
        if (saved != null) { check(java.util.UUID.fromString(saved).toString() == saved); return saved }
        return uuid().also { setMetadata("identity", it) }
    }
    fun events(): List<String> {
        open()
        val identity = metadata("identity")
        return db.rawQuery("SELECT payload,checksum FROM events ORDER BY ordinal", null).use { c ->
            buildList {
                while (c.moveToNext()) {
                    val text = c.getString(0); check(sha256(text.toByteArray()) == c.getString(1)) { "checksum_failed" }
                    val event = JSONObject(text)
                    check(event.getString("installation_id") == identity && "${event.getString("game_id")}|${event.getString("environment")}" == scope && event.getString("sdk_name") == "android_kotlin" && event.getInt("schema_version") == 3) { "backlog_scope_mismatch" }
                    add(text)
                }
            }
        }
    }
    fun append(text: String, identity: String, options: NordsOptions): Boolean = tx {
        check(metadata("identity") == identity && metadata("purge_pending") == null)
        val fits = db.rawQuery("SELECT COUNT(*),COALESCE(SUM(length(CAST(payload AS BLOB))),0) FROM events", null).use { c -> c.moveToFirst(); c.getLong(0) < options.maxEvents && c.getLong(1) + text.toByteArray().size <= options.maxBufferBytes }
        if (!fits) false else {
            db.insertOrThrow("events", null, ContentValues().apply { put("id", JSONObject(text).getString("event_id")); put("payload", text); put("checksum", sha256(text.toByteArray())) })
            true
        }
    }
    fun acknowledge(ids: List<String>, identity: String) = tx {
        check(metadata("identity") == identity && metadata("purge_pending") == null)
        ids.forEach { db.delete("events", "id=?", arrayOf(it)) }
    }
    fun readConfig(binding: String): String? = db.rawQuery("SELECT payload,checksum FROM configs WHERE binding=?", arrayOf(binding)).use { c ->
        if (!c.moveToFirst()) null else c.getString(0).also { check(sha256(it.toByteArray()) == c.getString(1)) { "config_checksum_failed" } }
    }
    fun writeConfig(binding: String, text: String, identity: String) = tx {
        check(metadata("identity") == identity && metadata("purge_pending") == null)
        db.insertWithOnConflict("configs", null, ContentValues().apply { put("binding", binding); put("payload", text); put("checksum", sha256(text.toByteArray())) }, SQLiteDatabase.CONFLICT_REPLACE).also { check(it != -1L) }
    }
    fun purge() {
        open()
        // Separate durable intent survives process death during deletion.
        setMetadata("purge_pending", "1")
        finishPurge()
    }
    private fun finishPurge() {
        tx { db.delete("events", null, null); db.delete("configs", null, null); db.delete("metadata", "key IN ('identity','purge_pending')", null) }
        db.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null).use { while (it.moveToNext()) { /* drain */ } }
    }
    private fun metadata(key: String): String? = db.rawQuery("SELECT value FROM metadata WHERE key=?", arrayOf(key)).use { if (it.moveToFirst()) it.getString(0) else null }
    private fun setMetadata(key: String, value: String) { db.insertWithOnConflict("metadata", null, ContentValues().apply { put("key", key); put("value", value) }, SQLiteDatabase.CONFLICT_REPLACE).also { check(it != -1L) } }
    private fun <T> tx(body: () -> T): T {
        db.beginTransaction()
        try { val result = body(); db.setTransactionSuccessful(); return result } finally { db.endTransaction() }
    }
    override fun close() { handle?.close(); handle = null; lock?.release(); lock = null; file?.close(); file = null }
}
