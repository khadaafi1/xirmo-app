package so.xirmo.auto

/**
 * Bundles with the same first word ("Bulaal …", "Tanaad …") stay together:
 * groups A→Z, and inside a group the cheapest first.
 * Spelling variants are joined (Intifac / Intifaac, Bulaal / Bulal).
 */
object BundleSort {
    fun family(name: String): String =
        name.trim().split(Regex("\\s+")).firstOrNull().orEmpty().lowercase()
            .replace(Regex("[^\\p{L}\\p{N}]"), "").replace(Regex("(.)\\1+"), "$1")

    /** Display label for a group: the first word as written in the cheapest bundle. */
    fun label(items: List<Xirmo>): String =
        items.minByOrNull { it.price }?.name?.trim()?.split(Regex("\\s+"))?.firstOrNull().orEmpty().uppercase()

    fun <T> sortBy(list: List<T>, name: (T) -> String, price: (T) -> Double): List<T> =
        list.groupBy { family(name(it)) }.entries
            .sortedBy { it.key }
            .flatMap { e -> e.value.sortedWith(compareBy({ price(it) }, { name(it).lowercase() })) }

    fun sort(list: List<Xirmo>, price: (Xirmo) -> Double = { it.price }): List<Xirmo> = sortBy(list, { it.name }, price)

    /** Operator by operator (keeps the operator order), each one grouped by name. */
    fun sortPerOperator(list: List<Xirmo>): List<Xirmo> =
        list.groupBy { it.operator }.values.flatMap { sort(it) }
}
