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
        page.text("Customer pays from Hormuud but takes data on Somtel? From their Somtel number they can SMS: REG <their EVC number>. It is accepted while their payment is waiting, and you confirm it in Waiting.", 12f, color = C.MUTED)
        page.divider()
        page.text("Payment SMS", 18f, bold = true)
        val senders = page.input(
            "Operator short code (SMS sender)", p.senders,
            hint = "e.g.: 192, EVCPlus, eDahab, Zaad (kala saar comma)"
        )
        page.button("Add common senders (EVC, eDahab, Zaad, Sahal, MyCash…)", R.drawable.ic_add, outlined = true) {
            val cur = senders.text.toString().split(",").map { it.trim() }.filter { it.isNotEmpty() }
            val add = Prefs.SUGGEST_SENDERS.split(",").map { it.trim() }.filter { s -> cur.none { it.equals(s, true) } }
            senders.setText((cur + add).joinToString(", "))
            Toast.makeText(this, L("Add ${add.size} • tap Save. Remove the ones you don't use."), Toast.LENGTH_LONG).show()
        }
        page.text("⚠️ Only SMS from these senders are trusted. This blocks fake SMS.", 12f)
        val must = page.input("The SMS must contain (regex)", p.mustContain)
        val amount = page.input("Amount (regex, group 1)", p.amountRegex)
        val phone = page.input("Customer number (regex, group 1)", p.phoneRegex)
        val txid = page.input("Transaction ID (regex, group 1)", p.txidRegex)
        val digits = page.input("Number: imisa lambar oo dambe (0 = sidiisa)", p.phoneDigits.toString(), NUM_SIGNED)

        page.divider()
        page.text("USSD", 18f, bold = true)
        val success = page.input("Erayada guusha (jawaabta ugu dambeysa, kala saar comma)", p.successWords)
        val timeout = page.input("Max time for one send (seconds)", p.timeoutSec.toString(), NUM_SIGNED)
        val step = page.input("Wait before each reply / PIN (seconds)", fmt(p.ussdStepMs / 1000.0), NUM_DECIMAL, "1.5")
        page.text("If the PIN or number is typed too fast and the operator rejects it, increase this (e.g. 2 or 3).", 12f, color = C.MUTED)
        page.text("USSD mode", 15f, bold = true)
        val modes = listOf("auto" to "Auto (recommended): silent when the code is one step, otherwise popup",
            "silent" to "Silent only (no popup, no Accessibility needed)",
            "popup" to "Popup only (Accessibility — step-by-step menu)")
        val modeGroup = android.widget.RadioGroup(this)
        modes.forEachIndexed { i, (key, label) ->
            modeGroup.addView(android.widget.RadioButton(this).apply {
                id = 200 + i; text = label; isChecked = p.ussdMode == key
            })
        }
        page.addView(modeGroup)
        page.text("Silent: give the bundle a complete code without replies, e.g. *123*2*1*{phone}*{pin}#. Android 8+.", 12f, color = C.MUTED)
        val prog = page.check("\"Processing\" card + Cancel button while USSD runs", p.showProgress)
        val lenient = page.check("Non-error reply = Sent ✅ (don't move to Waiting)", p.lenientSuccess)
        page.text("If the operator replies with anything other than wrong PIN / low balance / wrong number / invalid MMI, it counts as success. Off = success words only.", 12f, color = C.MUTED)

        page.button("Save", R.drawable.ic_check) {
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
            Toast.makeText(this, L("Saved"), Toast.LENGTH_SHORT).show()
        }
        page.button("Reset regexes to default", R.drawable.ic_history, outlined = true) {
            must.setText(Prefs.DEF_MUST_CONTAIN); amount.setText(Prefs.DEF_AMOUNT)
            phone.setText(Prefs.DEF_PHONE); txid.setText(Prefs.DEF_TXID)
            success.setText(Prefs.DEF_SUCCESS)
        }

        page.divider()
        page.text("Test SMS", 18f, bold = true)
        page.text("Paste a real payment SMS. You'll see what the app understood. (Save first.)", 12f)
        val testSms = page.input("SMS-ka", "", MULTILINE)
        val out = page.text("", 14f)
        page.button("Parse only (nothing is sent)", R.drawable.ic_sms, outlined = true) {
            val pr = Prefs(this)
            val body = testSms.text.toString()
            val (parsed, err) = SmsParser.parse(pr, body)
            val isPay = SmsParser.isPaymentSms(pr, body)
            out.text = if (parsed == null) "❌ $err\nLacag la helay? ${if (isPay) "Haa" else "Maya"}"
            else {
                val b = Db.get(this).findBundleByPrice(parsed.amount)
                "Payment received? ${if (isPay) "Yes ✅" else "No ❌"}\n" +
                    "Amount: $${fmt(parsed.amount)}\nNumber: ${parsed.phone}\nTransaction: ${parsed.txid}\n" +
                    "Bundle: ${b?.name ?: "none → waiting list"}"
            }
        }
    }
}
