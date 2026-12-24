package so.xirmo.auto

import android.app.Activity
import androidx.activity.enableEdgeToEdge
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.CompoundButton
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import com.google.android.material.floatingactionbutton.FloatingActionButton

// Midabbada app-ka — light iyo dark mode (si toos ah, sida taleefanka loo dejiyay)
object C {
    var PRIMARY = 0xFF0756A5.toInt()
    var PRIMARY2 = 0xFF07336B.toInt()
    /** Dahab — calaamadaha iyo qiimaha */
    var ACCENT = 0xFF3B82F6.toInt()
    /** Kaararka xirmooyinka (cagaar khafiif ah) */
    var ROSE = 0xFFEAF1FF.toInt()
    var SUCCESS = 0xFF10B981.toInt()
    var WARNING = 0xFFF59E0B.toInt()
    var DANGER = 0xFFEF4444.toInt()
    var INFO = 0xFF0EA5E9.toInt()
    var PURPLE = 0xFFA855F7.toInt()
    var TEXT = 0xFF172B4D.toInt()
    var MUTED = 0xFF64748B.toInt()
    var BORDER = 0xFFDCE7F4.toInt()
    var CARD = 0xFFFFFFFF.toInt()
    var BG = 0xFFF5F8FD.toInt()
    val WHITE = 0xFFFFFFFF.toInt()
    var dark = false
        private set

