package org.stypox.dicio.skills.navigation

import org.dicio.numbers.unit.Number
import org.dicio.skill.context.SkillContext
import org.dicio.skill.skill.SkillInfo
import org.dicio.skill.skill.SkillOutput
import org.dicio.skill.standard.StandardRecognizerData
import org.dicio.skill.standard.StandardRecognizerSkill
import org.stypox.dicio.R
import org.stypox.dicio.io.adaptive.AdaptiveVoiceMemory
import org.stypox.dicio.sentences.Sentences.Navigation
import org.stypox.dicio.util.getString

class NavigationSkill(
    correspondingSkillInfo: SkillInfo,
    data: StandardRecognizerData<Navigation>,
    private val savedPlacesRepository: SavedPlacesRepository? = null,
    private val adaptiveVoiceMemory: AdaptiveVoiceMemory? = null,
) : StandardRecognizerSkill<Navigation>(correspondingSkillInfo, data) {

    override suspend fun generateOutput(ctx: SkillContext, inputData: Navigation): SkillOutput {
        return when (inputData) {
            is Navigation.Query -> {
                val raw = inputData.where ?: return NavigationOutput(null)
                val clean = normalizePlace(ctx, raw)
                val aliasMatch = savedPlacesRepository?.resolve(clean)
                val destination = aliasMatch?.second ?: clean
                val spokenLabel = aliasMatch?.first ?: clean
                val uri = NavigationIntentBuilder.buildMapsNavigationUri(destination, avoidTolls = false)
                NavigationIntentBuilder.launchMapsOrFallback(ctx.android, uri, destination)
                NavigationOutput(spokenLabel)
            }
        }
    }

    private fun normalizePlace(ctx: SkillContext, placeToNavigate: String): String {
        val npf = ctx.parserFormatter ?: return placeToNavigate.trim { it <= ' ' }
        val strNums: List<Any> = npf
            .extractNumber(placeToNavigate)
            .preferOrdinal(true)
            .parseMixedWithText()
            .flatMap { item ->
                if (item is String) {
                    splitWordsAndKeepInBetween.findAll(item).map { it.value }
                } else {
                    sequenceOf(item)
                }
            }

        val sb = StringBuilder()
        for (i in strNums.indices) {
            val curr = strNums[i]
            if (curr is String) {
                if (i in 1..<(strNums.size - 1) &&
                    isSingleDigit(strNums[i - 1]) &&
                    curr.isBlank() &&
                    isSingleDigit(strNums[i + 1])
                ) {
                    continue
                }
                sb.append(curr)
            } else if (curr is Number) {
                if (curr.isInteger) {
                    sb.append(curr.integerValue())
                } else {
                    sb.append(curr.decimalValue())
                }
            }
        }
        return sb.toString().trim { it <= ' ' }
    }

    companion object {
        val splitWordsAndKeepInBetween = Regex("""\p{L}+|[^\p{L}]""")

        fun isSingleDigit(strOrNum: Any): Boolean = when (strOrNum) {
            is String -> strOrNum.length <= 1
            is Number -> strOrNum.isInteger && strOrNum.integerValue() in 0..<10
            else -> false
        }
    }
}
