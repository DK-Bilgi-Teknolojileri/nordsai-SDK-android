package ai.nords.sdk

import org.json.JSONObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.HttpURLConnection
import java.net.URL
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.ConcurrentHashMap

internal data class HttpResponse(val status: Int, val body: String = "", val headers: Map<String, String> = emptyMap())
internal interface Transport { fun send(url: String, key: String, body: String? = null): HttpResponse; fun cancel() {} }
/** No redirects, implicit credentials, cookies or response cache. Reads are bounded before JSON decoding. */
internal class HttpTransport : Transport {
    private val client = okhttp3.OkHttpClient.Builder()
        .followRedirects(false).followSslRedirects(false)
        .cookieJar(okhttp3.CookieJar.NO_COOKIES)
        .authenticator(okhttp3.Authenticator.NONE).proxyAuthenticator(okhttp3.Authenticator.NONE)
        .retryOnConnectionFailure(false).cache(null)
        .callTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
        .connectTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
        .readTimeout(15, java.util.concurrent.TimeUnit.SECONDS).build()
    override fun send(url: String, key: String, body: String?): HttpResponse {
        val request = okhttp3.Request.Builder().url(url).header("X-Nords-Public-Key", key).header("Accept", "application/json")
        if (body != null) request.post(body.toRequestBody("application/json".toMediaType()))
        return client.newCall(request.build()).execute().use { response ->
            require((response.body?.contentLength() ?: 0) <= 65_536) { "response_too_large" }
            val bytes = response.body?.byteStream()?.use { stream ->
                val out = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(4096)
                while (true) { val n = stream.read(buffer); if (n < 0) break; require(out.size() + n <= 65_536) { "response_too_large" }; out.write(buffer, 0, n) }
                out.toByteArray()
            } ?: ByteArray(0)
            HttpResponse(response.code, String(bytes, Charsets.UTF_8), response.headers.toMultimap().mapKeys { it.key.lowercase() }.mapValues { it.value.firstOrNull() ?: "" })
        }
    }
    override fun cancel() { client.dispatcher.cancelAll() }
}
internal data class Receipt(val remove: List<String>, val accepted: Int, val rejected: Int, val retry: Boolean, val unsupported: Boolean) {
    companion object {
        fun parse(body: String, batch: JSONObject): Receipt {
            require(body.toByteArray().size <= 65_536)
            val root = JSONObject(body); root.exact("batch_id", "accepted_event_ids", "rejected_events")
            require(root.stringStrict("batch_id") == batch.getString("batch_id"))
            val events = batch.getJSONArray("events")
            val expected = (0 until events.length()).map { events.getJSONObject(it).getString("event_id") }.toSet()
            val seen = mutableSetOf<String>(); val remove = mutableListOf<String>()
            fun visit(id: String) { require(id in expected && seen.add(id)) }
            val accepted = root.getJSONArray("accepted_event_ids")
            val rejects = root.getJSONArray("rejected_events")
            require(accepted.length() <= 100 && rejects.length() <= 100)
            for (i in 0 until accepted.length()) { val id = accepted.get(i); require(id is String); visit(id); remove.add(id) }
            var retry = false; var unsupported = false; var rejected = 0
            for (i in 0 until rejects.length()) {
                val r = rejects.getJSONObject(i); r.exact("event_id", "code", "retryable")
                val id = r.stringStrict("event_id"); visit(id)
                val flag = r.boolStrict("retryable")
                when (r.stringStrict("code")) {
                    "unsupported_schema" -> unsupported = true
                    "transient_store_failure" -> { require(flag); retry = true }
                    "invalid_event", "invalid_usage", "invalid_playtime", "expired_event", "event_id_conflict" -> { require(!flag); remove.add(id); rejected++ }
                    else -> error("unknown_reject_code")
                }
            }
            require(seen == expected)
            return Receipt(remove, accepted.length(), rejected, retry, unsupported)
        }
    }
}
internal fun retryAfter(response: HttpResponse, now: Long): Long {
    val value = response.headers["retry-after"] ?: return 0
    value.toLongOrNull()?.let { return it.coerceIn(0, 86_400) * 1000 }
    return try {
        val until = ZonedDateTime.parse(value, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli()
        val serverNow = response.headers["date"]?.let { ZonedDateTime.parse(it, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli() } ?: now
        (until - serverNow).coerceIn(0, 86_400_000)
    } catch (_: Exception) { 0 }
}
