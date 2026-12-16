package so.xirmo.auto

import android.content.Context

/**
 * DEBUG builds only: fills the app with sample data so screenshots of the real screens can be taken on an emulator
 * (GitHub Actions → "Screens"). Never runs in the APK companies get.
 */
object Demo {
    fun seed(ctx: Context) {
        if (!BuildConfig.DEBUG) return
        val p = Prefs(ctx)
        val sp = ctx.getSharedPreferences("demo", Context.MODE_PRIVATE)
        if (sp.getBoolean("seeded", false)) return
        p.serverUrl = "https://127.0.0.1/demo"      // never reaches a real portal
        p.token = "demo"; p.userName = "Ali Nur"; p.userRole = "admin"; p.licenseName = "Dukaan A"
        p.licenseExpires = System.currentTimeMillis() + 300L * 86_400_000L
        p.loginAt = System.currentTimeMillis(); p.lastSyncOk = System.currentTimeMillis(); p.lastContact = System.currentTimeMillis()
        p.setupDone = true; p.autoEnabled = true
        val now = System.currentTimeMillis()
        p.balanceChecks = "[{\"operator\":\"Hormuud\",\"ussd\":\"*888#\",\"replies\":\"\",\"low\":5},{\"operator\":\"Amtel\",\"ussd\":\"*888#\",\"replies\":\"\",\"low\":5}]"
        p.balances = "{\"hormuud\":{\"value\":84.2,\"time\":${now - 300_000},\"checked\":$now},\"amtel\":{\"value\":1.1,\"low\":true,\"time\":${now - 900_000},\"checked\":$now}}"
        p.wallets = "{\"EVC Plus\":{\"v\":312.5,\"t\":${now - 1_800_000}},\"Zaad\":{\"v\":41,\"t\":${now - 7_000_000}}}"
        ctx.getSharedPreferences("ui2", Context.MODE_PRIVATE).edit().putBoolean("lockOffer", true).apply()
        val db = Db.get(ctx)
        db.replaceBundles(listOf(
            Xirmo(1, "Bulaal Unlimited 36 Hours", 0.50, "*1#", "", true, "Amtel", 0.40),
            Xirmo(2, "Tanaad 2GB", 0.50, "*1#", "", true, "Amtel", 0.42),
            Xirmo(3, "Intifac Voice 15 days", 0.50, "*1#", "", true, "Amtel", 0.40),
            Xirmo(4, "Bulaal 3 Days", 1.00, "*1#", "", true, "Amtel", 0.85),
            Xirmo(5, "Tanaad 1GB", 0.25, "*1#", "", true, "Hormuud", 0.20),
            Xirmo(6, "Bulaal Unlimited 3 Days", 1.00, "*1#", "", true, "Hormuud", 0.86)))
        db.saveCustomerGroup(null, listOf(Customer("613990349", "711825675", "Mustaf Ali", 1, "c1", "active", listOf(5L, 1L, 4L))))
        db.saveCustomerGroup(null, listOf(Customer("612395211", "612395211", "Faadumo", 1, "c2", "active", listOf(1L))))
        db.saveCustomerGroup(null, listOf(Customer("615192440", "625192440", "Customer 14", 5, "c3", "active", listOf(5L))))
        db.saveCustomerGroup(null, listOf(Customer("710000594", "710000594", "Customer 32", 1, "c4", "active", listOf(1L))))
        var n = 0
        fun t(phone: String, amt: Double, b: Long?, st: String, note: String = "", payer: String = phone) =
            db.insertTxn("D" + (n++), phone, amt, b, st, note, "[-EVCPLUS-] waxaad \$$amt ka heshay $payer", payer)
        repeat(9) { t("711825675", 0.50, 1, Status.DONE, payer = "613990349") }
        t("615570066", 1.00, 6, Status.DONE)
        t("612395211", 0.50, 1, Status.DONE)
        t("711825675", 0.25, 5, Status.DONE, payer = "613990349")
        t("613990349", 0.50, null, Status.WAITING, "3 bundles have this price (\$0.50) — choose one for this customer")
        t("711570066", 1.00, 4, Status.WAITING, "Fashil — Jawaabta: No subscriber found\n\n— Tallaabooyinka USSD —\n☎ …")
        t("615999888", 0.25, null, Status.WAITING, "Customer not registered — Registered customers only is ON")
        sp.edit().putBoolean("seeded", true).apply()
    }
}
