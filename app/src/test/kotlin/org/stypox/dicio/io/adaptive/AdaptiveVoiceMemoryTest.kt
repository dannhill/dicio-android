package org.stypox.dicio.io.adaptive

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.doubles.shouldBeGreaterThan
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.stypox.dicio.skills.driving.DrivingNotesStore
import org.stypox.dicio.skills.navigation.SavedPlacesStore
import kotlin.io.path.createTempDirectory

class AdaptiveVoiceMemoryTest : StringSpec({

    "ItalianPhoneticMatcher scores phonetic equivalents higher" {
        ItalianPhoneticMatcher.similarityScore("flafi chat", "fluffychat") shouldBeGreaterThan 0.75
        ItalianPhoneticMatcher.similarityScore("ciat gipiti", "chatgpt") shouldBeGreaterThan 0.65
    }

    "AdaptiveVoiceEngine applies defaults, persists user aliases and auto-promotes self-corrections" {
        val dir = createTempDirectory("dicio-adaptive").toFile()
        try {
            val file = dir.resolve("adaptive.json")
            var now = 1_000L
            val engine = AdaptiveVoiceEngine(file, clockMs = { now })

            engine.normalizeUtterance("cerca linux su pai pai") shouldBe "cerca linux su pipepipe"
            engine.normalizeUtterance("leggi flafi chat") shouldBe "leggi fluffychat"
            engine.normalizeUtterance("apri ciat gipiti") shouldBe "apri chatgpt"

            // User alias persists across instances
            engine.addAlias("paip paip", "pipepipe") shouldBe true
            engine.addAlias("bar sport", "Bar Sport Milano") shouldBe true
            val reloaded = AdaptiveVoiceEngine(file, clockMs = { now })
            reloaded.listAliases()["bar sport"] shouldBe "bar sport milano"

            // Implicit self-correction promotion after 2 similar failed->success pairs within 20s
            reloaded.recordUnmatchedUtterance("riproduci iscrizioni")
            now += 5_000L
            reloaded.recordSuccessfulUtterance("riproduci le iscrizioni") shouldBe null

            reloaded.recordUnmatchedUtterance("riproduci iscrizioni")
            now += 4_000L
            val promoted = reloaded.recordSuccessfulUtterance("riproduci le iscrizioni")
            promoted shouldBe ("riproduci iscrizioni" to "riproduci le iscrizioni")

            // Dynamic hotwords formatting
            val hotwords = reloaded.buildDynamicHotwords(extraTerms = listOf("Marco", "casa"), maxHotwords = 40)
            hotwords shouldContain "pipepipe"
            hotwords shouldContain "fluffychat"
            hotwords shouldContain "marco"
            hotwords shouldContain "casa"
            hotwords shouldContain "/"
        } finally {
            dir.deleteRecursively()
        }
    }

    "SavedPlacesStore and DrivingNotesStore persist and resolve Italian articles" {
        val dir = createTempDirectory("dicio-stores").toFile()
        try {
            val places = SavedPlacesStore(dir.resolve("places.json"))
            places.savePlace("casa", "Via Roma 10, Milano") shouldBe true
            places.resolve("a casa")?.second shouldBe "Via Roma 10, Milano"
            places.resolve("verso la casa")?.second shouldBe "Via Roma 10, Milano"

            val placesReloaded = SavedPlacesStore(dir.resolve("places.json"))
            placesReloaded.getAllPlaces()["casa"] shouldBe "Via Roma 10, Milano"

            val notes = DrivingNotesStore(dir.resolve("notes.json")) { 42L }
            val n1 = notes.addNote("Comprare il latte")
            notes.getNotes().size shouldBe 1
            notes.deleteNote(n1!!.id) shouldBe true
            notes.getNotes().size shouldBe 0
        } finally {
            dir.deleteRecursively()
        }
    }
})
