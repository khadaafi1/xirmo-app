package so.xirmo.auto

import android.content.Context
import android.database.sqlite.SQLiteException
import android.net.Uri
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream

object AppBackup {
    private const val FORMAT = "xirmo-data-backup"
    private const val VERSION = 1
    private const val MAX_BYTES = 20 * 1024 * 1024
    private const val MAX_ROWS = 50_000

    data class Snapshot(
        val bundles: List<Xirmo>,
        val customers: List<Customer>,
        val settings: JSONObject
    )

    class BackupException(message: String, cause: Throwable? = null) : Exception(message, cause)

    fun write(context: Context, uri: Uri) {
        val contents = try {
            createJson(context).toString(2).toByteArray(Charsets.UTF_8)
        } catch (e: JSONException) {
            throw BackupException("Could not encode the backup.", e)
        } catch (e: IllegalArgumentException) {
            throw BackupException("A saved setting is invalid; the backup was not written.", e)
        } catch (e: SQLiteException) {
            throw BackupException("Could not read app data for the backup.", e)
        }
        if (contents.size > MAX_BYTES) throw BackupException("The backup is too large to restore.")
        val output = context.contentResolver.openOutputStream(uri, "wt")
            ?: throw IOException("Could not open the selected backup file.")
        output.use { it.write(contents) }
    }

    fun read(context: Context, uri: Uri): Snapshot {
        val input = context.contentResolver.openInputStream(uri)
            ?: throw IOException("Could not open the selected backup file.")
        val contents = input.use { it.readBounded() }
        val root = try {
            JSONObject(contents)
        } catch (e: JSONException) {
            throw BackupException("This backup file is damaged or not a Xirmo Data backup.", e)
        }
        if (root.optString("format") != FORMAT || root.optInt("version", -1) != VERSION) {
            throw BackupException("This backup file is not supported.")
        }
        val bundlesJson = root.optJSONArray("bundles")
            ?: throw BackupException("The backup has no bundle list.")
        val customersJson = root.optJSONArray("customers")
            ?: throw BackupException("The backup has no customer list.")
        val settings = root.optJSONObject("settings")
            ?: throw BackupException("The backup has no settings.")
        if (bundlesJson.length() > MAX_ROWS || customersJson.length() > MAX_ROWS) {
            throw BackupException("The backup contains too many records.")
        }

        val bundles = try {
            (0 until bundlesJson.length()).map { parseBundle(bundlesJson.getJSONObject(it)) }
        } catch (e: JSONException) {
            throw BackupException("The bundle data in this backup is invalid.", e)
        }
        val customers = try {
            (0 until customersJson.length()).map { parseCustomer(customersJson.getJSONObject(it)) }
        } catch (e: JSONException) {
            throw BackupException("The customer data in this backup is invalid.", e)
        }
        if (bundles.map { it.id }.toSet().size != bundles.size ||
            customers.map { it.payPhone }.toSet().size != customers.size) {
            throw BackupException("The backup contains duplicate bundle or customer IDs.")
        }
        try {
            Prefs(context).validateBackupSettings(settings)
        } catch (e: IllegalArgumentException) {
            throw BackupException("The settings in this backup are invalid.", e)
        }
        return Snapshot(bundles, customers, settings)
    }

    fun restore(context: Context, snapshot: Snapshot) {
        val db = Db.get(context)
        try {
            if (QueueManager.current != null || SyncManager.isSyncing ||
                listOf(Status.QUEUED, Status.PROCESSING, Status.SENDING, Status.REFUND_QUEUED, Status.REFUNDING)
                    .any { db.count(it) > 0 }) {
                throw BackupException("Finish queued or active bundle/refund work and portal sync before restoring.")
            }
            db.restoreSetupData(snapshot.bundles, snapshot.customers)
            Prefs(context).restoreBackupSettings(snapshot.settings)
        } catch (e: Db.HistoricalBundleConflictException) {
            throw BackupException(
                "Restore stopped to protect payment history: a bundle used by existing transactions has different details in this backup.",
                e
            )
        } catch (e: SQLiteException) {
            throw BackupException("Could not restore the customer and bundle data.", e)
        } catch (e: IllegalArgumentException) {
            throw BackupException("The restored settings are invalid.", e)
        } catch (e: IllegalStateException) {
            throw BackupException("Could not save the restored data.", e)
        }
    }

