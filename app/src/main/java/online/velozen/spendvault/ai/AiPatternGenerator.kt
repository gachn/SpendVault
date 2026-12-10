package online.velozen.spendvault.ai

import online.velozen.spendvault.data.prefs.AiConfigStore
import online.velozen.spendvault.parser.model.GeneratedPattern
import online.velozen.spendvault.util.AppLog

/**
 * Premium pattern learner: masks an SMS no existing pattern matched (PRIV-2), asks the configured
 * OpenRouter model (a stronger model than the Free-tier default, see [AiConfig.PREMIUM_DEFAULT_MODEL])
 * which placeholder holds which field, and builds the parsing regex locally from the template.
 * Returns null (never calls the network) unless the plan is Premium, AI is enabled, a key is
 * configured (see [AiConfigStore.isUsable]) and the SMS passes the category guard ([AiOutboundGate]).
 *
 * Used via [LayeredPatternGenerator], which falls back to [HeuristicPatternGenerator] whenever
 * this returns null, so Premium never parses worse than Free.
 */
class AiPatternGenerator(
    private val client: OpenRouterClient,
    private val aiConfigStore: AiConfigStore,
) : PatternGenerator {

    /**
     * False because this generator masks on its own: it needs the real body to category-check it
     * (PRIV-6) and to build the regex from the masked template, which [online.velozen.spendvault.privacy.OutboundSanitizer] does
     * before anything is sent. The old `Pii.mask` pre-pass would hide the values the template
     * needs to type.
     */
    override val requiresMasking: Boolean get() = false

    override suspend fun generate(body: String, sender: String): GeneratedPattern? {
        if (!aiConfigStore.isUsable()) return null
        val key = aiConfigStore.effectiveKey() ?: return null

        val masked = AiOutboundGate.mask(sender, body) ?: run {
            AppLog.aiSkipped("pattern_generate_premium", "category_not_sendable")
            return null
        }
        val prompt = PromptGenerator.build(listOf(masked))

        val model = aiConfigStore.effectiveModel()
        val content = when (val r = client.complete(key, model, prompt, operation = "pattern_generate_premium")) {
            is OpenRouterClient.Result.Success -> r.content
            is OpenRouterClient.Result.Failure -> {
                AppLog.aiSkipped("pattern_generate_premium", "call_failed: ${r.message}")
                return null
            }
        }

        val result = AiBatchResult.parseBatch(listOf(masked), content).single() ?: return null
        val bodyRegex = result.bodyRegex ?: return null
        return GeneratedPattern(
            name = result.name ?: "AI-learned pattern",
            bodyRegex = bodyRegex,
            senderRegex = result.senderRegex,
            fieldNotes = "premium AI ($model)",
            viaAi = true,
            promptText = prompt.text,
            responseText = content,
        )
    }
}
