package so.xirmo.auto

object SomaliPhone {
    const val NATIONAL_DIGITS = 9
    const val HINT = "71XXXXXXX"
    const val ERROR = "Enter a valid 9-digit Somalia number."

    fun normalize(raw: String): String {
        val digits = raw.mapNotNull { it.digitToIntOrNull()?.digitToChar() }.joinToString("")
        return when {
            digits.length == 15 && digits.startsWith("002520") -> digits.drop(6)
            digits.length == 14 && digits.startsWith("00252") -> digits.drop(5)
            digits.length == 13 && digits.startsWith("2520") -> digits.drop(4)
            digits.length == 12 && digits.startsWith("252") -> digits.drop(3)
            digits.length == 10 && digits.startsWith("0") -> digits.drop(1)
            else -> digits
        }
    }

    fun isValid(raw: String): Boolean {
        val digits = normalize(raw)
        return digits.length == NATIONAL_DIGITS && digits.all { it in '0'..'9' }
    }

    fun parseList(raw: String): List<String>? {
        val groups = raw.split(',', ';', '\n', '/').map { it.trim() }.filter { it.isNotEmpty() }
        if (groups.size > 1) {
            val numbers = groups.map(::normalize)
            return numbers.takeIf { it.all(::isValid) }?.distinct()
        }

        normalize(raw).takeIf(::isValid)?.let { return listOf(it) }
        val parts = raw.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (parts.size < 2) return null
        val numbers = parts.map(::normalize)
        return numbers.takeIf { it.all(::isValid) }?.distinct()
    }
}