    /** Ka wac Activity kasta onCreate (ka hor inta aan shaashadda la dhisin). */
    fun init(ctx: Context) {
        I18n.init(ctx)
        val th = try { Prefs(ctx).theme } catch (e: Exception) { "system" }
        val mode = when (th) {
            "dark" -> androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_YES
            "light" -> androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_NO
            else -> androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
        }
        if (androidx.appcompat.app.AppCompatDelegate.getDefaultNightMode() != mode) androidx.appcompat.app.AppCompatDelegate.setDefaultNightMode(mode)
        dark = when (th) {
            "dark" -> true
            "light" -> false
            else -> (ctx.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
                android.content.res.Configuration.UI_MODE_NIGHT_YES
        }
        if (dark) {
            // "Dark degan": one blue, quiet cards; green = ON/sent, amber = waiting, red = problem
            PRIMARY = 0xFF3B82F6.toInt(); PRIMARY2 = 0xFF0B1220.toInt(); SUCCESS = 0xFF16A36A.toInt(); WARNING = 0xFFF59E0B.toInt()
            DANGER = 0xFFDC3545.toInt(); INFO = 0xFF60A5FA.toInt(); PURPLE = 0xFFC084FC.toInt()
            TEXT = 0xFFF1F5F9.toInt(); MUTED = 0xFFA7B4C7.toInt(); BORDER = 0xFF293548.toInt(); CARD = 0xFF151F30.toInt()
            BG = 0xFF0B1220.toInt(); ROSE = 0xFF16223D.toInt(); ACCENT = 0xFF60A5FA.toInt()
        } else {
            // "Light nadiif": white cards on a soft grey-blue, navy brand, darker text for daylight
            PRIMARY = 0xFF0756A5.toInt(); PRIMARY2 = 0xFF07336B.toInt(); SUCCESS = 0xFF16A36A.toInt(); WARNING = 0xFFF59E0B.toInt()
            DANGER = 0xFFDC2626.toInt(); INFO = 0xFF1D4ED8.toInt(); PURPLE = 0xFF9333EA.toInt()
            // crisp light: white page, outlined cards, navy text — clear in daylight, no grey haze
            PRIMARY2 = 0xFF07336B.toInt()
            TEXT = 0xFF172B4D.toInt(); MUTED = 0xFF64748B.toInt(); BORDER = 0xFFDCE7F4.toInt(); CARD = 0xFFFFFFFF.toInt()
            BG = 0xFFF5F8FD.toInt(); ROSE = 0xFFEAF2FC.toInt(); ACCENT = 0xFF0756A5.toInt()
        }
        try { androidx.core.content.res.ResourcesCompat.getFont(ctx, R.font.jakarta)?.let { boldFace = Typeface.create(it, Typeface.BOLD) } } catch (_: Exception) {}
        // the owner's color from the portal (Settings → Color)
        BRAND = try { Prefs(ctx).brandColor.takeIf { Regex("^#[0-9A-Fa-f]{6}$").matches(it) }?.let { android.graphics.Color.parseColor(it) } } catch (_: Exception) { null }
        BRAND?.let { b ->
            if (dark) { PRIMARY = shade(b, 0.35f); PRIMARY2 = b; INFO = shade(b, 0.35f); ACCENT = shade(b, 0.35f) }
            else { PRIMARY = b; PRIMARY2 = shade(b, -0.18f); INFO = shade(b, -0.18f); ACCENT = b; ROSE = shade(b, 0.9f) }
        }
    }
    var BRAND: Int? = null
    /** Plus Jakarta Sans bold (falls back to the system bold). */
    var boldFace: Typeface = Typeface.DEFAULT_BOLD
    /** Main color light (f > 0, towards white) or dark (f < 0, towards black). */
    fun shade(c: Int, f: Float): Int = if (f >= 0) ColorUtils.blendARGB(c, 0xFFFFFFFF.toInt(), f) else ColorUtils.blendARGB(c, 0xFF000000.toInt(), -f)
    /** Hero gradient: the brand color (or the standard blue). */
    fun heroColors(): IntArray = BRAND?.let { intArrayOf(shade(it, 0.1f), shade(it, -0.3f)) }
        ?: intArrayOf(0xFF0756A5.toInt(), 0xFF07336B.toInt())
    fun dummy() {
    }
}

const val MATCH = LinearLayout.LayoutParams.MATCH_PARENT
const val WRAP = LinearLayout.LayoutParams.WRAP_CONTENT

fun Activity.whatsAppFloatingButton(onClick: () -> Unit): FloatingActionButton =
    FloatingActionButton(this).apply {
        setImageResource(R.drawable.ic_whatsapp)
        imageTintList = ColorStateList.valueOf(C.WHITE)
        backgroundTintList = ColorStateList.valueOf(0xFF25D366.toInt())
        contentDescription = "Open XIRMO DATA COMPANY chat"
        setOnClickListener { onClick() }
    }

fun Activity.showWhatsAppChat() {
    val dialog = com.google.android.material.bottomsheet.BottomSheetDialog(this)
    val root = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(18), dp(12), dp(18), dp(18))
        setBackgroundColor(C.CARD)
    }
    dialog.setContentView(root)
    root.navPad()

    val header = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(14), dp(14), dp(12), dp(14))
        background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(0xFF168C5A.toInt(), 0xFF075E54.toInt())).apply {
            cornerRadius = dp(18f)
        }
    }
    root.addView(header, LinearLayout.LayoutParams(MATCH, WRAP))
    header.addView(ImageView(this).apply {
        setImageResource(R.drawable.ic_whatsapp)
        imageTintList = ColorStateList.valueOf(C.WHITE)
        contentDescription = null
    }, LinearLayout.LayoutParams(dp(30), dp(30)).apply { marginEnd = dp(12) })
    val brand = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    brand.text("XIRMO DATA COMPANY", 15f, bold = true, color = C.WHITE)
    brand.text("WhatsApp · ${Config.WHATSAPP_DISPLAY}", 12f, color = alpha(C.WHITE, 220))
    header.addView(brand, LinearLayout.LayoutParams(0, WRAP, 1f))
    header.addView(TextView(this).apply {
        text = "×"; textSize = 26f; setTextColor(C.WHITE); gravity = Gravity.CENTER
        setOnClickListener { dialog.dismiss() }
    }, LinearLayout.LayoutParams(dp(34), dp(40)))

    val greeting = MaterialCardView(this).apply {
        radius = dp(18f)
        setCardBackgroundColor(if (C.dark) 0xFF1E342C.toInt() else 0xFFE7F7EF.toInt())
        strokeWidth = 0
        setContentPadding(dp(14), dp(12), dp(14), dp(12))
    }
    greeting.addView(TextView(this).apply {
        text = "Salaan! Ku soo dhawoow XIRMO DATA COMPANY. Sideen kuu caawin karnaa?"
        textSize = 14f; setTextColor(C.TEXT)
    })
    root.addView(greeting, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(16) })

    val input = TextInputLayout(this).apply {
        boxBackgroundMode = TextInputLayout.BOX_BACKGROUND_OUTLINE
        setBoxCornerRadii(dp(14f), dp(14f), dp(14f), dp(14f))
        hint = "Write your message"
    }
    val message = TextInputEditText(input.context).apply {
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        minLines = 2
        maxLines = 4
        gravity = Gravity.TOP
    }
    input.addView(message, LinearLayout.LayoutParams(MATCH, WRAP))
    root.addView(input, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(14) })
    root.text("Your message opens in WhatsApp for you to review and send.", 12f, color = C.MUTED)
        .setPadding(0, dp(8), 0, dp(2))
    root.button("Continue in WhatsApp", R.drawable.ic_whatsapp) {
        val text = message.text?.toString()?.trim().orEmpty()
        if (text.isBlank()) {
            input.error = "Write a message first"
        } else {
            input.error = null
            val uri = Uri.Builder().scheme("https").authority("wa.me")
                .appendPath(Config.WHATSAPP_NUMBER)
                .appendQueryParameter("text", "Salaan XIRMO DATA COMPANY,\n\n$text")
                .build()
            try {
                startActivity(Intent(Intent.ACTION_VIEW, uri))
                dialog.dismiss()
            } catch (_: ActivityNotFoundException) {
                Toast.makeText(this, "No app is available to open the WhatsApp link.", Toast.LENGTH_LONG).show()
            }
        }
    }
    dialog.show()
}

