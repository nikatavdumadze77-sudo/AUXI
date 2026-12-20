package com.auxi.app

/**
 * Validates and normalizes user-defined public display names.
 * Rules:
 * - Max 15 non-whitespace Unicode characters (code points).
 * - Spaces do not count toward the 15-character limit.
 * - Trim leading/trailing whitespace and collapse consecutive spaces into one.
 * - Strip control characters.
 * - Max total normalized length of 29 characters.
 * - Empty result is invalid.
 */
object DisplayNameValidator {
    const val MAX_NON_WHITESPACE_CHARS = 15
    const val MAX_TOTAL_LENGTH = 29

    data class ValidationResult(
        val normalized: String,
        val nonWhitespaceCount: Int,
        val isValid: Boolean,
        val error: String? = null
    )

    fun normalize(raw: String): String {
        val noControls = buildString(raw.length) {
            for (ch in raw) {
                when {
                    ch.isISOControl() -> if (ch == '\n' || ch == '\r' || ch == '\t') append(' ')
                    else -> append(ch)
                }
            }
        }
        return noControls
            .trim()
            .replace(Regex("\\s+"), " ")
            .take(MAX_TOTAL_LENGTH)
    }

    fun countNonWhitespaceCodePoints(text: String): Int {
        var count = 0
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            if (!Character.isWhitespace(cp)) count++
            i += Character.charCount(cp)
        }
        return count
    }

    fun validate(raw: String): ValidationResult {
        val normalized = normalize(raw)
        val nonWs = countNonWhitespaceCodePoints(normalized)
        return when {
            normalized.isEmpty() || nonWs == 0 ->
                ValidationResult(normalized, 0, false, "Enter a display name.")
            nonWs > MAX_NON_WHITESPACE_CHARS ->
                ValidationResult(normalized, nonWs, false, "Max $MAX_NON_WHITESPACE_CHARS non-space characters.")
            normalized.length > MAX_TOTAL_LENGTH ->
                ValidationResult(normalized, nonWs, false, "Name is too long.")
            else ->
                ValidationResult(normalized, nonWs, true, null)
        }
    }

    /** Filters live input while preserving a single space between words and rejecting excess characters. */
    fun sanitizeForInput(raw: String): String {
        val cleaned = buildString(raw.length) {
            var lastWasSpace = false
            var nonWs = 0
            var i = 0
            while (i < raw.length && length < MAX_TOTAL_LENGTH) {
                val cp = raw.codePointAt(i)
                val step = Character.charCount(cp)
                if (Character.isISOControl(cp)) {
                    i += step
                    continue
                }
                if (Character.isWhitespace(cp)) {
                    if (length > 0 && !lastWasSpace) {
                        append(' ')
                        lastWasSpace = true
                    }
                } else {
                    if (nonWs < MAX_NON_WHITESPACE_CHARS) {
                        appendCodePoint(cp)
                        nonWs++
                        lastWasSpace = false
                    }
                }
                i += step
            }
        }
        return cleaned
    }
}
