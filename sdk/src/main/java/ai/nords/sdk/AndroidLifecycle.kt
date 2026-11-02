package ai.nords.sdk

import android.app.Activity
import android.app.Application
import android.os.Bundle
import android.os.Handler
import android.os.Looper

/** A short stop debounce avoids session churn on Activity recreation and Activity-to-Activity transitions. */
internal class AndroidLifecycle(private val client: NordsClient, private val application: Application) : Application.ActivityLifecycleCallbacks {
    private val handler = Handler(Looper.getMainLooper())
    private val started = mutableSetOf<Activity>()
    @Volatile private var attached = false
    private val background = Runnable { if (started.isEmpty() && attached) client.setForeground(false) }
    fun attach() { attached = true; application.registerActivityLifecycleCallbacks(this) }
    fun detach() { attached = false; handler.post { handler.removeCallbacks(background); application.unregisterActivityLifecycleCallbacks(this); started.clear() } }
    override fun onActivityStarted(activity: Activity) { if (!attached) return; handler.removeCallbacks(background); if (started.add(activity) && started.size == 1) client.setForeground(true) }
    override fun onActivityStopped(activity: Activity) { if (!attached) return; started.remove(activity); if (started.isEmpty()) handler.postDelayed(background, 700) }
    override fun onActivityCreated(activity: Activity, state: Bundle?) {}
    override fun onActivityResumed(activity: Activity) {}
    override fun onActivityPaused(activity: Activity) {}
    override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) {}
    override fun onActivityDestroyed(activity: Activity) {}
}