fun Context.dp(v: Int) = (v * resources.displayMetrics.density).toInt()
fun alpha(color: Int, a: Int) = ColorUtils.setAlphaComponent(color, a)

/**
 * Bog edge-to-edge ah (Android 15+): toolbar sare (leh badhan dib) + scroll.
 * Padding-ka status bar-ka iyo navigation bar-ka si toos ah ayaa loo xisaabiyaa.
 */
fun Activity.scrollPage(title: String = ""): LinearLayout {
    if (this is androidx.activity.ComponentActivity) enableEdgeToEdge()
    val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(C.BG) }
    var bar: View? = null
    if (title.isNotBlank()) {
        bar = com.google.android.material.appbar.MaterialToolbar(this).apply {
            this.title = L(title)
            setTitleTextColor(C.TEXT)
            setBackgroundColor(C.BG)
            setTitleTextAppearance(context, com.google.android.material.R.style.TextAppearance_Material3_TitleLarge)
            navigationIcon = ContextCompat.getDrawable(context, R.drawable.ic_back)?.mutate()?.apply { setTint(C.TEXT) }
            setNavigationOnClickListener { onBackPressedDispatcherCompat() }
        }
        root.addView(bar, LinearLayout.LayoutParams(MATCH, WRAP))
    }
    val col = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), dp(12), dp(16), dp(24))
    }
    // a rebuilt page (a switch, back from a sub-screen) keeps its place instead of jumping to the top
    val oldY = (findViewById<View>(android.R.id.content) as? android.view.ViewGroup)?.findViewWithTag<View>("xpage")?.scrollY ?: 0
    val sv = androidx.core.widget.NestedScrollView(this).apply { addView(col); clipToPadding = false; tag = "xpage" }
    root.addView(sv, LinearLayout.LayoutParams(MATCH, 0, 1f))
    setContentView(root)
    if (oldY > 0) sv.post { sv.scrollTo(0, oldY) }
    val T = androidx.core.view.WindowInsetsCompat.Type.systemBars() or androidx.core.view.WindowInsetsCompat.Type.ime()
    fun fit(b: androidx.core.graphics.Insets) {
        (bar ?: sv).setPadding(0, b.top, 0, 0)
        // 3-button phones (tall bar): the whole page stops above the buttons (plain page colour behind them);
        // gesture phones: content may scroll under the thin handle as before
        val ig = androidx.core.view.ViewCompat.getRootWindowInsets(window.decorView)
            ?.getInsetsIgnoringVisibility(androidx.core.view.WindowInsetsCompat.Type.navigationBars())?.bottom ?: 0
        val nb = maxOf(b.bottom, ig, threeButtonNavHeight())
        val tall = nb >= dp(30) || threeButtonNavHeight() > 0   // 3-button mode: always stop above the buttons
        root.setPadding(0, 0, 0, if (tall) nb else 0)
        sv.setPadding(0, if (bar == null) b.top else 0, 0, if (tall) 0 else b.bottom)
    }
    androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets -> fit(insets.getInsets(T)); insets }
    // fallback: some phones never send the first inset pass to a page that was just swapped in
    fit(androidx.core.graphics.Insets.NONE)   // at once: 3-button height known from the system before any inset pass
    root.post { androidx.core.view.ViewCompat.getRootWindowInsets(window.decorView)?.let { fit(it.getInsets(T)) } }
    root.postDelayed({ androidx.core.view.ViewCompat.getRootWindowInsets(window.decorView)?.let { fit(it.getInsets(T)) } }, 400)
    androidx.core.view.ViewCompat.requestApplyInsets(root)
    return col
}

