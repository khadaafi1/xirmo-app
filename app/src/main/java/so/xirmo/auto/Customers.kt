package so.xirmo.auto

import android.text.InputType
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.Toast
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

// ===================== Macaamiisha =====================
// Macmiil: magac + number-ka data-da lagu shubo + xirmada uu rabo + numbarada lacagta uu ka soo diri karo.

private var custQuery = ""

fun MainActivity.buildCustomers(col: LinearLayout) {
    val db = Db.get(this)
    val all = db.customerGroups()
    val names = db.bundles().associate { it.id to it }

    col.button("Ku dar macmiil", R.drawable.ic_add) { editCustomer(null) }
    val q = col.input("Raadi (magac ama number)", custQuery, InputType.TYPE_CLASS_TEXT)
    q.setOnEditorActionListener { v, _, _ -> custQuery = v.text.toString().trim(); refresh(); true }
    col.text("", 4f)

    val qq = custQuery.filter { it.isLetterOrDigit() }.lowercase()
    val list = if (qq.isEmpty()) all else all.filter { g ->
        g.name.lowercase().contains(qq) || g.dataPhone.contains(qq) || g.payPhones.any { it.contains(qq) }
    }
    if (list.isEmpty()) {
        col.emptyState(R.drawable.ic_people, if (all.isEmpty()) "Weli macmiil ma jiro" else "Lama helin",
            "Ku dar macmiil: number-ka data-da, xirmada uu rabo iyo numbarada uu lacagta ka soo diro (EVC, eDahab…).")
    } else col.text("${list.size} macmiil", 13f, color = C.MUTED)

    for (g in list) {
        val c = col.card { editCustomer(g) }
        c.row().apply {
            icon(R.drawable.ic_people, C.PRIMARY, 46)
            val t = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
            addView(t, LinearLayout.LayoutParams(0, WRAP, 1f))
            t.text(g.name.ifBlank { "Macmiil" }, 16f, bold = true)
            t.text("📶 Data: ${g.dataPhone}" + (Operators.of(Prefs(context), g.dataPhone)?.let { " ($it)" } ?: ""), 13f)
            val pays = g.payPhones.filter { it != g.dataPhone }
            if (pays.isNotEmpty()) t.text("💵 Lacag: ${pays.joinToString(", ")}", 12f, color = C.MUTED)
            val b = g.bundleId?.let { names[it] }
            if (b != null) t.pill("${b.name} · $${fmt(b.price)}", C.INFO)
            else t.text("Xirmo: lacagta ayaa go'aamisa", 12f, color = C.MUTED)
            when (g.status) {
                "blocked" -> t.pill("⛔ La xannibay", C.DANGER)
                "inactive" -> t.pill("⏸ Dansan", C.MUTED)
            }
        }
    }

    col.sectionTitle("Sida ay u shaqeyso")
    col.card(bg = alpha(C.INFO, 18), stroke = false).text(
        "• Lacag kasta oo ka timaada numbarada lacagta → data-da waxaa lagu shubaa number-ka data-da.\n" +
            "• Haddii lacagtu la mid tahay qiimaha xirmadiisa → isla xirmadaas ayaa loo diraa.\n" +
            "• Haddii kale → xirmada lacagtaas ku beegan; haddii aysan jirin → waiting list.\n" +
            "• Isbeddelku wuxuu tagayaa portal-ka iyo taleefannada kale (sync).", 13f
    )
}

private fun splitPhones(prefs: Prefs, s: String): List<String> =
    s.split(',', ';', '\n', ' ', '/').map { SmsParser.normalizePhone(prefs, it.trim()) }
        .filter { it.length >= 7 }.distinct()

