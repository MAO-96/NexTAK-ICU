package io.github.mao96.streamcore.config

object StreamName {
    const val MAX_STREAMS_PER_DEVICE = 5
    private val PATTERN = Regex("^[a-z0-9](?:[a-z0-9-]{0,62}[a-z0-9])?$")

    /** Server only accepts lowercase letters, digits and '-'. */
    fun isValid(name: String): Boolean = PATTERN.matches(name)

    /** Best-effort cleanup of user input into a valid name, or null. */
    fun sanitize(input: String): String? {
        val s = input.trim().lowercase()
            .replace(Regex("[^a-z0-9-]+"), "-")
            .replace(Regex("-{2,}"), "-")
            .trim('-')
            .take(64)
            .trim('-')
        return s.takeIf { isValid(it) }
    }
}