/** Height of the phone's 3-button navigation bar (0 with gesture navigation). Read from the system itself,
 *  because some pages get no bottom inset even though the buttons are drawn over them. */
fun Context.threeButtonNavHeight(): Int = try {
    // the system's own resource follows the active navigation overlay; the Settings value can lag behind
    val rid = resources.getIdentifier("config_navBarInteractionMode", "integer", "android")
    val mode = if (rid > 0) resources.getInteger(rid) else android.provider.Settings.Secure.getInt(contentResolver, "navigation_mode", 0)
    if (mode != 0) 0 else {
        val id = resources.getIdentifier("navigation_bar_height", "dimen", "android")
        if (id > 0) resources.getDimensionPixelSize(id) else 0
    }
} catch (_: Exception) { 0 }

/** Keeps a view's content above the phone's navigation buttons (also when no inset is delivered, e.g. some dialogs). */
fun View.navPad(extra: Int = 0) {
    val base = paddingBottom
    fun fit(nb: Int) = setPadding(paddingLeft, paddingTop, paddingRight, base + extra + maxOf(nb, context.threeButtonNavHeight()))
    androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(this) { _, ins ->
        fit(ins.getInsets(androidx.core.view.WindowInsetsCompat.Type.navigationBars()).bottom); ins }
    fit(0)
    androidx.core.view.ViewCompat.requestApplyInsets(this)
}

/** Full-screen dialog windows: plain page-coloured navigation bar with matching button colour (no black strip). */
fun android.view.Window.solidNav(color: Int = C.BG) {
    navigationBarColor = color
    if (android.os.Build.VERSION.SDK_INT >= 29) isNavigationBarContrastEnforced = false
    androidx.core.view.WindowCompat.getInsetsController(this, decorView).isAppearanceLightNavigationBars = !C.dark
}

private fun Activity.onBackPressedDispatcherCompat() {
    if (this is androidx.activity.ComponentActivity) onBackPressedDispatcher.onBackPressed() else finish()
}


fun LinearLayout.text(
    s: String, size: Float = 15f, bold: Boolean = false, color: Int = C.TEXT
): TextView = TextView(context).apply {
    text = L(s)
    textSize = size
    setTextColor(color)
    if (bold) setTypeface(typeface, Typeface.BOLD)
    setPadding(0, context.dp(2), 0, context.dp(2))
}.also { addView(it) }

fun LinearLayout.sectionTitle(s: String) {
    text(s, 17f, bold = true).apply {
        letterSpacing = -0.01f
        setPadding(context.dp(4), context.dp(16), 0, context.dp(10))
    }
}

/** Badhan Material ah. outlined=true → badhan xariiq leh. */
fun LinearLayout.button(
    s: String, icon: Int? = null, outlined: Boolean = false, onClick: () -> Unit
): MaterialButton {
    val b = if (outlined)
        MaterialButton(context, null, com.google.android.material.R.attr.materialButtonOutlinedStyle)
    else MaterialButton(context)
    b.text = L(s)
    b.isAllCaps = false
    b.cornerRadius = context.dp(28)          // Material 3 Expressive: badhan pill ah
    b.minHeight = context.dp(54)
    b.textSize = 15f
    if (icon != null) { b.icon = ContextCompat.getDrawable(context, icon); b.iconPadding = context.dp(8) }
    b.setOnClickListener {
        it.performHapticFeedback(android.view.HapticFeedbackConstants.CONTEXT_CLICK)
        onClick()
    }
    b.layoutParams = LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = context.dp(6) }
    addView(b)
    return b
}

fun LinearLayout.input(
    label: String, value: String = "", type: Int = InputType.TYPE_CLASS_TEXT, hint: String = ""
): EditText {
    val til = TextInputLayout(context).apply {
        boxBackgroundMode = TextInputLayout.BOX_BACKGROUND_OUTLINE
        setBoxCornerRadii(context.dp(16f), context.dp(16f), context.dp(16f), context.dp(16f))
        this.hint = L(label)
        if (hint.isNotBlank()) placeholderText = L(hint)
        layoutParams = LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = context.dp(10) }
    }
    val et = TextInputEditText(til.context).apply {
        setText(value)
        inputType = type
    }
    til.addView(et)
    addView(til)
    return et
}

