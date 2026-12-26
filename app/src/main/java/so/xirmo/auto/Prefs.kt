package so.xirmo.auto

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

class Prefs(ctx: Context) {
    private val app = ctx.applicationContext
    internal val appContext: Context get() = app
    private val sp: SharedPreferences = app.getSharedPreferences("settings", Context.MODE_PRIVATE)

    /** Token-ka login-ka: si qarsoon (Android Keystore + AES-256). */
    private val secure: SharedPreferences by lazy { enc(app, "secure") }

    /**
     * PIN-ka: fayl gaar ah oo qarsoon ("vault") — logout, login cusub iyo update-ka app-ka midna ma tirtiro.
     * Weligiis server looma diro. (Kaliya "Ka bax + tirtir PIN-ka" ama uninstall ayaa tirtira.)
     */
    private val vault: SharedPreferences by lazy { enc(app, "vault") }

    companion object {
        internal val authLock = Any()
        /** Fayl qarsoon; haddii furaha Keystore-ku lumo (tusaale restore) → dib u abuur, app-ku ha dhicin. */
        fun enc(app: Context, name: String): SharedPreferences {
            fun open() = EncryptedSharedPreferences.create(
                app, name,
                MasterKey.Builder(app).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(),
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            )
            return try { open() } catch (e: Exception) {
                try { app.deleteSharedPreferences(name) } catch (x: Exception) {}
                try { open() } catch (x: Exception) { app.getSharedPreferences(name + "_fallback", Context.MODE_PRIVATE) }
            }
        }

        const val DEF_MUST_CONTAIN = "(?i)(heshay|helay|received)"
        // "$5", "USD 0.10", "USD1.78", "5 USD" — kan ugu horreeya ayaa la qaataa (haraaga ka dib ayuu yimaadaa)
        const val DEF_AMOUNT = "(?i)(?:\\$|usd)\\s?([0-9]+(?:[.,][0-9]+)?)|([0-9]+(?:[.,][0-9]+)?)\\s?usd"
        const val OLD_AMOUNT = "\\$\\s?([0-9]+(?:[.,][0-9]+)?)"
        const val DEF_PHONE = "(?<![0-9])(\\+?252[0-9]{9}|0?[0-9]{9})(?![0-9])"
        const val DEF_TXID = "(?i)(?:tix|tixraac|ref|txn|trans(?:action)? ?id|id)\\s*[:#]?\\s*([A-Za-z0-9]{4,})"
        const val OLD_SUCCESS = "guul,waad ku guuleysatay,waxaad u dirtay,sent,successful,success"
        // Erayada guusha ee shirkadaha Soomaaliya (Hormuud, Somtel, Telesom, Golis, Amtel, SomLink…) — dealer-ku wuu ku dari karaa
        const val DEF_SUCCESS = "guul,guuleystay,guulaysatay,guuleysatay,waxaad u dirtay,waad u dirtay,sent,waad u shubtay,waxaad ku shubtay," +
            "lagu shubay,la shubay,waad iibsatay,waxaad iibsatay,la iibsaday,waa la hawlgeliyay,la hawlgeliyay,activated,ansixiyay," +
            "successful,successfully,success,completed,confirmed,has been sent,you have sent,you have bought,purchased"
        /** Magacyada (sender) caadiga ah ee SMS-ka lacagta Soomaaliya */
        const val SUGGEST_SENDERS = "192,EVCPlus,EVC Plus,eDahab,Zaad,ZAAD,Sahal,SAHAL,MyCash,MYCASH,Premier Wallet,Jeeb"
    }

    var pin: String
        get() {
            vault.getString("pin", null)?.let { return it }
            // Noocii hore: PIN-ku wuxuu ku jiray "secure" → u guuri vault (hal mar)
            val old = try { secure.getString("pin", "") ?: "" } catch (e: Exception) { "" }
            if (old.isNotBlank()) vault.edit().putString("pin", old).commit()
            return old
        }
        set(v) { vault.edit().putString("pin", v).commit(); pinBlocked = false }

    /** Kaliya marka si cad loo doorto (taleefanka qof kale ayaa la siinayaa). */
    fun clearPin() {
        vault.edit().remove("pin").remove("pin_s0").remove("pin_s1").remove("pin_s2").commit()
        try { secure.edit().remove("pin").commit() } catch (e: Exception) {}
    }

    /** One PIN for every SIM (default) — or each SIM its own PIN (data SIM vs EVC SIM). */
    var samePin: Boolean
        get() = sp.getBoolean("samePin", true)
        set(v) = sp.edit().putBoolean("samePin", v).apply()

