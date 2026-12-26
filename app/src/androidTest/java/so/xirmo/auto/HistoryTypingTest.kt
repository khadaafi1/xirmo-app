package so.xirmo.auto

import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.text.InputType
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class HistoryTypingTest {
    private fun views(view: View): List<View> =
        listOf(view) + if (view is ViewGroup) (0 until view.childCount).flatMap { views(view.getChildAt(it)) } else emptyList()

    @Test fun typingFilteringAndRefreshKeepTheSameSearchField() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        check(context.packageName.endsWith(".expirytest"))
        check(Build.HARDWARE.contains("ranchu") || Build.HARDWARE.contains("goldfish"))
        val prefs = Prefs(context)
        prefs.logout()
        prefs.deviceKey = ""
        prefs.token = "history-search-test"
        prefs.serverUrl = "http://127.0.0.1:9"
        prefs.setupDone = true
        prefs.deviceRole = "receive"
        prefs.autoEnabled = false
        prefs.autoUpdate = false
        prefs.waitClearHours = 0
        prefs.lastUpdateCheck = System.currentTimeMillis()
        prefs.sessionEnds = 0
        prefs.removedMsg = ""
        prefs.appLock = false
        context.getSharedPreferences("ui2", Context.MODE_PRIVATE).edit().putBoolean("lockOffer", true).commit()
        val now = System.currentTimeMillis()
        val boot = Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1)
        val clock = LicenseClock(now, SystemClock.elapsedRealtime(), boot).toString()
        prefs.saveLicenseSnapshot(now + 86_400_000, false, "", "", "", 72, 0, clock, "T110",
            now + 86_400_000, true, prefs.authBinding())
        prefs.lastContact = now
        val db = Db.get(context)
        val tag = "hist" + UUID.randomUUID().toString().take(8)
        val ids = listOf(
            db.insertTxn("$tag-A", "700123987", 0.1, null, Status.DONE, "", ""),
            db.insertTxn("$tag-B", "700123111", 0.1, null, Status.REJECTED, "", ""))
        fun fields(a: MainActivity) = views(a.window.decorView).filterIsInstance<EditText>()
        fun texts(a: MainActivity) = views(a.window.decorView).filterIsInstance<TextView>().map { it.text.toString() }
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                lateinit var field: EditText
                fun step(check: (MainActivity) -> Unit) { Thread.sleep(500); scenario.onActivity(check) }
                scenario.onActivity { it.selectTab(R.id.nav_history) }
                step { a ->
                    field = fields(a).single()
                    assertTrue(field.requestFocus())
                    assertEquals(InputType.TYPE_CLASS_TEXT, field.inputType and InputType.TYPE_MASK_CLASS)
                    "700123987".forEach { field.text.insert(field.selectionStart, it.toString()) }
                }
                step { a ->
                    assertSame(field, fields(a).single())
                    assertTrue(field.hasFocus())
                    assertEquals(9, field.selectionStart)
                    assertTrue("1 payments" in texts(a))
                    assertTrue("700 123 987" in texts(a)); assertFalse("700 123 111" in texts(a))
                    field.setSelection(3)              // correcting a digit in the middle
                    a.refresh()                         // what the 30 s tick and a finished send do
                    assertSame(field, fields(a).single())
                    assertEquals(3, field.selectionStart)
                    field.text.replace(0, field.length(), "+252 700 123 987")
                }
                step { a -> assertTrue("700 123 987" in texts(a)); field.text.replace(0, field.length(), tag.uppercase()) }
                step { a ->
                    assertTrue("2 payments" in texts(a))
                    views(a.window.decorView).filterIsInstance<com.google.android.material.chip.Chip>().single { it.text.toString() == "Not sent" }.performClick()
                    assertSame(field, fields(a).single())
                    assertEquals(tag.uppercase(), field.text.toString())
                    assertTrue("700 123 111" in texts(a)); assertFalse("700 123 987" in texts(a))
                    field.text.replace(0, field.length(), "$tag-none")
                }
                step { a -> assertTrue("Nothing found" in texts(a)); assertSame(field, fields(a).single()); field.text.clear() }
                step { a ->
                    assertFalse("Nothing found" in texts(a))
                    a.selectTab(R.id.nav_waiting)
                    assertTrue(fields(a).isEmpty())
                }
            }
        } finally {
            ids.forEach { db.writableDatabase.delete("txns", "id=?", arrayOf(it.toString())) }
            prefs.logout()
            prefs.deviceKey = ""
        }
    }

    @Test fun phoneSearchTextMatchesStoredNumbers() {
        val prefs = Prefs(ApplicationProvider.getApplicationContext<Context>())
        for (typed in listOf("612345678", "061 234 5678", "+252 61 234 5678", "\u202A+252 61\u00A0234 5678\u202C"))
            assertEquals("612345678", historySearchText(prefs, typed))
        assertEquals("61234", historySearchText(prefs, "061234"))
        for (typed in listOf("0", "TX-0061", "Bulaal 1", "12.34")) assertEquals(typed, historySearchText(prefs, typed))
    }
}
