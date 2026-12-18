package io.github.zangles.logsight.model

/** Monolog's levels (RFC 5424), from the least to the most severe. */
enum class LogLevel(val severity: Int) {
    UNKNOWN(0),
    DEBUG(100),
    INFO(200),
    NOTICE(250),
    WARNING(300),
    ERROR(400),
    CRITICAL(500),
    ALERT(550),
    EMERGENCY(600);

    companion object {
        private val byName = entries.associateBy { it.name }

        fun fromName(name: String): LogLevel = byName[name.uppercase()] ?: UNKNOWN
    }
}
