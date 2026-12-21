package org.stypox.dicio.accessibility

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain

class AccessibilityAndTargetsTest : StringSpec({

    "safety policy blocks password managers, banking apps and destructive actions" {
        AccessibilitySafetyPolicy.isPackageBlocked("keepassdx.app") shouldBe true
        AccessibilitySafetyPolicy.isPackageBlocked("com.x8bit.bitwarden") shouldBe true
        AccessibilitySafetyPolicy.isPackageBlocked("com.android.permissioncontroller") shouldBe true
        AccessibilitySafetyPolicy.isPackageBlocked("com.revolut.revolut") shouldBe true
        AccessibilitySafetyPolicy.isPackageBlocked("InfinityLoop1309.NewPipeEnhanced") shouldBe false
        AccessibilitySafetyPolicy.isPackageBlocked("chat.fluffy.fluffychat") shouldBe false

        AccessibilitySafetyPolicy.isActionBlocked("Factory reset") shouldBe true
        AccessibilitySafetyPolicy.isActionBlocked("Cancella tutti i dati") shouldBe true
        AccessibilitySafetyPolicy.isActionBlocked("Conferma pagamento") shouldBe true
        AccessibilitySafetyPolicy.isActionBlocked("Concedi autorizzazione") shouldBe true
        AccessibilitySafetyPolicy.isActionBlocked("Riproduci") shouldBe false
    }

    "FluffyChat selector picks bottom-most voice play button and ignores composer mic" {
        val nodes = listOf(
            // Older voice message row at y=300..400
            UiNodeDescriptor(0, "android.view.View", null, "", "", true, false, false, false, 40, 310, 130, 390),
            UiNodeDescriptor(1, "android.widget.SeekBar", null, "", "", false, false, false, false, 150, 320, 700, 380),
            UiNodeDescriptor(2, "android.widget.TextView", null, "00:12", "", false, false, false, false, 720, 330, 820, 370),
            // Latest voice message row at y=900..1000
            UiNodeDescriptor(3, "android.view.View", null, "", "", true, false, false, false, 40, 910, 130, 990),
            UiNodeDescriptor(4, "android.widget.SeekBar", null, "", "", false, false, false, false, 150, 920, 700, 980),
            UiNodeDescriptor(5, "android.widget.TextView", null, "00:27", "", false, false, false, false, 720, 930, 820, 970),
            // Composer mic button at bottom — MUST be ignored!
            UiNodeDescriptor(6, "android.widget.Button", null, "", "Registra messaggio vocale", true, false, false, false, 900, 2100, 1040, 2240),
        )
        val picked = FluffyChatUiTargets.selectLatestVoicePlayCandidate(nodes)
        picked.shouldNotBeNull()
        picked.index shouldBe 3
    }

    "ChatGPT voice button selector prefers semantic label over bottom-right fallback" {
        val nodes = listOf(
            UiNodeDescriptor(0, "android.widget.ImageButton", null, "", "Allega file", true, false, false, false, 20, 2100, 120, 2200),
            UiNodeDescriptor(1, "android.widget.ImageButton", null, "", "Avvia modalità vocale", true, false, false, false, 900, 2100, 1020, 2200),
            UiNodeDescriptor(2, "android.widget.Button", null, "", "Invia", true, false, false, false, 950, 2100, 1060, 2200),
        )
        ChatGptUiTargets.selectVoiceButtonCandidate(nodes)?.index shouldBe 1
    }

    "GenericScreenTargets masks passwords, skips destructive actions and builds Kev signature" {
        val nodes = listOf(
            UiNodeDescriptor(0, "android.widget.TextView", null, "Impostazioni rete", "", true, false, false, false, 0, 100, 600, 200),
            UiNodeDescriptor(1, "android.widget.EditText", null, "super-secret", "", true, false, true, true, 0, 250, 600, 350),
            UiNodeDescriptor(2, "android.widget.Button", null, "Ripristino dati di fabbrica", "", true, false, false, false, 0, 400, 600, 500),
        )
        val summary = GenericScreenTargets.extractScreenSummary(nodes, "com.android.settings")
        summary shouldContain "Impostazioni rete"
        summary shouldNotContain "super-secret"

        val clickDestructive = GenericScreenTargets.findBestClickableByLabel(nodes, "ripristino dati", "com.android.settings")
        clickDestructive shouldBe null

        val snapshot = GenericScreenTargets.extractPilotCandidates(nodes, "com.android.settings")
        snapshot.candidates.map { it.key } shouldBe listOf("tap_0", "back", "finish")
        snapshot.screenSignature() shouldContain "Impostazioni rete"
        snapshot.screenSignature() shouldNotContain "super-secret"
    }
})
