package org.stypox.dicio.skills

import android.content.Context
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import org.dicio.numbers.ParserFormatter
import org.dicio.skill.context.SkillContext
import org.dicio.skill.context.SpeechOutputDevice
import org.dicio.skill.skill.SkillOutput
import org.dicio.skill.standard.util.MatchHelper
import org.stypox.dicio.mocked
import org.stypox.dicio.sentences.Sentences
import org.stypox.dicio.skills.pipepipe.PipePipeInfo
import org.stypox.dicio.skills.pipepipe.PipePipeSkill
import org.stypox.dicio.skills.pipepipe.PipePipeSpeedParser
import java.util.Locale

class PipePipeSkillTest : StringSpec({
    val italianLocale = Locale.ITALIAN
    val parserFormatter = ParserFormatter(italianLocale)

    fun createContext(input: String): SkillContext = object : SkillContext {
        override val android: Context get() = mocked()
        override val locale: Locale get() = italianLocale
        override val sentencesLanguage: String get() = "it"
        override val parserFormatter: ParserFormatter get() = parserFormatter
        override val speechOutputDevice: SpeechOutputDevice get() = mocked()
        override val previousOutput: SkillOutput? get() = null
        override val standardMatchHelper: MatchHelper = MatchHelper(parserFormatter, input)
    }

    val data = Sentences.Pipepipe["it"]!!
    val skill = PipePipeSkill(PipePipeInfo, data)

    "recognizes search query" {
        val input = "cerca tutorial linux su pipepipe"
        val ctx = createContext(input)
        val (_, result) = skill.score(ctx, input)
        result.shouldBeInstanceOf<Sentences.Pipepipe.Search>()
        (result as Sentences.Pipepipe.Search).query?.trim() shouldBe "tutorial linux"
    }

    "recognizes open subscriptions" {
        val input = "apri le iscrizioni su pipepipe"
        val ctx = createContext(input)
        val (_, result) = skill.score(ctx, input)
        result.shouldBeInstanceOf<Sentences.Pipepipe.OpenSubscriptions>()
    }

    "recognizes play all subscriptions" {
        val input = "riproduci tutte le iscrizioni"
        val ctx = createContext(input)
        val (_, result) = skill.score(ctx, input)
        result.shouldBeInstanceOf<Sentences.Pipepipe.PlaySubscriptions>()
    }

    "recognizes listen to subscriptions as a separate background intent" {
        val input = "ascolta tutte le iscrizioni"
        val ctx = createContext(input)
        val (_, result) = skill.score(ctx, input)
        result.shouldBeInstanceOf<Sentences.Pipepipe.ListenSubscriptions>()
    }

    "recognizes putting the subscriptions in the background" {
        val input = "metti le iscrizioni in sottofondo"
        val ctx = createContext(input)
        val (_, result) = skill.score(ctx, input)
        result.shouldBeInstanceOf<Sentences.Pipepipe.ListenSubscriptions>()
    }

    "recognizes refreshing the subscriptions" {
        val input = "aggiorna le iscrizioni"
        val ctx = createContext(input)
        val (_, result) = skill.score(ctx, input)
        result.shouldBeInstanceOf<Sentences.Pipepipe.RefreshSubscriptions>()
    }

    "recognizes checking for new videos as a refresh" {
        val input = "controlla se ci sono nuovi video nelle iscrizioni"
        val ctx = createContext(input)
        val (_, result) = skill.score(ctx, input)
        result.shouldBeInstanceOf<Sentences.Pipepipe.RefreshSubscriptions>()
    }

    "recognizes searching and playing a query" {
        val input = "riproduci tutorial linux su pipepipe"
        val ctx = createContext(input)
        val (_, result) = skill.score(ctx, input)
        result.shouldBeInstanceOf<Sentences.Pipepipe.PlaySearch>()
        (result as Sentences.Pipepipe.PlaySearch).query?.trim() shouldBe "tutorial linux"
    }

    "recognizes an explicit search and play" {
        val input = "cerca e riproduci tutorial linux"
        val ctx = createContext(input)
        val (_, result) = skill.score(ctx, input)
        result.shouldBeInstanceOf<Sentences.Pipepipe.PlaySearch>()
    }

    "searching stays a plain search" {
        // adding a play-and-search intent must not swallow the search-only command
        val input = "cerca tutorial linux su pipepipe"
        val ctx = createContext(input)
        val (_, result) = skill.score(ctx, input)
        result.shouldBeInstanceOf<Sentences.Pipepipe.Search>()
    }

    "playing the subscriptions is not treated as a query" {
        val input = "riproduci tutte le iscrizioni su pipepipe"
        val ctx = createContext(input)
        val (_, result) = skill.score(ctx, input)
        result.shouldBeInstanceOf<Sentences.Pipepipe.PlaySubscriptions>()
    }

    "recognizes skip video" {
        val input = "skippa il video"
        val ctx = createContext(input)
        val (_, result) = skill.score(ctx, input)
        result.shouldBeInstanceOf<Sentences.Pipepipe.Skip>()
    }

    "recognizes rewind video" {
        val input = "torna indietro nella riproduzione"
        val ctx = createContext(input)
        val (_, result) = skill.score(ctx, input)
        result.shouldBeInstanceOf<Sentences.Pipepipe.Rewind>()
    }

    "recognizes pause video" {
        val input = "ferma il video"
        val ctx = createContext(input)
        val (_, result) = skill.score(ctx, input)
        result.shouldBeInstanceOf<Sentences.Pipepipe.Pause>()
    }

    "recognizes resume video" {
        val input = "riprendi il video"
        val ctx = createContext(input)
        val (_, result) = skill.score(ctx, input)
        result.shouldBeInstanceOf<Sentences.Pipepipe.Resume>()
    }

    "recognizes enqueue search" {
        val input = "aggiungi in coda podcast storia su pipepipe"
        val ctx = createContext(input)
        val (_, result) = skill.score(ctx, input)
        result.shouldBeInstanceOf<Sentences.Pipepipe.EnqueueSearch>()
        (result as Sentences.Pipepipe.EnqueueSearch).query?.trim() shouldBe "podcast storia"
    }

    "recognizes previous video" {
        val input = "video precedente"
        val ctx = createContext(input)
        val (_, result) = skill.score(ctx, input)
        result.shouldBeInstanceOf<Sentences.Pipepipe.Previous>()
    }

    "recognizes seek forward sponsor" {
        val input = "salta lo sponsor"
        val ctx = createContext(input)
        val (_, result) = skill.score(ctx, input)
        result.shouldBeInstanceOf<Sentences.Pipepipe.SeekForward>()
    }

    "recognizes seek forward with duration" {
        val input = "manda avanti di trenta secondi"
        val ctx = createContext(input)
        val (_, result) = skill.score(ctx, input)
        result.shouldBeInstanceOf<Sentences.Pipepipe.SeekForward>()
        (result as Sentences.Pipepipe.SeekForward).duration?.toJavaDuration()?.seconds shouldBe 30L
    }

    "recognizes seek backward with duration" {
        val input = "torna indietro di venti secondi"
        val ctx = createContext(input)
        val (_, result) = skill.score(ctx, input)
        result.shouldBeInstanceOf<Sentences.Pipepipe.SeekBackward>()
        (result as Sentences.Pipepipe.SeekBackward).duration?.toJavaDuration()?.seconds shouldBe 20L
    }

    "recognizes restart video" {
        val input = "ricomincia il video"
        val ctx = createContext(input)
        val (_, result) = skill.score(ctx, input)
        result.shouldBeInstanceOf<Sentences.Pipepipe.Restart>()
    }

    "recognizes now playing" {
        val input = "che video è questo"
        val ctx = createContext(input)
        val (_, result) = skill.score(ctx, input)
        result.shouldBeInstanceOf<Sentences.Pipepipe.NowPlaying>()
    }

    "recognizes set speed" {
        val input = "velocità uno e mezzo"
        val ctx = createContext(input)
        val (_, result) = skill.score(ctx, input)
        result.shouldBeInstanceOf<Sentences.Pipepipe.SetSpeed>()
        (result as Sentences.Pipepipe.SetSpeed).speed?.trim() shouldBe "uno e mezzo"
    }

    "recognizes change play mode" {
        val input = "modalità casuale su pipepipe"
        val ctx = createContext(input)
        val (_, result) = skill.score(ctx, input)
        result.shouldBeInstanceOf<Sentences.Pipepipe.ChangePlayMode>()
    }

    "recognizes close player" {
        val input = "chiudi pipepipe"
        val ctx = createContext(input)
        val (_, result) = skill.score(ctx, input)
        result.shouldBeInstanceOf<Sentences.Pipepipe.ClosePlayer>()
    }

    "parses spoken and numeric playback speeds" {
        PipePipeSpeedParser.parse("uno e mezzo") shouldBe PipePipeSpeedParser.ParsedSpeed.Absolute(1.5f)
        PipePipeSpeedParser.parse("1,25") shouldBe PipePipeSpeedParser.ParsedSpeed.Absolute(1.25f)
        PipePipeSpeedParser.parse("normale") shouldBe PipePipeSpeedParser.ParsedSpeed.Absolute(1.0f)
        PipePipeSpeedParser.parse("due") shouldBe PipePipeSpeedParser.ParsedSpeed.Absolute(2.0f)
        PipePipeSpeedParser.parse("più veloce") shouldBe PipePipeSpeedParser.ParsedSpeed.RelativeDelta(0.25f)
        PipePipeSpeedParser.parse("più lento") shouldBe PipePipeSpeedParser.ParsedSpeed.RelativeDelta(-0.25f)
    }
})
