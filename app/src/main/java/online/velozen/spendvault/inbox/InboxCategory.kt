package online.velozen.spendvault.inbox

/**
 * Smart-inbox tab a message belongs to. Every message gets exactly one (SPEC §5.2 INB-1).
 */
enum class InboxCategory {
    PERSONAL,
    TRANSACTION,
    OTP,
    OFFER,
    BILL_UPDATE,
    SPAM,
}

/**
 * Result of [InboxClassifier.classify].
 *
 * @property confidence 0.0–1.0; how sure the pipeline stage that decided is. Rules are 1.0,
 *   fall-throughs are low. UI may use this to show a "move to…" hint on low-confidence rows.
 * @property reason short machine-readable tag naming the stage that decided (for debugging
 *   and telemetry-free on-device diagnostics), e.g. `rule`, `otp`, `txn`, `spam`, `dlt-P`.
 */
data class InboxClassification(
    val category: InboxCategory,
    val confidence: Float,
    val reason: String,
)

/**
 * User override: "always show messages from [sender] in [category]" (SPEC §5.2 INB-4).
 *
 * [sender] may be given in any form the user saw it — `VM-HDFCBK`, `AX-HDFCBK-S`, `HDFCBK`,
 * `+91 98765 43210` or `9876543210`; it is matched on [SenderId.key], so a rule set on one
 * DLT header applies to the same brand from every operator prefix and suffix.
 */
data class SenderRule(
    val sender: String,
    val category: InboxCategory,
) {
    val key: String = SenderId.parse(sender).key
}
