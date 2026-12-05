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
        val s = btn(secondary?.first ?: "Jooji", com.google.android.material.R.attr.materialButtonOutlinedStyle, null).apply {
            setTextColor(C.TEXT); strokeColor = ColorStateList.valueOf(C.BORDER)
        }
        s.setOnClickListener { dlg.dismiss(); secondary?.second?.invoke() }
        r.addView(s, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
    }

    fun show() = dlg.show()
}
