package so.xirmo.auto

import android.accessibilityservice.AccessibilityService
import android.content.res.ColorStateList
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.app.KeyguardManager
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView

/**
 * Kaarka "processing" ee bartamaha shaashadda (marka USSD socdo): wareeg socda, shaqada, tallaabada hadda,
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
    private fun isDeviceLocked() = svc.getSystemService(KeyguardManager::class.java).isKeyguardLocked

    fun show(job: QueueManager.Job, operator: String) = main.post {
        C.init(svc)
        hideNow()
        stepNo = 0
        val locked = isDeviceLocked()
        val card = LinearLayout(svc).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(14), dp(14), dp(12))
            background = GradientDrawable().apply {
                cornerRadius = dp(20).toFloat()
                setColor(C.CARD)
                setStroke(dp(1), C.BORDER)
            }
            elevation = dp(20).toFloat()
        }
        val top = LinearLayout(svc).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        card.addView(top)
        val icon = FrameLayout(svc).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(C.PRIMARY)
            }
        }
        val sp = ProgressBar(svc).apply {
            isIndeterminate = true
            indeterminateTintList = ColorStateList.valueOf(C.WHITE)
        }
        icon.addView(sp, FrameLayout.LayoutParams(dp(26), dp(26), Gravity.CENTER))
        val mk = TextView(svc).apply {
            textSize = 25f; visibility = View.GONE; gravity = Gravity.CENTER
            setTextColor(C.WHITE)
        }
        icon.addView(mk, FrameLayout.LayoutParams(-1, -1))
        top.addView(icon, LinearLayout.LayoutParams(dp(40), dp(40)).apply { marginEnd = dp(10) })
        val col = LinearLayout(svc).apply { orientation = LinearLayout.VERTICAL }
        top.addView(col, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        col.addView(TextView(svc).apply {
            text = L("USSD SESSION")
            textSize = 10.5f; letterSpacing = 0.12f
            setTextColor(C.PRIMARY); setTypeface(typeface, Typeface.BOLD)
        })
        val t = TextView(svc).apply {
            text = if (locked) L("USSD in progress") else when (job.kind) {
                "refund" -> L("Refunding money…")
                else -> L("Sending the bundle…")
            }
            textSize = 16f; setTextColor(C.TEXT); setTypeface(typeface, Typeface.BOLD)
            maxLines = 2
        }
        col.addView(t)
        col.addView(TextView(svc).apply {
            text = if (locked) L("Phone stays locked while processing") else {
                listOf(operator, job.title).filter { it.isNotBlank() }.joinToString("  •  ")
                    .ifBlank { if (job.kind == "refund") L("Refund") else L("Bundle send") }
            }
            textSize = 13f; setTextColor(C.MUTED)
            maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END
        })
        val st = TextView(svc).apply {
            text = if (job.silent) L("Silent USSD — waiting for the reply") else L("Dialing USSD…")
            textSize = 14f; setTextColor(C.TEXT); setTypeface(typeface, Typeface.BOLD)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = GradientDrawable().apply {
                cornerRadius = dp(16).toFloat()
                setColor(alpha(C.PRIMARY, if (C.dark) 48 else 18))
                setStroke(dp(1), alpha(C.PRIMARY, 64))
            }
        }
        card.addView(st, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
        val bottom = LinearLayout(svc).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(8), 0, 0)
        }
        card.addView(bottom, LinearLayout.LayoutParams(-1, -2))
        bottom.addView(TextView(svc).apply {
            text = L("Keep the phone available")
            textSize = 12f; setTextColor(C.MUTED)
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        val cb = TextView(svc).apply {
            text = L("Cancel")
            textSize = 14f; setTypeface(typeface, Typeface.BOLD); setTextColor(C.DANGER)
            gravity = Gravity.CENTER
            minHeight = dp(48)
            setPadding(dp(18), dp(10), dp(18), dp(10))
            background = GradientDrawable().apply {
                cornerRadius = dp(22).toFloat()
                setColor(alpha(C.DANGER, if (C.dark) 52 else 20))
                setStroke(dp(1), alpha(C.DANGER, 100))
            }
            setOnClickListener {
                it.performHapticFeedback(android.view.HapticFeedbackConstants.CONTEXT_CLICK)
                isEnabled = false; text = L("Cancelling…")
                QueueManager.cancel(svc)
            }
        }
        bottom.addView(cb)

        val wrap = LinearLayout(svc).apply {
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(8), dp(8), dp(8))
            val width = minOf(dp(320), (svc.resources.displayMetrics.widthPixels - dp(16)).coerceAtLeast(1))
            addView(card, LinearLayout.LayoutParams(width, -2))
        }
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.CENTER }
        try {
            wm.addView(wrap, lp)
            root = wrap; title = t; step = st; spinner = sp; mark = mk; cancelBtn = cb
            wrap.alpha = 0f; wrap.scaleX = 0.96f; wrap.scaleY = 0.96f
            wrap.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(220).start()
        } catch (e: Exception) {
            root = null
            Log.w("ProgressOverlay", "Could not show the USSD progress overlay", e)
        }
    }

    /** Tallaabada hadda (PIN-ka lama muujiyo). */
    fun step(popup: String, replying: Boolean) = main.post {
        val s = step ?: return@post
        stepNo++
        s.text = if (isDeviceLocked()) L("USSD is running — unlock to view details")
            else L(if (replying) "Step $stepNo: entering response" else "Waiting for operator response")
    }

    /** Natiijada: ✓ / ✕ kadib si tartiib ah u qari. */
    fun finish(ok: Boolean, reason: String?) = main.post {
        val r = root ?: return@post
        spinner?.visibility = View.GONE
        mark?.apply {
            visibility = View.VISIBLE
            text = if (ok) "✓" else "!"
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(if (ok) C.SUCCESS else C.DANGER)
            }
        }
        title?.text = if (isDeviceLocked()) L("USSD finished") else if (ok) L("Sent ✅") else L("Not sent / unconfirmed")
        title?.setTextColor(if (ok) C.SUCCESS else C.DANGER)
        step?.text = if (ok) L("Operation completed successfully")
            else if (!reason.isNullOrBlank()) L("Check Waiting for the result")
            else L("No response — check Waiting")
        cancelBtn?.visibility = View.GONE
        main.postDelayed({
            if (root === r) r.animate().alpha(0f).translationY(dp(40).toFloat()).setDuration(220)
                .withEndAction { if (root === r) hideNow() }.start()
        }, if (ok) 1400 else 3200)
    }

    fun hideNow() {
        root?.let {
            try { wm.removeView(it) }
            catch (e: Exception) { Log.w("ProgressOverlay", "Could not remove the USSD progress overlay", e) }
        }
        root = null; title = null; step = null; spinner = null; mark = null; cancelBtn = null
    }
}
