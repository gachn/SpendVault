package online.velozen.spendvault.ui.messages

/**
 * What an incoming Activity intent asks the UI to open: a thread (message notification tap), an
 * OTP on the inbox's OTP tab (OTP notification), a transaction (transaction notification) or the composer
 * (`sms:` / `smsto:` SENDTO / SEND intents, SPEC MSG-2). Pure parsing.
 */
sealed interface MessagingLaunch {
    data class OpenThread(val threadId: Long) : MessagingLaunch
    data class OpenOtp(val otpId: Long) : MessagingLaunch
    data class OpenTransaction(val transactionId: Long) : MessagingLaunch
    data class Compose(val addresses: List<String>, val body: String) : MessagingLaunch

    companion object {
        private val SCHEMES = setOf("sms", "smsto", "mms", "mmsto")

        /**
         * @param data the intent data URI as a string, e.g. `smsto:+9198…?body=hi`.
         * @param threadId the notification extra, or null.
         * @param bodyExtra `sms_body` / EXTRA_TEXT.
         * @param otpId OTP notification extra ([online.velozen.spendvault.otp.OtpNotifier.EXTRA_OPEN_OTP_ID]).
         * @param transactionId transaction notification extra.
         */
        fun from(
            action: String?,
            data: String?,
            threadId: Long?,
            bodyExtra: String?,
            otpId: Long? = null,
            transactionId: Long? = null,
        ): MessagingLaunch? {
            if (otpId != null && otpId > 0) return OpenOtp(otpId)
            if (transactionId != null && transactionId > 0) return OpenTransaction(transactionId)
            if (threadId != null) return OpenThread(threadId)
            if (action != "android.intent.action.SENDTO" && action != "android.intent.action.SEND" &&
                action != "android.intent.action.VIEW"
            ) return null
            val uri = data
            if (uri == null) {
                return if (action == "android.intent.action.SEND" && !bodyExtra.isNullOrEmpty()) {
                    Compose(emptyList(), bodyExtra)
                } else null
            }
            val scheme = uri.substringBefore(':', "").lowercase()
            if (scheme !in SCHEMES) return null
            val rest = uri.substringAfter(':').removePrefix("//")
            val recipientsPart = rest.substringBefore('?')
            val query = rest.substringAfter('?', "")
            val bodyFromUri = query.split('&')
                .firstOrNull { it.startsWith("body=") }
                ?.substringAfter('=')
                ?.let { decode(it) }
            val recipients = decode(recipientsPart)
                .split(',', ';')
                .map { it.trim() }
                .filter { it.isNotEmpty() }
            return Compose(recipients, bodyExtra ?: bodyFromUri ?: "")
        }

        private fun decode(s: String): String =
            runCatching { java.net.URLDecoder.decode(s.replace("+", "%2B"), "UTF-8") }.getOrDefault(s)
    }
}
