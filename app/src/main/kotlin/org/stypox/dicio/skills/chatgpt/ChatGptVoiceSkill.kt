package org.stypox.dicio.skills.chatgpt

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import org.dicio.skill.context.SkillContext
import org.dicio.skill.skill.Skill
import org.dicio.skill.skill.SkillInfo
import org.dicio.skill.skill.SkillOutput
import org.dicio.skill.standard.StandardRecognizerData
import org.dicio.skill.standard.StandardRecognizerSkill
import org.stypox.dicio.R
import org.stypox.dicio.io.graphical.Body
import org.stypox.dicio.io.graphical.Headline
import org.stypox.dicio.io.graphical.HeadlineSpeechSkillOutput
import org.stypox.dicio.sentences.Sentences
import org.stypox.dicio.sentences.Sentences.Chatgpt
import org.stypox.dicio.util.ShareUtils

object ChatGptVoiceInfo : SkillInfo("chatgpt") {
    @Volatile
    var onReleaseMic: (() -> Unit)? = null

    override fun name(context: Context) = context.getString(R.string.skill_name_chatgpt)
    override fun sentenceExample(context: Context) = context.getString(R.string.skill_sentence_example_chatgpt)

    @Composable
    override fun icon() = rememberVectorPainter(Icons.Default.RecordVoiceOver)

    override fun build(ctx: SkillContext): Skill<*>? {
        val data = Sentences.Chatgpt[ctx.sentencesLanguage] ?: return null
        return ChatGptVoiceSkill(ChatGptVoiceInfo, data, onReleaseMic)
    }
}

class ChatGptVoiceSkill(
    correspondingSkillInfo: SkillInfo,
    data: StandardRecognizerData<Chatgpt>,
    private val onReleaseMic: (() -> Unit)? = null,
) : StandardRecognizerSkill<Chatgpt>(correspondingSkillInfo, data) {

    override suspend fun generateOutput(ctx: SkillContext, inputData: Chatgpt): SkillOutput {
        // Release Dicio's mic immediately so ChatGPT Voice Mode gets clean audio capture
        onReleaseMic?.invoke()
        val result = ChatGptVoiceLauncher.launch(ctx.android)
        return ChatGptVoiceOutput(result)
    }
}

data class ChatGptVoiceOutput(private val result: ChatGptLaunchResult) : HeadlineSpeechSkillOutput {
    override fun getSpeechOutput(ctx: SkillContext): String = result.spokenFeedback

    @Composable
    override fun GraphicalOutput(ctx: SkillContext) {
        val snapshot = result.diagnosticSnapshot
        if (snapshot == null) {
            Headline(text = result.spokenFeedback)
        } else {
            val context = LocalContext.current
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Headline(text = result.spokenFeedback)
                Body(text = snapshot)
                TextButton(onClick = { ShareUtils.copyToClipboard(context, snapshot) }) {
                    Text(context.getString(R.string.skill_pipepipe_copy_report))
                }
            }
        }
    }
}
