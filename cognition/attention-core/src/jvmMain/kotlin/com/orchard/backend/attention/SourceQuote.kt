package com.orchard.backend.attention

private val prohibitedActionPrefix = Regex("""\b(?:never|do not|must not|should not|without)\s+$""", RegexOption.IGNORE_CASE)
private val prohibitedAction = Regex("""^(?:never|do not|must not|should not|without)\s+""", RegexOption.IGNORE_CASE)
private val unchangedState = Regex("""^(?:be unchanged|remain unchanged|stay unchanged)\b""", RegexOption.IGNORE_CASE)

fun isSourceNonProductAction(clause: String, action: String): Boolean {
    val offset = uniqueSourceQuoteOffset(clause, action) ?: return false
    return prohibitedActionPrefix.containsMatchIn(clause.substring(0, offset)) ||
        prohibitedAction.containsMatchIn(action) || unchangedState.containsMatchIn(action)
}

/** Preserve unique literal quotes; disambiguate repeated substrings only at token edges. */
fun uniqueSourceQuoteOffset(source: String, quote: String, requireTokenEdges: Boolean = false): Int? {
    if (quote.isBlank() || quote != quote.trim()) return null
    val first = source.indexOf(quote)
    val last = source.lastIndexOf(quote)
    if (first < 0) return null
    if (!requireTokenEdges && first == last) return first

    fun isTokenCharacter(codePoint: Int): Boolean = Character.isLetterOrDigit(codePoint) ||
        codePoint == '_'.code || when (Character.getType(codePoint)) {
            Character.NON_SPACING_MARK.toInt(), Character.COMBINING_SPACING_MARK.toInt(),
            Character.ENCLOSING_MARK.toInt() -> true
            else -> false
        }
    val startsWithToken = isTokenCharacter(quote.codePointAt(0))
    val endsWithToken = isTokenCharacter(quote.codePointBefore(quote.length))
    var match: Int? = null
    var offset = first
    while (offset >= 0) {
        val end = offset + quote.length
        if ((!startsWithToken || offset == 0 || !isTokenCharacter(source.codePointBefore(offset))) &&
            (!endsWithToken || end == source.length || !isTokenCharacter(source.codePointAt(end)))
        ) {
            if (match != null) return null
            match = offset
        }
        offset = source.indexOf(quote, offset + 1)
    }
    return match
}
