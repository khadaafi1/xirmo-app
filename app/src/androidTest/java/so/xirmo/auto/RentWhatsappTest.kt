package so.xirmo.auto

import android.content.Context
import android.os.Build
import android.view.View
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNull
import org.junit.Test

class RentWhatsappTest {
    @Test fun rentSupportUsesCompanyNumberAndRequestedDraft() {
        val uri = whatsappRentUri()
        assertEquals("https", uri.scheme)
        assertEquals("wa.me", uri.host)
        // the support number itself is not written in tests: country code, 9 digits, last 3
        assertTrue(uri.path!!.matches(Regex("/252\\d{6}594")))
        assertEquals("Asc walaal kusoo dhowow shirkada xirmo Data maxaan kaa caawinaa ?", uri.getQueryParameter("text"))
    }

    @Test fun supportPanelOpensAndClosesBeforeStartingChat() {
        val context = ContextThemeWrapper(ApplicationProvider.getApplicationContext<Context>(), R.style.AppTheme)
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            var starts = 0
            val widget = rentWhatsappWidget(context) { starts++ }
            val panel = widget.findViewWithTag<LinearLayout>("rent_whatsapp_panel")
            val icon = widget.findViewWithTag<View>("rent_whatsapp_icon")
            val close = widget.findViewWithTag<View>("rent_whatsapp_close")
            val start = widget.findViewWithTag<View>("rent_whatsapp_start")
            assertEquals(View.GONE, panel.visibility)
            assertEquals(0, starts)
            icon.performClick()
            assertEquals(View.VISIBLE, panel.visibility)
            val header = panel.getChildAt(0) as LinearLayout
            assertEquals("XIRMO DATA BUNDLE COMPANY", (header.getChildAt(0) as TextView).text.toString())
            assertEquals(0, starts)
            start.performClick()
            assertEquals(1, starts)
            close.performClick()
            assertEquals(View.GONE, panel.visibility)
            icon.performClick()
            icon.performClick()
            assertEquals(View.GONE, panel.visibility)
            assertTrue(icon.contentDescription.isNotBlank())
        }
    }

    @Test fun widgetIsAttachedOnlyToExpiredRentScreen() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        check(context.packageName.endsWith(".expirytest"))
        check(Build.HARDWARE.contains("ranchu") || Build.HARDWARE.contains("goldfish"))
        val prefs = Prefs(context)
        prefs.serverUrl = "http://127.0.0.1:9"
        prefs.lastUpdateCheck = System.currentTimeMillis()
        prefs.token = "widget-test-session"
        prefs.setupDone = true
        prefs.deviceRole = "receive"
        prefs.appLock = false
        prefs.removedMsg = ""
        prefs.saveLicenseSnapshot(1, true, "", "", "", 72, 0, "", "T110", 1, true, prefs.authBinding())
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    activity.refresh()
                    val icon = activity.findViewById<View>(R.id.content).findViewWithTag<View>("rent_whatsapp_icon")
                    assertTrue(icon != null)
                    val widget = icon.parent as LinearLayout
                    val params = widget.layoutParams as FrameLayout.LayoutParams
                    assertEquals(Gravity.BOTTOM or Gravity.END, params.gravity)
                    icon.performClick()
                    activity.refresh()
                    assertEquals(View.VISIBLE, widget.findViewWithTag<View>("rent_whatsapp_panel").visibility)
                    prefs.saveLicenseSnapshot(0, false, "", "", "", 72, 0, "", "T110", 0, true, prefs.authBinding())
                    activity.refresh()
                    assertNull(activity.findViewById<View>(R.id.content).findViewWithTag<View>("rent_whatsapp_icon"))
                }
            }
        } finally {
            prefs.logout()
        }
    }
}
