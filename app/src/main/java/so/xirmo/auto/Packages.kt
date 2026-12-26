package so.xirmo.auto

import android.widget.LinearLayout
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import org.json.JSONArray
import org.json.JSONObject

/** A named set of bundles made in the portal (10.6.1+), one bundle per price. A customer has at most one. */
data class BundlePackage(val id: String, val name: String, val bundleIds: List<Long>)

object Packages {
    private fun arr(s: String) = try { JSONArray(s) } catch (_: Exception) { JSONArray() }
    private fun obj(s: String) = try { JSONObject(s) } catch (_: Exception) { JSONObject() }

    /** The portal knows packages and names customers itself (older portals don't send "packages"). */
    fun supported(p: Prefs) = p.packagesJson.isNotBlank()

    fun all(p: Prefs): List<BundlePackage> = arr(p.packagesJson).let { a ->
        (0 until a.length()).mapNotNull { a.optJSONObject(it) }.filter { it.optString("id").isNotBlank() }.map { o ->
            val ids = o.optJSONArray("bundleIds") ?: JSONArray()
            BundlePackage(o.optString("id"), o.optString("name"), (0 until ids.length()).mapNotNull { ids.optString(it).toLongOrNull() })
        }
    }

    /** The package of this customer; [bundleIds] = their bundles, used if the package itself is no longer in the list. */
    fun of(p: Prefs, custId: String, bundleIds: List<Long> = emptyList()): BundlePackage? {
        val o = obj(p.customerPackagesJson).optJSONObject(custId.ifBlank { return null }) ?: return null
        return all(p).firstOrNull { it.id == o.optString("id") } ?: BundlePackage(o.optString("id"), o.optString("name"), bundleIds)
    }

    /** What may be suggested for a package customer's payment: only the package's bundle at this amount, null = none. */
    class Choice(val pkg: BundlePackage, val bundle: Xirmo?)

    /** null = not a payment from a package customer: suggestions work as for everyone. */
    fun choice(p: Prefs, db: Db, t: Txn): Choice? {
        val cust = db.customerFor(SmsParser.normalizePhone(p, t.payer.ifBlank { return null })) ?: return null
        val pkg = of(p, cust.custId, cust.allBundles) ?: return null
        return Choice(pkg, cust.allBundles.mapNotNull { db.bundle(it) }.firstOrNull { it.active && kotlin.math.abs(cust.priceOf(it) - t.amount) < 0.001 })
    }

    /** A save on this phone, before the portal has confirmed it. */
    fun set(p: Prefs, custId: String, pkg: BundlePackage?) {
        val o = obj(p.customerPackagesJson)
        if (pkg == null) o.remove(custId) else o.put(custId, JSONObject().put("id", pkg.id).put("name", pkg.name))
        p.customerPackagesJson = o.toString()
    }

    /** Sync reply: top level "packages". */
    fun saveList(p: Prefs, res: JSONObject) { p.packagesJson = res.optJSONArray("packages")?.toString() ?: "" }

    /** Sync reply: "packageId" / "packageName" of each customer. */
    fun saveCustomers(p: Prefs, customers: JSONArray) {
        val o = JSONObject()
        for (i in 0 until customers.length()) {
            val c = customers.optJSONObject(i) ?: continue
            val id = c.optString("packageId")
            if (id.isNotBlank() && c.optString("id").isNotBlank())
                o.put(c.optString("id"), JSONObject().put("id", id).put("name", c.optString("packageName")))
        }
        p.customerPackagesJson = o.toString()
    }
}

/** Opens a waiting payment. A package customer's payment never opens with a bundle outside the package already chosen. */
fun MainActivity.openPayment(t: Txn) {
    val c = Packages.choice(Prefs(this), Db.get(this), t)
    when {
        c == null -> decide(t)
        c.bundle == null -> chooseOutsidePackage(t, c.pkg)
        else -> decide(t.copy(bundleId = c.bundle.id))
    }
}