fun Context.dp(v: Float) = v * resources.displayMetrics.density

fun LinearLayout.check(label: String, value: Boolean): CompoundButton =
    MaterialSwitch(context).apply {
        text = L(label)
        isChecked = value
        setTextColor(C.TEXT)
        layoutParams = LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = context.dp(8) }
    }.also { addView(it) }

fun LinearLayout.divider() {
    addView(View(context).apply {
        setBackgroundColor(C.BORDER)
        layoutParams = LinearLayout.LayoutParams(MATCH, context.dp(1))
            .apply { topMargin = context.dp(8); bottomMargin = context.dp(8) }
    })
}

fun Context.vbox(): LinearLayout = LinearLayout(this).apply {
    orientation = LinearLayout.VERTICAL
    setPadding(dp(24), dp(8), dp(24), 0)
}

fun LinearLayout.row(): LinearLayout = LinearLayout(context).apply {
    orientation = LinearLayout.HORIZONTAL
    gravity = Gravity.CENTER_VERTICAL
    layoutParams = LinearLayout.LayoutParams(MATCH, WRAP)
}.also { addView(it) }

/** Kaar cad oo geeso wareegsan leh. Wuxuu soo celiyaa meesha gudaha (column). */
fun LinearLayout.card(
    bg: Int = C.CARD, stroke: Boolean = false, weight: Float = 0f, onClick: (() -> Unit)? = null
): LinearLayout {
    val card = MaterialCardView(context).apply {
        radius = context.dp(28f)
        cardElevation = 0f
        // light theme: every white card gets a clear outline (the page is white too)
        strokeWidth = if (stroke || (!C.dark && bg == C.CARD)) context.dp(1.5f).toInt().coerceAtLeast(2) else 0
        strokeColor = C.BORDER
        setCardBackgroundColor(bg)
        layoutParams = if (weight > 0f)
            LinearLayout.LayoutParams(0, MATCH, weight).apply { marginEnd = context.dp(6); marginStart = context.dp(6) }
        else LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = context.dp(12) }
        if (onClick != null) { isClickable = true; isFocusable = true; setOnClickListener { onClick() } }
    }
    val inner = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(context.dp(18), context.dp(16), context.dp(18), context.dp(16))
    }
    card.addView(inner)
    addView(card)
    return inner
}

/** Icon ku dhex jira goobo midab khafiif ah leh. */
fun LinearLayout.icon(res: Int, tint: Int, sizeDp: Int = 40, circle: Boolean = true): ImageView {
    val iv = ImageView(context).apply {
        setImageResource(res)
        imageTintList = ColorStateList.valueOf(tint)
        val pad = if (circle) context.dp(sizeDp / 4) else 0
        setPadding(pad, pad, pad, pad)
        if (circle) background = GradientDrawable().apply {
            cornerRadius = context.dp(sizeDp * 0.32f)
            setColor(alpha(tint, if (C.dark) 46 else 28))
        }
        layoutParams = LinearLayout.LayoutParams(context.dp(sizeDp), context.dp(sizeDp))
            .apply { marginEnd = context.dp(12) }
    }
    addView(iv)
    return iv
}

/** Calaamad yar (pill/badge). */
fun LinearLayout.pill(s: String, color: Int): TextView = TextView(context).apply {
    text = L(s)
    textSize = 12f
    setTextColor(color)
    setTypeface(typeface, Typeface.BOLD)
    setPadding(context.dp(10), context.dp(3), context.dp(10), context.dp(3))
    background = GradientDrawable().apply {
        cornerRadius = context.dp(20f)
        setColor(alpha(color, 30))
    }
}.also { addView(it) }

data class Stat(val icon: Int, val label: String, val value: String, val color: Int, val onClick: (() -> Unit)? = null)

