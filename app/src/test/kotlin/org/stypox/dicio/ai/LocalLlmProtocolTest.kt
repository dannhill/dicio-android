package org.stypox.dicio.ai

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain

class LocalLlmProtocolTest : StringSpec({

    "KevSystemOneProtocol builds valid request and enforces confidence threshold" {
        val req = KevSystemOneProtocol.buildChoiceRequest(
            state = "User goal: open wifi",
            instructions = "Choose next step",
            criteria = mapOf("tap_0" to "Tap 'Wi-Fi'", "finish" to "Done"),
        )
        req shouldContain "\"type\":\"choice\""
        req shouldContain "\"tap_0\":\"Tap 'Wi-Fi'\""

        val goodResp = """
            {"answers":{"action":{"choice":"tap_0","probabilities":{"tap_0":0.82,"finish":0.18}}}}
        """.trimIndent()
        KevSystemOneProtocol.parseChoiceResponse(goodResp, setOf("tap_0", "finish"))?.let {
            it.choice shouldBe "tap_0"
            it.probability shouldBe 0.82
        } ?: error("Expected valid choice")

        val lowConfResp = """
            {"answers":{"action":{"choice":"tap_0","probabilities":{"tap_0":0.25,"finish":0.75}}}}
        """.trimIndent()
        KevSystemOneProtocol.parseChoiceResponse(lowConfResp, setOf("tap_0", "finish")) shouldBe null

        val finishLow = """
            {"answers":{"action":{"choice":"finish","probabilities":{"tap_0":0.1,"finish":0.35}}}}
        """.trimIndent()
        KevSystemOneProtocol.parseChoiceResponse(finishLow, setOf("tap_0", "finish"))?.choice shouldBe "finish"
    }

    "OpenAiToolProtocol builds json_object request and parses fenced or plain JSON safely" {
        val req = OpenAiToolProtocol.buildChatRequest("sys", "usr", "qwen-local")
        req shouldContain "\"json_object\""
        req shouldContain "\"qwen-local\""

        val apiResp = """
            {"choices":[{"message":{"content":"```json\n{\"tool\":\"maps_navigate\",\"args\":{\"destination\":\"Torino\",\"avoid_tolls\":\"true\"},\"say\":\"Vado a Torino\"}\n```"}}]}
        """.trimIndent()
        val content = OpenAiToolProtocol.extractAssistantContent(apiResp)
        content.shouldNotBeNull()
        val cmd = OpenAiToolProtocol.parseToolCommand(content)
        cmd.shouldNotBeNull()
        cmd.tool shouldBe "maps_navigate"
        cmd.args["destination"] shouldBe "Torino"
        cmd.args["avoid_tolls"] shouldBe "true"
        cmd.say shouldBe "Vado a Torino"

        OpenAiToolProtocol.parseToolCommand("not json at all") shouldBe null
    }
})
