package org.stypox.dicio.ai

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

const val DEFAULT_LOCAL_LLM_URL = "http://127.0.0.1:8080"
const val BACKEND_AUTO = "auto"
const val BACKEND_KEV = "kev_systemone"
const val BACKEND_OPENAI = "openai_chat"

data class ChoiceDecision(
    val choice: String,
    val probability: Double,
)

@Serializable
data class LlmToolCommand(
    val tool: String,
    val args: Map<String, String> = emptyMap(),
    val say: String = "",
)

sealed interface ConnectionTestResult {
    data class Connected(val detectedBackend: String, val latencyMs: Long, val detail: String) :
        ConnectionTestResult
    data class Failed(val message: String) : ConnectionTestResult
}

/**
 * Pure-Kotlin JSON codec for the Kev 0.8B `/v1/systemone` choice protocol (matching
 * `/home/dannhill/KevPilot-Android/app/src/main/java/it/kevpilot/local/KevAccessService.java`).
 */
object KevSystemOneProtocol {
    const val DEFAULT_MIN_PROBABILITY = 0.40

    fun buildChoiceRequest(
        state: String,
        instructions: String,
        criteria: Map<String, String>,
    ): String {
        val payload = buildJsonObject {
            put("state", state)
            put("questions", buildJsonObject {
                put("action", buildJsonObject {
                    put("type", "choice")
                    put("instructions", instructions)
                    put("criteria", buildJsonObject {
                        for ((k, v) in criteria) {
                            put(k, v)
                        }
                    })
                })
            })
        }
        return payload.toString()
    }

    fun parseChoiceResponse(
        jsonBody: String,
        allowedKeys: Set<String>,
        minProbability: Double = DEFAULT_MIN_PROBABILITY,
    ): ChoiceDecision? {
        return try {
            val root = json.parseToJsonElement(jsonBody).jsonObject
            val actionObj = root["answers"]?.jsonObject?.get("action")?.jsonObject ?: return null
            val choice = actionObj["choice"]?.jsonPrimitive?.contentOrNull?.trim() ?: return null
            if (choice !in allowedKeys) return null
            val probs = actionObj["probabilities"]?.jsonObject
            val prob = probs?.get(choice)?.jsonPrimitive?.doubleOrNull ?: 0.0
            if (prob < minProbability && choice != "finish" && choice != "none") {
                return null
            }
            ChoiceDecision(choice = choice, probability = prob)
        } catch (_: Throwable) {
            null
        }
    }

    private val json = Json { ignoreUnknownKeys = true }
}

/**
 * Pure-Kotlin JSON codec for OpenAI-compatible local `llama-server` / Ollama `/v1/chat/completions`
 * endpoints with strict `response_format: {"type": "json_object"}`.
 */
object OpenAiToolProtocol {
    private val json = Json { ignoreUnknownKeys = true }
    private val CODE_FENCE_REGEX = Regex("```(?:json)?\\s*(.*?)\\s*```", RegexOption.DOT_MATCHES_ALL)

    fun buildChatRequest(
        systemPrompt: String,
        userPrompt: String,
        model: String,
        maxTokens: Int = 180,
    ): String {
        val payload = buildJsonObject {
            if (model.isNotBlank()) {
                put("model", model.trim())
            }
            put("temperature", 0.0)
            put("max_tokens", maxTokens)
            put("response_format", buildJsonObject {
                put("type", "json_object")
            })
            put("messages", kotlinx.serialization.json.buildJsonArray {
                add(buildJsonObject {
                    put("role", "system")
                    put("content", systemPrompt)
                })
                add(buildJsonObject {
                    put("role", "user")
                    put("content", userPrompt)
                })
            })
        }
        return payload.toString()
    }

    fun extractAssistantContent(responseJson: String): String? {
        return try {
            val root = json.parseToJsonElement(responseJson).jsonObject
            val choices = root["choices"]?.jsonArray ?: return null
            val first = choices.firstOrNull()?.jsonObject ?: return null
            first["message"]?.jsonObject?.get("content")?.jsonPrimitive?.contentOrNull?.trim()
        } catch (_: Throwable) {
            null
        }
    }

