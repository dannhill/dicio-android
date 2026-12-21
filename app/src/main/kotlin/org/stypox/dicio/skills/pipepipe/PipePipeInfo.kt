package org.stypox.dicio.skills.pipepipe

import android.content.Context
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import org.dicio.skill.context.SkillContext
import org.dicio.skill.skill.Skill
import org.dicio.skill.skill.SkillInfo
import org.stypox.dicio.R
import org.stypox.dicio.sentences.Sentences
import org.stypox.dicio.skills.media.MediaSessionHelper

object PipePipeInfo : SkillInfo("pipepipe") {
    @Volatile
    var mediaSessionHelper: MediaSessionHelper? = null

    override fun name(context: Context) =
        context.getString(R.string.skill_name_pipepipe)

    override fun sentenceExample(context: Context) =
        context.getString(R.string.skill_sentence_example_pipepipe)

    @Composable
    override fun icon() =
        rememberVectorPainter(Icons.Default.VideoLibrary)

    override fun build(ctx: SkillContext): Skill<*>? {
        val data = Sentences.Pipepipe[ctx.sentencesLanguage] ?: return null
        return PipePipeSkill(PipePipeInfo, data, mediaSessionHelper)
    }
}