/** Laba kaar tirakoob oo isku saf ah. */
fun LinearLayout.statRow(a: Stat, b: Stat) {
    val r = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        layoutParams = LinearLayout.LayoutParams(MATCH, WRAP).apply {
            bottomMargin = context.dp(12); leftMargin = -context.dp(6); rightMargin = -context.dp(6)
        }
    }
    addView(r)
    for (s in listOf(a, b)) {
        val c = r.card(bg = if (C.dark) C.CARD else C.CARD, weight = 1f, onClick = s.onClick)
        c.icon(s.icon, s.color, 40)
        c.text(s.value, 24f, bold = true).apply { setPadding(0, context.dp(12), 0, 0); letterSpacing = -0.02f }
        c.text(s.label, 12f, color = C.MUTED)
    }
}

fun LinearLayout.emptyState(iconRes: Int, title: String, body: String) {
    val col = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        setPadding(0, context.dp(60), 0, context.dp(20))
    }
    addView(col)
    col.icon(iconRes, C.PRIMARY, 72).apply { (layoutParams as LinearLayout.LayoutParams).marginEnd = 0 }
    col.text(title, 18f, bold = true).apply { gravity = Gravity.CENTER; setPadding(0, context.dp(16), 0, context.dp(4)) }
    col.text(body, 14f, color = C.MUTED).gravity = Gravity.CENTER
}

/** Jaantus tiirar ah (bar chart) oo fudud. */
class BarChartView(
    ctx: Context,
    private val values: List<Double>,
    private val labels: List<String>,
    private val highlightLast: Boolean = true
) : View(ctx) {
    private val bar = Paint(Paint.ANTI_ALIAS_FLAG)
    private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        textSize = ctx.dp(11f)
        color = C.MUTED
    }
    private val valTxt = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        textSize = ctx.dp(11f)
        color = C.TEXT
        typeface = C.boldFace
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), context.dp(170))
    }

    override fun onDraw(canvas: Canvas) {
        if (values.isEmpty()) return
        val max = (values.maxOrNull() ?: 0.0).coerceAtLeast(1.0)
        val top = context.dp(22f)
        val bottom = height - context.dp(24f)
        val slot = width.toFloat() / values.size
        val bw = slot * 0.55f
        values.forEachIndexed { i, v ->
            val cx = slot * i + slot / 2
            val h = ((bottom - top) * (v / max)).toFloat().coerceAtLeast(context.dp(4f))
            val last = highlightLast && i == values.lastIndex
            bar.color = if (last) C.PRIMARY else alpha(C.PRIMARY, 70)
            canvas.drawRoundRect(RectF(cx - bw / 2, bottom - h, cx + bw / 2, bottom), context.dp(6f), context.dp(6f), bar)
            if (v > 0) canvas.drawText("$" + fmt(v), cx, bottom - h - context.dp(6f), valTxt)
            canvas.drawText(labels.getOrElse(i) { "" }, cx, height - context.dp(6f), txt)
        }
    }
}

const val NUM_DECIMAL = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
const val NUM_SIGNED = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_SIGNED
const val PHONE = InputType.TYPE_CLASS_PHONE
const val PIN_TYPE = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
const val MULTILINE = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE


/** Kaar gradient ah (hero) — indigo → violet. */
fun LinearLayout.heroCard(): LinearLayout {
    val inner = card(bg = android.graphics.Color.TRANSPARENT)
    // Midab go'an (light + dark) si qoraalka cad had iyo jeer u muuqdo
    inner.background = GradientDrawable(GradientDrawable.Orientation.TL_BR,
        C.BRAND?.let { C.heroColors() } ?: (if (C.dark) intArrayOf(0xFF1E3A8A.toInt(), 0xFF1D4ED8.toInt()) else intArrayOf(0xFF1E3A8A.toInt(), 0xFF2563EB.toInt()))).apply {
        cornerRadius = context.dp(24f)
    }
    inner.setPadding(context.dp(16), context.dp(14), context.dp(16), context.dp(14))
    return inner
}

/** Badhammo degdeg ah (quick actions) — 4 isku saf ah. */
fun LinearLayout.quickActions(items: List<Triple<Int, String, () -> Unit>>) {
    val r = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        layoutParams = LinearLayout.LayoutParams(MATCH, WRAP).apply {
            bottomMargin = context.dp(12); leftMargin = -context.dp(4); rightMargin = -context.dp(4)
        }
    }
    addView(r)
    items.forEach { (ic, label, action) ->
        val cardV = MaterialCardView(context).apply {
            radius = context.dp(22f); cardElevation = 0f; strokeWidth = 0
            setCardBackgroundColor(C.CARD)
            isClickable = true; isFocusable = true
            pressAnim(0.94f); setOnClickListener { it.performHapticFeedback(android.view.HapticFeedbackConstants.CONTEXT_CLICK); action() }
            layoutParams = LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = context.dp(4); marginEnd = context.dp(4) }
        }
        val col = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
            setPadding(context.dp(4), context.dp(14), context.dp(4), context.dp(12))
        }
        cardV.addView(col)
        col.icon(ic, C.PRIMARY, 44).apply { (layoutParams as LinearLayout.LayoutParams).marginEnd = 0 }
        col.text(label, 12f, bold = true).apply { gravity = Gravity.CENTER; setPadding(0, context.dp(8), 0, 0); maxLines = 1 }
        r.addView(cardV)
    }
}


