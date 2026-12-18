package io.github.zangles.logsight.ui

import com.intellij.openapi.ui.DialogWrapper
import com.intellij.openapi.ui.ValidationInfo
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBTextField
import com.intellij.util.ui.FormBuilder
import com.intellij.util.ui.JBUI
import io.github.zangles.logsight.LogSightBundle
import io.github.zangles.logsight.model.TypedDate
import java.awt.Component
import java.time.LocalDateTime
import javax.swing.JComponent

/** Asks for a range of dates, either end open. [fromText] and [toText] fill the fields. */
class TimeRangeDialog(parent: Component, fromText: String, toText: String) : DialogWrapper(parent, true) {

    private val fromField = JBTextField(fromText, 18)
    private val toField = JBTextField(toText, 18)

    val from: LocalDateTime? get() = TypedDate.parse(fromField.text, end = false)
    val to: LocalDateTime? get() = TypedDate.parse(toField.text, end = true)
    val fromText: String get() = fromField.text.trim()
    val toText: String get() = toField.text.trim()

    init {
        title = LogSightBundle.message("time.range.title")
        val example = LogSightBundle.message("time.range.example")
        fromField.emptyText.text = example
        toField.emptyText.text = example
        init()
    }

    override fun createCenterPanel(): JComponent = FormBuilder.createFormBuilder()
        .addLabeledComponent(LogSightBundle.message("time.range.from"), fromField)
        .addLabeledComponent(LogSightBundle.message("time.range.to"), toField)
        .addComponent(
            JBLabel(LogSightBundle.message("time.range.hint")).apply {
                foreground = JBUI.CurrentTheme.ContextHelp.FOREGROUND
                border = JBUI.Borders.emptyTop(6)
            },
        )
        .panel

    override fun getPreferredFocusedComponent(): JComponent = fromField

    override fun doValidate(): ValidationInfo? {
        if (fromText.isEmpty() && toText.isEmpty()) return ValidationInfo(LogSightBundle.message("time.range.empty"), fromField)
        if (fromText.isNotEmpty() && from == null) return ValidationInfo(LogSightBundle.message("time.range.invalid"), fromField)
        if (toText.isNotEmpty() && to == null) return ValidationInfo(LogSightBundle.message("time.range.invalid"), toField)
        val start = from
        val end = to
        if (start != null && end != null && start > end) return ValidationInfo(LogSightBundle.message("time.range.reversed"), toField)
        return null
    }
}
