package org.stypox.dicio.skills

import android.content.Context
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import io.kotest.matchers.types.shouldBeInstanceOf
import org.dicio.numbers.ParserFormatter
import org.dicio.skill.context.SkillContext
import org.dicio.skill.context.SpeechOutputDevice
import org.dicio.skill.skill.SkillOutput
import org.dicio.skill.standard.util.MatchHelper
import org.stypox.dicio.eval.SkillRanker
import org.stypox.dicio.mocked
import org.stypox.dicio.sentences.Sentences
import org.stypox.dicio.skills.chatgpt.ChatGptVoiceInfo
import org.stypox.dicio.skills.chatgpt.ChatGptVoiceSkill
import org.stypox.dicio.skills.driving.DrivingInfo
import org.stypox.dicio.skills.driving.DrivingSkill
import org.stypox.dicio.skills.fallback.text.TextFallbackSkill
import org.stypox.dicio.skills.fallback.text.TextFallbackInfo
import org.stypox.dicio.skills.fluffychat.FluffyChatInfo
import org.stypox.dicio.skills.fluffychat.FluffyChatSkill
import org.stypox.dicio.skills.navigation.MapsDrivingInfo
import org.stypox.dicio.skills.navigation.MapsDrivingSkill
import org.stypox.dicio.skills.navigation.NavigationInfo
import org.stypox.dicio.skills.navigation.NavigationIntentBuilder
import org.stypox.dicio.skills.navigation.NavigationSkill
import org.stypox.dicio.skills.notify.NotificationActionClassifier
import org.stypox.dicio.skills.notify.NotificationTextSanitizer
import org.stypox.dicio.skills.pipepipe.PipePipeInfo
import org.stypox.dicio.skills.pipepipe.PipePipeSkill
import org.stypox.dicio.skills.screen.ScreenControlInfo
import org.stypox.dicio.skills.screen.ScreenControlSkill
import org.stypox.dicio.skills.volume.VolumeInfo
import org.stypox.dicio.skills.volume.VolumeSkill
import java.util.Locale

