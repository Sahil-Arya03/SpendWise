package moneytrack.engine

/** Produces the only version of an alert's text that may be saved. */
internal object Masker {
    private val link = Regex("(?:https?://|www\\.)([^\\s/?]+)[^\\s]*", RegexOption.IGNORE_CASE)
    private val code = Regex("(?i)\\b(otp|pin|cvv|password|code)\\b([^0-9]{0,20})[0-9]{3,8}\\b")
    /** Card-style groups or any long run of digits, with optional spaces or hyphens inside. */
    private val longNumber = Regex("(?<![0-9])[0-9](?:[ -]?[0-9]){5,}(?![0-9])")
    private val partMasked = Regex("([xX*\\u2022]+)([0-9]{5,})")
    private val amountBefore = Regex("(?i)(?:rs\\.?|inr|₹|\\bby|\\bfor|\\bwith)\\s*$")

    fun mask(text: String, keepReference: String?): String {
        var s = link.replace(text) { "[link to ${it.groupValues[1]}]" }
        s = code.replace(s) { "${it.groupValues[1]}${it.groupValues[2]}****" }
        s = partMasked.replace(s) { "XX" + it.groupValues[2].takeLast(4) }
        return longNumber.replace(s) { m ->
            val digits = m.value.filter { it.isDigit() }
            val before = s.substring(0, m.range.first)
            val after = s.substring(m.range.last + 1)
            val isAmount = amountBefore.containsMatchIn(before) && digits.length <= 8 && m.value == digits
            when {
                keepReference != null && partOf(s, m.range, keepReference) -> m.value
                isAmount || Regex("^\\.[0-9]{1,2}\\b").containsMatchIn(after) && digits.length <= 8 -> m.value
                Text.date(m.value) != null && m.value.contains('-') && digits.length <= 8 -> m.value
                else -> "XX" + digits.takeLast(4)
            }
        }
    }

    private fun partOf(s: String, range: IntRange, reference: String): Boolean {
        val at = s.indexOf(reference)
        return at >= 0 && range.first >= at && range.last < at + reference.length
    }
}
