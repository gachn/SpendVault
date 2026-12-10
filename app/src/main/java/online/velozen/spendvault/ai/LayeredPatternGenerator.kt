package online.velozen.spendvault.ai

import online.velozen.spendvault.parser.model.GeneratedPattern

/**
 * Tries [primary] first, falling back to [fallback] when primary is unusable (e.g. Free plan, AI
 * off, no key) or proposes nothing. Both get the real body; a remote primary masks it itself
 * (see [PatternGenerator]). docs/DESIGN.md §3.4.
 */
class LayeredPatternGenerator(
    private val primary: PatternGenerator,
    private val fallback: PatternGenerator,
) : PatternGenerator {

    override suspend fun generate(body: String, sender: String): GeneratedPattern? =
        primary.generate(body, sender) ?: fallback.generate(body, sender)
}