/** The amount is not in the customer's package: nothing is chosen, the shop picks a bundle and confirms. */
internal fun MainActivity.chooseOutsidePackage(t: Txn, pkg: BundlePackage): FormSheet {
    val db = Db.get(this)
    val prefs = Prefs(this)
    val bundles = db.bundles(true)
    val payer = t.payer
    val cust = db.customerFor(SmsParser.normalizePhone(prefs, payer))
    val retry = t.attempts > 0 || failedSend(t)
    val f = FormSheet(this, "Not in package ${pkg.name}", "${cust?.name?.ifBlank { null } ?: "Customer"} · paid from $payer", R.drawable.ic_money, C.WARNING, badge = "$" + fmt(t.amount))
    f.info("No bundle in this customer's package costs $${fmt(t.amount)}. Choose the bundle yourself, or open More… to reject or refund.", C.WARNING)
    if (retry) f.info("⚠️ Already attempted. First check with the customer or the operator message that the bundle wasn't delivered.", C.DANGER, bold = true)
    val phone = f.field("Data number to load", cust?.dataPhone ?: t.phone, android.text.InputType.TYPE_CLASS_PHONE, "", R.drawable.ic_people)
    f.section("Choose a bundle")
    val pick = f.bundlePicker(bundles, -1, allowAuto = false)
    f.actions(if (retry) "Send again" else "Send bundle", R.drawable.ic_send, onPrimary = {
        val num = cleanPhone(prefs, phone.text.toString())
        val b = bundles.getOrNull(pick())
        when {
            num.length < 7 -> f.error("📞 Enter the data number")
            b == null -> f.error("🏷 Choose a bundle")
            else -> com.google.android.material.dialog.MaterialAlertDialogBuilder(this).setTitle(L(if (retry) "Resend?" else "Confirm"))
                .setMessage(L("Send ${b.name} ($${fmt(b.price)}) to $num? It is not in package ${pkg.name}. The customer paid $${fmt(t.amount)}.") +
                    if (retry) "\n\n" + L("Make sure it didn't go out the first time — otherwise the customer gets two bundles.") else "")
                .setPositiveButton(L("Yes, send")) { _, _ ->
                    if (db.txn(t.id)?.status != Status.WAITING) f.error("This payment was already handled")
                    else {
                        if (retry) db.bumpAttempts(t.id)
                        db.update(t.id, Status.sendStatus(prefs), if (retry) "Dealer: resent (retry)" else "Approved by dealer", b.id, num)
                        Notif.cancelPayment(this, t.id)
                        Audit.log(prefs, if (retry) "retry" else "dir", "$payer $${fmt(t.amount)} → $num (${b.name}) • not in package ${pkg.name}")
                        SyncManager.syncSoon(this); QueueManager.kick(this); refresh(); f.dlg.dismiss()
                    }
                }.setNegativeButton(L("No"), null).show()
        }
        false
    }, secondary = "More…" to { moreActions(t, payer) })
    f.show()
    return f
}

/**
 * "📦 Package / One by one" + the packages. [onChange] gets (by package?, the chosen package) now and after every tap.
 * Shows nothing when the portal has no packages.
 */
internal fun MainActivity.packageChooser(body: LinearLayout, current: BundlePackage?, onChange: (Boolean, BundlePackage?) -> Unit) {
    val db = Db.get(this)
    val choices = Packages.all(Prefs(this)).let { l -> if (current != null && l.none { it.id == current.id }) l + current else l }
    var by = current != null
    var pkg = current
    if (choices.isEmpty()) { onChange(false, null); return }
    val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    body.addView(box, LinearLayout.LayoutParams(MATCH, WRAP))
    fun draw() {
        box.removeAllViews()
        fun chip(g: ChipGroup, label: String, on: Boolean, go: () -> Unit) = g.addView(Chip(this).apply {
            text = (if (on) "✓ " else "") + label
            chipBackgroundColor = android.content.res.ColorStateList.valueOf(if (on) C.PRIMARY else C.CARD)
            setTextColor(if (on) C.WHITE else C.TEXT)
            chipStrokeWidth = dp(1f); chipStrokeColor = android.content.res.ColorStateList.valueOf(if (on) C.PRIMARY else C.BORDER)
            setOnClickListener { go(); draw(); onChange(by, pkg) }
        })
        val mode = ChipGroup(this).apply { chipSpacingHorizontal = dp(6) }
        box.addView(mode)
        chip(mode, "📦 " + L("Package"), by) { by = true }
        chip(mode, L("One by one"), !by) { by = false }
        if (!by) return
        val list = ChipGroup(this).apply { chipSpacingHorizontal = dp(6) }
        box.addView(list)
        choices.forEach { c -> chip(list, c.name.ifBlank { c.id }, pkg?.id == c.id) { pkg = c } }
        pkg?.let { c ->
            val lines = c.bundleIds.mapNotNull { db.bundle(it) }.sortedBy { it.price }.joinToString("\n") { "$" + fmt(it.price) + " → " + it.name }
            box.text(lines.ifBlank { "This package has no bundles yet." }, 13f, color = C.MUTED)
        }
    }
    draw(); onChange(by, pkg)
}
