package org.stypox.dicio.skills.driving

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DirectionsCar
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
import org.stypox.dicio.io.graphical.HeadlineSpeechSkillOutput
import org.stypox.dicio.sentences.Sentences
import org.stypox.dicio.sentences.Sentences.Driving
import org.stypox.dicio.util.getString

object DrivingInfo : SkillInfo("driving") {
    @Volatile
    var notesRepository: DrivingNotesRepository? = null
    @Volatile
    var adaptiveVoiceMemory: AdaptiveVoiceMemory? = null
    @Volatile
    var onOpenDrivingHud: (() -> Unit)? = null

    override fun name(context: Context) = context.getString(R.string.skill_name_driving)
    override fun sentenceExample(context: Context) = context.getString(R.string.skill_sentence_example_driving)

    @Composable
    override fun icon() = rememberVectorPainter(Icons.Default.DirectionsCar)

    override fun build(ctx: SkillContext): Skill<*>? {
        val data = Sentences.Driving[ctx.sentencesLanguage] ?: return null
        return DrivingSkill(DrivingInfo, data, notesRepository, adaptiveVoiceMemory, onOpenDrivingHud)
    }
}

class DrivingSkill(
    correspondingSkillInfo: SkillInfo,
    data: StandardRecognizerData<Driving>,
    private val notesRepository: DrivingNotesRepository? = null,
    private val adaptiveVoiceMemory: AdaptiveVoiceMemory? = null,
    private val onOpenDrivingHud: (() -> Unit)? = null,
) : StandardRecognizerSkill<Driving>(correspondingSkillInfo, data) {

    override suspend fun generateOutput(ctx: SkillContext, inputData: Driving): SkillOutput {
        return when (inputData) {
            is Driving.Battery -> {
                val batteryIntent = ctx.android.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
                val level = batteryIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
                val scale = batteryIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
                val status = batteryIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
                val pct = if (level >= 0 && scale > 0) (level * 100) / scale else 0
                val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                    status == BatteryManager.BATTERY_STATUS_FULL
                val text = if (charging) {
                    ctx.getString(R.string.skill_driving_battery_charging, pct)
                } else {
                    ctx.getString(R.string.skill_driving_battery, pct)
                }
                DrivingOutput(text)
            }

            is Driving.AddNote -> {
                val text = inputData.text?.trim().orEmpty()
                if (text.isEmpty()) return DrivingOutput(ctx.getString(R.string.skill_driving_no_notes))
                notesRepository?.addNote(text)
                DrivingOutput(ctx.getString(R.string.skill_driving_note_saved, text))
            }

            is Driving.ReadNotes -> {
                val notes = notesRepository?.getNotes().orEmpty()
                if (notes.isEmpty()) {
                    DrivingOutput(ctx.getString(R.string.skill_driving_no_notes))
                } else {
                    val summary = notes.take(5).mapIndexed { idx, n -> "${idx + 1}: ${n.text}" }
                        .joinToString(". ")
                    DrivingOutput(summary)
                }
            }

            is Driving.ClearNotes -> {
                notesRepository?.clearNotes()
                DrivingOutput(ctx.getString(R.string.skill_driving_notes_cleared))
            }

            is Driving.TeachAlias -> {
                val spoken = inputData.spoken?.trim().orEmpty()
                val intended = inputData.intended?.trim().orEmpty()
                if (spoken.isEmpty() || intended.isEmpty()) {
                    DrivingOutput(ctx.getString(R.string.skill_driving_alias_failed))
                } else {
                    val saved = adaptiveVoiceMemory?.addAlias(spoken, intended) == true
                    if (saved) {
                        DrivingOutput(ctx.getString(R.string.skill_driving_alias_saved, spoken, intended))
                    } else {
                        DrivingOutput(ctx.getString(R.string.skill_driving_alias_failed))
                    }
                }
            }

            is Driving.OpenDrivingMode -> {
                onOpenDrivingHud?.invoke()
                DrivingOutput(ctx.getString(R.string.skill_driving_opening_hud))
            }
        }
    }
}

private data class DrivingOutput(private val text: String) : HeadlineSpeechSkillOutput {
    override fun getSpeechOutput(ctx: SkillContext): String = text
}
