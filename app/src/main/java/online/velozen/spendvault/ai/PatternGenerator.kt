package online.velozen.spendvault.ai

import online.velozen.spendvault.parser.model.GeneratedPattern

/**
 * The pluggable pattern-learning slot. Given a real SMS, propose a pattern that can extract a
 * transaction from messages of this format, or null if it can't.
 *
 * Implementations receive the unmasked body. Any that sends text off the device must mask it
 * itself through [online.velozen.spendvault.privacy.OutboundSanitizer] (PRIV-4), as
 * [AiPatternGenerator] does. docs/DESIGN.md §3.4.
 */
interface PatternGenerator {

    suspend fun generate(body: String, sender: String): GeneratedPattern?
}
