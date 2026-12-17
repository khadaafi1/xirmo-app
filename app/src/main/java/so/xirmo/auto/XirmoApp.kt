package so.xirmo.auto

import android.app.Application
import java.util.TimeZone

/**
 * The whole app runs on Mogadishu time (EAT, UTC+3), whatever time zone the phone is set to:
 * "today", the reports, the nightly summary, quiet hours and every time shown.
 */
class XirmoApp : Application() {
    override fun onCreate() {
        ensureZone()
        super.onCreate()
    }
    companion object {
        const val ZONE = "Africa/Mogadishu"
        /** Android resets the zone when the phone's zone changes — put Mogadishu back. */
        fun ensureZone() { if (TimeZone.getDefault().id != ZONE) TimeZone.setDefault(TimeZone.getTimeZone(ZONE)) }
    }
}
