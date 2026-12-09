package so.xirmo.auto

import android.os.Bundle
import android.widget.LinearLayout
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity

class SettingsActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        C.init(this)
        val page = scrollPage("Settings")
        val p = Prefs(this)

        // --- Akoonka / portal-ka ---
        val acc = page.card()
        acc.row().apply {
            icon(R.drawable.ic_check, C.PRIMARY, 40)
            val t = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
            addView(t, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            t.text(p.userName.ifBlank { p.userLogin }, 16f, bold = true)
            t.text("${p.userLogin} • ${if (p.userRole == "admin") "Admin" else "Dealer"}", 13f, color = C.MUTED)
        }
        if (p.licenseExpires > 0) acc.text(
            "Shirkadda: ${p.licenseName} • Kiradu waxay dhacaysaa: ${android.text.format.DateFormat.format("dd/MM/yyyy", p.licenseExpires)} (${License.daysLeft(p)} maalmood)",
            12f, color = C.MUTED
        )
        val syncInfo = acc.text(
            when {
                p.lastSyncError.isNotBlank() -> "Portal: ${p.lastSyncError}"
                p.lastSyncOk > 0 -> "Sync-kii ugu dambeeyay: ${android.text.format.DateFormat.format("dd/MM HH:mm:ss", p.lastSyncOk)}"
                else -> "Weli sync lama samayn"
            }, 12f, color = if (p.lastSyncError.isNotBlank()) C.DANGER else C.MUTED
        )
        acc.button("Sync hadda", R.drawable.ic_history, outlined = true) {
            SyncManager.syncNow(this)
            syncInfo.text = "Sync waa socdaa… (dib u fur shaashaddan)"
        }
        acc.button("Ka bax (logout)", R.drawable.ic_error, outlined = true) {
            com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
                .setTitle("Ka bax?")
                .setMessage("Automatic-ku (SMS → xirmo) wuu sii shaqeyn doonaa, laakiin portal-ka lama isku xiri doono ilaa aad mar kale gasho.")
                .setPositiveButton("Ka bax") { _, _ ->
                    p.logout()
                    startActivity(android.content.Intent(this, LoginActivity::class.java)
                        .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK))
                    finish()
                }
                .setNegativeButton("Maya", null)
                .show()
        }

        // --- Appearance ---
        val themes = arrayOf("system", "light", "dark")
        val themeNames = arrayOf("Same as phone", "Light", "Dark")
        page.button("Theme: " + themeNames[themes.indexOf(p.theme).coerceAtLeast(0)], R.drawable.ic_settings, outlined = true) {
            com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
                .setTitle("Theme")
                .setSingleChoiceItems(themeNames, themes.indexOf(p.theme).coerceAtLeast(0)) { d, which ->
                    d.dismiss()
                    if (themes[which] != p.theme) { p.theme = themes[which]; C.init(this); recreate() }
                }
                .setNegativeButton("Cancel", null)
                .show()
        }
        page.button("Check update — nooca: ${Config.APP_VERSION}", R.drawable.ic_download, outlined = true) { Updater.check(this) }
        page.button("Ogolaanshaha (USSD access, SMS, battery…)", R.drawable.ic_check, outlined = true) {
            startActivity(android.content.Intent(this, PermissionsActivity::class.java))
        }

        // --- Shaqada taleefankan ---
        page.text("Shaqada taleefankan", 18f, bold = true)
        page.text("Haddii number-ka lacagta (EVC) qaata iyo kan xirmada dira ay ku jiraan laba taleefan oo kala duwan, " +
            "taleefanka EVC-ga dooro \"Qaata lacagta\", kan kalena \"Dira xirmada\". Portal-ka ayaa isku xira labada taleefan.", 12f, color = C.MUTED)
        val roles = listOf("both" to "Labadaba: qaata lacagta + dira xirmada", "receive" to "Qaata lacagta oo keliya (SIM-ka EVC)",
            "send" to "Dira xirmada oo keliya (SIM-ka datada)")
        val roleGroup = android.widget.RadioGroup(this)
        roles.forEachIndexed { i, (key, label) ->
            roleGroup.addView(android.widget.RadioButton(this).apply {
                id = 100 + i; text = label; isChecked = p.deviceRole == key
            })
        }
        page.addView(roleGroup)
        page.text("Laba SIM hal taleefan: dooro \"Labadaba\", kadib hoos ka dooro SIM-ka xirmada lagu diro. SMS-ka EVC wuxuu ka imaan karaa SIM kasta.", 12f, color = C.MUTED)

        // --- SIM-yada taleefanka ---
        page.text("SIM-yada taleefankan", 18f, bold = true)
        val sims = SimHelper.sims(this)
        val simCard = page.card()
        if (sims.isEmpty()) simCard.text("SIM lama arkin (sii ogolaanshaha Phone).", 13f, color = C.DANGER)
        sims.forEach { s ->
            simCard.row().apply {
                icon(R.drawable.ic_sms, C.PRIMARY, 32)
                text("SIM ${s.slot + 1}: ${s.carrier.ifBlank { s.display }}", 14f, bold = true)
            }
        }
        simCard.text(
            "Xirmo kasta oo portal-ka shirkad loogu calaamadeeyay (tusaale Somtel), waxaa lagu diraa SIM-ka shirkaddaas — " +
                "xitaa haddii SIM-yada la isku beddelo. Lacagta (EVC, eDahab, Zaad…) SIM kasta way ka imaan kartaa.", 12f, color = C.MUTED
        )
        simCard.text(
            "Macmiil lacagta ka soo dira number Hormuud, datadana ku qaata Somtel: wuxuu ka soo diri karaa number-kiisa Somtel SMS: " +
                "REG <number-ka EVC>. Waxaa la aqbalaa marka lacagtiisu sugayso.", 12f, color = C.MUTED
        )

        page.text("Amniga", 18f, bold = true)
        val pin = page.input(
            "PIN-ka mobile money (${if (p.pin.isBlank()) "weli lama gelin" else "waa kaydsan yahay"})",
            "", PIN_TYPE, "Ka tag madhan si aan loo beddelin"
        )
        page.text("PIN-ka si qarsoon ayuu ugu kaydsan yahay taleefanka. Weligiis server looma diro.", 12f)

        page.divider()
        page.text("SMS-ka lacagta", 18f, bold = true)
        val senders = page.input(
            "Short code-ka operator-ka (cidda SMS-ka soo dirta)", p.senders,
            hint = "tusaale: 192, EVCPlus, eDahab, Zaad (kala saar comma)"
        )
        page.button("Ku dar magacyada caadiga ah (EVC, eDahab, Zaad, Sahal, MyCash…)", R.drawable.ic_add, outlined = true) {
            val cur = senders.text.toString().split(",").map { it.trim() }.filter { it.isNotEmpty() }
            val add = Prefs.SUGGEST_SENDERS.split(",").map { it.trim() }.filter { s -> cur.none { it.equals(s, true) } }
            senders.setText((cur + add).joinToString(", "))
            Toast.makeText(this, L("Ku dar ${add.size} • riix Kaydi. Ka saar kuwa aanad isticmaalin."), Toast.LENGTH_LONG).show()
        }
        page.text("⚠️ Kaliya SMS ka yimid magacan ayaa la aaminayaa. Tani waxay ka hortagtaa SMS been ah.", 12f)
        val must = page.input("SMS-ku waa inuu leeyahay (regex)", p.mustContain)
        val amount = page.input("Lacagta (regex, group 1)", p.amountRegex)
        val phone = page.input("Number-ka macmiilka (regex, group 1)", p.phoneRegex)
        val txid = page.input("Transaction ID (regex, group 1)", p.txidRegex)
        val digits = page.input("Number: imisa lambar oo dambe (0 = sidiisa)", p.phoneDigits.toString(), NUM_SIGNED)

        page.divider()
        page.text("USSD", 18f, bold = true)
        val success = page.input("Erayada guusha (jawaabta ugu dambeysa, kala saar comma)", p.successWords)
        page.text("SIM-ka xirmada lagu diro", 15f, bold = true)
        val simGroup = android.widget.RadioGroup(this)
        simGroup.addView(android.widget.RadioButton(this).apply { id = 300; text = "Automatic — SIM-ka shirkadda xirmada"; isChecked = p.simIndex < 0 })
        (SimHelper.sims(this).map { it.slot }.ifEmpty { listOf(0, 1) }).forEach { slot ->
            simGroup.addView(android.widget.RadioButton(this).apply {
                id = 301 + slot; text = simLabel(this@SettingsActivity, slot); isChecked = p.simIndex == slot
            })
        }
        page.addView(simGroup)
        val timeout = page.input("Waqtiga ugu badan ee hal dirid (ilbiriqsi)", p.timeoutSec.toString(), NUM_SIGNED)
        val step = page.input("Sug ka hor jawaab kasta / PIN (ilbiriqsi)", fmt(p.ussdStepMs / 1000.0), NUM_DECIMAL, "1.5")
        page.text("Haddii PIN-ka ama number-ka si degdeg ah loo geliyo oo shirkaddu diiddo, kordhi (tusaale 2 ama 3).", 12f, color = C.MUTED)
        page.text("Habka USSD", 15f, bold = true)
        val modes = listOf("auto" to "Auto (talo): qarsoon marka koodhku hal tallaabo yahay, haddii kale popup",
            "silent" to "Qarsoon oo keliya (popup ma jiro, Accessibility looma baahna)",
            "popup" to "Popup oo keliya (Accessibility — menu tallaabo-tallaabo)")
        val modeGroup = android.widget.RadioGroup(this)
        modes.forEachIndexed { i, (key, label) ->
            modeGroup.addView(android.widget.RadioButton(this).apply {
                id = 200 + i; text = label; isChecked = p.ussdMode == key
            })
        }
        page.addView(modeGroup)
        page.text("Qarsoon: geli xirmada koodh dhammaystiran oo jawaabo (replies) la'aan ah, tusaale *123*2*1*{phone}*{pin}#. Android 8+.", 12f, color = C.MUTED)
        val onlyReg = page.check("Kaliya macaamiisha diiwaan gashan ayaa automatic loo diraa (kuwa kale → Waiting)", p.onlyRegistered)
        val prog = page.check("Kaarka \"processing\" + badhanka Jooji inta USSD socdo", p.showProgress)
        val lenient = page.check("Jawaab aan khalad ahayn = Waa la diray ✅ (ha galin Waiting)", p.lenientSuccess)
        page.text("Haddii shirkaddu ku jawaabto wax aan ahayn PIN khaldan / haraag yar / number khaldan / invalid MMI, waxaa loo qaadanayaa guul. Dansan = kaliya erayada guusha.", 12f, color = C.MUTED)
        val auto = page.check("Automatic: xirmada si toos ah u dir marka lacagtu ku beegan tahay", p.autoEnabled)
        page.check("Nightly summary notification (22:00)", p.nightly).apply {
            setOnCheckedChangeListener { _, c -> p.nightly = c; Nightly.schedule(this@SettingsActivity) }
        }
        page.check("App lock: fingerprint / screen lock to open the app", p.appLock).apply {
            setOnCheckedChangeListener { sw, c ->
                if (!c) { p.appLock = false; return@setOnCheckedChangeListener }
                if (!AppLock.available(this@SettingsActivity)) {
                    sw.isChecked = false
                    Toast.makeText(this@SettingsActivity, "Set up a fingerprint or screen lock on this phone first", Toast.LENGTH_LONG).show()
                    return@setOnCheckedChangeListener
                }
                AppLock.confirmEnable(this@SettingsActivity) { ok ->
                    p.appLock = ok
                    if (!ok) sw.isChecked = false
                    else Toast.makeText(this@SettingsActivity, "App lock is on", Toast.LENGTH_SHORT).show()
                }
            }
        }

        page.button("Kaydi", R.drawable.ic_check) {
            if (pin.text.isNotBlank()) p.pin = pin.text.toString().trim()
            p.senders = senders.text.toString()
            p.mustContain = must.text.toString()
            p.amountRegex = amount.text.toString()
            p.phoneRegex = phone.text.toString()
            p.txidRegex = txid.text.toString()
            p.phoneDigits = digits.text.toString().toIntOrNull() ?: 9
            p.successWords = success.text.toString()
            p.simIndex = if (simGroup.checkedRadioButtonId >= 301) simGroup.checkedRadioButtonId - 301 else -1
            p.timeoutSec = (timeout.text.toString().toIntOrNull() ?: 90).coerceIn(20, 300)
            p.ussdStepMs = ((step.text.toString().replace(",", ".").toDoubleOrNull() ?: 1.5) * 1000).toInt().coerceIn(300, 10000)
            p.autoEnabled = auto.isChecked
            p.lenientSuccess = lenient.isChecked
            p.showProgress = prog.isChecked
            p.onlyRegistered = onlyReg.isChecked
            modes.getOrNull(modeGroup.checkedRadioButtonId - 200)?.let { p.ussdMode = it.first }
            roles.getOrNull(roleGroup.checkedRadioButtonId - 100)?.let { p.deviceRole = it.first }
            SyncManager.syncSoon(this)
            pin.setText("")
            Toast.makeText(this, L("Waa la kaydiyay"), Toast.LENGTH_SHORT).show()
        }
        page.button("Regex-yada ku celi default", R.drawable.ic_history, outlined = true) {
            must.setText(Prefs.DEF_MUST_CONTAIN); amount.setText(Prefs.DEF_AMOUNT)
            phone.setText(Prefs.DEF_PHONE); txid.setText(Prefs.DEF_TXID)
            success.setText(Prefs.DEF_SUCCESS)
        }

        page.divider()
        page.text("Tijaabi SMS", 18f, bold = true)
        page.text("Ku dheji SMS dhab ah oo lacag la helay. Waxaad arki doontaa waxa app-ku ka fahmay. (Marka hore Kaydi.)", 12f)
        val testSms = page.input("SMS-ka", "", MULTILINE)
        val out = page.text("", 14f)
        page.button("Fahan oo keliya (waxba lama diro)", R.drawable.ic_sms, outlined = true) {
            val pr = Prefs(this)
            val body = testSms.text.toString()
            val (parsed, err) = SmsParser.parse(pr, body)
            val isPay = SmsParser.isPaymentSms(pr, body)
            out.text = if (parsed == null) "❌ $err\nLacag la helay? ${if (isPay) "Haa" else "Maya"}"
            else {
                val b = Db.get(this).findBundleByPrice(parsed.amount)
                "Lacag la helay? ${if (isPay) "Haa ✅" else "Maya ❌"}\n" +
                    "Lacagta: $${fmt(parsed.amount)}\nNumber: ${parsed.phone}\nTransaction: ${parsed.txid}\n" +
                    "Xirmo: ${b?.name ?: "ma jirto → waiting list"}"
            }
        }
    }
}