/** Kaar tirakoob (Xirmo style): gradient midab leh, icon-ka sanduuq hufan oo geeska sare, lambar weyn oo cad. */
/** Smaller text for longer numbers so "$2,013.50" fits a half-width tile. */
fun fitSize(v: String, max: Float): Float = when {
    v.length <= 4 -> max
    v.length <= 6 -> max * 0.86f
    v.length <= 8 -> max * 0.74f
    else -> max * 0.64f
}

data class Metric(val icon: Int, val label: String, val value: String, val sub: String, val color: Int, val onClick: (() -> Unit)? = null)

private fun darker(c: Int, f: Float): Int {
    val hsv = FloatArray(3); android.graphics.Color.colorToHSV(c, hsv); hsv[2] = (hsv[2] * f).coerceIn(0f, 1f)
    return android.graphics.Color.HSVToColor(hsv)
}

/** Last value shown per metric — numbers count up/down smoothly when they change. */
private val lastShown = HashMap<String, Double>()

fun TextView.countUp(value: String, key: String) {
    text = value
    val m = Regex("^([^0-9-]*)(-?[0-9][0-9,]*(?:\\.[0-9]+)?)(.*)$").find(value) ?: return
    val (pre, num, suf) = m.destructured
    val target = num.replace(",", "").toDoubleOrNull() ?: return
    val from = lastShown[key] ?: 0.0
    lastShown[key] = target
    if (from == target) return
    val dec = if (num.contains('.')) num.substringAfter('.').length else 0
    val comma = num.contains(',')
    android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 750
        interpolator = android.view.animation.DecelerateInterpolator(1.6f)
        addUpdateListener { a ->
            val v = from + (target - from) * (a.animatedValue as Float)
            text = pre + String.format(java.util.Locale.US, if (comma) "%,.${dec}f" else "%.${dec}f", v) + suf
        }
        addListener(object : android.animation.AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: android.animation.Animator) { text = value }
        })
        start()
    }
}

/** Small "press" feedback: the view shrinks a little while touched. */
@android.annotation.SuppressLint("ClickableViewAccessibility")
fun View.pressAnim(scale: Float = 0.96f) {
    setOnTouchListener { v, e ->
        when (e.actionMasked) {
            android.view.MotionEvent.ACTION_DOWN -> v.animate().scaleX(scale).scaleY(scale).setDuration(90).start()
            android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> v.animate().scaleX(1f).scaleY(1f).setDuration(160).start()
        }
        false
    }
}

private fun ripple(ctx: Context, radiusDp: Int): android.graphics.drawable.RippleDrawable =
    android.graphics.drawable.RippleDrawable(ColorStateList.valueOf(0x40FFFFFF), null,
        GradientDrawable().apply { cornerRadius = ctx.dp(radiusDp).toFloat(); setColor(0xFFFFFFFF.toInt()) })

private var gridAnimated = false