    fun simPin(slot: Int): String = vault.getString("pin_s$slot", "") ?: ""
    fun setSimPin(slot: Int, v: String) { vault.edit().putString("pin_s$slot", v).commit(); pinBlocked = false }

    /** PIN to use when dialling from this SIM slot (null = phone default SIM). Falls back to the shared PIN. */
    fun pinFor(slot: Int?): String = if (samePin || slot == null) pin else simPin(slot).ifBlank { pin }

    /** True when the SIM in this slot has a PIN the app can use. */
    fun hasPin(slot: Int?): Boolean = pinFor(slot).isNotBlank()

    /** Shirkaddu waxay tiri "PIN khaldan" → dirista waa la joojiyay ilaa PIN-ka la saxo. */
    var pinBlocked: Boolean
        get() = sp.getBoolean("pinBlocked", false)
        set(v) = sp.edit().putBoolean("pinBlocked", v).apply()

    /** Short code-ka/magaca operator-ka ee SMS-ka lacagta soo dira (tusaale 192). Kala saar comma. */
    var senders: String
        // Default: magacyada caadiga ah ee SMS-ka lacagta Soomaaliya (EVC, eDahab, Zaad, Sahal, MyCash…)
        get() = (sp.getString("senders", "") ?: "").ifBlank { SUGGEST_SENDERS }
        set(v) = sp.edit().putString("senders", v).apply()

    var mustContain: String
        get() = sp.getString("must", DEF_MUST_CONTAIN) ?: DEF_MUST_CONTAIN
        set(v) = sp.edit().putString("must", v).apply()

    var amountRegex: String
        get() = (sp.getString("amount", DEF_AMOUNT) ?: DEF_AMOUNT).let { if (it == OLD_AMOUNT) DEF_AMOUNT else it }
        set(v) = sp.edit().putString("amount", v).apply()

    var phoneRegex: String
        get() = sp.getString("phone", DEF_PHONE) ?: DEF_PHONE
        set(v) = sp.edit().putString("phone", v).apply()

    var txidRegex: String
        get() = sp.getString("txid", DEF_TXID) ?: DEF_TXID
        set(v) = sp.edit().putString("txid", v).apply()

    var successWords: String
        get() = (sp.getString("success", DEF_SUCCESS) ?: DEF_SUCCESS).let { if (it == OLD_SUCCESS) DEF_SUCCESS else it }
        set(v) = sp.edit().putString("success", v).apply()

    /** Number-ka macmiilka: imisa lambar oo dambe ayaa la qaadanayaa (9 = 61xxxxxxx). 0 = sidiisa. */
    var phoneDigits: Int
        get() = sp.getInt("digits", 9)
        set(v) = sp.edit().putInt("digits", v).apply()

    /** -1 = SIM-ka default-ka ah, 0 = SIM 1, 1 = SIM 2 */
    var simIndex: Int
        get() = sp.getInt("sim", -1)
        set(v) = sp.edit().putInt("sim", v).apply()

    /** Habka USSD: auto = qarsoon marka koodhku hal tallaabo yahay, haddii kale popup; silent; popup */
    var ussdMode: String
        get() = sp.getString("ussd_mode", "auto") ?: "auto"
        set(v) = sp.edit().putString("ussd_mode", v).apply()

    /** Inta la sugayo ka hor jawaab kasta (PIN, number…) — ha degdegin. */
    var ussdStepMs: Int
        get() = sp.getInt("ussdStep", 1500)
        set(v) = sp.edit().putInt("ussdStep", v).apply()

    /** Jawaab kama dambays ah oo aan khalad la yaqaan ahayn → "Waa la diray" (ha galin Waiting) */
    /** Kaarka "processing" (Jooji) inta USSD socdo */
    /** Luqadda: "so" (Soomaali) ama "en" (English) */
    /** Muuqaalka: "system", "light" ama "dark" */
    var theme: String
        get() = sp.getString("theme", "system") ?: "system"
        set(v) = sp.edit().putString("theme", v).apply()

    var lang: String
        get() = "en"
        set(v) = sp.edit().putString("lang", v).apply()

    /** Khaladaadka (crash) sugaya in portal-ka loo diro (JSON array) */
    var pendingErrors: String
        get() = sp.getString("pendErrs", "[]") ?: "[]"
        set(v) = sp.edit().putString("pendErrs", v).apply()
    /** commit() — crash-ka kadib app-ku wuu dhimanayaa, sidaas isla markiiba ku qor */
    fun pendingErrorsSync(v: String) { sp.edit().putString("pendErrs", v).commit() }

