package org.stypox.dicio.skills.navigation

import android.content.Context
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.AltRoute
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import org.dicio.skill.context.SkillContext
import org.dicio.skill.skill.Skill
import org.dicio.skill.skill.SkillInfo
import org.dicio.skill.skill.SkillOutput
import org.dicio.skill.standard.StandardRecognizerData
import org.dicio.skill.standard.StandardRecognizerSkill
import org.stypox.dicio.R
import org.stypox.dicio.io.adaptive.AdaptiveVoiceMemory
import org.stypox.dicio.sentences.Sentences
import org.stypox.dicio.sentences.Sentences.MapsDriving
import org.stypox.dicio.util.getString

object MapsDrivingInfo : SkillInfo("maps_driving") {
    @Volatile
    var savedPlacesRepository: SavedPlacesRepository? = null
    @Volatile
    var adaptiveVoiceMemory: AdaptiveVoiceMemory? = null

    override fun name(context: Context) = context.getString(R.string.skill_name_navigation)
    override fun sentenceExample(context: Context) = context.getString(R.string.skill_sentence_example_navigation)

    @Composable
    override fun icon() = rememberVectorPainter(Icons.AutoMirrored.Filled.AltRoute)

    override fun build(ctx: SkillContext): Skill<*>? {
        val data = Sentences.MapsDriving[ctx.sentencesLanguage] ?: return null
        return MapsDrivingSkill(MapsDrivingInfo, data, savedPlacesRepository, adaptiveVoiceMemory)
    }
}

class MapsDrivingSkill(
    correspondingSkillInfo: SkillInfo,
    data: StandardRecognizerData<MapsDriving>,
    private val savedPlacesRepository: SavedPlacesRepository? = null,
    private val adaptiveVoiceMemory: AdaptiveVoiceMemory? = null,
) : StandardRecognizerSkill<MapsDriving>(correspondingSkillInfo, data) {

    override suspend fun generateOutput(ctx: SkillContext, inputData: MapsDriving): SkillOutput {
        return when (inputData) {
            is MapsDriving.AvoidTolls -> {
                val raw = inputData.where?.trim().orEmpty()
                if (raw.isEmpty()) return NavigationOutput(null)
                val aliasMatch = savedPlacesRepository?.resolve(raw)
                val destination = aliasMatch?.second ?: raw
                val spokenLabel = aliasMatch?.first ?: raw
                val uri = NavigationIntentBuilder.buildMapsNavigationUri(destination, avoidTolls = true)
                NavigationIntentBuilder.launchMapsOrFallback(ctx.android, uri, destination)
                NavigationOutput(
                    where = spokenLabel,
                    customSpeech = ctx.getString(R.string.skill_navigation_avoid_tolls, spokenLabel),
                )
            }

            is MapsDriving.SearchNearby -> {
                val what = inputData.what?.trim().orEmpty()
                if (what.isBlank()) return NavigationOutput(null)
                val uri = NavigationIntentBuilder.buildGeoSearchUri(what)
                NavigationIntentBuilder.launchMapsOrFallback(ctx.android, uri, what)
                NavigationOutput(
                    where = what,
                    customSpeech = ctx.getString(R.string.skill_navigation_searching_nearby, what),
                )
            }

            is MapsDriving.SavePlace -> {
                val alias = inputData.alias?.trim().orEmpty()
                val address = inputData.address?.trim().orEmpty()
                if (alias.isBlank() || address.isBlank()) return NavigationOutput(null)
                val saved = savedPlacesRepository?.savePlace(alias, address) == true
                if (saved) {
                    adaptiveVoiceMemory?.recordPlaceAlias(alias)
                    NavigationOutput(
                        where = alias,
                        customSpeech = ctx.getString(R.string.skill_navigation_place_saved, alias, address),
                    )
                } else {
                    NavigationOutput(null)
                }
            }
        }
    }
}
