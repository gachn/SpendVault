package online.velozen.spendvault.parser

/**
 * Compiles a stored pattern body regex for matching with `find` / `containsMatchIn`.
 *
 * Patterns are written `(?i).*?…` so they read as "anywhere in the message". Under `find` the
 * leading lazy `.*?` is redundant — `find` already tries every start position in order and stops
 * at the first that matches, which is the same position the lazy prefix would settle on, so the
 * named groups are identical. It is not free, though: each start position re-expands `.*?` over
 * the rest of the body, making the scan quadratic in message length. On the builtin seeds that
 * was ~90% of parse time, so it is stripped here. The stored regex text is left as is.
 */
object PatternRegex {

    private val PREFIXES = listOf("(?i).*?" to "(?i)", ".*?" to "")

    fun compile(bodyRegex: String): Regex = Regex(optimize(bodyRegex))

    internal fun optimize(bodyRegex: String): String {
        for ((prefix, replacement) in PREFIXES) {
            if (bodyRegex.startsWith(prefix)) {
                val rest = bodyRegex.substring(prefix.length)
                // `.*??` / `.*?+` would mean something else; leave anything unusual alone.
                if (rest.isEmpty() || rest[0] in "?+*{") return bodyRegex
                return replacement + rest
            }
        }
        return bodyRegex
    }
}
