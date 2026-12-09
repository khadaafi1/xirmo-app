package so.xirmo.auto

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import android.telecom.PhoneAccountHandle
import android.telecom.TelecomManager
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager

/**
 * Dual SIM: SIM-ka saxda ah waxaa lagu doortaa MAGACA SHIRKADDA (carrier), ma aha booska (slot).
 * Sidaas haddii SIM-yada la isku beddelo, xirmada Somtel weligeed kuma baxayso SIM-ka Hormuud.
 */
object SimHelper {

    data class Sim(val slot: Int, val subId: Int, val carrier: String, val display: String)

    @SuppressLint("MissingPermission")
    fun sims(ctx: Context): List<Sim> = try {
        val sm = ctx.getSystemService(SubscriptionManager::class.java)
        (sm.activeSubscriptionInfoList ?: emptyList()).map {
            Sim(it.simSlotIndex, it.subscriptionId, it.carrierName?.toString().orEmpty(), it.displayName?.toString().orEmpty())
        }.sortedBy { it.slot }
    } catch (e: SecurityException) { emptyList() }

    /** SIM-ka shirkaddan (tusaale "Somtel"). */
    fun simFor(ctx: Context, operator: String): Sim? {
        val names = Operators.simNames(Prefs(ctx), operator)
        val all = sims(ctx)
        // exact operator name first, then first word / SIM names set in the portal
        for (n in names) all.firstOrNull { it.carrier.contains(n, ignoreCase = true) || it.display.contains(n, ignoreCase = true) }?.let { return it }
        return null
    }

    /** Slot a USSD for this operator will be dialled from (same rules as accountFor), or null = phone default. */
    fun slotFor(ctx: Context, operator: String, simIndex: Int): Int? = when {
        simIndex >= 0 -> simIndex
        operator.isNotBlank() -> simFor(ctx, operator)?.slot
        else -> null
    }

    /** SIMs in this phone that have no usable PIN ("SIM 2 · Hormuud"). Empty = all good. */
    fun missingPins(ctx: Context, p: Prefs = Prefs(ctx)): List<String> {
        val all = sims(ctx)
        if (p.samePin || all.isEmpty()) return if (p.pin.isBlank()) listOf(if (all.size > 1) "all SIMs" else "the SIM") else emptyList()
        return all.filter { p.pinFor(it.slot).isBlank() }.map { "SIM ${it.slot + 1} · ${it.carrier.ifBlank { it.display }}" }
    }

    fun nameOfSub(ctx: Context, subId: Int): String =
        sims(ctx).firstOrNull { it.subId == subId }?.let { s -> "SIM ${s.slot + 1} (${s.carrier.ifBlank { s.display }})" } ?: ""

    /**
     * PhoneAccountHandle-ka lagu garaacayo USSD-ga.
     * operator la buuxiyay → SIM-ka shirkaddaas (haddii la waayo → Exception, si aan SIM khaldan loogu dirin)
     * operator madhan → Settings simIndex (-1 = default)
     */
    @SuppressLint("MissingPermission")
    fun accountFor(ctx: Context, operator: String, simIndex: Int): PhoneAccountHandle? {
        val tm = ctx.getSystemService(TelecomManager::class.java)
        val accounts = try { tm.callCapablePhoneAccounts } catch (e: SecurityException) { emptyList() }
        val all = sims(ctx)

        // SIM gacanta lagu doortay (app-ka / Settings) → had iyo jeer kaas
        val sim: Sim? = if (simIndex >= 0) {
            all.firstOrNull { it.slot == simIndex } ?: throw IllegalStateException("SIM ${simIndex + 1} kuma jiro taleefankan")
        } else if (operator.isNotBlank()) {
            simFor(ctx, operator) ?: throw IllegalStateException(
                "SIM-ka $operator lama helin taleefankan. SIM-yada jira: " +
                    all.joinToString { "SIM ${it.slot + 1}: ${it.carrier.ifBlank { it.display }}" }.ifBlank { "—" })
        } else null
        if (sim == null) return null

        // Isku xir SIM-ka iyo PhoneAccount-ka
        if (Build.VERSION.SDK_INT >= 30) {
            val tel = ctx.getSystemService(TelephonyManager::class.java)
            accounts.firstOrNull { h ->
                try { tel.getSubscriptionId(h) == sim.subId } catch (e: Exception) { false }
            }?.let { return it }
        }
        accounts.firstOrNull { it.id == sim.subId.toString() }?.let { return it }
        // Fallback: tartiibka slot-ka
        val idx = all.indexOf(sim)
        return accounts.getOrNull(idx) ?: throw IllegalStateException("SIM ${sim.slot + 1} (${sim.carrier}) lama garaaci karo")
    }
}
