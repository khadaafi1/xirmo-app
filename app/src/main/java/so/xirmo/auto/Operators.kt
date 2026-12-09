package so.xirmo.auto

/**
 * Shirkadaha isgaarsiinta Soomaaliya iyo prefix-yadooda (number 9 lambar ah: 61xxxxxxx).
 * Liiska waxaa laga helaa portal-ka (superadmin → Settings); kan hoose waa default (ITU/NCA).
 */
object Operators {
    const val DEFAULT = "Hormuud:61,68,77;Somtel:62,65,66,76;Telesom:63,67,73;Golis:60,70,72,90;Amtel:71,75;SomLink:64,74;NationLink:69"

    data class Op(val name: String, val prefixes: List<String>, val sim: List<String> = emptyList())

    fun list(prefs: Prefs): List<Op> = prefs.operators.ifBlank { DEFAULT }.split(";").mapNotNull { part ->
        val bits = part.split(":")
        val name = bits.getOrNull(0)?.trim().orEmpty()
        if (name.isBlank()) null
        else Op(name, bits.getOrNull(1).orEmpty().split(",").map { it.trim() }.filter { it.isNotEmpty() },
            bits.getOrNull(2).orEmpty().split("|").map { it.trim() }.filter { it.length >= 2 })
    }

    /**
     * Names a SIM of this operator may show on the phone: the name, its first word ("Durdur Telecom" → "Durdur")
     * and the SIM names set in the portal (Settings → Telecom companies).
     */
    fun simNames(prefs: Prefs, operator: String): List<String> {
        val op = list(prefs).firstOrNull { it.name.equals(operator, ignoreCase = true) }
        val first = operator.trim().split(" ").firstOrNull().orEmpty()
        return (listOf(operator.trim()) + (if (first.length >= 4) listOf(first) else emptyList()) + (op?.sim ?: emptyList()))
            .filter { it.isNotBlank() }.distinctBy { it.lowercase() }
    }

    /** Number → magaca shirkadda (null haddii aan la garanayn). */
    fun of(prefs: Prefs, phone: String): String? {
        val d = phone.filter { it.isDigit() }.let { if (it.length > 9) it.takeLast(9) else it }
        if (d.length < 9) return null
        return list(prefs).firstOrNull { op -> op.prefixes.any { d.startsWith(it) } }?.name
    }

    fun same(a: String?, b: String?) = a != null && b != null && a.equals(b, ignoreCase = true)
}
