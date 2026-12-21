package org.stypox.dicio.skills.fluffychat

import android.content.Context
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import org.dicio.skill.context.SkillContext
import org.dicio.skill.skill.Permission
import org.dicio.skill.skill.Skill
import org.dicio.skill.skill.SkillInfo
import org.stypox.dicio.R
import org.stypox.dicio.sentences.Sentences
import org.stypox.dicio.util.PERMISSION_NOTIFICATION_LISTENER

object FluffyChatInfo : SkillInfo("fluffychat") {
    override fun name(context: Context) = context.getString(R.string.skill_name_fluffychat)
    override fun sentenceExample(context: Context) = context.getString(R.string.skill_sentence_example_fluffychat)

    @Composable
    override fun icon() = rememberVectorPainter(Icons.AutoMirrored.Filled.Chat)

    override val neededPermissions: List<Permission> = listOf(PERMISSION_NOTIFICATION_LISTENER)

    override fun build(ctx: SkillContext): Skill<*>? {
        val data = Sentences.Fluffychat[ctx.sentencesLanguage] ?: return null
        return FluffyChatSkill(FluffyChatInfo, data)
    }
}