    fun parseToolCommand(rawContent: String): LlmToolCommand? {
        val cleaned = stripCodeFence(rawContent)
        val jsonSlice = extractFirstJsonObject(cleaned) ?: return null
        return try {
            val obj = json.parseToJsonElement(jsonSlice).jsonObject
            val tool = obj["tool"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            if (tool.isEmpty()) return null
            val argsMap = LinkedHashMap<String, String>()
            val argsElement = obj["args"]
            if (argsElement is JsonObject) {
                for ((k, v) in argsElement) {
                    val strVal = if (v is JsonPrimitive) v.contentOrNull.orEmpty() else v.toString()
                    argsMap[k] = strVal
                }
            }
            val say = obj["say"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            LlmToolCommand(tool = tool, args = argsMap, say = say)
        } catch (_: Throwable) {
            null
        }
    }

    private fun stripCodeFence(text: String): String {
        val match = CODE_FENCE_REGEX.find(text)
        return match?.groupValues?.get(1)?.trim() ?: text.trim()
    }

    private fun extractFirstJsonObject(text: String): String? {
        val start = text.indexOf('{')
        val end = text.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        return text.substring(start, end + 1)
    }
}

@Singleton
class LocalLlmClient @Inject constructor(
    baseClient: OkHttpClient,
) {
    private val httpClient: OkHttpClient = baseClient.newBuilder()
        .connectTimeout(2, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .writeTimeout(5, TimeUnit.SECONDS)
        .build()

    @Volatile
    private var cachedAutoBackend: String? = null

    private fun normalizeBaseUrl(rawUrl: String): String {
        val cleaned = rawUrl.trim().trimEnd('/')
        return if (cleaned.isEmpty()) DEFAULT_LOCAL_LLM_URL else cleaned
    }

    suspend fun chooseAction(
        baseUrl: String,
        backend: String,
        model: String,
        state: String,
        instructions: String,
        criteria: Map<String, String>,
        minProbability: Double = KevSystemOneProtocol.DEFAULT_MIN_PROBABILITY,
    ): ChoiceDecision? = withContext(Dispatchers.IO) {
        val normalizedUrl = normalizeBaseUrl(baseUrl)
        val effectiveBackend = resolveBackend(backend)

        if (effectiveBackend == BACKEND_KEV || effectiveBackend == BACKEND_AUTO) {
            val body = KevSystemOneProtocol.buildChoiceRequest(state, instructions, criteria)
            val result = postJson("$normalizedUrl/v1/systemone", body)
            if (result.code == 200) {
                cachedAutoBackend = BACKEND_KEV
                return@withContext KevSystemOneProtocol.parseChoiceResponse(
                    result.body,
                    criteria.keys,
                    minProbability,
                )
            }
            if (effectiveBackend == BACKEND_KEV || (result.code != 404 && result.code != 405)) {
                return@withContext null
            }
        }

        // OpenAI-compatible fallback
        val optionsText = criteria.entries.joinToString("\n") { "${it.key}: ${it.value}" }
        val systemPrompt = "You are a concise mobile action selector. Respond ONLY with JSON: " +
            "{\"tool\":\"<exact_option_key>\",\"args\":{},\"say\":\"\"}."
        val userPrompt = "$state\n\nInstructions: $instructions\nAllowed keys:\n$optionsText"
        val reqBody = OpenAiToolProtocol.buildChatRequest(systemPrompt, userPrompt, model, maxTokens = 96)
        val res = postJson("$normalizedUrl/v1/chat/completions", reqBody)
        if (res.code == 200) {
            cachedAutoBackend = BACKEND_OPENAI
            val content = OpenAiToolProtocol.extractAssistantContent(res.body) ?: return@withContext null
            val cmd = OpenAiToolProtocol.parseToolCommand(content) ?: return@withContext null
            if (cmd.tool in criteria.keys) {
                return@withContext ChoiceDecision(choice = cmd.tool, probability = 0.75)
            }
        }
        null
    }

    suspend fun routeCommandWithOpenAi(
        baseUrl: String,
        model: String,
        systemPrompt: String,
        userPrompt: String,
    ): LlmToolCommand? = withContext(Dispatchers.IO) {
        val normalizedUrl = normalizeBaseUrl(baseUrl)
        val reqBody = OpenAiToolProtocol.buildChatRequest(systemPrompt, userPrompt, model, maxTokens = 180)
        val res = postJson("$normalizedUrl/v1/chat/completions", reqBody)
        if (res.code != 200) return@withContext null
        val content = OpenAiToolProtocol.extractAssistantContent(res.body) ?: return@withContext null
        OpenAiToolProtocol.parseToolCommand(content)
    }

    suspend fun testConnection(
        baseUrl: String,
        backend: String,
        model: String,
    ): ConnectionTestResult = withContext(Dispatchers.IO) {
        val normalizedUrl = normalizeBaseUrl(baseUrl)
        val startMs = System.currentTimeMillis()
        try {
            if (backend == BACKEND_KEV || backend == BACKEND_AUTO) {
                val probe = KevSystemOneProtocol.buildChoiceRequest(
                    state = "Ping test",
                    instructions = "Choose ok",
                    criteria = mapOf("ok" to "Server is reachable"),
                )
                val res = postJson("$normalizedUrl/v1/systemone", probe)
                val latency = System.currentTimeMillis() - startMs
                if (res.code == 200) {
                    cachedAutoBackend = BACKEND_KEV
                    return@withContext ConnectionTestResult.Connected("kev_systemone", latency, "HTTP 200")
                }
                if (backend == BACKEND_KEV) {
                    return@withContext ConnectionTestResult.Failed("HTTP ${res.code}: ${res.body.take(100)}")
                }
            }

            val probe = OpenAiToolProtocol.buildChatRequest(
                systemPrompt = "Reply with {\"tool\":\"ok\",\"args\":{},\"say\":\"\"}",
                userPrompt = "ping",
                model = model,
                maxTokens = 32,
            )
            val res = postJson("$normalizedUrl/v1/chat/completions", probe)
            val latency = System.currentTimeMillis() - startMs
            if (res.code == 200) {
                cachedAutoBackend = BACKEND_OPENAI
                ConnectionTestResult.Connected("openai_chat", latency, "HTTP 200")
            } else {
                ConnectionTestResult.Failed("HTTP ${res.code}: ${res.body.take(100)}")
            }
        } catch (t: Throwable) {
            ConnectionTestResult.Failed("${t::class.java.simpleName}: ${t.message.orEmpty().take(120)}")
        }
    }

    fun resolveBackend(configured: String): String = when (configured) {
        BACKEND_KEV -> BACKEND_KEV
        BACKEND_OPENAI -> BACKEND_OPENAI
        else -> cachedAutoBackend ?: BACKEND_AUTO
    }

    private data class HttpResult(val code: Int, val body: String)

    private fun postJson(url: String, jsonBody: String): HttpResult {
        val request = Request.Builder()
            .url(url)
            .post(jsonBody.toRequestBody(JSON_MEDIA_TYPE))
            .build()
        return httpClient.newCall(request).execute().use { response ->
            HttpResult(response.code, response.body?.string().orEmpty())
        }
    }

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}
