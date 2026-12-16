package so.xirmo.auto

import android.os.Bundle
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity

/** Technical settings (SMS parsing, USSD timing, test SMS) — kept off the main Settings screen. */
class AdvancedSettingsActivity : AppCompatActivity() {
    override fun attachBaseContext(base: android.content.Context) { super.attachBaseContext(BigText.wrap(base)) }
    override fun onUserInteraction() { super.onUserInteraction(); AppLock.touch() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        C.init(this)
        val page = scrollPage("Advanced")
        val p = Prefs(this)
        page.text("For technicians. Wrong values here can stop payments from being read or bundles from being sent.", 12.5f, color = C.WARNING)
        page.text("Customer pays from Hormuud but takes data on Somtel? From their Somtel number they can SMS: REG <their EVC number>. It is accepted while their payment is waiting.", 12f, color = C.MUTED)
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
        val prog = page.check("Kaarka \"processing\" + badhanka Jooji inta USSD socdo", p.showProgress)
        val lenient = page.check("Jawaab aan khalad ahayn = Waa la diray ✅ (ha galin Waiting)", p.lenientSuccess)
        page.text("Haddii shirkaddu ku jawaabto wax aan ahayn PIN khaldan / haraag yar / number khaldan / invalid MMI, waxaa loo qaadanayaa guul. Dansan = kaliya erayada guusha.", 12f, color = C.MUTED)

        page.button("Kaydi", R.drawable.ic_check) {
            p.senders = senders.text.toString()
            p.mustContain = must.text.toString()
            p.amountRegex = amount.text.toString()
            p.phoneRegex = phone.text.toString()
            p.txidRegex = txid.text.toString()
            p.phoneDigits = digits.text.toString().toIntOrNull() ?: 9
            p.successWords = success.text.toString()
            p.timeoutSec = (timeout.text.toString().toIntOrNull() ?: 90).coerceIn(20, 300)
            p.ussdStepMs = ((step.text.toString().replace(",", ".").toDoubleOrNull() ?: 1.5) * 1000).toInt().coerceIn(300, 10000)
            p.lenientSuccess = lenient.isChecked
            p.showProgress = prog.isChecked
            modes.getOrNull(modeGroup.checkedRadioButtonId - 200)?.let { p.ussdMode = it.first }
            SyncManager.syncSoon(this)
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