    /** Habka kirada (superadmin): lacagaha kirada ee sugaya portal-ka, iyo natiijooyinkii (log) */
    var pendingRent: String
        get() = sp.getString("pendRent", "[]") ?: "[]"
        set(v) = sp.edit().putString("pendRent", v).apply()
    var rentLog: String
        get() = sp.getString("rentLog", "[]") ?: "[]"
        set(v) = sp.edit().putString("rentLog", v).apply()

    /** Kaliya macaamiisha diiwaan gashan (oo firfircoon) ayaa automatic loo diraa; kuwa kale → Waiting */
    var onlyRegistered: Boolean
        get() = sp.getBoolean("onlyReg", false) || amtelShop
        set(v) = sp.edit().putBoolean("onlyReg", v).remove("askOnlyReg").apply()   // chosen (Home or Settings) → never ask again

    /** Amtel shops: the paying number is usually on another company, so it must be saved first. The rule can't be turned off. */
    val amtelShop: Boolean
        get() = Db.get(app).bundles(activeOnly = true).any { Operators.same(it.operator.trim(), "Amtel") }

    /** Told once (until OK) on phones where the rule was off before. */
    var amtelRuleSeen: Boolean
        get() = sp.getBoolean("amtelRuleSeen", false)
        set(v) = sp.edit().putBoolean("amtelRuleSeen", v).apply()
    val showAmtelRule: Boolean
        get() = !amtelRuleSeen && !sp.getBoolean("onlyReg", false) && deviceRole != "send" && userRole != "superadmin" && amtelShop

    /** Home asks once "only saved customers?" after the first setup. Phones that were already set up are never asked. */
    val askOnlyRegistered: Boolean
        get() = sp.getBoolean("askOnlyReg", false) && deviceRole != "send" && userRole != "superadmin" && !amtelShop

    /** Haraaga wallet-ka (EVC/MyCash…) ee SMS-ka lacagta ugu dambeeyay: JSON {sender: {v, t}} */
    var wallets: String
        get() = sp.getString("wallets", "{}") ?: "{}"
        set(v) = sp.edit().putString("wallets", v).apply()

    var showProgress: Boolean
        get() = sp.getBoolean("showProg", true)
        set(v) = sp.edit().putBoolean("showProg", v).apply()

    var lenientSuccess: Boolean
        get() = sp.getBoolean("lenient", true)
        set(v) = sp.edit().putBoolean("lenient", v).apply()

    var timeoutSec: Int
        get() = sp.getInt("timeout", 90)
        set(v) = sp.edit().putInt("timeout", v).apply()

    var autoEnabled: Boolean
        get() = sp.getBoolean("auto", true)
        set(v) = sp.edit().putBoolean("auto", v).apply()

    /** Nightly summary notification (22:00). */
    var nightly: Boolean
        get() = sp.getBoolean("nightly", true)
        set(v) = sp.edit().putBoolean("nightly", v).apply()
    /** Sound when money arrives: "" = off, else kaching / coin / bell */
    var cashSound: String
        get() = sp.getString("cashSound", "kaching") ?: "kaching"
        set(v) = sp.edit().putString("cashSound", v).apply()
    var quietNight: Boolean
        get() = sp.getBoolean("quietNight", true)
        set(v) = sp.edit().putBoolean("quietNight", v).apply()
    var okSound: Boolean
        get() = sp.getBoolean("okSound2", true)
        set(v) = sp.edit().putBoolean("okSound2", v).apply()
    var failSound: Boolean
        get() = sp.getBoolean("failSound", false)
        set(v) = sp.edit().putBoolean("failSound", v).apply()
    /** Big letters and buttons (font scale 1.25) */
    /** Waiting payments with no decision for this many hours are cleared (0 = never). Default 3 h. */
    var waitClearHours: Int
        get() = sp.getInt("waitClearH", 3)
        set(v) = sp.edit().putInt("waitClearH", v).apply()
    var bigText: Boolean
        get() = sp.getBoolean("bigText", false)
        set(v) = sp.edit().putBoolean("bigText", v).apply()

    /** Fingerprint / screen-lock to open the app. */
    var appLock: Boolean
        get() = sp.getBoolean("appLock", false)
        set(v) { sp.edit().putBoolean("appLock", v).apply(); if (!v) savedLogin = "" }   // no App lock → no fingerprint login

    // ---------- Portal / login ----------

    /** Link-ga portal-ka: kan Settings-ka (haddii la beddelay) ama kan Config.kt ku dhex dhisan. */
    var serverUrl: String
        get() = sp.getString("server", "")?.ifBlank { Config.PORTAL_URL } ?: Config.PORTAL_URL
        set(v) = sp.edit().putString("server", v.trim()).apply()

