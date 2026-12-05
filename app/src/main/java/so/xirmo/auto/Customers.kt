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
            t.text("💵 Lacag: ${g.payPhones.joinToString(", ")}", 12f, color = C.MUTED)
            val b = g.bundleId?.let { names[it] }
            if (b != null) t.pill("${b.name} · $${fmt(b.price)}", C.INFO)
            else t.text("Xirmo: lacagta ayaa go'aamisa", 12f, color = C.MUTED)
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

    val box = vbox()
    val name = box.input("Magaca macmiilka", g?.name ?: "", hint = "Cali Maxamed")
    val data = box.input("Number-ka data-da lagu shubo", g?.dataPhone ?: "", InputType.TYPE_CLASS_PHONE, "62xxxxxxx")
    val pays = box.input("Numbarada lacagta (kala saar comma)", g?.payPhones?.joinToString(", ") ?: "",
        InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE, "61xxxxxxx, 90xxxxxxx")
    box.text("Number-ka data-da sidoo kale lacag wuu ka soo diri karaa (si toos ah ayaa loogu darayaa).", 12f, color = C.MUTED)
    box.text("Xirmada uu rabo:", 14f, bold = true).setPadding(0, dp(12), 0, 0)
    val group = RadioGroup(this)
    group.addView(RadioButton(this).apply { id = 1; text = "Lacagta ayaa go'aamisa"; isChecked = g?.bundleId == null })
    bundles.forEachIndexed { i, b ->
        group.addView(RadioButton(this).apply {
            id = i + 2
            text = "${b.name} — $${fmt(b.price)}" + (if (b.operator.isNotBlank()) " (${b.operator})" else "")
            isChecked = g?.bundleId == b.id
        })
    }
    box.addView(group)

    val dlg = MaterialAlertDialogBuilder(this)
        .setTitle(if (g == null) "Macmiil cusub" else "Wax ka beddel macmiilka")
        .setIcon(R.drawable.ic_people)
        .setView(android.widget.ScrollView(this).apply { addView(box) })
        .setPositiveButton("Kaydi", null)
        .setNegativeButton("Jooji", null)
    if (g != null) dlg.setNeutralButton("Tirtir") { _, _ ->
        MaterialAlertDialogBuilder(this)
            .setMessage("Ma hubtaa inaad tirtirayso ${g.name.ifBlank { g.dataPhone }}?")
            .setPositiveButton("Tirtir") { _, _ ->
                db.deleteCustomerGroup(g.key)
                queueCustomerOp(prefs, JSONObject().put("op", "del").put("id", g.custId)
                    .put("payPhones", JSONArray(g.payPhones)))
                Audit.log(prefs, "macmiil:tirtir", g.dataPhone)
                refresh()
            }
            .setNegativeButton("Maya", null).show()
    }
    val d = dlg.show()
    d.getButton(android.content.DialogInterface.BUTTON_POSITIVE).setOnClickListener {
        val dp = SmsParser.normalizePhone(prefs, data.text.toString().trim())
        val payers = (splitPhones(prefs, pays.text.toString()) + dp).filter { it.length >= 7 }.distinct()
        if (dp.length < 7) { Toast.makeText(this, "Geli number-ka data-da", Toast.LENGTH_SHORT).show(); return@setOnClickListener }
        // Number lacag hal macmiil oo keliya ayuu yeelan karaa
        val clash = payers.mapNotNull { p -> db.customerFor(p)?.takeIf { it.key != g?.key }?.let { p to it } }.firstOrNull()
        if (clash != null) {
            Toast.makeText(this, "${clash.first} wuxuu horey ugu jiraa macmiil kale (${clash.second.name.ifBlank { clash.second.dataPhone }})",
                Toast.LENGTH_LONG).show()
            return@setOnClickListener
        }
        val idx = group.checkedRadioButtonId - 2
        val bid = bundles.getOrNull(idx)?.id
        val id = g?.custId?.ifBlank { null } ?: UUID.randomUUID().toString().take(8)
        val nm = name.text.toString().trim()
        db.saveCustomerGroup(g?.key, payers.map { Customer(it, dp, nm, bid, id) })
        queueCustomerOp(prefs, JSONObject().put("op", "save").put("id", id).put("name", nm).put("dataPhone", dp)
            .put("bundleId", bid ?: "").put("payPhones", JSONArray(payers))
            .apply { if (g != null && g.custId.isBlank()) put("oldPayPhones", JSONArray(g.payPhones)) })
        Audit.log(prefs, "macmiil", "${payers.joinToString(",")} → $dp" + (bid?.let { " (xirmo $it)" } ?: ""))
        d.dismiss()
        Toast.makeText(this, "Waa la kaydiyay", Toast.LENGTH_SHORT).show()
        refresh()
    }
}

private fun MainActivity.queueCustomerOp(prefs: Prefs, op: JSONObject) {
    val arr = try { JSONArray(prefs.pendingCustomerOps) } catch (e: Exception) { JSONArray() }
    arr.put(op)
    prefs.pendingCustomerOps = arr.toString()
    if (prefs.loggedIn) SyncManager.syncSoon(this)
}
