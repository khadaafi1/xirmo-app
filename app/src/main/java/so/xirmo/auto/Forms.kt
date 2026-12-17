package so.xirmo.auto

import android.app.Activity
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.widget.NestedScrollView
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.bottomsheet.BottomSheetDragHandleView
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout

/**
 * Foom casri ah (bottom sheet): madax leh icon + cinwaan + sharaxaad, goobo leh icons,
 * doorasho chips ah, iyo badhammo waaweyn oo hoose. Waxaa loo isticmaalaa:
 * Dir xirmo, go'aanka lacagta (Waiting), Macmiil, Xirmo.
 */
class FormSheet(private val act: Activity, title: String, subtitle: String = "", icon: Int, tint: Int = C.PRIMARY,
                badge: String? = null) {

    val dlg = BottomSheetDialog(act)
    val body: LinearLayout = LinearLayout(act).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(act.dp(22), 0, act.dp(22), act.dp(18))
    }
    private val err: TextView

    init {
        val outer = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
        outer.addView(BottomSheetDragHandleView(act))
        val sv = NestedScrollView(act).apply { addView(body) }
        outer.addView(sv, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        dlg.setContentView(outer)
        // keep the last field/button above the phone's navigation buttons
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(outer) { v, insets ->
            val b = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.navigationBars())
            v.setPadding(0, 0, 0, b.bottom); insets }
        dlg.behavior.state = BottomSheetBehavior.STATE_EXPANDED
        dlg.behavior.skipCollapsed = true
        @Suppress("DEPRECATION")
        dlg.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)

        // Madaxa
        val head = body.row()
        head.setPadding(0, 0, 0, act.dp(14))
        head.icon(icon, tint, 52)
        val tcol = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
        head.addView(tcol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        tcol.text(title, 20f, bold = true).letterSpacing = -0.01f
        if (subtitle.isNotBlank()) tcol.text(subtitle, 13f, color = C.MUTED)
        if (badge != null) head.addView(TextView(act).apply {
            text = badge; textSize = 18f; setTypeface(typeface, Typeface.BOLD); setTextColor(C.WHITE)
            setPadding(act.dp(12), act.dp(6), act.dp(12), act.dp(6))
            background = GradientDrawable().apply { cornerRadius = act.dp(14f); setColor(C.PRIMARY2) }
        })
        err = TextView(act).apply {
            textSize = 13f; setTextColor(C.DANGER); setTypeface(typeface, Typeface.BOLD); visibility = View.GONE
            setPadding(act.dp(14), act.dp(10), act.dp(14), act.dp(10))
            background = GradientDrawable().apply { cornerRadius = act.dp(14f); setColor(alpha(C.DANGER, 26)) }
        }
    }

    /** Goob qoraal (icon bidix ka xigta). */
    fun field(label: String, value: String = "", type: Int = InputType.TYPE_CLASS_TEXT, hint: String = "",
              icon: Int? = null, helper: String? = null): EditText {
        val til = TextInputLayout(act, null, com.google.android.material.R.attr.textInputOutlinedStyle).apply {
            boxBackgroundMode = TextInputLayout.BOX_BACKGROUND_OUTLINE
            setBoxCornerRadii(act.dp(16f), act.dp(16f), act.dp(16f), act.dp(16f))
            this.hint = L(label)
            if (hint.isNotBlank()) placeholderText = L(hint)
            if (helper != null) helperText = L(helper)
            boxStrokeColor = C.PRIMARY
            setBoxBackgroundColor(C.CARD)
            if (icon != null) {
                startIconDrawable = ContextCompat.getDrawable(act, icon)
                setStartIconTintList(ColorStateList.valueOf(C.MUTED))
            }
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = act.dp(10) }
        }
        val et = TextInputEditText(til.context).apply { setText(value); inputType = type; textSize = 16f }
        til.addView(et)
        body.addView(til)
        return et
    }

    fun section(s: String) = body.text(s, 13f, bold = true, color = C.MUTED).apply {
        letterSpacing = 0.04f; setPadding(act.dp(2), act.dp(16), 0, act.dp(6))
    }

    /** Sanduuq macluumaad ah (midab khafiif ah). */
    fun info(s: String, color: Int = C.INFO, bold: Boolean = false): TextView = TextView(act).apply {
        text = L(s); textSize = 13f; setTextColor(if (color == C.MUTED) C.TEXT else color)
        if (bold) setTypeface(typeface, Typeface.BOLD)
        setLineSpacing(0f, 1.15f)
        setPadding(act.dp(14), act.dp(12), act.dp(14), act.dp(12))
        background = GradientDrawable().apply { cornerRadius = act.dp(16f); setColor(alpha(color, if (C.dark) 40 else 22)) }
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            .apply { topMargin = act.dp(10) }
    }.also { body.addView(it) }

    /** Doorasho chips ah. Wuxuu soo celiyaa () -> index-ka la doortay (-1 = midna). */
    fun chips(options: List<String>, selected: Int = -1, required: Boolean = true): () -> Int {
        val cg = ChipGroup(act).apply {
            isSingleSelection = true; isSelectionRequired = required
            chipSpacingHorizontal = act.dp(8); chipSpacingVertical = act.dp(8)
            setPadding(0, act.dp(4), 0, 0)
        }
        val bg = ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()), intArrayOf(C.PRIMARY, C.ROSE))
        val fg = ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
            intArrayOf(if (C.dark) C.BG else C.WHITE, C.TEXT))
        options.forEachIndexed { i, s ->
            cg.addView(Chip(act).apply {
                id = View.generateViewId(); tag = i
                text = L(s); isCheckable = true; isCheckedIconVisible = false
                chipBackgroundColor = bg; setTextColor(fg); chipStrokeWidth = 0f
                shapeAppearanceModel = shapeAppearanceModel.withCornerSize(act.dp(14f))
                chipMinHeight = act.dp(44f); textSize = 14f
                setTypeface(typeface, Typeface.BOLD)
                isChecked = i == selected
            })
        }
        body.addView(cg)
        return { cg.findViewById<Chip>(cg.checkedChipId)?.tag as? Int ?: -1 }
    }

    // ---------- Bundle picker: card leh icon, kooxo (Data / Voice / Unlimited), raadin iyo shaandheyn ----------
    private fun bKind(b: Xirmo): Int {
        val n = b.name.lowercase()
        return when {
            Regex("unlimit|bulaal|isbuuc|bille").containsMatchIn(n) -> 2
            Regex("voice|daqiiq|\\bmin\\b|minutes|\\bcod\\b|call").containsMatchIn(n) -> 1
            Regex("\\d\\s*(gb|mb)\\b|data|internet").containsMatchIn(n) -> 0
            else -> 3
        }
    }
    private val kindName = listOf("Data", "Voice", "Unlimited", "Other")
    private val kindIcon = listOf(R.drawable.ic_globe, R.drawable.ic_phone_call, R.drawable.ic_infinity, R.drawable.ic_package)
    private val kindColor = listOf(0xFF2563EB.toInt(), 0xFF7C3AED.toInt(), 0xFF059669.toInt(), 0xFF64748B.toInt())
    fun bMeta(b: Xirmo): String {
        val n = b.name
        val size = Regex("\\d+(?:\\.\\d+)?\\s*(?:GB|MB)\\b", RegexOption.IGNORE_CASE).find(n)?.value?.replace(" ", "")?.uppercase() ?: ""
        var dur = Regex("\\d+\\s*(?:days?|dayss|saac\\w*|hours?|maalmood|maalin|bilood|weeks?)", RegexOption.IGNORE_CASE).find(n)?.value ?: ""
        if (dur.isEmpty() && Regex("isbuuc", RegexOption.IGNORE_CASE).containsMatchIn(n)) dur = "7 days"
        if (dur.isEmpty() && Regex("bille", RegexOption.IGNORE_CASE).containsMatchIn(n)) dur = "30 days"
        dur = dur.replace(Regex("dayss", RegexOption.IGNORE_CASE), "days").replace(Regex("saac\\w*", RegexOption.IGNORE_CASE), "hours")
            .replace(Regex("maalmood|maalin", RegexOption.IGNORE_CASE), "days").replace(Regex("bilood", RegexOption.IGNORE_CASE), "months")
        return listOf(size, dur, b.operator).filter { it.isNotBlank() }.joinToString(" • ")
    }

    /**
     * Doorashada xirmada (bedelka chips-ka dheer). Natiijo: sida chips() — allowAuto=true → 0 = "lacagta ayaa go'aamisa", i+1 = bundles[i];
     * allowAuto=false → i = bundles[i], -1 = lama dooran.
     */
    /** Set by bundlePicker(): choose a bundle from outside (index in the chips() sense). */
    var pickBundle: ((Int) -> Unit)? = null
    fun bundlePicker(bundles: List<Xirmo>, selected: Int, allowAuto: Boolean): () -> Int {
        val sorted = BundleSort.sortBy(bundles.withIndex().toList(), { it.value.name }, { it.value.price })
        var cur = selected                      // index in the chips() sense
        val off = if (allowAuto) 1 else 0
        var open = false; var q = ""; var kind = -1; var op = ""
        val ctx = act

        fun roundBg(color: Int, stroke: Int, r: Float = 16f, w: Int = 1) = GradientDrawable().apply {
            cornerRadius = ctx.dp(r); setColor(color); setStroke(ctx.dp(w), stroke)
        }
        val wrap = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; background = roundBg(C.CARD, C.BORDER) }
        body.addView(wrap, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = ctx.dp(6) })
        val sum = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(ctx.dp(12), ctx.dp(10), ctx.dp(10), ctx.dp(10)); isClickable = true }
        wrap.addView(sum)
        val panel = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(ctx.dp(10), ctx.dp(8), ctx.dp(10), ctx.dp(12)); visibility = View.GONE
            setBackgroundColor(C.BG) }
        wrap.addView(panel)
        val search = EditText(ctx).apply {
            hint = L("Search bundles… (1GB, voice, 0.25)"); textSize = 14f; setSingleLine(); setTextColor(C.TEXT); setHintTextColor(C.MUTED)
            background = roundBg(C.CARD, C.BORDER, 12f); setPadding(ctx.dp(12), ctx.dp(10), ctx.dp(12), ctx.dp(10))
            setCompoundDrawablesRelativeWithIntrinsicBounds(ContextCompat.getDrawable(ctx, R.drawable.ic_search)?.mutate()?.apply { setTint(C.MUTED); setBounds(0, 0, ctx.dp(18), ctx.dp(18)) }, null, null, null)
            compoundDrawablePadding = ctx.dp(8)
        }
        panel.addView(search)
        val chipRow = ChipGroup(ctx).apply { chipSpacingHorizontal = ctx.dp(6); chipSpacingVertical = ctx.dp(2); setPadding(0, ctx.dp(6), 0, ctx.dp(2)) }
        panel.addView(chipRow)
        val list = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        panel.addView(list)

        fun card(parent: LinearLayout, b: Xirmo?, on: Boolean, compact: Boolean, click: (() -> Unit)?) {
            val k = if (b == null) -1 else bKind(b)
            val color = if (b == null) 0xFFD97706.toInt() else kindColor[k]
            val r = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                if (!compact) {
                    setPadding(ctx.dp(10), ctx.dp(10), ctx.dp(12), ctx.dp(10))
                    background = roundBg(if (on) alpha(C.PRIMARY2, if (C.dark) 55 else 22) else C.CARD, if (on) C.PRIMARY2 else C.BORDER, 14f, if (on) 2 else 1)
                }
                if (click != null) { isClickable = true; pressAnim(0.98f); setOnClickListener { it.performHapticFeedback(android.view.HapticFeedbackConstants.CONTEXT_CLICK); click() } }
            }
            val lp = if (compact) LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                else LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = ctx.dp(8) }
            parent.addView(r, lp)
            r.icon(if (b == null) R.drawable.ic_wand else kindIcon[k], color, 40)
            val t = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
            r.addView(t, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            t.text(if (b == null) "Decided by amount" else b.name, 14.5f, bold = true).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }
            t.text(if (b == null) "The bundle whose price equals the payment is sent" else bMeta(b).ifBlank { kindName[k] }, 12f, color = C.MUTED).apply { maxLines = 2 }
            if (b != null) r.addView(TextView(ctx).apply {
                text = "$" + String.format(java.util.Locale.US, "%.2f", b.price); textSize = 14f; setTypeface(typeface, Typeface.BOLD)
                setTextColor(if (C.dark) 0xFF93C5FD.toInt() else C.PRIMARY)
                setPadding(ctx.dp(9), ctx.dp(4), ctx.dp(9), ctx.dp(4))
                background = GradientDrawable().apply { cornerRadius = ctx.dp(9f); setColor(alpha(C.PRIMARY2, if (C.dark) 50 else 24)) }
            })
        }
        lateinit var renderSum: () -> Unit
        lateinit var renderList: () -> Unit
        fun toggle(v: Boolean) {
            open = v; panel.visibility = if (v) View.VISIBLE else View.GONE
            wrap.background = roundBg(C.CARD, if (v) C.PRIMARY2 else C.BORDER, 16f, if (v) 2 else 1)
            renderSum(); if (v) renderList()
        }
        renderSum = {
            sum.removeAllViews()
            val b = sorted.firstOrNull { it.index == cur - off }?.value
            if (b == null && !(allowAuto && cur == 0)) {
                sum.icon(R.drawable.ic_package, C.MUTED, 40)
                val t = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
                sum.addView(t, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                t.text("Choose a bundle", 14.5f, bold = true); t.text("${bundles.size} bundles", 12f, color = C.MUTED)
            } else card(sum, b, false, true, null)
            sum.addView(android.widget.ImageView(ctx).apply {
                setImageResource(R.drawable.ic_chevron_down); imageTintList = ColorStateList.valueOf(C.MUTED); rotation = if (open) 180f else 0f
            }, LinearLayout.LayoutParams(ctx.dp(22), ctx.dp(22)).apply { marginStart = ctx.dp(8) })
        }
        renderList = {
            val ql = q.trim().lowercase()
            val base = sorted.filter { (op.isBlank() || it.value.operator == op) &&
                (ql.isEmpty() || "${it.value.name} ${it.value.price} ${it.value.operator}".lowercase().contains(ql)) }
            val kinds = (0..3).filter { k -> base.any { bKind(it.value) == k } }
            val ops = bundles.map { it.operator }.filter { it.isNotBlank() }.distinct()
            chipRow.removeAllViews()
            val bg = ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()), intArrayOf(C.PRIMARY, C.CARD))
            val fg = ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()), intArrayOf(if (C.dark) C.BG else C.WHITE, C.TEXT))
            fun chip(label: String, checked: Boolean, ic: Int?, onTap: () -> Unit) = chipRow.addView(Chip(ctx).apply {
                text = label; isCheckable = true; isChecked = checked; isCheckedIconVisible = false
                chipBackgroundColor = bg; setTextColor(fg); chipStrokeWidth = ctx.dp(1f); chipStrokeColor = ColorStateList.valueOf(C.BORDER)
                textSize = 12.5f; setTypeface(typeface, Typeface.BOLD); chipMinHeight = ctx.dp(34f)
                if (ic != null) { chipIcon = ContextCompat.getDrawable(ctx, ic); chipIconTint = fg; chipIconSize = ctx.dp(16f); isChipIconVisible = true }
                setOnClickListener { onTap() }
            })
            chip("All ${base.size}", kind == -1, null) { kind = -1; renderList() }
            kinds.forEach { k -> chip("${kindName[k]} ${base.count { bKind(it.value) == k }}", kind == k, kindIcon[k]) { kind = if (kind == k) -1 else k; renderList() } }
            if (ops.size > 1) ops.forEach { o -> chip(o, op == o, null) { op = if (op == o) "" else o; renderList() } }
            list.removeAllViews()
            val pick: (Int) -> Unit = { i -> cur = i; toggle(false) }
            if (allowAuto && ql.isEmpty() && kind == -1) card(list, null, cur == 0, false) { pick(0) }
            val items = base.filter { kind == -1 || bKind(it.value) == kind }
            if (items.isEmpty()) list.text("No bundle matches \"$q\"", 13f, color = C.MUTED).setPadding(ctx.dp(6), ctx.dp(14), 0, ctx.dp(14))
            val grouped = kind == -1 && ql.isEmpty() && kinds.size > 1
            (if (grouped) kinds else listOf(-1)).forEach { k ->
                val part = if (k == -1) items else items.filter { bKind(it.value) == k }
                if (grouped) list.text("${kindName[k].uppercase()}  ${part.size}", 11.5f, bold = true, color = kindColor[k]).apply { letterSpacing = 0.06f; setPadding(ctx.dp(4), ctx.dp(8), 0, ctx.dp(6)) }
                part.forEach { iv -> card(list, iv.value, cur == iv.index + off, false) { pick(iv.index + off) } }
            }
        }
        search.addTextChangedListener(object : android.text.TextWatcher {
            override fun afterTextChanged(e: android.text.Editable?) { q = e?.toString() ?: ""; renderList() }
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        })
        sum.setOnClickListener { toggle(!open) }
        pickBundle = { i -> cur = i; if (open) toggle(false) else renderSum() }
        renderSum()
        if (cur < 0) toggle(true)
        return { cur }
    }

    fun error(s: String?) {
        if (err.parent == null) body.addView(err, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = act.dp(12) })
        err.text = L(s ?: "")
        err.visibility = if (s.isNullOrBlank()) View.GONE else View.VISIBLE
    }

    private fun btn(s: String, style: Int, icon: Int?): MaterialButton =
        (if (style == 0) MaterialButton(act) else MaterialButton(act, null, style)).apply {
            text = L(s); isAllCaps = false; textSize = 15f
            cornerRadius = act.dp(28); minHeight = act.dp(56)
            if (icon != null) { this.icon = ContextCompat.getDrawable(act, icon); iconPadding = act.dp(8); iconGravity = MaterialButton.ICON_GRAVITY_TEXT_START }
        }

    /**
     * Badhammada hoose. primary() → true = xir foomka.
     * secondary: (qoraal, ficil) — badhan xariiq leh. danger: (qoraal, ficil) — qoraal casaan ah.
     */
    fun actions(primary: String, primaryIcon: Int? = R.drawable.ic_check, onPrimary: () -> Boolean,
                secondary: Pair<String, () -> Unit>? = null, danger: Pair<String, () -> Unit>? = null) {
        val p = btn(primary, 0, primaryIcon)
        p.setOnClickListener { it.performHapticFeedback(android.view.HapticFeedbackConstants.CONTEXT_CLICK); if (onPrimary()) dlg.dismiss() }
        body.addView(p, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            .apply { topMargin = act.dp(20) })
        val r = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        body.addView(r, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            .apply { topMargin = act.dp(6) })
        if (danger != null) {
            val d = btn(danger.first, androidx.appcompat.R.attr.borderlessButtonStyle, null).apply { setTextColor(C.DANGER) }
            d.setOnClickListener { dlg.dismiss(); danger.second() }
            r.addView(d, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        }
        val s = btn(secondary?.first ?: "Cancel", com.google.android.material.R.attr.materialButtonOutlinedStyle, null).apply {
            setTextColor(C.TEXT); strokeColor = ColorStateList.valueOf(C.BORDER)
        }
        s.setOnClickListener { dlg.dismiss(); secondary?.second?.invoke() }
        r.addView(s, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
    }

    fun show() {
        dlg.show()
        // dark buttons on the white sheet (the main page uses white buttons over the navy bar)
        dlg.window?.let { w -> w.decorView.post { androidx.core.view.WindowCompat.getInsetsController(w, w.decorView).isAppearanceLightNavigationBars = !C.dark } }
    }
}
