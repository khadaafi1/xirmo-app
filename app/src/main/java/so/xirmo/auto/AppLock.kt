package so.xirmo.auto

import android.app.Activity
import android.app.Application
import android.content.Intent
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import java.security.MessageDigest

/**
 * XIRMO DATA unlock: fingerprint / face first, a 4-digit passcode as backup (like a bank app).
 * Locks on a cold start / after the grace time (app lock), or after the company's "lock when not used" policy.
 * Sending never stops while the app is locked.
 */
object AppLock {
    private const val GRACE_MS = 60_000L        // app lock: away from the app this long → lock
    private const val IDLE_MS = 5 * 60_000L     // app lock: open but not touched this long → lock
    @Volatile private var lastSeen = 0L
    @Volatile private var unlocked = false
    private var installed = false
    private var overlay: View? = null
    private var prompting = false
    private var entered = ""
    private var wrong = 0

    const val AUTH = BIOMETRIC_WEAK or DEVICE_CREDENTIAL

    /** fingerprint / face / screen lock available */
    fun available(a: Activity): Boolean =
        BiometricManager.from(a).canAuthenticate(AUTH) == BiometricManager.BIOMETRIC_SUCCESS
    private fun bio(a: Activity): Boolean =
        BiometricManager.from(a).canAuthenticate(BIOMETRIC_WEAK) == BiometricManager.BIOMETRIC_SUCCESS

    fun hash(ctx: android.content.Context, code: String): String =
        MessageDigest.getInstance("SHA-256").digest(("xd|" + Prefs(ctx).deviceId + "|" + code).toByteArray())
            .joinToString("") { "%02x".format(it) }