    var token: String
        get() = secure.getString("token", "") ?: ""
        set(v) = setCredential("token", v)

    /** App unlock passcode (hash). */
    var passcode: String
        get() = secure.getString("passcode", "") ?: ""
        set(v) = secure.edit().putString("passcode", v).apply()

    /** Fingerprint login: username + password kept encrypted on this phone only ("" = not saved). */
    var savedLogin: String
        get() = secure.getString("savedLogin", "") ?: ""
        set(v) = secure.edit().putString("savedLogin", v).apply()

    /** Home: today's details open (default) or folded. */
    var dashMore: Boolean
        get() = sp.getBoolean("dashMore", true)
        set(v) = sp.edit().putBoolean("dashMore", v).apply()

    /** 1.8: the PHONE's own key — sending + sync continue while nobody is logged in. Only "Remove" in the portal stops it. */
    var deviceKey: String
        get() = secure.getString("deviceKey", "") ?: ""
        set(v) = setCredential("deviceKey", v)

    private fun setCredential(key: String, value: String) = synchronized(authLock) {
        if ((secure.getString(key, "") ?: "") == value) return@synchronized
        clearReceiptShop()
        val db = Db.get(app)
        db.setExpiryTenant("", "")
        db.expiryTransaction {
            check(secure.edit().putString(key, value).commit()) { "Could not save account credentials" }
            db.setExpiryTenant("", authBinding())
        }
    }
    /** When the person's session ends (local clock). 0 = old long session. */
    var sessionEnds: Long
        get() = sp.getLong("sessEnds", 0L)
        set(v) = sp.edit().putLong("sessEnds", v).apply()
    /** Company policy: lock the app after this many minutes unused (0 = off). */
    var lockMinutes: Int
        get() = sp.getInt("lockMin", 0)
        set(v) = sp.edit().putInt("lockMin", v).apply()
    var lastActive: Long
        get() = sp.getLong("lastActive", 0L)
        set(v) = sp.edit().putLong("lastActive", v).apply()
    /** Last time the portal answered at all (even with an error) — proves the phone is online, so it isn't locked for "no internet". */
    var lastContact: Long
        get() = sp.getLong("lastContact", 0L)
        set(v) = sp.edit().putLong("lastContact", v).apply()
    /** Set when the admin removed this phone in the portal. */
    var removedMsg: String
        get() = sp.getString("removedMsg", "") ?: ""
        set(v) = sp.edit().putString("removedMsg", v).apply()
    /** The phone keeps working (sending, sync) — a person logged in, or it has its own key. */
    val phoneActive get() = loggedIn || deviceKey.isNotBlank()

    var userName: String
        get() = sp.getString("uname", "") ?: ""
        set(v) = sp.edit().putString("uname", v).apply()

    var userLogin: String
        get() = sp.getString("ulogin", "") ?: ""
        set(v) = sp.edit().putString("ulogin", v).apply()

    var userRole: String
        get() = sp.getString("urole", "") ?: ""
        set(v) = sp.edit().putString("urole", v).apply()

    /** Aqoonsiga taleefankan (hal mar ayaa la abuuraa). */
    /** Same value after the app is deleted and installed again on this phone (Android 8+: per phone + app signature). */
    val hw: String
        get() = try {
            val id = android.provider.Settings.Secure.getString(app.contentResolver, android.provider.Settings.Secure.ANDROID_ID).orEmpty()
            if (id.isBlank() || id == "9774d56d682e549c") "" else java.security.MessageDigest.getInstance("SHA-256")
                .digest("bundles|$id|${app.packageName}".toByteArray()).joinToString("") { "%02x".format(it) }.take(32)
        } catch (_: Exception) { "" }

    /** New installs use the phone's hardware id, so a reinstall is the same phone in the portal (no new phone counted). */
    val deviceId: String
        get() = sp.getString("device", null) ?: (hw.takeIf { it.isNotBlank() }?.let { "h-$it" } ?: java.util.UUID.randomUUID().toString()).also {
            sp.edit().putString("device", it).apply()
        }

    var lastPushAt: Long
        get() = sp.getLong("lastPush", 0L)
        set(v) = sp.edit().putLong("lastPush", v).apply()

    var lastSyncOk: Long
        get() = sp.getLong("lastSyncOk", 0L)
        set(v) = sp.edit().putLong("lastSyncOk", v).apply()

    var lastSyncError: String
        get() = sp.getString("lastSyncErr", "") ?: ""
        set(v) = sp.edit().putString("lastSyncErr", v).apply()

