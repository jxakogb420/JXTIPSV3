package com.example.data.remote

import com.example.BuildConfig

/**
 * Gestión centralizada y segura de claves API inyectadas en compilación desde `.env` / `.env.example`
 * mediante Secrets Gradle Plugin hacia [BuildConfig].
 *
 * Nunca almacena secretos literales ni expone claves completas en logs o estados de UI.
 */
object ApiKeyConfig {
    private val KNOWN_PLACEHOLDERS = setOf(
        "YOUR_API_FOOTBALL_KEY",
        "YOUR_SPORTMONKS_API_TOKEN",
        "YOUR_SPORTRADAR_API_KEY",
        "YOUR_ODDS_API_KEY",
        "YOUR_THE_ODDS_API_KEY",
        "MY_GEMINI_API_KEY",
        "null"
    )

    internal fun apiFootballKeyOrNull(): String? =
        sanitizedConfiguredKey(BuildConfig.API_FOOTBALL_KEY, "YOUR_API_FOOTBALL_KEY")

    internal fun sportmonksTokenOrNull(): String? =
        sanitizedConfiguredKey(BuildConfig.SPORTMONKS_API_TOKEN, "YOUR_SPORTMONKS_API_TOKEN")

    internal fun sportradarKeyOrNull(): String? =
        sanitizedConfiguredKey(BuildConfig.SPORTRADAR_API_KEY, "YOUR_SPORTRADAR_API_KEY")

    internal fun oddsApiKeyOrNull(): String? =
        sanitizedConfiguredKey(
            BuildConfig.ODDS_API_KEY,
            "YOUR_ODDS_API_KEY",
            "YOUR_THE_ODDS_API_KEY"
        )

    fun hasApiFootballKey(): Boolean = apiFootballKeyOrNull() != null
    fun hasSportmonksToken(): Boolean = sportmonksTokenOrNull() != null
    fun hasSportradarKey(): Boolean = sportradarKeyOrNull() != null
    fun hasOddsApiKey(): Boolean = oddsApiKeyOrNull() != null

    /**
     * Valida si un valor proveniente de `.env` / `BuildConfig` representa una credencial real
     * y no una cadena vacía o marcador de plantilla.
     */
    fun isConfiguredKey(rawValue: String?, vararg extraPlaceholders: String): Boolean =
        sanitizedConfiguredKey(rawValue, *extraPlaceholders) != null

    internal fun sanitizedConfiguredKey(rawValue: String?, vararg extraPlaceholders: String): String? {
        val candidate = rawValue?.trim().orEmpty()
        if (candidate.isEmpty()) return null
        if (candidate in KNOWN_PLACEHOLDERS) return null
        if (extraPlaceholders.any { it.equals(candidate, ignoreCase = true) }) return null
        if (candidate.startsWith("YOUR_", ignoreCase = true)) return null
        if (candidate.startsWith("MY_", ignoreCase = true)) return null
        if (candidate.startsWith("\${") && candidate.endsWith("}")) return null
        return candidate
    }

    /**
     * Enmascara parámetros de consulta sensibles (`api_token`, `apiKey`, `api_key`) antes de registrar URLs.
     */
    fun sanitizeLogLine(line: String): String {
        return line
            .replace(Regex("([?&](?:api_token|apiKey|api_key)=)[^&\\s]+", RegexOption.IGNORE_CASE), "$1***REDACTED***")
            .replace(Regex("((?:x-apisports-key|x-api-key|authorization)\\s*:\\s*).+", RegexOption.IGNORE_CASE), "$1***REDACTED***")
    }
}
