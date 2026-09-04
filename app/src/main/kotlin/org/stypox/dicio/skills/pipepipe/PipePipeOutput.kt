package org.stypox.dicio.skills.pipepipe

import org.dicio.skill.context.SkillContext
import org.stypox.dicio.R
import org.stypox.dicio.io.graphical.HeadlineSpeechSkillOutput
import org.stypox.dicio.util.getString

sealed interface PipePipeOutput : HeadlineSpeechSkillOutput {

    data class SearchTriggered(val query: String) : PipePipeOutput {
        override fun getSpeechOutput(ctx: SkillContext): String =
            ctx.getString(R.string.skill_pipepipe_searching, query)
    }

    object SubscriptionsOpened : PipePipeOutput {
        override fun getSpeechOutput(ctx: SkillContext): String =
            ctx.getString(R.string.skill_pipepipe_subscriptions_opened)
    }

    object SubscriptionsPlaying : PipePipeOutput {
        override fun getSpeechOutput(ctx: SkillContext): String =
            ctx.getString(R.string.skill_pipepipe_subscriptions_playing)
    }

    object Skipped : PipePipeOutput {
        override fun getSpeechOutput(ctx: SkillContext): String =
            ctx.getString(R.string.skill_pipepipe_skipped)
    }

    object Rewound : PipePipeOutput {
        override fun getSpeechOutput(ctx: SkillContext): String =
            ctx.getString(R.string.skill_pipepipe_rewound)
    }

    object Paused : PipePipeOutput {
        override fun getSpeechOutput(ctx: SkillContext): String =
            ctx.getString(R.string.skill_pipepipe_paused)
    }

    object Resumed : PipePipeOutput {
        override fun getSpeechOutput(ctx: SkillContext): String =
            ctx.getString(R.string.skill_pipepipe_resumed)
    }
}
