package org.stypox.dicio.skills.pipepipe

import android.content.ComponentName
import android.content.Intent
import android.media.AudioManager
import android.view.KeyEvent
import androidx.core.content.ContextCompat.getSystemService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.dicio.skill.context.SkillContext
import org.dicio.skill.skill.SkillInfo
import org.dicio.skill.skill.SkillOutput
import org.dicio.skill.standard.StandardRecognizerData
import org.dicio.skill.standard.StandardRecognizerSkill
import org.stypox.dicio.accessibility.DicioAccessibilityService
import org.stypox.dicio.sentences.Sentences.Pipepipe

class PipePipeSkill(
    correspondingSkillInfo: SkillInfo,
    data: StandardRecognizerData<Pipepipe>
) : StandardRecognizerSkill<Pipepipe>(correspondingSkillInfo, data) {

    override suspend fun generateOutput(ctx: SkillContext, inputData: Pipepipe): SkillOutput {
        val audioManager = getSystemService(ctx.android, AudioManager::class.java)

        return when (inputData) {
            is Pipepipe.Search -> {
                val query = inputData.query?.trim().orEmpty()
                val intent = Intent().apply {
                    component = ComponentName(
                        PACKAGE_NAME,
                        MAIN_ACTIVITY
                    )
                    action = Intent.ACTION_MAIN
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK
                    putExtra("key_open_search", true)
                    putExtra("key_search_string", query)
                }
                ctx.android.startActivity(intent)
                PipePipeOutput.SearchTriggered(query)
            }

            is Pipepipe.OpenSubscriptions -> {
                val launchIntent = ctx.android.packageManager.getLaunchIntentForPackage(PACKAGE_NAME)
                    ?: Intent().apply {
                        component = ComponentName(PACKAGE_NAME, MAIN_ACTIVITY)
                        action = Intent.ACTION_MAIN
                    }
                launchIntent.flags = Intent.FLAG_ACTIVITY_NEW_TASK
                ctx.android.startActivity(launchIntent)

                val accessibilityService = DicioAccessibilityService.instance
                if (accessibilityService != null) {
                    CoroutineScope(Dispatchers.Default).launch {
                        accessibilityService.clickSubscriptionsTab()
                    }
                }
                PipePipeOutput.SubscriptionsOpened
            }

            is Pipepipe.PlaySubscriptions -> {
                val launchIntent = ctx.android.packageManager.getLaunchIntentForPackage(PACKAGE_NAME)
                    ?: Intent().apply {
                        component = ComponentName(PACKAGE_NAME, MAIN_ACTIVITY)
                        action = Intent.ACTION_MAIN
                    }
                launchIntent.flags = Intent.FLAG_ACTIVITY_NEW_TASK
                ctx.android.startActivity(launchIntent)

                val accessibilityService = DicioAccessibilityService.instance
                if (accessibilityService != null) {
                    CoroutineScope(Dispatchers.Default).launch {
                        accessibilityService.clickPlayAllSubscriptions()
                    }
                }
                PipePipeOutput.SubscriptionsPlaying
            }

            is Pipepipe.Skip -> {
                audioManager?.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_NEXT))
                audioManager?.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_NEXT))
                PipePipeOutput.Skipped
            }

            is Pipepipe.Rewind -> {
                audioManager?.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_REWIND))
                audioManager?.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_REWIND))
                PipePipeOutput.Rewound
            }

            is Pipepipe.Pause -> {
                audioManager?.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PAUSE))
                audioManager?.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_PAUSE))
                PipePipeOutput.Paused
            }

            is Pipepipe.Resume -> {
                audioManager?.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PLAY))
                audioManager?.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_PLAY))
                PipePipeOutput.Resumed
            }
        }
    }

    companion object {
        const val PACKAGE_NAME = "InfinityLoop1309.NewPipeEnhanced"
        const val MAIN_ACTIVITY = "org.schabi.newpipe.MainActivity"
    }
}
