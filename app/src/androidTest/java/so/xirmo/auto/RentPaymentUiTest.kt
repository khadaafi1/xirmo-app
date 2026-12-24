package so.xirmo.auto

import android.content.Intent
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RentPaymentUiTest {
    @Test fun expiredDemoWithConfiguredRoutesShowsPayRent() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val intent = Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra("demo", "rentlock")
        val activity = instrumentation.startActivitySync(intent) as MainActivity
        try {
            instrumentation.runOnMainSync {
                RentPay.demo(activity, "rentlock")
                val container = LinearLayout(activity)
                RentPay.lockPay(activity, container, Prefs(activity))
                fun texts(view: View): List<String> {
                    val own = if (view is TextView) listOf(view.text.toString()) else emptyList()
                    return own + if (view is ViewGroup) (0 until view.childCount).flatMap { texts(view.getChildAt(it)) }
                        else emptyList()
                }
                val shown = texts(container)
                assertTrue(shown.any { it.contains("Pay rent", ignoreCase = true) })
            }
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
        }
    }
}