    private fun createJson(context: Context): JSONObject {
        val prefs = Prefs(context)
        val pins = (listOf(prefs.pin) + (0..2).map(prefs::simPin))
            .filter { it.length >= 3 }
            .distinct()
            .sortedByDescending { it.length }
        fun redactPin(value: String): String =
            pins.fold(value) { result, pin -> result.replace(pin, "{pin}") }

        val db = Db.get(context)
        val bundleList = db.bundles()
        val customerList = db.customers()
        if (bundleList.size > MAX_ROWS || customerList.size > MAX_ROWS) {
            throw BackupException("There are too many records to back up.")
        }
        val bundles = JSONArray()
        bundleList.forEach { bundle ->
            bundles.put(JSONObject()
                .put("id", bundle.id)
                .put("name", bundle.name)
                .put("price", bundle.price)
                .put("ussd", redactPin(bundle.ussd))
                .put("replies", redactPin(bundle.replies))
                .put("active", bundle.active)
                .put("operator", bundle.operator)
                .put("cost", bundle.cost))
        }
        val customers = JSONArray()
        customerList.forEach { customer ->
            val prices = JSONObject()
            customer.prices.forEach { (id, value) ->
                prices.put(id.toString(), JSONObject().put("p", value.first).put("r", value.second))
            }
            val bundleIds = JSONArray()
            customer.allBundles.forEach(bundleIds::put)
            customers.put(JSONObject()
                .put("payPhone", customer.payPhone)
                .put("dataPhone", customer.dataPhone)
                .put("name", customer.name)
                .put("bundleId", customer.bundleId ?: JSONObject.NULL)
                .put("custId", customer.custId)
                .put("status", customer.status)
                .put("bundleIds", bundleIds)
                .put("prices", prices))
        }
        return JSONObject()
            .put("format", FORMAT)
            .put("version", VERSION)
            .put("createdAt", System.currentTimeMillis())
            .put("bundles", bundles)
            .put("customers", customers)
            .put("settings", prefs.exportBackupSettings())
    }

    private fun parseBundle(json: JSONObject): Xirmo {
        val id = json.requiredLong("id")
        val price = json.requiredDouble("price")
        val cost = json.requiredDouble("cost")
        if (id <= 0L || price <= 0.0 || cost < 0.0) throw BackupException("A bundle has an invalid ID or price.")
        return Xirmo(
            id = id,
            name = json.requiredString("name", 160),
            price = price,
            ussd = json.requiredString("ussd", 2048),
            replies = json.requiredString("replies", 4096, allowBlank = true),
            active = json.requiredBoolean("active"),
            operator = json.requiredString("operator", 100, allowBlank = true),
            cost = cost
        )
    }

    private fun parseCustomer(json: JSONObject): Customer {
        val payPhone = json.requiredString("payPhone", 64)
        val dataPhone = json.requiredString("dataPhone", 64)
        val name = json.requiredString("name", 160, allowBlank = true)
        val custId = json.requiredString("custId", 120, allowBlank = true)
        val status = json.requiredString("status", 20)
        if (status !in setOf("active", "inactive", "blocked")) {
            throw BackupException("A customer has an invalid status.")
        }
        val bundleId = if (json.isNull("bundleId")) null else json.requiredLong("bundleId")
        val bundleIdsJson = json.optJSONArray("bundleIds")
            ?: throw BackupException("A customer has an invalid bundle list.")
        val bundleIds = (0 until bundleIdsJson.length()).map { index ->
            val id = bundleIdsJson.getLong(index)
            if (id <= 0L) throw BackupException("A customer has an invalid bundle ID.")
            id
        }.distinct()
        val pricesJson = json.optJSONObject("prices")
            ?: throw BackupException("A customer has invalid bundle prices.")
        val prices = mutableMapOf<Long, Pair<Double, String>>()
        val keys = pricesJson.keys()
        while (keys.hasNext()) {
            val id = keys.next().toLongOrNull()?.takeIf { it > 0L }
                ?: throw BackupException("A customer has an invalid price bundle ID.")
            val item = pricesJson.optJSONObject(id.toString())
                ?: throw BackupException("A customer has an invalid custom price.")
            val price = item.requiredDouble("p")
            if (price <= 0.0) throw BackupException("A customer has an invalid custom price.")
            prices[id] = price to item.requiredString("r", 250, allowBlank = true)
        }
        return Customer(payPhone, dataPhone, name, bundleId, custId, status, bundleIds, prices)
    }

    private fun JSONObject.requiredString(key: String, maxLength: Int, allowBlank: Boolean = false): String {
        val value = opt(key)
        if (value !is String || value.length > maxLength || (!allowBlank && value.isBlank())) {
            throw BackupException("The backup field '$key' is invalid.")
        }
        return value
    }

    private fun JSONObject.requiredLong(key: String): Long {
        val value = opt(key)
        if (value !is Number || !value.toDouble().isFinite() || value.toDouble() != value.toLong().toDouble()) {
            throw BackupException("The backup field '$key' is invalid.")
        }
        return value.toLong()
    }

    private fun JSONObject.requiredDouble(key: String): Double {
        val value = opt(key)
        if (value !is Number || !value.toDouble().isFinite()) {
            throw BackupException("The backup field '$key' is invalid.")
        }
        return value.toDouble()
    }

    private fun JSONObject.requiredBoolean(key: String): Boolean {
        val value = opt(key)
        if (value !is Boolean) throw BackupException("The backup field '$key' is invalid.")
        return value
    }

    private fun InputStream.readBounded(): String {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        var total = 0
        while (true) {
            val count = read(buffer)
            if (count < 0) break
            total += count
            if (total > MAX_BYTES) throw BackupException("The backup file is too large.")
            output.write(buffer, 0, count)
        }
        return output.toByteArray().toString(Charsets.UTF_8)
    }
}
