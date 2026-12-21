package org.stypox.dicio.skills.volume

import android.content.Context
import android.media.AudioManager
import android.os.Build
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.core.content.ContextCompat
import org.dicio.skill.context.SkillContext
import org.dicio.skill.skill.Skill
import org.dicio.skill.skill.SkillInfo
import org.dicio.skill.skill.SkillOutput
import org.dicio.skill.standard.StandardRecognizerData
import org.dicio.skill.standard.StandardRecognizerSkill
import org.stypox.dicio.R
import org.stypox.dicio.io.graphical.HeadlineSpeechSkillOutput
import org.stypox.dicio.sentences.Sentences
import org.stypox.dicio.sentences.Sentences.Volume
import org.stypox.dicio.util.getString
import kotlin.math.roundToInt

object VolumeInfo : SkillInfo("volume") {
    override fun name(context: Context) = context.getString(R.string.skill_name_volume)
    override fun sentenceExample(context: Context) = context.getString(R.string.skill_sentence_example_volume)

    @Composable
    override fun icon() = rememberVectorPainter(Icons.AutoMirrored.Filled.VolumeUp)

    override fun build(ctx: SkillContext): Skill<*>? {
        val data = Sentences.Volume[ctx.sentencesLanguage] ?: return null
        return VolumeSkill(VolumeInfo, data)
    }
}

class VolumeSkill(
    correspondingSkillInfo: SkillInfo,
    data: StandardRecognizerData<Volume>,
) : StandardRecognizerSkill<Volume>(correspondingSkillInfo, data) {

    override suspend fun generateOutput(ctx: SkillContext, inputData: Volume): SkillOutput {
        val am = ContextCompat.getSystemService(ctx.android, AudioManager::class.java)
            ?: return VolumeOutput("Audio non disponibile")
        val stream = AudioManager.STREAM_MUSIC

        return when (inputData) {
            is Volume.Up -> {
                am.adjustStreamVolume(stream, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI)
                VolumeOutput(ctx.getString(R.string.skill_volume_up))
            }
            is Volume.Down -> {
                am.adjustStreamVolume(stream, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI)
                VolumeOutput(ctx.getString(R.string.skill_volume_down))
            }
            is Volume.Mute -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    am.adjustStreamVolume(stream, AudioManager.ADJUST_MUTE, AudioManager.FLAG_SHOW_UI)
                } else {
                    am.setStreamVolume(stream, 0, AudioManager.FLAG_SHOW_UI)
                }
                VolumeOutput(ctx.getString(R.string.skill_volume_muted))
            }
            is Volume.Unmute -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    am.adjustStreamVolume(stream, AudioManager.ADJUST_UNMUTE, AudioManager.FLAG_SHOW_UI)
                }
                VolumeOutput(ctx.getString(R.string.skill_volume_unmuted))
            }
            is Volume.Set -> {
                val pct = parsePercentage(ctx, inputData.level)
                    ?: return VolumeOutput(ctx.getString(R.string.skill_volume_invalid))
                val maxVol = am.getStreamMaxVolume(stream).coerceAtLeast(1)
                val target = ((pct / 100.0) * maxVol).roundToInt().coerceIn(0, maxVol)
                am.setStreamVolume(stream, target, AudioManager.FLAG_SHOW_UI)
                VolumeOutput(ctx.getString(R.string.skill_volume_set, pct))
            }
        }
    }

    companion object {
        fun parsePercentage(ctx: SkillContext, raw: String?): Int? {
            val cleaned = raw?.trim()?.lowercase()?.replace("%", "")?.trim().orEmpty()
            if (cleaned.isEmpty()) return null
            if (cleaned == "massimo" || cleaned == "max") return 100
            if (cleaned == "minimo" || cleaned == "min" || cleaned == "zero") return 0
            if (cleaned == "metà" || cleaned == "meta" || cleaned == "half") return 50
            cleaned.toIntOrNull()?.let { if (it in 0..100) return it }
            val num = try {
                ctx.parserFormatter
                    ?.extractNumber(cleaned)
                    ?.parseMixedWithText()
                    ?.filterIsInstance<org.dicio.numbers.unit.Number>()
                    ?.firstOrNull()
            } catch (_: Throwable) {
                null
            }
            val value = num?.takeIf { it.isInteger }?.integerValue()?.toInt()
            return value?.takeIf { it in 0..100 }
        }
    }
}

private data class VolumeOutput(private val text: String) : HeadlineSpeechSkillOutput {
    override fun getSpeechOutput(ctx: SkillContext): String = text
}
