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
