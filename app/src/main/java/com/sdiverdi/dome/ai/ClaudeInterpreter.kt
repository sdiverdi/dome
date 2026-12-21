package com.sdiverdi.dome.ai

import com.anthropic.client.AnthropicClient
import com.anthropic.core.JsonValue
import com.anthropic.errors.AnthropicIoException
import com.anthropic.errors.AnthropicServiceException
import com.anthropic.errors.UnauthorizedException
import com.anthropic.models.beta.AnthropicBeta
import com.anthropic.models.beta.messages.BetaJsonOutputFormat
import com.anthropic.models.beta.messages.BetaOutputConfig
import com.anthropic.models.beta.messages.BetaStopReason
import com.anthropic.models.beta.messages.MessageCreateParams
import com.sdiverdi.dome.domain.CommandInterpreter
import com.sdiverdi.dome.domain.InterpretContext
import com.sdiverdi.dome.domain.Interpretation
import com.sdiverdi.dome.domain.InterpreterUnavailable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.jvm.optionals.getOrNull

/** Interprets commands with one Claude Messages API call returning structured JSON. */
class ClaudeInterpreter(
    private val client: AnthropicClient,
    private val model: String,
    /** Called with (input tokens, output tokens) after each call; used by the phrase eval. */
    private val onUsage: ((Long, Long) -> Unit)? = null,
) : CommandInterpreter {

    private fun format(adding: Boolean) = BetaJsonOutputFormat.builder()
        .schema(
            BetaJsonOutputFormat.Schema.builder()
                .putAllAdditionalProperties(ClaudePrompt.schema(adding).mapValues { JsonValue.from(it.value) })
                .build(),
        )
        .build()
    private val addFormat = format(adding = true)
    private val editFormat = format(adding = false)

    /** Server-side refusal fallback; the models below accept it, Haiku does not. */
    private val useFallbacks = listOf("claude-opus-", "claude-fable-", "claude-sonnet-5-5").any { model.startsWith(it) }

    override suspend fun interpret(text: String, context: InterpretContext): Interpretation = withContext(Dispatchers.IO) {
        val params = MessageCreateParams.builder()
            .model(model)
            .maxTokens(MAX_TOKENS)
            .system(if (context.adding) ClaudePrompt.ADD_SYSTEM else ClaudePrompt.EDIT_SYSTEM)
            .outputConfig(
                BetaOutputConfig.builder()
                    .effort(BetaOutputConfig.Effort.LOW)
                    .format(if (context.adding) addFormat else editFormat)
                    .build(),
            )
            .addUserMessage(ClaudePrompt.userMessage(text, context))
            .apply {
                if (useFallbacks) {
                    addBeta(AnthropicBeta.SERVER_SIDE_FALLBACK_2026_07_01)
                    fallbacksDefault()
                }
            }
            .build()

        val response = try {
            client.beta().messages().create(params)
        } catch (e: AnthropicIoException) {
            throw InterpreterUnavailable("No connection", e)
        } catch (e: UnauthorizedException) {
            throw InterpreterUnavailable("API key rejected", e)
        } catch (e: AnthropicServiceException) {
            val detail = e.apiMessage().getOrNull() ?: "HTTP ${e.statusCode()}"
            throw InterpreterUnavailable("Claude error: $detail", e)
        }

        onUsage?.invoke(response.usage().inputTokens(), response.usage().outputTokens())
        when (response.stopReason().getOrNull()) {
            BetaStopReason.REFUSAL ->
                return@withContext Interpretation(reply = "Claude declined to interpret this.", needsClarification = true)
            BetaStopReason.MAX_TOKENS ->
                return@withContext Interpretation(reply = "That was too long to interpret.", needsClarification = true)
            else -> Unit
        }
        val json = response.content().mapNotNull { it.text().getOrNull()?.text() }.joinToString("")
        try {
            ClaudePrompt.parseReply(json)
        } catch (e: ClaudePrompt.BadReply) {
            Interpretation(reply = "Couldn't read Claude's reply: ${e.message}", needsClarification = true)
        }
    }

    companion object {
        private const val MAX_TOKENS = 8000L
    }
}