fun LinearLayout.metricGrid(items: List<Metric>) {
    val ctx = context
    val firstTime = !gridAnimated; gridAnimated = true
    var idx = 0
    items.chunked(2).forEach { pair ->
        val r = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = ctx.dp(10) }
        }
        addView(r)
        pair.forEachIndexed { i, m ->
            val frame = android.widget.FrameLayout(ctx).apply {
                background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(darker(m.color, 1.05f), darker(m.color, 0.62f))).apply { cornerRadius = ctx.dp(20).toFloat() }
                elevation = ctx.dp(3).toFloat(); clipToOutline = true
                m.onClick?.let { cb ->
                    isClickable = true; isFocusable = true; foreground = ripple(ctx, 20); pressAnim()
                    setOnClickListener { v -> v.performHapticFeedback(android.view.HapticFeedbackConstants.CONTEXT_CLICK); cb() }
                }
                if (firstTime) { alpha = 0f; translationY = ctx.dp(14).toFloat()
                    animate().alpha(1f).translationY(0f).setStartDelay(40L * idx).setDuration(320).setInterpolator(android.view.animation.DecelerateInterpolator()).start() }
                idx++
            }
            r.addView(frame, LinearLayout.LayoutParams(0, WRAP, 1f).apply { if (i == 1) marginStart = ctx.dp(10) })
            // goobo khafiif ah (qurxin) geeska hoose
            frame.addView(View(ctx).apply { background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0x14FFFFFF) } },
                android.widget.FrameLayout.LayoutParams(ctx.dp(110), ctx.dp(110), Gravity.BOTTOM or Gravity.END).apply { setMargins(0, 0, -ctx.dp(40), -ctx.dp(46)) })
            val t = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(ctx.dp(15), ctx.dp(14), ctx.dp(15), ctx.dp(15)) }
            frame.addView(t, android.widget.FrameLayout.LayoutParams(MATCH, WRAP))
            val top = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            t.addView(top)
            top.text(m.value, fitSize(m.value, 25f), bold = true, color = C.WHITE).apply { maxLines = 1; letterSpacing = -0.02f; ellipsize = android.text.TextUtils.TruncateAt.END; countUp(m.value, m.label) }
                .layoutParams = LinearLayout.LayoutParams(0, WRAP, 1f)
            top.addView(ImageView(ctx).apply {
                setImageResource(m.icon); setColorFilter(C.WHITE); val p = ctx.dp(7); setPadding(p, p, p, p)
                background = GradientDrawable().apply { cornerRadius = ctx.dp(12).toFloat(); setColor(0x2EFFFFFF); setStroke(ctx.dp(1), 0x33FFFFFF) }
            }, LinearLayout.LayoutParams(ctx.dp(34), ctx.dp(34)))
            t.text(m.label, 14f, bold = true, color = C.WHITE).apply { maxLines = 1; setPadding(0, ctx.dp(8), 0, 0) }
            if (m.sub.isNotBlank()) t.text(m.sub + if (m.onClick != null) "  ›" else "", 11.5f, color = 0xD9FFFFFF.toInt()).maxLines = 1
        }
        if (pair.size == 1) r.addView(View(ctx), LinearLayout.LayoutParams(0, 1, 1f).apply { marginStart = ctx.dp(10) })
    }
}

/** Goobada hadafka maalinta (hero): pct 0..1 (ka badan = la gaaray), -1 = hadaf lama dejin → "Set goal". */
class GoalRing(ctx: Context) : View(ctx) {
    var pct = -1f
    var caption = ""
    private val track = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = 0x40FFFFFF; strokeCap = Paint.Cap.ROUND }
    private val arc = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = 0xFFFFFFFF.toInt(); strokeCap = Paint.Cap.ROUND }
    private val big = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt(); textAlign = Paint.Align.CENTER; typeface = C.boldFace }
    private val small = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xD9FFFFFF.toInt(); textAlign = Paint.Align.CENTER }
    private val box = RectF()
    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat(); val h = height.toFloat(); val sw = w * 0.11f
        track.strokeWidth = sw; arc.strokeWidth = sw
        box.set(sw / 2 + 1, sw / 2 + 1, w - sw / 2 - 1, h - sw / 2 - 1)
        canvas.drawArc(box, 0f, 360f, false, track)
        val cx = w / 2; val cy = h / 2
        if (pct < 0f) {
            big.textSize = w * 0.30f; small.textSize = w * 0.15f
            canvas.drawText("🎯", cx, cy + w * 0.02f, big)
            canvas.drawText(L("Set goal"), cx, cy + w * 0.26f, small)
            return
        }
        val p = pct.coerceIn(0f, 1f)
        if (p > 0f) canvas.drawArc(box, -90f, 360f * maxOf(p, 0.02f), false, arc)
        big.textSize = w * (if (pct >= 1f) 0.22f else 0.25f); small.textSize = w * 0.12f
        canvas.drawText(if (pct >= 1f) "✓ 100%" else "${(p * 100).toInt()}%", cx, cy + w * 0.04f, big)
        if (caption.isNotBlank()) canvas.drawText(L(caption), cx, cy + w * 0.22f, small)
    }
}

