package so.xirmo.auto

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.LinearLayout
import org.json.JSONArray

/** Ogeysiisyada / promotion-ka superadmin-ku portal-ka ka diro (tusaale "Ku biir kirada sanadlaha"). */
object Announce {
    data class Ann(val id: String, val title: String, val body: String, val ctaText: String, val ctaUrl: String, val important: Boolean)

    fun parse(arr: JSONArray?): List<Ann> = arr?.let { a ->
        (0 until a.length()).map { i ->
            val o = a.getJSONObject(i)
            Ann(o.optString("id"), o.optString("title"), o.optString("body"), o.optString("ctaText"), o.optString("ctaUrl"), o.optBoolean("important"))
        }
    } ?: emptyList()

    /** Kaydi + notification u dir kuwa cusub (hal mar). */
    fun save(ctx: Context, arr: JSONArray?) {
        if (arr == null) return
        val p = Prefs(ctx)
        p.announcements = arr.toString()
        val seen = p.notifiedAnn.split(",").filter { it.isNotBlank() }.toMutableSet()
        parse(arr).filter { it.id !in seen }.forEach {
            Notif.announce(ctx, it)
            seen.add(it.id)
        }
        p.notifiedAnn = seen.toList().takeLast(50).joinToString(",")
    }

    fun visible(p: Prefs): List<Ann> {
        val dismissed = p.dismissedAnn.split(",").toSet()
        return parse(try { JSONArray(p.announcements) } catch (e: Exception) { null }).filter { it.id !in dismissed }
    }

    fun dismiss(p: Prefs, id: String) {
        p.dismissedAnn = (p.dismissedAnn.split(",").filter { it.isNotBlank() } + id).takeLast(50).joinToString(",")
    }

    fun open(act: Activity, url: String) {
        try {
            when {
                url.startsWith("tel:") -> act.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse(url)))
                url.startsWith("https://") -> act.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
            }
        } catch (_: Exception) {}
    }

    /** Kaarka ogeysiiska (dashboard, xiritaan, login). onDismiss = null → lama xiri karo. */
    fun card(act: Activity, parent: LinearLayout, a: Ann, onDismiss: (() -> Unit)?) {
        val color = if (a.important) C.WARNING else C.INFO
        val c = parent.card(bg = alpha(color, 30))
        c.row().apply {
            icon(if (a.important) R.drawable.ic_warning else R.drawable.ic_sms, color, 38)
            val col = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
            addView(col, LinearLayout.LayoutParams(0, WRAP, 1f))
            col.text(a.title, 15f, bold = true)
            col.text(a.body, 13f, color = C.MUTED)
            if (onDismiss != null) text("✕", 18f, color = C.MUTED).apply {
                setPadding(act.dp(10), 0, 0, 0)
                setOnClickListener { onDismiss() }
            }
        }
        if (a.ctaText.isNotBlank() && a.ctaUrl.isNotBlank()) c.button(a.ctaText, if (a.ctaUrl.startsWith("tel:")) R.drawable.ic_send else null) {
            open(act, a.ctaUrl)
        }
    }
}
