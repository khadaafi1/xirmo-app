package so.xirmo.auto

import android.app.Activity
import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.TextView
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
import androidx.core.view.GravityCompat
import androidx.drawerlayout.widget.DrawerLayout
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

/** "Log in with fingerprint": when it is offered and when the saved login is deleted. Made-up user and password. */
class FingerprintLoginTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val inst = InstrumentationRegistry.getInstrumentation()
    private lateinit var prefs: Prefs
    private var setupWas = false
    private val user = "600000000"
    private val pass = "made-up-password"
    private val saved = "$user\n$pass"
    private val now get() = System.currentTimeMillis()

    @Before fun setup() {
        check(context.packageName.endsWith(".expirytest")) { "Isolated test application required" }
        check(Build.HARDWARE.contains("ranchu") || Build.HARDWARE.contains("goldfish")) { "Emulator required" }
        prefs = Prefs(context)
        setupWas = prefs.setupDone
        prefs.setupDone = true
        prefs.serverUrl = "http://127.0.0.1:9"
        prefs.deviceRole = "receive"; prefs.autoEnabled = false; prefs.removedMsg = ""; prefs.sessionEnds = 0
        prefs.token = "finger-test"; prefs.deviceKey = "finger-key"; prefs.userRole = "dealer"
        Db.get(context).writableDatabase.delete("txns", null, null)
        license(now + 86_400_000L)
        prefs.lastSyncOk = now; prefs.lastContact = now
        prefs.appLock = true
        prefs.savedLogin = saved
    }

    @After fun cleanup() {
        FakePortal.answerRealAddress = false
        if (!::prefs.isInitialized) return
        val end = SystemClock.elapsedRealtime() + 20_000
        while (SyncManager.isSyncing && SystemClock.elapsedRealtime() < end) SystemClock.sleep(50)
        prefs.serverUrl = "http://127.0.0.1:9"
        prefs.appLock = false; prefs.savedLogin = ""; prefs.setupDone = setupWas
        license(1, blocked = true)
        prefs.logout(); prefs.deviceKey = ""; prefs.userLogin = ""; prefs.removedMsg = ""; prefs.lastSyncError = ""
        prefs.lastSyncOk = 0; prefs.lastContact = 0
    }

    private fun license(expires: Long, blocked: Boolean = false) =
        prefs.saveLicenseSnapshot(expires, blocked, "", "", "", 72, 0, "", "T110", expires, true, "")

    // ---------- when it is offered and saved ----------

    @Test fun onlyAStrongFingerprintCounts() {
        assertEquals(BIOMETRIC_STRONG, SavedLogin.AUTH)
        assertTrue(SavedLogin.offered(prefs, strong = true))
        assertFalse("offered without a strong fingerprint", SavedLogin.offered(prefs, strong = false))
        SavedLogin.afterLogin(prefs, strong = false, remember = true, user = user, pass = pass)
        assertEquals("saved without a strong fingerprint", "", prefs.savedLogin)
    }

    @Test fun offeredAndSavedOnlyWhileAppLockIsOn() {
        prefs.appLock = false
        prefs.savedLogin = saved                       // as an older version left it
        assertFalse(SavedLogin.offered(prefs, strong = true))
        SavedLogin.afterLogin(prefs, strong = true, remember = true, user = user, pass = pass)
        assertEquals("", prefs.savedLogin)
        prefs.appLock = true
        SavedLogin.afterLogin(prefs, strong = true, remember = true, user = user, pass = pass)
        assertEquals(saved, prefs.savedLogin)
        SavedLogin.afterLogin(prefs, strong = true, remember = false, user = user, pass = pass)
        assertEquals("", prefs.savedLogin)
    }

    @Test fun theLoginScreenDeletesALoginSavedWithoutAppLock() {
        prefs.appLock = false
        prefs.savedLogin = saved
        prefs.token = ""
        ActivityScenario.launch(LoginActivity::class.java).use { s ->
            s.onActivity { a ->
                val all = views(a.window.decorView)
                assertTrue(all.filterIsInstance<TextView>().none { it.text.contains("Log in with fingerprint") })
                assertNotEquals(View.VISIBLE, all.filterIsInstance<CheckBox>().single().visibility)
            }
        }
        assertEquals("", prefs.savedLogin)
    }

    // ---------- when it is deleted ----------

    @Test fun turningAppLockOffDeletesIt() {
        prefs.appLock = false
        assertEquals("", prefs.savedLogin)
        prefs.appLock = true
        assertEquals("it came back", "", prefs.savedLogin)
    }

    @Test fun logOutOnTheLockedScreenDeletesIt() {
        license(1, blocked = true)
        ActivityScenario.launch(MainActivity::class.java).use { s -> s.onActivity { press(it.window.decorView, "Log out") }; gone() }
    }

    @Test fun logOutInTheMenuDeletesIt() {
        ActivityScenario.launch(MainActivity::class.java).use { s ->
            SystemClock.sleep(1_000)                   // the home screen settles
            s.onActivity { a -> a.buildDrawer(a.findViewById(R.id.drawerPanel)); a.findViewById<DrawerLayout>(R.id.drawer).openDrawer(GravityCompat.START) }
            SystemClock.sleep(1_000)
            s.onActivity { a -> press(a.findViewById(R.id.drawerPanel), "Log out)") }
            tapInDialog("Log out"); gone()
        }
    }

    @Test fun logOutInSettingsDeletesIt() {
        prefs.lastPushAt = now + 60_000
        ActivityScenario.launch(SettingsActivity::class.java).use { s ->
            s.onActivity { press(it.window.decorView, "Log out") }
            tapInDialog("Log out"); gone()
        }
    }

    @Test fun aSessionThatEndsByItselfKeepsIt() {
        sync(JSONObject().put("ok", true).put("serverTime", now).put("tenantId", "T110").put("session", false)
            .put("license", JSONObject().put("expires", now + 86_400_000L)))
        assertFalse(prefs.loggedIn)
        assertEquals(saved, prefs.savedLogin)
    }

    @Test fun removingThePhoneInThePortalDeletesIt() {
        sync(refusal("removed", "This phone was removed in the portal."))
        assertTrue(prefs.removedMsg.isNotBlank())
        assertEquals("", prefs.savedLogin)
    }

    @Test fun revokingThePhoneInThePortalDeletesIt() {
        sync(refusal("auth", "Invalid or expired token — log in again"))
        assertEquals("", prefs.deviceKey)
        assertEquals("", prefs.savedLogin)
    }

    @Test fun aDifferentUserReplacesOrDeletesIt() {
        SavedLogin.afterLogin(prefs, strong = true, remember = true, user = "600000001", pass = "other-made-up")
        assertEquals("600000001\nother-made-up", prefs.savedLogin)

        prefs.savedLogin = saved                       // now the real login screen (this emulator has no fingerprint)
        val home = inst.addMonitor(MainActivity::class.java.name, null, true)
        try {
            login("600000001", "other-made-up", JSONObject().put("ok", true).put("serverTime", now).put("tenantId", "T110").put("token", "finger-other")
                .put("user", JSONObject().put("username", "600000001").put("name", "Other").put("role", "dealer"))
                .put("license", JSONObject().put("expires", now + 86_400_000L))) { home.hits > 0 }
        } finally { inst.removeMonitor(home) }
        assertEquals("finger-other", prefs.token)
        assertEquals("", prefs.savedLogin)
    }

    @Test fun aRefusedPasswordOrDisabledUserDeletesIt() {
        // the portal gives the same answer for a wrong password and a disabled user
        refused(refusal("server", "Wrong phone number / username or password"))
        assertEquals("", prefs.savedLogin)
    }

    @Test fun aLicenseRefusalDeletesIt() {
        refused(refusal("license", "Your rental has expired").put("serverTime", now).put("tenantId", "T110"))
        assertEquals("", prefs.savedLogin)
    }

    @Test fun tryLaterAnswersKeepIt() {
        for (r in listOf(refusal("server", "Too many failed attempts. Try again in 15 minutes."), refusal("server", "Too many requests — try again soon"),
            refusal("server", "Database error"), refusal("maintenance", "Maintenance").put("retryLater", true))) {
            refused(r)
            assertEquals(r.toString(), saved, prefs.savedLogin)
        }
    }

    @Test fun noInternetKeepsIt() {
        login(user, pass, null) { shows(it, "Tests may not reach") }
        assertEquals(saved, prefs.savedLogin)
    }

    @Test fun aTypingMistakeKeepsIt() {
        refused(refusal("server", "Wrong phone number / username or password"), typed = "typo")
        assertEquals(saved, prefs.savedLogin)
    }

    // ---------- helpers ----------

    private fun refusal(error: String, message: String) = JSONObject().put("ok", false).put("error", error).put("message", message)

    private fun views(v: View): List<View> = listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { views(v.getChildAt(it)) } else emptyList()
    private fun shows(a: Activity, text: String) = views(a.window.decorView).filterIsInstance<TextView>().any { it.text.contains(text) }

    private fun press(root: View, text: String) {
        var v: View? = views(root).filterIsInstance<TextView>().single { it.text.toString() == text }
        while (v != null && !v.hasOnClickListeners()) v = v.parent as? View
        assertTrue("$text cannot be tapped", v != null && v.performClick())
    }

    private fun tapInDialog(text: String) {
        fun nodes(n: AccessibilityNodeInfo?): List<AccessibilityNodeInfo> = if (n == null) emptyList() else listOf(n) + (0 until n.childCount).flatMap { nodes(n.getChild(it)) }
        val end = SystemClock.elapsedRealtime() + 20_000
        while (SystemClock.elapsedRealtime() < end) {
            val all = nodes(inst.uiAutomation.rootInActiveWindow)
            if (all.any { it.text?.toString() == "Log out?" }) {
                val b = all.firstOrNull { it.isClickable && it.text?.toString().equals(text, true) }
                if (b != null) { assertTrue(b.performAction(AccessibilityNodeInfo.ACTION_CLICK)); return }
            }
            SystemClock.sleep(100)
        }
        fail("No \"$text\" button in the Log out dialog")
    }

    /** The person is logged out and the saved login is gone. */
    private fun gone() {
        val end = SystemClock.elapsedRealtime() + 10_000
        while (prefs.loggedIn && SystemClock.elapsedRealtime() < end) SystemClock.sleep(50)
        inst.waitForIdleSync()
        assertFalse("not logged out", prefs.loggedIn)
        assertEquals("", prefs.savedLogin)
    }

    /** One real sync with this portal reply; nothing leaves the emulator. */
    private fun sync(reply: JSONObject) {
        FakePortal.reply = reply.toString()
        prefs.serverUrl = FakePortal.URL
        val before = FakePortal.hits
        val end = SystemClock.elapsedRealtime() + 20_000
        while (FakePortal.hits == before && SystemClock.elapsedRealtime() < end) { SyncManager.syncNow(context); SystemClock.sleep(50) }
        while (SyncManager.isSyncing && SystemClock.elapsedRealtime() < end) SystemClock.sleep(50)
        prefs.serverUrl = "http://127.0.0.1:9"
        assertTrue("no sync ran", FakePortal.hits > before)
    }

    private fun refused(reply: JSONObject, typed: String = pass) = login(user, typed, reply) { shows(it, reply.getString("message")) }

    /** Types this login into the real login screen; reply = null means no internet. */
    private fun login(u: String, p: String, reply: JSONObject?, done: (Activity) -> Boolean) {
        prefs.token = ""
        reply?.let { FakePortal.reply = it.toString() }
        FakePortal.answerRealAddress = reply != null
        ActivityScenario.launch(LoginActivity::class.java).use { s ->
            lateinit var screen: Activity
            s.onActivity { a ->
                screen = a
                val all = views(a.window.decorView)
                all.filterIsInstance<EditText>().let { it[0].setText(u); it[1].setText(p) }
                all.filterIsInstance<Button>().single { it.text.toString() == "Log in" }.performClick()
            }
            val end = SystemClock.elapsedRealtime() + 20_000
            var ok = false
            while (!ok && SystemClock.elapsedRealtime() < end) { inst.runOnMainSync { ok = done(screen) }; SystemClock.sleep(50) }
            assertTrue("the login did not finish", ok)
        }
        FakePortal.answerRealAddress = false
    }
}
