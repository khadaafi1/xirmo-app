package so.xirmo.auto

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Logo-yada shirkadaha (Hormuud, Somtel…): superadmin-ka ayaa portal-ka ku shuba, app-ku sync-ka ayuu ka helaa,
 * taleefanka ayuu ku kaydiyaa (internet la'aan wuu muuqdaa). Logo la'aan → calaamad midab leh (xarfaha hore).
 */
object OpLogo {
    private val KNOWN = mapOf(
        "hormuud" to 0xFF16A34A.toInt(), "somtel" to 0xFF0284C7.toInt(), "telesom" to 0xFFDC2626.toInt(),
        "golis" to 0xFFEA580C.toInt(), "amtel" to 0xFF7C3AED.toInt(), "somlink" to 0xFF0D9488.toInt(), "nationlink" to 0xFFDB2777.toInt()
    )
    private val PAL = intArrayOf(0xFF1E3A8A.toInt(), 0xFF0891B2.toInt(), 0xFF65A30D.toInt(), 0xFFC026D3.toInt(), 0xFFB45309.toInt(), 0xFF475569.toInt())
    private val mem = HashMap<String, Bitmap?>()

    private fun key(name: String) = name.lowercase().filter { it in 'a'..'z' }

    fun color(p: Prefs, name: String): Int {
        val k = key(name)
        try { JSONObject(p.opColors).optString(k).takeIf { it.startsWith("#") }?.let { return android.graphics.Color.parseColor(it) } } catch (e: Exception) {}
        return KNOWN[k] ?: if (k.isBlank()) 0xFF64748B.toInt() else PAL[Math.abs(k.hashCode()) % PAL.size]
    }

    private fun url(p: Prefs, name: String) = try { JSONObject(p.opLogos).optString(key(name)) } catch (e: Exception) { "" }
    private fun file(ctx: Context, url: String) = File(ctx.filesDir, "oplogo_" + Integer.toHexString(url.hashCode()) + ".img")

    fun bitmap(ctx: Context, p: Prefs, name: String): Bitmap? {
        val u = url(p, name)
        if (u.isBlank()) return null
        return mem.getOrPut(u) { file(ctx, u).takeIf { it.exists() }?.let { BitmapFactory.decodeFile(it.path) } }
    }

    /** Sync: kaydi liiska logo-yada + midabada, kadib soo deji kuwa maqan (background thread). */
    fun update(ctx: Context, p: Prefs, ops: org.json.JSONArray) {
        val logos = JSONObject(); val colors = JSONObject()
        for (i in 0 until ops.length()) {
            val o = ops.optJSONObject(i) ?: continue
            val k = key(o.optString("name"))
            o.optString("logo").takeIf { it.startsWith("https://") || it.startsWith("http://") }?.let { logos.put(k, it) }
            o.optString("color").takeIf { it.startsWith("#") }?.let { colors.put(k, it) }
        }
        p.opLogos = logos.toString(); p.opColors = colors.toString()
        logos.keys().forEach { k ->
            val u = logos.getString(k); val f = file(ctx, u)
            if (f.exists()) return@forEach
            try {
                val c = URL(u).openConnection() as HttpURLConnection
                c.connectTimeout = 10000; c.readTimeout = 15000
                if (c.responseCode == 200) {
                    val bytes = c.inputStream.use { it.readBytes() }
                    if (bytes.size in 100..400_000 && BitmapFactory.decodeByteArray(bytes, 0, bytes.size) != null) {
                        val tmp = File(f.path + ".part"); tmp.writeBytes(bytes); tmp.renameTo(f); mem.remove(u)
                    }
                }
                c.disconnect()
            } catch (e: Exception) {}
        }
    }
}

/** Calaamadda shirkadda: logo (haddii la shubay) ama goobo midab leh oo xarfaha hore leh. */
fun LinearLayout.opBadge(name: String, sizeDp: Int = 32): View {
    val ctx = context
    val p = Prefs(ctx)
    val sz = ctx.dp(sizeDp)
    val bmp = OpLogo.bitmap(ctx, p, name)
    val v: View = if (bmp != null) ImageView(ctx).apply {
        setImageBitmap(bmp); scaleType = ImageView.ScaleType.FIT_CENTER
        val pad = ctx.dp(3); setPadding(pad, pad, pad, pad)
        background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0xFFFFFFFF.toInt()); setStroke(ctx.dp(1), C.BORDER) }
        clipToOutline = true
    } else TextView(ctx).apply {
        text = name.filter { it.isLetter() }.take(2).uppercase().ifBlank { "?" }
        gravity = Gravity.CENTER; setTextColor(0xFFFFFFFF.toInt()); setTypeface(typeface, Typeface.BOLD)
        textSize = sizeDp * 0.36f
        background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(OpLogo.color(p, name)) }
    }
    addView(v, LinearLayout.LayoutParams(sz, sz).apply { marginEnd = ctx.dp(10) })
    return v
}
