package org.stypox.dicio.skills.pipepipe

/**
 * Parses Italian/English spoken playback speed expressions into a safe float multiplier in [0.5, 2.5].
 * Supports decimals (`"1.5"`, `"1,25"`), spoken Italian (`"uno e mezzo"`, `"due"`, `"normale"`,
 * `"velocità uno e venticinque"`), and relative step keywords (`"più veloce"`, `"più lento"`).
 */
object PipePipeSpeedParser {
    const val MIN_SPEED = 0.5f
    const val MAX_SPEED = 2.5f

    sealed interface ParsedSpeed {
        data class Absolute(val speed: Float) : ParsedSpeed
        data class RelativeDelta(val delta: Float) : ParsedSpeed
    }

    private val DECIMAL_REGEX = Regex("(\\d+(?:[.,]\\d+)?)")

    fun parse(rawInput: String?): ParsedSpeed? {
        val text = rawInput?.trim()?.lowercase()?.replace(Regex("\\s+"), " ").orEmpty()
        if (text.isEmpty()) return null

        // Relative adjustments
        if (text.contains("più veloce") || text.contains("accelera") || text.contains("faster") || text.contains("speed up")) {
            return ParsedSpeed.RelativeDelta(0.25f)
        }
        if (text.contains("più lento") || text.contains("rallenta") || text.contains("slower") || text.contains("slow down")) {
            return ParsedSpeed.RelativeDelta(-0.25f)
        }

        // Named speeds
        if (text.contains("normal") || text.contains("standard") || text.contains("default")) {
            return ParsedSpeed.Absolute(1.0f)
        }
        if (text.contains("doppia") || text.contains("doppio") || text.contains("double")) {
            return ParsedSpeed.Absolute(2.0f)
        }
        if (text.contains("mezza") || text.contains("dimezza") || text.contains("half")) {
            return ParsedSpeed.Absolute(0.5f)
        }

        // Spoken Italian compound forms before simple digits
        val spokenMap = listOf(
            listOf("due e mezzo", "due punto cinque", "two point five", "two and a half") to 2.5f,
            listOf("due e venticinque", "two point twenty five") to 2.25f,
            listOf("uno e settantacinque", "one point seventy five", "1 e 75") to 1.75f,
            listOf("uno e mezzo", "1 e mezzo", "one point five", "one and a half", "1 e 5", "1 e 50") to 1.5f,
            listOf("uno e venticinque", "1 e 25", "1 e venticinque", "one point twenty five") to 1.25f,
            listOf("zero sette cinque", "zero e settantacinque", "0 e 75") to 0.75f,
            listOf("zero cinque", "zero e cinque", "zero punto cinque", "0 e 5") to 0.5f,
            listOf("due", "two") to 2.0f,
            listOf("uno", "one") to 1.0f,
        )
        for ((phrases, value) in spokenMap) {
            if (phrases.any { text == it || text.contains(it) }) {
                // Only skip if an explicit decimal like "1.25" is present
                if (!DECIMAL_REGEX.containsMatchIn(text) || text.contains("e ")) {
                    return ParsedSpeed.Absolute(value.coerceIn(MIN_SPEED, MAX_SPEED))
                }
            }
        }

        // Numeric forms ("1.5", "1,25", "2")
        val match = DECIMAL_REGEX.find(text)
        if (match != null) {
            val value = match.groupValues[1].replace(',', '.').toFloatOrNull()
            if (value != null && value in MIN_SPEED..MAX_SPEED) {
                return ParsedSpeed.Absolute(value)
            }
        }

        return null
    }
}
