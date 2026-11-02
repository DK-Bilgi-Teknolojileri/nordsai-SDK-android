package ai.nords.customer

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.AtomicFile
import org.json.JSONObject

/** Debug-only observer lets acceptance read state while the application stays in the background. */
class ProbeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        val id = intent.getStringExtra("request_id")
        val client = (context.applicationContext as CustomerApplication).nords
        client.snapshot().whenComplete { state, error ->
            try {
                val j = JSONObject().put("request_id", id).put("ok", error == null)
                if (state != null) j.put("foreground", state.foreground).put("usage", state.usageJson?.let { JSONObject(it) } ?: JSONObject.NULL).put("session_id", state.sessionId)
                val file = AtomicFile(context.filesDir.resolve("observer.json")); val stream = file.startWrite(); stream.write(j.toString().toByteArray()); file.finishWrite(stream)
            } finally { pending.finish() }
        }
    }
}
