package io.github.zangles.logsight.ui

import com.intellij.ui.JBColor
import com.intellij.ui.SimpleTextAttributes
import io.github.zangles.logsight.model.LogLevel
import java.awt.Color

/** How a level looks in the list and in the detail. */
object LevelStyle {

    private val RED = JBColor(Color(0xC9, 0x2A, 0x2A), Color(0xF7, 0x5C, 0x5C))
    private val ORANGE = JBColor(Color(0xB3, 0x5E, 0x00), Color(0xE0, 0x9B, 0x3D))
    private val BLUE = JBColor(Color(0x2F, 0x6F, 0xC2), Color(0x6B, 0xA6, 0xF2))
    private val TEAL = JBColor(Color(0x1F, 0x86, 0x7A), Color(0x4F, 0xC1, 0xB0))

    fun color(level: LogLevel): Color = when (level) {
        LogLevel.EMERGENCY, LogLevel.ALERT, LogLevel.CRITICAL, LogLevel.ERROR -> RED
        LogLevel.WARNING -> ORANGE
        LogLevel.NOTICE -> TEAL
        LogLevel.INFO -> BLUE
        LogLevel.DEBUG, LogLevel.UNKNOWN -> JBColor.GRAY
    }

    fun attributes(level: LogLevel): SimpleTextAttributes {
        val style = if (level.severity >= LogLevel.ERROR.severity) SimpleTextAttributes.STYLE_BOLD else SimpleTextAttributes.STYLE_PLAIN
        return SimpleTextAttributes(style, color(level))
    }

    fun label(level: LogLevel): String = if (level == LogLevel.UNKNOWN) "—" else level.name
}