    var bundlesUploaded: Boolean
        get() = sp.getBoolean("bUp", false)
        set(v) = sp.edit().putBoolean("bUp", v).apply()

    /** Amarrada portal-ka ee la fuliyay oo weli aan la xaqiijin (ack). */
    var pendingAcks: String
        get() = sp.getString("acks", "") ?: ""
        set(v) = sp.edit().putString("acks", v).apply()

    // ---------- Rukhsadda (kirada) ----------
    internal fun licenseSnapshot(): Map<String, *> = sp.all
    internal val licenseTenant: String get() = sp.getString("licTenant", "") ?: ""
    internal val licenseTenantVerified: Boolean get() = sp.getBoolean("licTenantVerified", false)
    internal fun authBinding(token: String = this.token, deviceKey: String = this.deviceKey): String {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
            .digest("${token.length}:$token$deviceKey".toByteArray(Charsets.UTF_8))
        val hex = "0123456789abcdef"
        return buildString(digest.size * 2) {
            digest.forEach { byte ->
                val value = byte.toInt() and 0xff
                append(hex[value ushr 4]); append(hex[value and 0x0f])
            }
        }
    }
    internal fun licenseBoundTo(binding: String): Boolean {
        val values = sp.all
        return values["licTenantVerified"] == true && values["licAuth"] == binding
    }
    internal fun boundTenant(binding: String): String {
        val values = sp.all
        return if (values["licTenantVerified"] == true && values["licAuth"] == binding)
            values["licTenant"] as? String ?: "" else ""
    }

    internal data class ReceiptShop(val tenantId: String, val name: String, val phone: String)

    private fun clearReceiptShop() {
        check(sp.edit().remove("receiptTenant").remove("receiptBinding")
            .remove("receiptName").remove("receiptPhone").commit()) { "Could not clear receipt shop" }
    }

    internal fun receiptShop(): ReceiptShop? = synchronized(authLock) {
        val binding = authBinding()
        if (!loggedIn || sp.getString("receiptBinding", "") != binding) return@synchronized null
        val tenant = sp.getString("receiptTenant", "").orEmpty()
        val name = sp.getString("receiptName", null) ?: return@synchronized null
        if (tenant.isBlank()) return@synchronized null
        if (licenseBoundTo(binding) && licenseTenant != tenant) return@synchronized null
        ReceiptShop(tenant, name, sp.getString("receiptPhone", "").orEmpty())
    }

    internal fun saveReceiptShop(response: org.json.JSONObject, binding: String) = synchronized(authLock) {
        check(binding == authBinding()) { "The account changed during receipt shop update" }
        if (!loggedIn) return@synchronized
        val tenant = response.optString("tenantId", "")
        val previous = sp.getString("receiptTenant", "").orEmpty()
        if (previous.isNotBlank() && tenant.isNotBlank() && previous != tenant) clearReceiptShop()
        if (!response.has("shop")) return@synchronized
        require(tenant.isNotBlank()) { "Receipt shop response is missing tenantId" }
        if (response.isNull("shop")) {
            clearReceiptShop()
            return@synchronized
        }
        val shop = response.getJSONObject("shop")
        if (shop.optString("tenantId", "") != tenant) {
            clearReceiptShop()
            throw IllegalArgumentException("Receipt shop tenant does not match the session")
        }
        if (shop.opt("name") !is String || shop.opt("phone") !is String) {
            clearReceiptShop()
            throw IllegalArgumentException("Invalid receipt shop details")
        }
        val name = shop.getString("name")
        val phone = shop.getString("phone")
        check(sp.edit().putString("receiptTenant", tenant).putString("receiptBinding", binding)
            .putString("receiptName", name).putString("receiptPhone", phone).commit()) {
            "Could not save receipt shop"
        }
    }
    internal fun markLicenseContact(boot: Int, elapsed: Long) {
        check(sp.edit().putInt("licContactBoot", boot).putLong("licContactElapsed", elapsed).commit()) {
            "Could not save portal contact"
        }
    }

    internal fun saveLicenseSnapshot(
        expires: Long, blocked: Boolean, message: String, name: String, contact: String,
        grace: Int, offset: Long, clock: String, tenant: String, lastExpires: Long, tenantVerified: Boolean,
        authBinding: String
    ) {
        check(sp.edit()
            .putLong("licExp", expires).putBoolean("licBlocked", blocked)
            .putString("licMsg", message).putString("licName", name).putString("contact", contact)
            .putInt("grace", grace).putLong("srvOff", offset).putString("licClock", clock)
            .putString("licTenant", tenant).putLong("licLastExpires", lastExpires)
            .putBoolean("licTenantVerified", tenantVerified)
            .putString("licAuth", authBinding)
            .commit()) { "Could not save license state" }
    }

