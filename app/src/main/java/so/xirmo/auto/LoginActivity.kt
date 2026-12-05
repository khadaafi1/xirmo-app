package so.xirmo.auto

import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import org.json.JSONObject
import java.util.concurrent.Executors

/**
 * Shaashadda login-ka. Link-ga portal-ka waxa uu ku dhex jiraa app-ka (Config.PORTAL_URL),
 * markaas user-ku kaliya username iyo password ayuu gelinayaa.
 */
class LoginActivity : AppCompatActivity() {

    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        C.init(this)
        val prefs = Prefs(this)

        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val scrollView = ScrollView(this).apply { isFillViewport = true; addView(root) }
        setContentView(scrollView)

        // --- Madaxa (header) ---
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(C.PRIMARY)
            setPadding(dp(24), dp(48), dp(24), dp(64))
        }
        root.addView(head)
        val top = head.row()
        top.icon(R.drawable.ic_sms, C.WHITE, 60)
        top.addView(android.view.View(this), LinearLayout.LayoutParams(0, 1, 1f))
        top.addView(android.widget.TextView(this).apply {
            text = if (I18n.en) "🌐 Soomaali" else "🌐 English"; textSize = 14f; setTextColor(C.WHITE)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setPadding(dp(14), dp(8), dp(14), dp(8))
            background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = dp(20f); setColor(alpha(C.WHITE, 40)) }
            setOnClickListener { prefs.lang = if (I18n.en) "so" else "en"; C.init(this@LoginActivity); recreate() }
        })
        head.text("Xirmo Auto", 28f, bold = true, color = C.WHITE).setPadding(0, dp(14), 0, dp(2))
        head.text("Ku gal username iyo password-ka portal-ka.", 15f, color = alpha(C.WHITE, 225))
        ViewCompat.setOnApplyWindowInsetsListener(scrollView) { _, insets ->
            val b = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
            head.setPadding(dp(24), dp(40) + b.top, dp(24), dp(64))
            root.setPadding(0, 0, 0, b.bottom)
            insets
        }

        // --- Kaarka foomka ---
        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), 0, dp(16), dp(24))
            layoutParams = LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = -dp(40) }
        }
        root.addView(wrap)
        val form = wrap.card()

        val user = form.input("Username", prefs.userLogin)
        val pass = form.input("Password", "", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)

        // Server-ka: wuu qarsoon yahay haddii link-gu app-ka ku dhex dhisan yahay
        val builtIn = Config.PORTAL_URL.isNotBlank()
        val advToggle = form.text(
            if (builtIn) "›  Server kale (Advanced)" else "Server URL (portal-ka)", 14f, bold = true, color = C.PRIMARY
        ).apply { setPadding(0, dp(14), 0, dp(4)) }
        val advBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        form.addView(advBox)
        val server = advBox.input("Server URL", prefs.serverUrl, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI, "https://script.google.com/macros/s/…/exec")
        advBox.text(
            if (builtIn) "Ka tag sidiisa. Kaliya beddel haddii laguu sheego link cusub." else "Geli link-ga portal-ka (/exec ku dhammaada).",
            12f, color = C.MUTED
        )
        advBox.visibility = if (builtIn && prefs.serverUrl == Config.PORTAL_URL) View.GONE else View.VISIBLE
        advToggle.setOnClickListener {
            advBox.visibility = if (advBox.visibility == View.VISIBLE) View.GONE else View.VISIBLE
        }

        val btn = form.button("Gal", R.drawable.ic_send) {}
        val err = form.text("", 14f, bold = true, color = C.DANGER)

        val info = wrap.card(bg = alpha(C.SUCCESS, 22), stroke = false)
        info.row().apply {
            icon(R.drawable.ic_check, C.SUCCESS, 34)
            text("Password-ka lama kaydiyo. PIN-ka SIM-ka kadib ayaad Settings ku gelinaysaa, telefoonkan keliya ayuuna ku jiraa.", 13f, color = C.TEXT)
                .layoutParams = LinearLayout.LayoutParams(0, WRAP, 1f)
        }
        wrap.text("Taleefan ID: ${prefs.deviceId.take(8)}", 11f, color = C.MUTED).gravity = Gravity.CENTER

        // Promotion-ka superadmin-ka (tusaale "Ku biir kirada sanadlaha") — dadka cusub
        val promoBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(12), 0, 0) }
        wrap.addView(promoBox)
        prefs.serverUrl.takeIf { it.startsWith("https://") }?.let { url ->
            io.execute {
                val list = try { Announce.parse(Api.post(url, JSONObject().put("action", "promo")).optJSONArray("announcements")) }
                    catch (e: Exception) { emptyList() }
                main.post { list.forEach { a -> Announce.card(this, promoBox, a, null) } }
            }
        }

        btn.setOnClickListener {
            val u = user.text.toString().trim()
            val p = pass.text.toString()
            val url = server.text.toString().trim()
            err.text = ""
            if (u.isBlank() || p.isBlank()) { err.text = "Geli username iyo password"; return@setOnClickListener }
            if (!url.startsWith("https://")) { err.text = "Server URL waa inuu ku bilaabmaa https://"; advBox.visibility = View.VISIBLE; return@setOnClickListener }

            btn.isEnabled = false
            btn.text = "Sug…"
            io.execute {
                val result: String? = try {
                    val res = Api.post(url, JSONObject()
                        .put("action", "login").put("username", u).put("password", p).put("device", prefs.deviceId))
                    if (res.optBoolean("ok")) {
                        val usr = res.getJSONObject("user")
                        prefs.serverUrl = if (url == Config.PORTAL_URL) "" else url
                        prefs.token = res.getString("token")
                        prefs.userLogin = usr.optString("username")
                        prefs.userName = usr.optString("name")
                        prefs.userRole = usr.optString("role")
                        prefs.lastSyncError = ""
                        prefs.loginAt = System.currentTimeMillis()
                        License.save(prefs, res.optJSONObject("license"), res.optLong("serverTime"), true)
                        null
                    } else res.optString("message", "Login-ku wuu fashilmay")
                } catch (e: Exception) {
                    e.message ?: "Internet ama portal lama gaari karo"
                }
                main.post {
                    btn.isEnabled = true
                    btn.text = "Gal"
                    if (result == null) {
                        SyncManager.start(this)
                        startActivity(Intent(this, MainActivity::class.java)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
                        finish()
                    } else err.text = result
                }
            }
        }
    }
}

