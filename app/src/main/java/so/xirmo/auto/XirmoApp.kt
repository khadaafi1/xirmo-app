package so.xirmo.auto

import android.app.Activity
import android.app.Application
import android.content.Intent
import android.os.Bundle
import java.lang.ref.WeakReference
import java.util.TimeZone

/**
 * The whole app runs on Mogadishu time (EAT, UTC+3), whatever time zone the phone is set to:
 * "today", the reports, the nightly summary, quiet hours and every time shown.
 */
class XirmoApp : Application() {
    private var resumedActivity: WeakReference<Activity>? = null

    override fun onCreate() {
        ensureZone()
        super.onCreate()
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityResumed(activity: Activity) {
                resumedActivity = WeakReference(activity)
                showLoginIfNeeded()
            }
            override fun onActivityPaused(activity: Activity) {
                if (resumedActivity?.get() === activity) resumedActivity = null
            }
            override fun onActivityCreated(activity: Activity, state: Bundle?) {}
            override fun onActivityStarted(activity: Activity) {}
            override fun onActivityStopped(activity: Activity) {}
            override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) {}
            override fun onActivityDestroyed(activity: Activity) {}
        })
    }

    fun showLoginIfNeeded() {
        val activity = resumedActivity?.get() ?: return
        if (activity is LoginActivity || activity.isFinishing || Prefs(this).loggedIn) return
        activity.startActivity(Intent(activity, LoginActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        activity.finish()
    }
    companion object {
        const val ZONE = "Africa/Mogadishu"
        /** Android resets the zone when the phone's zone changes — put Mogadishu back. */
        fun ensureZone() { if (TimeZone.getDefault().id != ZONE) TimeZone.setDefault(TimeZone.getTimeZone(ZONE)) }
    }
}