    var licenseExpires: Long
        get() = sp.getLong("licExp", 0L)
        set(v) = sp.edit().putLong("licExp", v).apply()
    var licenseBlocked: Boolean
        get() = sp.getBoolean("licBlocked", false)
        set(v) = sp.edit().putBoolean("licBlocked", v).apply()
    var licenseMsg: String
        get() = sp.getString("licMsg", "") ?: ""
        set(v) = sp.edit().putString("licMsg", v).apply()
    var licenseName: String
        get() = sp.getString("licName", "") ?: ""
        set(v) = sp.edit().putString("licName", v).apply()
    var contact: String
        get() = sp.getString("contact", "") ?: ""
        set(v) = sp.edit().putString("contact", v).apply()
    var graceHours: Int
        get() = sp.getInt("grace", 72)
        set(v) = sp.edit().putInt("grace", v).apply()
    var serverOffset: Long
        get() = sp.getLong("srvOff", 0L)
        set(v) = sp.edit().putLong("srvOff", v).apply()
    var loginAt: Long
        get() = sp.getLong("loginAt", 0L)
        set(v) = sp.edit().putLong("loginAt", v).apply()

    /** Shaqada taleefankan: "both" = qaata + dira, "receive" = qaata lacagta oo keliya, "send" = dira xirmada oo keliya */
    var deviceRole: String
        get() = sp.getString("role", "both") ?: "both"
        set(v) = sp.edit().putString("role", v).apply()

    /** Shirkadaha iyo prefix-yada (portal-ka ayaa soo dira). */
    var operators: String
        get() = sp.getString("ops", Operators.DEFAULT) ?: Operators.DEFAULT
        set(v) = sp.edit().putString("ops", v).apply()

    /** Macaamiil SMS REG ku diiwaangashan oo weli aan portal-ka loo dirin: "payer:data;..." */
    /** Isbeddelka macaamiisha ee app-ka laga sameeyay (JSON array) — portal-ka ayaa loo dirayaa. */
    /** Xirmooyinka app-ka laga sameeyay/beddelay (JSON array) — portal-ka ayaa loo dirayaa. */
    var pendingBundleOps: String
        get() = sp.getString("pendBundleOps", "[]") ?: "[]"
        set(v) = sp.edit().putString("pendBundleOps", v).apply()

    /** Khaladaadka portal-ku ku celiyay xirmooyinka app-ka (tusaale USSD khaldan). */
    /** Shirkadaha automatic-koodu dansan yahay (tusaale "somtel") — dealer-ka ayaa damiya */
    var pausedOps: Set<String>
        get() = (sp.getString("pausedOps", "") ?: "").split(",").map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toSet()
        set(v) = sp.edit().putString("pausedOps", v.joinToString(",")).apply()

    /** Taleefannada shirkadda (sync) — dashboard-ka "Taleefannada" */
    var devicesJson: String
        get() = sp.getString("devicesJson", "[]") ?: "[]"
        set(v) = sp.edit().putString("devicesJson", v).apply()

    var opLogos: String
        get() = sp.getString("opLogos", "{}") ?: "{}"
        set(v) = sp.edit().putString("opLogos", v).apply()
    var opColors: String
        get() = sp.getString("opColors", "{}") ?: "{}"
        set(v) = sp.edit().putString("opColors", v).apply()
    /** Hadafka iibka maalintii (USD) — 0 = lama dejin */
    var dailyGoal: Float
        get() = sp.getFloat("dailyGoal", 0f)
        set(v) = sp.edit().putFloat("dailyGoal", v).apply()
    /** Xirmooyinka: shirkadda la shaandheeyay ("" = dhammaan) */
    var bundleFilter: String
        get() = sp.getString("bundleFilter", "") ?: ""
        set(v) = sp.edit().putString("bundleFilter", v).apply()

