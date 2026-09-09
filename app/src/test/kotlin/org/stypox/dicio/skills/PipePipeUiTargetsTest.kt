package org.stypox.dicio.skills

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import org.stypox.dicio.skills.pipepipe.PipePipeUiTargets

class PipePipeUiTargetsTest : StringSpec({

    "matches the play all view id regardless of the resource package" {
        PipePipeUiTargets.matchesViewId(
            "InfinityLoop1309.NewPipeEnhanced:id/playlist_ctrl_play_all_button",
            PipePipeUiTargets.PLAY_ALL_ID,
        ) shouldBe true

        PipePipeUiTargets.matchesViewId(
            "org.schabi.newpipe:id/playlist_ctrl_play_all_button",
            PipePipeUiTargets.PLAY_ALL_ID,
        ) shouldBe true
    }

    "does not match a different view id or a missing one" {
        PipePipeUiTargets.matchesViewId(
            "InfinityLoop1309.NewPipeEnhanced:id/playlist_ctrl_play_bg_button",
            PipePipeUiTargets.PLAY_ALL_ID,
        ) shouldBe false

        PipePipeUiTargets.matchesViewId(null, PipePipeUiTargets.PLAY_ALL_ID) shouldBe false
    }

    "does not match a view id that merely ends with the same characters" {
        PipePipeUiTargets.matchesViewId(
            "InfinityLoop1309.NewPipeEnhanced:id/extra_playlist_ctrl_play_all_button",
            PipePipeUiTargets.PLAY_ALL_ID,
        ) shouldBe false
    }

    "matches the play all label as PipePipe actually spells it" {
        // values-it/strings.xml of PipePipe has play_all = "Riproduci tutto", not "Riproduci tutti"
        PipePipeUiTargets.matchesLabel(
            "Riproduci tutto", null, PipePipeUiTargets.PLAY_ALL_LABELS,
        ) shouldBe true

        // the English label is "Play All", matching must stay case insensitive
        PipePipeUiTargets.matchesLabel(
            "play all", null, PipePipeUiTargets.PLAY_ALL_LABELS,
        ) shouldBe true
    }

    "matches labels exposed only as content description, like the icon-only tabs" {
        PipePipeUiTargets.matchesLabel(
            null, "Cosa c'è di nuovo", PipePipeUiTargets.FEED_LABELS,
        ) shouldBe true

        // some fonts/locales render the apostrophe as U+2019
        PipePipeUiTargets.matchesLabel(
            null, "Cosa c\u2019è di nuovo", PipePipeUiTargets.FEED_LABELS,
        ) shouldBe true

        PipePipeUiTargets.matchesLabel(
            null, "Iscrizioni", PipePipeUiTargets.SUBSCRIPTIONS_LABELS,
        ) shouldBe true
    }

    "the subscriptions tab is never mistaken for the feed" {
        // this is the regression that made "play all subscriptions" land on the channel list,
        // which has no play controls at all
        PipePipeUiTargets.matchesLabel(
            null, "Iscrizioni", PipePipeUiTargets.FEED_LABELS,
        ) shouldBe false

        PipePipeUiTargets.matchesLabel(
            null, "Subscriptions", PipePipeUiTargets.FEED_LABELS,
        ) shouldBe false

        PipePipeUiTargets.matchesLabel(
            null, "Cosa c'è di nuovo", PipePipeUiTargets.SUBSCRIPTIONS_LABELS,
        ) shouldBe false
    }

    "the background button is not mistaken for the play all button" {
        PipePipeUiTargets.matchesLabel(
            "Sfondo", null, PipePipeUiTargets.PLAY_ALL_LABELS,
        ) shouldBe false

        PipePipeUiTargets.matchesLabel(
            "Sfondo", null, PipePipeUiTargets.PLAY_BACKGROUND_LABELS,
        ) shouldBe true
    }

    "a video title is never mistaken for the feed tab" {
        // loose candidates such as "di nuovo" would match feed entries and open a random video
        PipePipeUiTargets.matchesLabel(
            "Ci risiamo di nuovo, la recensione", null, PipePipeUiTargets.FEED_LABELS,
        ) shouldBe false
    }

    "enqueue is never confused with enqueue next" {
        // "Metti in coda" is a prefix of "Metti in coda il prossimo" and both entries are shown in
        // the same long press dialog, so containment matching would pick the wrong one
        PipePipeUiTargets.matchesLabel(
            "Metti in coda il prossimo", null, PipePipeUiTargets.ENQUEUE_ENTRY_LABELS,
        ) shouldBe true

        PipePipeUiTargets.matchesExactLabel(
            "Metti in coda il prossimo", null, PipePipeUiTargets.ENQUEUE_ENTRY_LABELS,
        ) shouldBe false

        PipePipeUiTargets.matchesExactLabel(
            "Metti in coda", null, PipePipeUiTargets.ENQUEUE_ENTRY_LABELS,
        ) shouldBe true
    }

    "the background play entry is matched as PipePipe spells it" {
        PipePipeUiTargets.matchesExactLabel(
            "Inizia la riproduzione in background",
            null,
            PipePipeUiTargets.PLAY_BACKGROUND_ENTRY_LABELS,
        ) shouldBe true

        // the popup entry sits right next to it in the same dialog
        PipePipeUiTargets.matchesExactLabel(
            "Inizia la riproduzione in un popup",
            null,
            PipePipeUiTargets.PLAY_BACKGROUND_ENTRY_LABELS,
        ) shouldBe false
    }

    "exact label matching ignores surrounding whitespace" {
        PipePipeUiTargets.matchesExactLabel(
            "  Enqueue ", null, PipePipeUiTargets.ENQUEUE_ENTRY_LABELS,
        ) shouldBe true
    }

    "a node with neither text nor content description matches nothing" {
        PipePipeUiTargets.matchesLabel(null, null, PipePipeUiTargets.FEED_LABELS) shouldBe false
    }
})