class NewDrivingSkillsTest : StringSpec({
    val itLocale = Locale.ITALIAN
    val pf = ParserFormatter(itLocale)

    fun ctx(input: String, lang: String = "it"): SkillContext = object : SkillContext {
        override val android: Context get() = mocked()
        override val locale: Locale get() = if (lang == "it") itLocale else Locale.ENGLISH
        override val sentencesLanguage: String get() = lang
        override val parserFormatter: ParserFormatter get() = if (lang == "it") pf else ParserFormatter(Locale.ENGLISH)
        override val speechOutputDevice: SpeechOutputDevice get() = mocked()
        override val previousOutput: SkillOutput? get() = null
        override val standardMatchHelper: MatchHelper = MatchHelper(parserFormatter, input)
    }

    val pipePipe = PipePipeSkill(PipePipeInfo, Sentences.Pipepipe["it"]!!)
    val fluffy = FluffyChatSkill(FluffyChatInfo, Sentences.Fluffychat["it"]!!)
    val chatgpt = ChatGptVoiceSkill(ChatGptVoiceInfo, Sentences.Chatgpt["it"]!!)
    val nav = NavigationSkill(NavigationInfo, Sentences.Navigation["it"]!!)
    val mapsDriving = MapsDrivingSkill(MapsDrivingInfo, Sentences.MapsDriving["it"]!!)
    val volume = VolumeSkill(VolumeInfo, Sentences.Volume["it"]!!)
    val driving = DrivingSkill(DrivingInfo, Sentences.Driving["it"]!!)
    val screen = ScreenControlSkill(ScreenControlInfo, Sentences.Screen["it"]!!)
    val ranker = SkillRanker(
        defaultSkillBatch = listOf(pipePipe, fluffy, chatgpt, nav, mapsDriving, volume, driving, screen),
        fallbackSkill = TextFallbackSkill(TextFallbackInfo),
    )

    "fluffychat Italian sentences parse accurately" {
        fluffy.score(ctx("leggi i nuovi messaggi su fluffychat"), "leggi i nuovi messaggi su fluffychat")
            .second.shouldBeInstanceOf<Sentences.Fluffychat.ReadUnread>()
        fluffy.score(ctx("riproduci il messaggio vocale su fluffychat"), "riproduci il messaggio vocale su fluffychat")
            .second.shouldBeInstanceOf<Sentences.Fluffychat.PlayVoice>()
        val from = fluffy.score(ctx("ascolta il vocale di Marco su fluffychat"), "ascolta il vocale di Marco su fluffychat").second
        from.shouldBeInstanceOf<Sentences.Fluffychat.PlayVoiceFrom>()
        from.sender?.trim() shouldBe "Marco"
        val reply = fluffy.score(ctx("rispondi a Marco su fluffychat arrivo tra cinque minuti"), "rispondi a Marco su fluffychat arrivo tra cinque minuti").second
        reply.shouldBeInstanceOf<Sentences.Fluffychat.Reply>()
        reply.sender?.trim() shouldBe "Marco"
        reply.message?.trim() shouldBe "arrivo tra cinque minuti"
    }

    "chatgpt voice Italian and English sentences parse accurately" {
        chatgpt.score(ctx("apri chatgpt vocale"), "apri chatgpt vocale")
            .second.shouldBeInstanceOf<Sentences.Chatgpt.StartVoice>()
        chatgpt.score(ctx("chiama chatgpt"), "chiama chatgpt")
            .second.shouldBeInstanceOf<Sentences.Chatgpt.StartVoice>()
        val enSkill = ChatGptVoiceSkill(ChatGptVoiceInfo, Sentences.Chatgpt["en"]!!)
        enSkill.score(ctx("start a voice call with chatgpt", "en"), "start a voice call with chatgpt")
            .second.shouldBeInstanceOf<Sentences.Chatgpt.StartVoice>()
    }

    "navigation Italian extensions and URI builder work properly" {
        val avoid = mapsDriving.score(ctx("portami a Milano senza pedaggi"), "portami a Milano senza pedaggi").second
        avoid.shouldBeInstanceOf<Sentences.MapsDriving.AvoidTolls>()
        avoid.where?.trim() shouldBe "Milano"

        val nearby = mapsDriving.score(ctx("trova un benzinaio vicino"), "trova un benzinaio vicino").second
        nearby.shouldBeInstanceOf<Sentences.MapsDriving.SearchNearby>()
        nearby.what?.trim() shouldBe "benzinaio"

        val save = mapsDriving.score(ctx("salva casa come Via Roma 10 Milano"), "salva casa come Via Roma 10 Milano").second
        save.shouldBeInstanceOf<Sentences.MapsDriving.SavePlace>()
        save.alias?.trim() shouldBe "casa"
        save.address?.trim() shouldBe "Via Roma 10 Milano"

        NavigationIntentBuilder.buildMapsNavigationUri("Via Roma 10, Milano", avoidTolls = false) shouldBe
            "google.navigation:q=Via+Roma+10%2C+Milano&mode=d"
        NavigationIntentBuilder.buildMapsNavigationUri("Milano", avoidTolls = true) shouldBe
            "google.navigation:q=Milano&mode=d&avoid=t"
        NavigationIntentBuilder.buildGeoSearchUri("benzinaio") shouldBe "geo:0,0?q=benzinaio"
    }

    "volume, driving and screen skills parse correctly" {
        volume.score(ctx("alza il volume"), "alza il volume").second.shouldBeInstanceOf<Sentences.Volume.Up>()
        volume.score(ctx("volume al 60 per cento"), "volume al 60 per cento").second.shouldBeInstanceOf<Sentences.Volume.Set>()
        VolumeSkill.parsePercentage(ctx("60"), "60") shouldBe 60
        VolumeSkill.parsePercentage(ctx("metà"), "metà") shouldBe 50
        VolumeSkill.parsePercentage(ctx("massimo"), "massimo") shouldBe 100

        driving.score(ctx("quanta batteria ho"), "quanta batteria ho").second.shouldBeInstanceOf<Sentences.Driving.Battery>()
        driving.score(ctx("segnami comprare il latte"), "segnami comprare il latte").second.shouldBeInstanceOf<Sentences.Driving.AddNote>()
        val teach = driving.score(ctx("quando dico pai pai intendi pipepipe"), "quando dico pai pai intendi pipepipe").second
        teach.shouldBeInstanceOf<Sentences.Driving.TeachAlias>()
        teach.spoken?.trim() shouldBe "pai pai"
        teach.intended?.trim() shouldBe "pipepipe"

        screen.score(ctx("leggi lo schermo"), "leggi lo schermo").second.shouldBeInstanceOf<Sentences.Screen.ReadScreen>()
        screen.score(ctx("usa kev per aprire bluetooth"), "usa kev per aprire bluetooth").second.shouldBeInstanceOf<Sentences.Screen.PilotGoal>()
    }

    "SkillRanker avoids collisions between PipePipe and ScreenControl" {
        ranker.getBest(ctx("torna indietro nella riproduzione"), "torna indietro nella riproduzione")
            ?.skill?.correspondingSkillInfo shouldBe PipePipeInfo
        ranker.getBest(ctx("riproduci tutte le iscrizioni"), "riproduci tutte le iscrizioni")
            ?.skill?.correspondingSkillInfo shouldBe PipePipeInfo
        ranker.getBest(ctx("apri chatgpt vocale"), "apri chatgpt vocale")
            ?.skill?.correspondingSkillInfo shouldBe ChatGptVoiceInfo
        ranker.getBest(ctx("leggi i nuovi messaggi su fluffychat"), "leggi i nuovi messaggi su fluffychat")
            ?.skill?.correspondingSkillInfo shouldBe FluffyChatInfo
        ranker.getBest(ctx("torna indietro"), "torna indietro")
            ?.skill?.correspondingSkillInfo shouldBe ScreenControlInfo
    }

    "NotificationTextSanitizer cleans driving notifications and detects voice messages" {
        val raw = "Guarda **qui** https://example.com/test/1234!!! 🔥🔥🔥"
        val clean = NotificationTextSanitizer.sanitizeForSpeech(raw, italian = true)
        clean shouldContain "un link"
        clean shouldNotContain "https://"
        clean shouldNotContain "**"
        clean shouldNotContain "!!!"
        NotificationTextSanitizer.isVoiceMessageText("🎤 Marco ha inviato un file audio") shouldBe true
        NotificationTextSanitizer.isVoiceMessageText("Ciao ci vediamo dopo") shouldBe false
        NotificationActionClassifier.isMarkAsReadLabel("Segna come letto") shouldBe true
        NotificationActionClassifier.isReplyLabel("Rispondi") shouldBe true
    }
})