    /** Portal info per bundle (catalog, off-until, sales, price change) — JSON object id → meta. */
    var bundleMeta: String
        get() = sp.getString("bundleMeta", "{}") ?: "{}"
        set(v) = sp.edit().putString("bundleMeta", v).apply()
    /** Own bundles waiting for the owner's approval (JSON array). */
    var pendingBundlesJson: String
        get() = sp.getString("pendBundlesJ", "[]") ?: "[]"
        set(v) = sp.edit().putString("pendBundlesJ", v).apply()
    /** Billing summary from the portal (JSON). */
    var billingJson: String
        get() = sp.getString("billingJ", "") ?: ""
        set(v) = sp.edit().putString("billingJ", v).apply()
    /** Pay rent from the app: amount, ways to pay (owner's USSD), a payment waiting for the owner. */
    var rentPayJson: String
        get() = sp.getString("rentPayJ", "") ?: ""
        set(v) = sp.edit().putString("rentPayJ", v).apply()
    var seenNotices: Set<String>
        get() = sp.getStringSet("seenNotices", emptySet()) ?: emptySet()
        set(v) = sp.edit().putStringSet("seenNotices", v).apply()
    /** Bundles screen filter: all / on / off / idle */
    /** Pages / features the owner allowed this user (from the portal). Empty = not synced yet → role defaults. */
    var perms: Set<String>
        get() = sp.getStringSet("perms", emptySet()) ?: emptySet()
        set(v) = sp.edit().putStringSet("perms", v).apply()
    fun can(k: String): Boolean = userRole == "superadmin" || perms.isEmpty() && (userRole == "admin" || k in setOf("b_toggle", "send", "decide", "billing")) || k in perms

    var bundleSeg: String
        get() = sp.getString("bundleSeg", "all") ?: "all"
        set(v) = sp.edit().putString("bundleSeg", v).apply()

    var bundleErrors: String
        get() = sp.getString("bundleErrs", "") ?: ""
        set(v) = sp.edit().putString("bundleErrs", v).apply()

    var pendingCustomerOps: String
        get() = sp.getString("pendCustOps", "[]") ?: "[]"
        set(v) = sp.edit().putString("pendCustOps", v).apply()

    /** REG SMS requests waiting for the shop's Confirm / Reject: "payer:data:time;…" (24 h, newest 20). */
    var regRequests: String
        get() = sp.getString("regRequests", "") ?: ""
        set(v) = sp.edit().putString("regRequests", v).apply()
    fun addRegRequest(payer: String, data: String) = synchronized(authLock) {
        val now = System.currentTimeMillis()
        val keep = regRequests.split(";").filter { r -> r.count { it == ':' } == 2 && !r.startsWith("$payer:$data:") && now - (r.substringAfterLast(":").toLongOrNull() ?: 0L) < 86_400_000L }
        regRequests = (keep + "$payer:$data:$now").takeLast(20).joinToString(";")
    }
    /** (payer, data number) of each request that is less than 24 h old, newest first. */
    fun regRequestList(): List<Pair<String, String>> = regRequests.split(";").map { it.split(":") }
        .filter { it.size == 3 && System.currentTimeMillis() - (it[2].toLongOrNull() ?: 0L) < 86_400_000L }.map { it[0] to it[1] }.reversed()
    /** [data] null = every request for this payer. */
    fun removeRegRequest(payer: String, data: String? = null) = synchronized(authLock) {
        regRequests = regRequests.split(";").filter { it.isNotBlank() && !it.startsWith(if (data == null) "$payer:" else "$payer:$data:") }.joinToString(";")
    }

    /** Portal packages ("" = the portal is older than 10.6.1) and {customer id: {id, name}} — see Packages. */
    var packagesJson: String
        get() = sp.getString("packages", "") ?: ""
        set(v) = sp.edit().putString("packages", v).apply()
    var customerPackagesJson: String
        get() = sp.getString("custPackages", "{}") ?: "{}"
        set(v) = sp.edit().putString("custPackages", v).apply()

    var pendingCustomers: String
        get() = sp.getString("pendCust", "") ?: ""
        set(v) = sp.edit().putString("pendCust", v).apply()

    // ---------- Settings-ka shirkadda (portal-ka ayaa soo dira) ----------
    var balanceChecks: String
        get() = sp.getString("balChecks", "[]") ?: "[]"
        set(v) = sp.edit().putString("balChecks", v).apply()
    var balances: String
        get() = sp.getString("balances", "{}") ?: "{}"
        set(v) = sp.edit().putString("balances", v).apply()
    var dailyMaxCount: Int
        get() = sp.getInt("maxCount", 0)
        set(v) = sp.edit().putInt("maxCount", v).apply()
    var dailyMaxAmount: Double
        get() = sp.getFloat("maxAmount", 0f).toDouble()
        set(v) = sp.edit().putFloat("maxAmount", v.toFloat()).apply()
    var blacklist: String
        get() = sp.getString("blacklist", "") ?: ""
        set(v) = sp.edit().putString("blacklist", v).apply()
    /** Lacag celinta: [{operator, ussd, replies}] — tusaale Hormuud: *712*{phone}*{amount}# , {pin} */
    var refundChecks: String
        get() = sp.getString("refundChecks", "[]") ?: "[]"
        set(v) = sp.edit().putString("refundChecks", v).apply()
    var pendingAudit: String
        get() = sp.getString("audit", "[]") ?: "[]"
        set(v) = sp.edit().putString("audit", v).apply()
    /** Nooca ugu dambeeyay ee GitHub (Check update) */
    var ghVersion: String
        get() = sp.getString("ghVer", "") ?: ""
        set(v) = sp.edit().putString("ghVer", v).apply()

