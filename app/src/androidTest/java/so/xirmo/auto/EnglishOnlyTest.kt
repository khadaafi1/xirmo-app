package so.xirmo.auto

import android.app.Activity
import android.content.Context
import android.os.Build
import android.view.View
import android.view.ViewGroup
import android.view.inspector.WindowInspector
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.material.textfield.TextInputLayout
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

/** The shop sees English only, and the name Xirmo is never translated. Made-up numbers and bundles. */
class EnglishOnlyTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val inst = InstrumentationRegistry.getInstrumentation()
    private lateinit var db: Db
    private lateinit var prefs: Prefs
    private val sp get() = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val now get() = System.currentTimeMillis()

    @Before fun setup() {
        check(context.packageName.endsWith(".expirytest")) { "Isolated test application required" }
        check(Build.HARDWARE.contains("ranchu") || Build.HARDWARE.contains("goldfish")) { "Emulator required" }
        db = Db.get(context); prefs = Prefs(context)
        clean()
        prefs.serverUrl = "http://127.0.0.1:9"; prefs.token = "english-test"; prefs.deviceKey = "english-key"; prefs.userRole = "admin"
        prefs.deviceRole = "receive"; prefs.autoEnabled = false; prefs.autoUpdate = false; prefs.waitClearHours = 0
        prefs.lastUpdateCheck = now; prefs.sessionEnds = 0; prefs.removedMsg = ""; prefs.appLock = false
        context.getSharedPreferences("ui2", Context.MODE_PRIVATE).edit().putBoolean("lockOffer", true).commit()
        prefs.setupDone = true
        prefs.saveLicenseSnapshot(now + 86_400_000, false, "", "", "", 72, 0, "", "T110", now + 86_400_000, true, prefs.authBinding())
        prefs.lastSyncOk = now - 7_300_000; prefs.lastContact = now
        db.saveBundle(Xirmo(0, "English A", 1.0, "*#06#", "", true, "Amtel", 0.8))
        db.saveBundle(Xirmo(0, "English B", 2.0, "*#06#", "", false, "Somtel"))
        val b = db.bundles().first { it.name == "English A" }.id
        fun row(n: Int, status: String, note: String, bundle: Long? = b) =
            check(db.insertTxn("english-$n", "71000000$n", 1.0, bundle, status, note, "") > 0)
        row(1, Status.FORWARD, "Portal: gacanta"); row(2, Status.DONE, "", null)
        row(3, Status.WAITING, "SIM-ka Amtel not found in this phone. Available SIMs: —")
        row(4, Status.UNKNOWN, "Portal: gacanta")
    }

    @After fun clean() {
        prefs.serverUrl = "http://127.0.0.1:9"
        db.writableDatabase.delete("txns", null, null)
        db.writableDatabase.delete("bundles", "name LIKE 'English _'", null)
        prefs.logout(); prefs.deviceKey = ""; prefs.userRole = ""; prefs.deviceRole = "both"; prefs.lastSyncError = ""; prefs.bundleFilter = ""
        prefs.lastSyncOk = 0; prefs.lastContact = 0
    }

    // ---------- the name ----------

    @Test fun theNameXirmoStaysAsItIs() {
        for (s in listOf("Xirmo", "xirmo", "XIRMO", "XIRMO DATA", "Xirmo Data", "xirmo Data", "XirmoAuto", "Xirmo Portal", "Xirmo 1GB",
            "🔒 Catalog bundles: the price and USSD are set by Xirmo.", "New bundles are sent to Xirmo for approval before phones use them.",
            "the Xirmo rental has expired — pay in Billing", "so.xirmo.auto", "so.xirmo.auto.UPDATE_STATUS", "xirmo.db", "xirmo.waiting", "xirmo:cusub",
            "XirmoAuto-2.9.4.apk", "https://xirmodata.online/api.php",
            "Asc walaal, kusoo dhowow Xirmo Data. Maxaan kaa caawinaa?", "Asc walaal kusoo dhowow shirkada xirmo Data maxaan kaa caawinaa ?")) {
            assertEquals(s, L(s))
            assertEquals(s, I18n.t(s as CharSequence).toString())
        }
        assertEquals("the plural is a normal word", "Bundles", L("Xirmooyinka"))
    }

    @Test fun theWhatsappGreetingStaysSomali() {
        assertEquals("Asc walaal kusoo dhowow shirkada xirmo Data maxaan kaa caawinaa ?", whatsappRentUri().getQueryParameter("text"))
    }

    // ---------- words written by files that must not change ----------

    @Test fun textFromTheSendingFilesIsShownInEnglish() {
        assertEquals("SIM Amtel not found in this phone. Available SIMs: SIM 1", L("SIM-ka Amtel not found in this phone. Available SIMs: SIM 1"))
        assertEquals("🔇 Silent USSD · SIM 1", L("🔇 USSD qarsoon · SIM 1"))
        assertEquals("⚠ Silent USSD failed (-1: USSD service unavailable)", L("⚠ Silent USSD failed (-1: adeegga USSD lama heli karo)"))
        assertEquals("Wrong regex: x", L("Regex khaldan: x"))
        assertEquals("Portal: manual send", L("Portal: gacanta"))
        assertEquals("a\n\n— earlier —\nb", L("a\n\n— hore —\nb"))
        for (s in listOf(Status.QUEUED, Status.WAITING, Status.DONE, Status.REJECTED)) assertEnglish("label $s", L(Status.label(s)))
    }

    @Test fun timesAndStatesAreEnglish() {
        assertEquals("just now", agoText(5_000)); assertEquals("5 min ago", agoText(300_000)); assertEquals("2 h ago", agoText(7_300_000))
        assertEquals("1 day ago", agoText(90_000_000)); assertEquals("3 days ago", agoText(3 * 86_400_000L))
        assertEquals("Sending…", statusStyle(Status.SENDING).third); assertEquals("Forwarded", statusStyle(Status.FORWARD).third)
    }

    // ---------- the real screens ----------

    private val somali = Regex("(?<![\\p{L}\\p{N}])(haraag\\w*|faraq|kharash\\w*|habka|kirad\\w*|kiro|shuruud\\w*|wicitaan|dansan|faa'iido|dhammaan|taariikh\\w*|" +
        "macaamiil\\w*|macaamiish\\w*|macmiil\\w*|bax|saar|cusboonaysii|dirid|gudbiyay|safka|sugaya|bil|bilood|sanad|hadda|kahor|daq|saac|maalmood|lacag\\w*|helay|haa|maya|" +
        "waxaa|waxay|ayaa|oo|iyo|keliya|loo|diraa|dukaamada|kaydsan\\w*|xirmad\\w*|xirmooyin\\w*|imisa|lambar|erayada|guusha|kala|ama|iib|iibsiga|qiimaha|gacanta|" +
        "qarsoon|khaldan|hore|kale|wuu|\\p{L}+-(?:ka|ku|ga|da|yada))(?![\\p{L}\\p{N}])", RegexOption.IGNORE_CASE)

    private fun assertEnglish(where: String, s: String) = assertNull("$where: \"$s\"", somali.find(s)?.value)

    private fun views(v: View): List<View> = listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { views(v.getChildAt(it)) } else emptyList()

    /** Every text in every open window. What is typed in a box is left out: the operator's success words must stay Somali. */
    private fun texts(roots: List<View> = WindowInspector.getGlobalWindowViews()): List<String> = roots.flatMap { views(it) }.flatMap { v ->
        listOfNotNull((v as? TextView)?.takeIf { it !is EditText }?.text, (v as? TextView)?.hint, (v as? TextInputLayout)?.hint,
            (v as? TextInputLayout)?.placeholderText, (v as? TextInputLayout)?.helperText, v.contentDescription).map { it.toString() }
    }

    private fun check(where: String, vararg expected: String, all: List<String> = texts()) {
        for (e in expected) assertTrue("$where does not show \"$e\": $all", all.any { it.contains(e) })
        all.forEach { assertEnglish(where, it); assertFalse("$where: \"$it\"", it.contains("Bundle Data") || it.contains("by Bundle")) }
    }

    private fun <A : Activity> screen(c: Class<A>, block: (A) -> Unit) { ActivityScenario.launch(c).use { s -> s.onActivity(block) } }

    @Test fun theMainScreensAreEnglish() {
        screen(MainActivity::class.java) { a ->
            a.refresh(); check("Home", "Data sent (sales)", "Data cost (purchase price)", "Difference", "Other")
            a.selectTab(R.id.nav_bundles); check("Bundles", "All 2")
            val old = LinearLayout(a); a.buildBundles(old)          // the older bundle list, no longer opened from the menu
            check("Old bundle list", "All (", "Inactive", "Profit +", all = texts(listOf(old)))
            a.selectTab(R.id.nav_history); check("History", "History", "Forwarded")
            a.selectTab(R.id.nav_waiting); check("Waiting")
            a.selectTab(R.id.nav_customers); check("Customers")
            a.selectTab(R.id.nav_billing); check("Billing")
            a.openMoreMenu(); check("Menu", "Log out", "Customers", "History")
        }
    }

    @Test fun theBundleFormIsEnglish() = screen(MainActivity::class.java) { a -> a.editBundle(null); check("New bundle") }

    @Test fun theSavedCustomersQuestionIsEnglish() {
        db.writableDatabase.delete("bundles", "name='English A'", null)          // Amtel shops are not asked
        sp.edit().remove("onlyReg").putBoolean("askOnlyReg", true).commit()
        try { screen(MainActivity::class.java) { a -> a.refresh(); check("Home question", "Send bundles only to saved customers?", "Yes, saved only", "No, everyone") } }
        finally { sp.edit().remove("askOnlyReg").commit() }
    }

    @Test fun theRentScreenIsEnglish() {
        prefs.userRole = "superadmin"
        screen(MainActivity::class.java) { a -> a.refresh(); check("Rent mode", "Rent mode (Superadmin)", "Rules", "$120/year") }
    }

    @Test fun theSettingsScreensAreEnglish() {
        // left by an older version; a sync that runs meanwhile gets the same text from the fake portal
        FakePortal.reply = org.json.JSONObject().put("ok", false).put("error", "server").put("message", "Portal-ku wuu diiday").toString()
        prefs.serverUrl = FakePortal.URL
        prefs.lastSyncError = "Portal-ku wuu diiday"
        ActivityScenario.launch(SettingsActivity::class.java).use { s ->
            val end = now + 30_000
            var shown = false
            while (!shown && now < end) {                 // "Connecting…" while a sync runs
                s.onActivity { shown = texts().any { it.contains("The portal rejected") } }
                if (!shown) Thread.sleep(200)
            }
            s.onActivity { check("Settings", "Send only to saved customers") }
            assertTrue("the sync error is not shown in English", shown)
        }
        screen(AdvancedSettingsActivity::class.java) { a ->
            check("Advanced", "Number: how many last digits", "Success words", "SMS text", "separate with commas")
            views(a.window.decorView).filterIsInstance<TextView>().single { it.text.toString() == "Parse only (nothing is sent)" }.performClick()
            check("Test SMS", "Payment received? No")
        }
        prefs.deviceRole = "both"
        screen(PermissionsActivity::class.java) { a ->
            check("Setup")
            views(a.window.decorView).filterIsInstance<TextView>().single { it.text.startsWith("Show all details") }.performClick()
            check("Setup details", "Phone calls (USSD)")
        }
    }

    @Test fun theLoginScreenIsEnglish() { prefs.token = ""; screen(LoginActivity::class.java) { check("Login", "Log in") } }
}
