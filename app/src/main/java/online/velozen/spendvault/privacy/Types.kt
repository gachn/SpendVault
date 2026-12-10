package online.velozen.spendvault.privacy

/**
 * Marks constructors that would let a caller build an outbound type from raw text without going
 * through [OutboundSanitizer]. Kotlin has no package-private visibility, so `internal` alone would
 * still let any class in the app module construct a [MaskedPayload]; this opt-in turns such use
 * outside `privacy/` into a compile error (PRIV-4: the masker is the only exit).
 */
@RequiresOptIn(
    message = "Only the privacy package may construct outbound types. Use OutboundSanitizer.",
    level = RequiresOptIn.Level.ERROR,
)
@Retention(AnnotationRetention.BINARY)
@Target(AnnotationTarget.CONSTRUCTOR, AnnotationTarget.FUNCTION, AnnotationTarget.CLASS)
annotation class MaskingInternals

/**
 * Typed placeholder that replaces a variable span of an SMS. [tag] is what appears between braces
 * in masked text: the first token of a type renders as `{AMOUNT}`, later ones as `{AMOUNT_2}`, ….
 */
enum class TokenType(val tag: String) {
    AMOUNT("AMOUNT"),
    BAL("BAL"),
    ACCT("ACCT"),
    MERCHANT("MERCHANT"),
    DATE("DATE"),
    TIME("TIME"),
    REF("REF"),
    NAME("NAME"),
    PHONE("PHONE"),
    EMAIL("EMAIL"),
    UPI("UPI"),
    OTP("OTP"),
    ADDRESS("ADDR"),
    URL("URL"),
    NUM("NUM"),
    ;

    companion object {
        private val byTag = entries.associateBy { it.tag }
        fun fromTag(tag: String): TokenType? = byTag[tag]
    }
}

/**
 * Message category as decided by the caller (the inbox classifier, or the finance pipeline that
 * already knows a message is a bank alert). Deliberately local to this package so `privacy/` does
 * not depend on the classifier.
 */
enum class OutboundCategory {
    /** Bank / card / wallet / UPI transaction or account alert. The only category ever sent (PRIV-3). */
    FINANCIAL,
    PROMOTIONAL,
    SERVICE,
    PERSONAL,
    OTP,
    SPAM,
    UNKNOWN,
}

/** Why a payload is leaving the device; carried on [MaskedPayload] for logging and auditing. */
enum class OutboundPurpose {
    AI_PATTERN_LEARN,
    AI_PROMO_CHECK,
    AI_MERCHANT_CONSOLIDATION,
    AI_CATEGORIZE,
    AI_SENDER_CLASSIFY,
    AI_SPENDING_RECAP,
    AI_SMS_CLEAN,
    PATTERN_SHARE,
}

/**
 * One masked span. Offsets are half-open: [sourceStart, sourceEnd) in the original text and
 * [maskedStart, maskedEnd) in the masked text (covering the braces). The original value is not
 * stored here; it lives only in the local [Unmasker].
 */
class MaskToken internal constructor(
    val id: String,
    val type: TokenType,
    val sourceStart: Int,
    val sourceEnd: Int,
    val maskedStart: Int,
    val maskedEnd: Int,
) {
    val placeholder: String get() = "{$id}"
    override fun toString(): String = "MaskToken($id, src=$sourceStart..$sourceEnd, masked=$maskedStart..$maskedEnd)"
}