    /** Link-ga APK-ga ee portal-ka (Google Drive) — github.com haddii aan la gaari karin */
    var ghUrl: String
        get() = sp.getString("ghUrl", "") ?: ""
        set(v) = sp.edit().putString("ghUrl", v).apply()

    /** Owner's color from the portal ("" = standard blue). */
    var brandColor: String
        get() = sp.getString("brandColor", "") ?: ""
        set(v) = sp.edit().putString("brandColor", v).apply()

    /** Highest "Customer N" number used on this phone (names never repeat). */
    var custNo: Int
        get() = sp.getInt("custNo", 0)
        set(v) = sp.edit().putInt("custNo", v).apply()

    /** Download + install new app versions by itself when the phone is quiet. */
    var autoUpdate: Boolean
        get() = sp.getBoolean("autoUpd", true)
        set(v) = sp.edit().putBoolean("autoUpd", v).apply()
    /** Version we already asked "allow install unknown apps" for (ask once). */
    var updAskedFor: String
        get() = sp.getString("updAsk", "") ?: ""
        set(v) = sp.edit().putString("updAsk", v).apply()

    var lastUpdateCheck: Long
        get() = sp.getLong("updChk", 0L)
        set(v) = sp.edit().putLong("updChk", v).apply()

    var updateVersion: String
        get() = sp.getString("updVer", "") ?: ""
        set(v) = sp.edit().putString("updVer", v).apply()
    var updateUrl: String
        get() = sp.getString("updUrl", "") ?: ""
        set(v) = sp.edit().putString("updUrl", v).apply()

    fun isBlacklisted(phone: String) = phone.isNotBlank() && blacklist.split(",").any { it.isNotBlank() && it.trim() == phone }

    // ---------- Ogeysiisyo + setup ----------
    var announcements: String
        get() = sp.getString("ann", "[]") ?: "[]"
        set(v) = sp.edit().putString("ann", v).apply()
    var notifiedAnn: String
        get() = sp.getString("annNotified", "") ?: ""
        set(v) = sp.edit().putString("annNotified", v).apply()
    var dismissedAnn: String
        get() = sp.getString("annDismissed", "") ?: ""
        set(v) = sp.edit().putString("annDismissed", v).apply()
    var setupDone: Boolean
        get() = sp.getBoolean("setupDone", false)
        set(v) {
            val firstSetup = v && !setupDone && !sp.contains("onlyReg")
            sp.edit().putBoolean("setupDone", v).apply { if (firstSetup) putBoolean("askOnlyReg", true) }.apply()
        }

    val loggedIn get() = token.isNotBlank()

    /** The PERSON leaves; the phone keeps its key and keeps sending. */
    fun logout() = synchronized(authLock) {
        clearReceiptShop()
        val bound = licenseBoundTo(authBinding())
        val oldKey = deviceKey
        token = ""; userName = ""; userRole = ""; sessionEnds = 0L
        if (bound && oldKey.isNotBlank()) {
            val binding = authBinding("", oldKey)
            Db.get(app).setExpiryTenant(licenseTenant, binding)
            check(sp.edit().putString("licAuth", binding).commit()) { "Could not preserve phone license" }
        }
    }
    /** The person tapped Log out: the fingerprint login goes too. (A session that ends by itself keeps it.) */
    fun logoutByUser() { savedLogin = ""; logout() }
    /** Removed in the portal (or its key is no longer valid): the phone stops. */
    fun removePhone(msg: String) {
        savedLogin = ""
        logout(); deviceKey = ""; removedMsg = msg
        licenseBlocked = true; licenseMsg = msg
    }

    fun senderList() = senders.split(",").map { it.trim() }.filter { it.isNotEmpty() }
    /** Jawaab cusub oo guul ah baro (dealer-ka ayaa xaqiijiyay) */
    fun learnSuccess(phrase: String) {
        val p = phrase.trim().lowercase().replace(",", " ")
        if (p.length < 4) return
        if (successList().none { it == p }) successWords = successWords.trimEnd(',', ' ') + "," + p
    }

    fun successList() = successWords.split(",").map { it.trim().lowercase() }.filter { it.isNotEmpty() }
}
