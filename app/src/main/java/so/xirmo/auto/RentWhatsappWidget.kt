package so.xirmo.auto

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView

internal fun rentWhatsappWidget(context: Context, startChat: () -> Unit): LinearLayout {
    val green = 0xFF087C51.toInt()
    val widget = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.END
    }
    val panel = LinearLayout(context).apply {
        tag = "rent_whatsapp_panel"
        orientation = LinearLayout.VERTICAL
        visibility = View.GONE
        elevation = context.dp(8f)
        background = GradientDrawable().apply {
            setColor(Color.WHITE)
            cornerRadius = context.dp(16f)
        }
    }
    val panelWidth = minOf(context.dp(304), context.resources.displayMetrics.widthPixels - context.dp(32))
        .coerceAtLeast(context.dp(180))
    widget.addView(panel, LinearLayout.LayoutParams(panelWidth, WRAP).apply { bottomMargin = context.dp(12) })
    val header = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL
        setPadding(context.dp(16), context.dp(12), context.dp(8), context.dp(12))
        background = GradientDrawable().apply {
            setColor(green)
            val r = context.dp(16f)
            cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
        }
    }
    panel.addView(header)
    header.addView(TextView(context).apply {
        text = "XIRMO DATA BUNDLE COMPANY"
        textSize = 14f
        setTextColor(Color.WHITE)
        setTypeface(typeface, Typeface.BOLD)
    }, LinearLayout.LayoutParams(0, WRAP, 1f))
    val close = TextView(context).apply {
        tag = "rent_whatsapp_close"
        text = "×"
        textSize = 28f
        setTextColor(Color.WHITE)
        gravity = Gravity.CENTER
        contentDescription = "Close WhatsApp support"
        setOnClickListener { panel.visibility = View.GONE }
    }
    header.addView(close, LinearLayout.LayoutParams(context.dp(48), context.dp(48)))
    val body = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(context.dp(16), context.dp(16), context.dp(16), context.dp(16))
    }
    panel.addView(body)
    body.text("Asc walaal, kusoo dhowow Xirmo Data. Maxaan kaa caawinaa?", 14f, color = 0xFF1F2937.toInt())
    body.button("Start chat", R.drawable.ic_whatsapp_chat) { startChat() }.apply {
        tag = "rent_whatsapp_start"
        backgroundTintList = ColorStateList.valueOf(green)
        setTextColor(Color.WHITE)
        iconTint = ColorStateList.valueOf(Color.WHITE)
    }
    body.text("Your message opens as a draft; you choose whether to send it.", 11.5f, color = 0xFF586575.toInt())
    val icon = ImageButton(context).apply {
        tag = "rent_whatsapp_icon"
        setImageResource(R.drawable.ic_whatsapp_chat)
        imageTintList = ColorStateList.valueOf(Color.WHITE)
        contentDescription = "Open WhatsApp support"
        setPadding(context.dp(14), context.dp(14), context.dp(14), context.dp(14))
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(green)
        }
        elevation = context.dp(8f)
        setOnClickListener { panel.visibility = if (panel.visibility == View.VISIBLE) View.GONE else View.VISIBLE }
    }
    widget.addView(icon, LinearLayout.LayoutParams(context.dp(56), context.dp(56)))
    return widget
}