fun MainActivity.editCustomer(g: CustomerGroup?) {
    val prefs = Prefs(this)
    val db = Db.get(this)
    val bundles = db.bundles(true)

    val f = FormSheet(this, if (g == null) "Macmiil cusub" else "Wax ka beddel macmiilka",
        "Numbarada lacagta → number-ka data-da", R.drawable.ic_people, C.PRIMARY2)
    val name = f.field("Magaca macmiilka", g?.name ?: "", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS,
        "Cali Maxamed", R.drawable.ic_people)
    val data = f.field("Number-ka data-da lagu shubo", g?.dataPhone ?: "", InputType.TYPE_CLASS_PHONE, "62xxxxxxx", R.drawable.ic_send)
    val pays = f.field("Numbarada lacagta laga soo diro", g?.payPhones?.filter { it != g.dataPhone }?.joinToString(", ") ?: "",
        InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE, "61xxxxxxx, 90xxxxxxx", R.drawable.ic_money,
        helper = "EVC, eDahab, MyCash… kala saar comma. Number-ka data-da si toos ah ayaa loogu darayaa.")
    f.section("Xirmada uu rabo")
    val pick = f.bundlePicker(bundles, (bundles.indexOfFirst { it.id == g?.bundleId } + 1).coerceAtLeast(0), allowAuto = true)
    f.info("Haddii lacagtu la mid tahay qiimaha xirmadiisa → isla xirmadaas. Haddii kale → xirmada lacagtaas ku beegan.", C.INFO)
    f.section("Xaaladda macmiilka")
    val stKeys = listOf("active", "inactive", "blocked")
    val stPick = f.chips(listOf("✅ Firfircoon", "⏸ Dansan", "⛔ La xannibay"), stKeys.indexOf(g?.status ?: "active").coerceAtLeast(0))

    f.actions("Kaydi macmiilka", R.drawable.ic_check, onPrimary = {
        val dp = SmsParser.normalizePhone(prefs, data.text.toString().trim())
        val payers = (splitPhones(prefs, pays.text.toString()) + dp).filter { it.length >= 7 }.distinct()
        val clash = payers.mapNotNull { p -> db.customerFor(p)?.takeIf { it.key != g?.key }?.let { p to it } }.firstOrNull()
        when {
            dp.length < 7 -> { f.error("📞 Geli number-ka data-da"); false }
            clash != null -> { f.error("⚠️ ${clash.first} wuxuu horey ugu jiraa macmiil kale (${clash.second.name.ifBlank { clash.second.dataPhone }})"); false }
            else -> {
                val bid = bundles.getOrNull(pick() - 1)?.id
                val id = g?.custId?.ifBlank { null } ?: UUID.randomUUID().toString().take(8)
                val nm = name.text.toString().trim()
                val stv = stKeys.getOrElse(stPick()) { "active" }
                db.saveCustomerGroup(g?.key, payers.map { Customer(it, dp, nm, bid, id, stv) })
                queueCustomerOp(prefs, JSONObject().put("op", "save").put("id", id).put("name", nm).put("dataPhone", dp).put("status", stv)
                    .put("bundleId", bid ?: "").put("payPhones", JSONArray(payers))
                    .apply { if (g != null && g.custId.isBlank()) put("oldPayPhones", JSONArray(g.payPhones)) })
                Audit.log(prefs, "macmiil", "${payers.joinToString(",")} → $dp" + (bid?.let { " (xirmo $it)" } ?: ""))
                val moved = try { Incoming.recheckUnregistered(this) } catch (e: Exception) { 0 }
                Toast.makeText(this, L(if (moved > 0) "Saved — $moved waiting payment(s) sent" else "Waa la kaydiyay"), Toast.LENGTH_SHORT).show()
                refresh()
                true
            }
        }
    }, danger = g?.let { gg -> "Tirtir" to {
        MaterialAlertDialogBuilder(this)
            .setMessage("Ma hubtaa inaad tirtirayso ${gg.name.ifBlank { gg.dataPhone }}?")
            .setPositiveButton("Tirtir") { _, _ ->
                db.deleteCustomerGroup(gg.key)
                queueCustomerOp(prefs, JSONObject().put("op", "del").put("id", gg.custId).put("payPhones", JSONArray(gg.payPhones)))
                Audit.log(prefs, "macmiil:tirtir", gg.dataPhone)
                refresh()
            }
            .setNegativeButton("Maya", null).show()
    } })
    f.show()
}

private fun MainActivity.queueCustomerOp(prefs: Prefs, op: JSONObject) {
    val arr = try { JSONArray(prefs.pendingCustomerOps) } catch (e: Exception) { JSONArray() }
    arr.put(op)
    prefs.pendingCustomerOps = arr.toString()
    if (prefs.loggedIn) SyncManager.syncSoon(this)
}
