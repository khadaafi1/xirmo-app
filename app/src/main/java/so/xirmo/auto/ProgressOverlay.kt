package so.xirmo.auto

import android.accessibilityservice.AccessibilityService
import android.content.res.ColorStateList
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView

/**
 * Kaarka "processing" ee hoose (marka USSD socdo): wareeg socda, xirmada/number-ka, tallaabada hadda,
 * iyo badhanka "Jooji". Wuxuu isticmaalaa TYPE_ACCESSIBILITY_OVERLAY (ogolaansho dheeraad ah looma baahna).
 * FLAG_NOT_FOCUSABLE → popup-ka USSD-ga ayaa weli ah daaqadda firfircoon (app-ku wuu sii akhrin karaa).
 */
class ProgressOverlay(private val svc: AccessibilityService) {

    private val wm = svc.getSystemService(WindowManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private var root: LinearLayout? = null
    private var title: TextView? = null
    private var step: TextView? = null
    private var spinner: ProgressBar? = null
    private var mark: TextView? = null
    private var cancelBtn: TextView? = null
    private var stepNo = 0

    private fun dp(v: Int) = (v * svc.resources.displayMetrics.density).toInt()

    fun show(job: QueueManager.Job, operator: String) = main.post {
        C.init(svc)
        hideNow()
        stepNo = 0
        val card = LinearLayout(svc).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(16), dp(18), dp(14))
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(0xFF1E3A8A.toInt(), 0xFF2563EB.toInt())).apply {
                cornerRadius = dp(24).toFloat()
            }
            elevation = dp(12).toFloat()
        }
        val top = LinearLayout(svc).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        card.addView(top)
        val sp = ProgressBar(svc).apply {
            isIndeterminate = true
            indeterminateTintList = ColorStateList.valueOf(0xFFFFFFFF.toInt())
        }
        top.addView(sp, LinearLayout.LayoutParams(dp(30), dp(30)).apply { marginEnd = dp(14) })
        val mk = TextView(svc).apply { textSize = 22f; visibility = View.GONE; setTextColor(0xFFFFFFFF.toInt()) }
        top.addView(mk, LinearLayout.LayoutParams(dp(30), dp(30)).apply { marginEnd = dp(14) })
        val col = LinearLayout(svc).apply { orientation = LinearLayout.VERTICAL }
        top.addView(col, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        val t = TextView(svc).apply {
            text = when (job.kind) { "refund" -> L("Lacag ayaa la celinayaa…"); else -> L("Xirmada waa la dirayaa…") }
            textSize = 16f; setTextColor(0xFFFFFFFF.toInt()); setTypeface(typeface, Typeface.BOLD)
        }
        col.addView(t)
        col.addView(TextView(svc).apply {
            text = job.title + (if (operator.isNotBlank()) "  •  $operator" else "")
            textSize = 13f; setTextColor(0xFFDBE7FF.toInt())
        })
        val st = TextView(svc).apply {
            text = if (job.silent) L("USSD qarsoon — jawaabta ayaa la sugayaa") else L("USSD-ga waa la garaacayaa…")
            textSize = 12.5f; setTextColor(0xFFBFDBFE.toInt()); setPadding(0, dp(10), 0, 0)
        }
        card.addView(st)
        val bottom = LinearLayout(svc).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(12), 0, 0) }
        card.addView(bottom)
        bottom.addView(TextView(svc).apply {
            text = L("Taleefanka ha taaban inta uu socdo"); textSize = 11.5f; setTextColor(0xB3FFFFFF.toInt())
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        val cb = TextView(svc).apply {
            text = L("✕  Jooji"); textSize = 14f; setTypeface(typeface, Typeface.BOLD); setTextColor(0xFF1E3A8A.toInt())
            setPadding(dp(18), dp(9), dp(18), dp(9))
            background = GradientDrawable().apply { cornerRadius = dp(22).toFloat(); setColor(0xFFFFFFFF.toInt()) }
            setOnClickListener {
                it.performHapticFeedback(android.view.HapticFeedbackConstants.CONTEXT_CLICK)
                isEnabled = false; text = L("Waa la joojinayaa…")
                QueueManager.cancel(svc)
            }
        }
        bottom.addView(cb)

        val wrap = LinearLayout(svc).apply { setPadding(dp(14), 0, dp(14), dp(18)); addView(card, LinearLayout.LayoutParams(-1, -2)) }
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.BOTTOM }
        try {
            wm.addView(wrap, lp)
            root = wrap; title = t; step = st; spinner = sp; mark = mk; cancelBtn = cb
            wrap.alpha = 0f; wrap.translationY = dp(40).toFloat()
            wrap.animate().alpha(1f).translationY(0f).setDuration(220).start()
        } catch (e: Exception) { root = null }
    }

    /** Tallaabada hadda (PIN-ka lama muujiyo). */
    fun step(popup: String, replying: Boolean) = main.post {
        val s = step ?: return@post
        stepNo++
        val short = popup.replace("\n", " ").take(70)
        s.text = L(if (replying) "Tallaabo $stepNo: jawaab ayaa la gelinayaa — $short" else "Jawaabta: $short")
    }

    /** Natiijada: ✓ / ✕ kadib si tartiib ah u qari. */
    fun finish(ok: Boolean, reason: String?) = main.post {
        val r = root ?: return@post
        spinner?.visibility = View.GONE
        mark?.apply { visibility = View.VISIBLE; text = if (ok) "✓" else "!" }
        title?.text = if (ok) L("Waa la diray ✅") else L("Lama dirin / lama hubin")
        step?.text = L(reason ?: "Si guul ah ayaa loo dhammeeyay")
        cancelBtn?.visibility = View.GONE
        main.postDelayed({
            if (root === r) r.animate().alpha(0f).translationY(dp(40).toFloat()).setDuration(220)
                .withEndAction { if (root === r) hideNow() }.start()
        }, if (ok) 1400 else 3200)
    }

    fun hideNow() {
        root?.let { try { wm.removeView(it) } catch (_: Exception) {} }
        root = null; title = null; step = null; spinner = null; mark = null; cancelBtn = null
    }
}