    fun install(app: Application) {
        if (installed) return
        installed = true
        app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            // NB: onActivityResumed runs inside super.onResume(), i.e. BEFORE MainActivity calls check() —
            // it must not refresh lastSeen, or the app never locks (the 2.4.x bug).
            override fun onActivityResumed(a: Activity) {
                if (a !is AppCompatActivity || !guarded(a)) return
                if (a !is MainActivity) check(a)          // Settings screens lock too
                startIdle(a)
            }
            override fun onActivityPaused(a: Activity) {
                stopIdle()
                if (unlocked) { lastSeen = System.currentTimeMillis(); Prefs(a).lastActive = lastSeen }
            }
            override fun onActivityCreated(a: Activity, b: Bundle?) {}
            override fun onActivityStarted(a: Activity) {}
            override fun onActivityStopped(a: Activity) {}
            override fun onActivitySaveInstanceState(a: Activity, b: Bundle) {}
            override fun onActivityDestroyed(a: Activity) {}
        })
    }

    private fun guarded(a: Activity) = a is MainActivity || a is SettingsActivity || a is AdvancedSettingsActivity

    /** The person touched the screen → the idle clock starts again. */
    fun touch() { if (unlocked) lastSeen = System.currentTimeMillis() }

    private val idleHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private var idleTask: Runnable? = null

    /** limit in ms, or 0 = no lock */
    private fun limitMs(ctx: android.content.Context): Long {
        val p = Prefs(ctx)
        val forced = p.lockMinutes > 0 && p.deviceKey.isNotBlank()
        if (!p.loggedIn || (!p.appLock && !forced)) return 0
        return if (forced) p.lockMinutes * 60_000L else IDLE_MS
    }

    /** While the app is open: lock when nobody has touched it for the lock time. */
    private fun startIdle(a: AppCompatActivity) {
        stopIdle()
        val t = object : Runnable {
            override fun run() {
                val lim = limitMs(a)
                if (lim > 0 && unlocked && overlay == null && !a.isFinishing &&
                    System.currentTimeMillis() - lastSeen >= lim) lockNow(a)
                idleHandler.postDelayed(this, 10_000L)
            }
        }
        idleTask = t; idleHandler.postDelayed(t, 10_000L)
    }
    private fun stopIdle() { idleTask?.let { idleHandler.removeCallbacks(it) }; idleTask = null }

    private fun lockNow(a: AppCompatActivity) {
        val p = Prefs(a)
        if (p.passcode.isBlank() && !available(a)) return
        unlocked = false; entered = ""; showOverlay(a); autoBio(a)
    }

    /** Right after a password login: don't ask again. */
    fun markUnlocked(ctx: android.content.Context) { unlocked = true; lastSeen = System.currentTimeMillis(); Prefs(ctx).lastActive = lastSeen }

    /** Called from MainActivity.onResume. false = the activity was closed (go to login). */
    fun check(a: AppCompatActivity): Boolean {
        val p = Prefs(a)
        val forced = p.lockMinutes > 0 && p.deviceKey.isNotBlank()   // company policy
        if (!p.loggedIn || (!p.appLock && !forced)) { unlocked = true; hideOverlay(); return true }
        val now = System.currentTimeMillis()
        if (!unlocked && overlay != null && overlay?.context === a) { autoBio(a); return true } // already locked here
        if (!unlocked && overlay != null) hideOverlay()                                          // locked on another screen
        val limit = if (forced) p.lockMinutes * 60_000L else GRACE_MS
        val last = if (forced) maxOf(p.lastActive, lastSeen) else lastSeen
        if (unlocked && now - last < limit) return true
        if (forced && !unlocked && p.lastActive > 0 && now - p.lastActive < limit) { unlocked = true; return true } // process restart
        if (p.passcode.isBlank() && !available(a)) {
            if (!forced) { unlocked = true; return true }      // nothing to unlock with → never lock the dealer out
            toLogin(a); return false
        }
        unlocked = false; entered = ""; showOverlay(a); autoBio(a)
        return true
    }

    private fun toLogin(a: Activity) {
        Prefs(a).logout()
        a.startActivity(Intent(a, LoginActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        a.finish()
    }

    /** Settings → App lock: create a 4-digit passcode (fingerprint / face then work too). */
    fun confirmEnable(a: AppCompatActivity, done: (Boolean) -> Unit) {
        setPasscode(a) { ok -> done(ok) }
    }

    /** Create / change the passcode: enter it twice. */
    fun setPasscode(a: AppCompatActivity, done: (Boolean) -> Unit) {
        var first = ""
        entered = ""
        showPad(a, "Create a passcode", "4 digits to open XIRMO DATA", allowCancel = true, onCancel = { hideOverlay(); done(false) }) { code, sub ->
            if (first.isEmpty()) { first = code; sub("Enter it again to confirm"); false }
            else if (first == code) { Prefs(a).passcode = hash(a, code); unlocked = true; lastSeen = System.currentTimeMillis(); hideOverlay(); done(true); true }
            else { first = ""; sub("They didn't match — try again"); false }
        }
    }

    private fun autoBio(a: AppCompatActivity) {
        if (prompting || !(bio(a) || Prefs(a).passcode.isBlank() && available(a))) return
        auth(a, "Unlock XIRMO DATA", { ok(a) }, { })
    }

    private fun ok(a: Activity) {
        unlocked = true; wrong = 0; lastSeen = System.currentTimeMillis(); Prefs(a).lastActive = lastSeen; hideOverlay()
    }

    private fun auth(a: AppCompatActivity, title: String, ok: () -> Unit, fail: () -> Unit) {
        prompting = true
        val bp = BiometricPrompt(a, ContextCompat.getMainExecutor(a), object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(r: BiometricPrompt.AuthenticationResult) { prompting = false; ok() }
            override fun onAuthenticationError(code: Int, msg: CharSequence) { prompting = false; fail() }
        })
        try {
            val usePass = Prefs(a).passcode.isNotBlank() && bio(a)
            val b = BiometricPrompt.PromptInfo.Builder().setTitle(title).setSubtitle("Touch the sensor or look at the phone")
            if (usePass) b.setAllowedAuthenticators(BIOMETRIC_WEAK).setNegativeButtonText("Use passcode")
            else b.setAllowedAuthenticators(AUTH)
            bp.authenticate(b.build())
        } catch (e: Exception) { prompting = false; fail() }
    }

    // ---------------------------------------------------------------- UI
    private fun showOverlay(a: AppCompatActivity) {
        val p = Prefs(a)
        val first = p.userName.trim().split(" ").firstOrNull().orEmpty()
        showPad(a, if (first.isNotBlank()) "Welcome back, $first" else "Welcome back", p.licenseName.ifBlank { "XIRMO DATA" },
            allowCancel = false, onCancel = {}) { code, sub ->
            if (p.passcode.isNotBlank() && hash(a, code) == p.passcode) { ok(a); true }
            else if (p.passcode.isBlank()) { sub("No passcode yet — use fingerprint or log in"); false }
            else {
                wrong++
                if (wrong >= 5) { wrong = 0; hideOverlay(); toLogin(a); true } else { sub("Wrong passcode (${5 - wrong} tries left)"); false }
            }
        }
    }

    private fun showPad(a: AppCompatActivity, title: String, subtitle: String, allowCancel: Boolean, onCancel: () -> Unit,
                        onCode: (String, (String) -> Unit) -> Boolean) {
        hideOverlay(); entered = ""
        val p = Prefs(a)
        val white = C.WHITE
        val root = FrameLayout(a).apply {
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR,
                (C.BRAND?.let { intArrayOf(C.shade(it, -0.38f), C.shade(it, -0.18f), C.shade(it, 0.04f)) }
                    ?: intArrayOf(0xFF0B1730.toInt(), 0xFF12366A.toInt(), 0xFF1D4ED8.toInt())))
            isClickable = true; isFocusable = true
        }
        val scroll = android.widget.ScrollView(a).apply {
            isFillViewport = true
            isVerticalScrollBarEnabled = false
            clipToPadding = false
        }
        val box = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(a.dp(24), a.dp(30), a.dp(24), a.dp(24))
        }
        root.addView(scroll, FrameLayout.LayoutParams(-1, -1))
        scroll.addView(box, FrameLayout.LayoutParams(-1, -1))
        // logo
        box.addView(TextView(a).apply {
            text = "X"; textSize = 30f
            setTextColor(C.BRAND?.let { C.shade(it, -0.28f) } ?: 0xFF1D4ED8.toInt())
            typeface = C.boldFace; gravity = Gravity.CENTER; elevation = a.dp(10f)
            background = GradientDrawable().apply {
                cornerRadius = a.dp(23).toFloat()
                setColor(white)
                setStroke(a.dp(1), 0x66FFFFFF)
            }
        }, LinearLayout.LayoutParams(a.dp(72), a.dp(72)))
        box.addView(TextView(a).apply {
            text = "XIRMO DATA"; textSize = 11f; letterSpacing = 0.16f; setTextColor(0xBFFFFFFF.toInt())
            typeface = C.boldFace; gravity = Gravity.CENTER; setPadding(0, a.dp(16), 0, 0)
        })
        box.addView(TextView(a).apply {
            text = title; textSize = 24f; setTextColor(white); typeface = C.boldFace
            gravity = Gravity.CENTER; setPadding(0, a.dp(7), 0, 0); maxLines = 2
        })
        val sub = TextView(a).apply {
            text = subtitle; textSize = 14f; setTextColor(0xDDFFFFFF.toInt())
            gravity = Gravity.CENTER; setPadding(0, a.dp(5), 0, 0)
        }
        box.addView(sub)
        // live status
        if (!allowCancel && p.deviceKey.isNotBlank()) {
            val n = try {
                val c = java.util.Calendar.getInstance().apply { set(java.util.Calendar.HOUR_OF_DAY, 0); set(java.util.Calendar.MINUTE, 0); set(java.util.Calendar.SECOND, 0) }
                Db.get(a).countSince(Status.DONE, c.timeInMillis)
            } catch (e: Exception) { 0 }
            box.addView(TextView(a).apply {
                text = (if (License.active(p)) "●  Still sending · $n bundles today" else "●  Not sending — open to see why"); textSize = 12.5f; setTextColor(white)
                gravity = Gravity.CENTER
                setPadding(a.dp(14), a.dp(9), a.dp(14), a.dp(9))
                background = GradientDrawable().apply {
                    cornerRadius = a.dp(18).toFloat()
                    setColor(0x24FFFFFF)
                    setStroke(a.dp(1), 0x35FFFFFF)
                }
            }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = a.dp(18) })
        }
        // fingerprint
        if (!allowCancel && (bio(a) || p.passcode.isBlank() && available(a))) {
            box.addView(TextView(a).apply {
                text = "☝   Use fingerprint or face"; textSize = 15f; gravity = Gravity.CENTER
                setTextColor(white); typeface = C.boldFace
                setPadding(a.dp(18), a.dp(13), a.dp(18), a.dp(13))
                background = GradientDrawable().apply {
                    cornerRadius = a.dp(24).toFloat()
                    setColor(0x24FFFFFF)
                    setStroke(a.dp(1), 0x75FFFFFF)
                }
                setOnClickListener { autoBio(a) }
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = a.dp(20) })
        }
        // dots
        val showKeypad = allowCancel || p.passcode.isNotBlank()
        val dots = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            visibility = if (showKeypad) View.VISIBLE else View.GONE
        }
        val dotViews = (0 until 4).map { View(a) }
        dotViews.forEach { dots.addView(it, LinearLayout.LayoutParams(a.dp(15), a.dp(15)).apply { setMargins(a.dp(9), 0, a.dp(9), 0) }) }
        fun paint() {
            dotViews.forEachIndexed { i, v ->
                v.background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setStroke(a.dp(2), white)
                    setColor(if (i < entered.length) white else 0)
                }
            }
        }
        paint()
        box.addView(dots, LinearLayout.LayoutParams(-2, -2).apply { topMargin = a.dp(23) })
        // keypad
        val grid = GridLayout(a).apply {
            columnCount = 3
            visibility = if (showKeypad) View.VISIBLE else View.GONE
        }
        val keys = listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "", "0", "⌫")
        keys.forEach { k ->
            val t = TextView(a).apply {
                text = k; textSize = 24f; setTextColor(white); gravity = Gravity.CENTER
                if (k.isNotEmpty()) background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(0x1FFFFFFF)
                    setStroke(a.dp(1), 0x55FFFFFF)
                }
                setOnClickListener {
                    if (k.isEmpty()) return@setOnClickListener
                    it.performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP)
                    if (k == "⌫") { entered = entered.dropLast(1); paint(); return@setOnClickListener }
                    if (entered.length >= 4) return@setOnClickListener
                    entered += k; paint()
                    if (entered.length == 4) {
                        val code = entered
                        root.postDelayed({
                            val done = onCode(code) { msg ->
                                sub.text = msg
                                sub.setTextColor(if (msg.contains("wrong", true) || msg.contains("match", true)) 0xFFFFB4AB.toInt() else 0xDDFFFFFF.toInt())
                            }
                            if (!done) { entered = ""; paint() }
                        }, 120)
                    }
                }
            }
            grid.addView(t, GridLayout.LayoutParams().apply { width = a.dp(64); height = a.dp(64); setMargins(a.dp(8), a.dp(6), a.dp(8), a.dp(6)) })
        }
        box.addView(grid, LinearLayout.LayoutParams(-2, -2).apply { topMargin = a.dp(13) })
        // bottom link
        box.addView(TextView(a).apply {
            text = if (allowCancel) "Cancel" else "Forgot passcode? Log in with password"
            textSize = 13.5f; setTextColor(0xEEFFFFFF.toInt()); gravity = Gravity.CENTER
            setPadding(0, a.dp(20), 0, a.dp(8))
            setOnClickListener { if (allowCancel) onCancel() else { hideOverlay(); toLogin(a) } }
        })
        a.addContentView(root, FrameLayout.LayoutParams(-1, -1))
        root.elevation = 100f
        root.alpha = 0f
        overlay = root
        root.animate().alpha(1f).setDuration(180).start()
    }

    private fun hideOverlay() {
        overlay?.let { (it.parent as? android.view.ViewGroup)?.removeView(it) }
        overlay = null
    }
}
