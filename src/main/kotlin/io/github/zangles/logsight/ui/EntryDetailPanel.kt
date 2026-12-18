package io.github.zangles.logsight.ui

import com.intellij.icons.AllIcons
import com.intellij.openapi.Disposable
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.DefaultActionGroup
import com.intellij.openapi.editor.EditorFactory
import com.intellij.openapi.fileEditor.OpenFileDescriptor
import com.intellij.openapi.fileTypes.FileType
import com.intellij.openapi.fileTypes.FileTypeManager
import com.intellij.openapi.fileTypes.PlainTextFileType
import com.intellij.openapi.ide.CopyPasteManager
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.ui.EditorTextField
import com.intellij.ui.components.ActionLink
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBPanelWithEmptyText
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTabbedPane
import com.intellij.ui.components.JBTextArea
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import io.github.zangles.logsight.LogSightBundle
import io.github.zangles.logsight.files.LogFile
import io.github.zangles.logsight.model.LogEntryRef
import io.github.zangles.logsight.model.LogLevel
import io.github.zangles.logsight.parser.EntryParser
import io.github.zangles.logsight.parser.LogReader
import io.github.zangles.logsight.source.SourceLocator
import io.github.zangles.logsight.ui.detail.EntryView
import io.github.zangles.logsight.ui.detail.TracePanel
import java.awt.BorderLayout
import java.awt.CardLayout
import java.awt.Dimension
import java.awt.FlowLayout
import java.awt.Font
import java.awt.datatransfer.StringSelection
import java.io.IOException
import java.nio.file.Path
import javax.swing.JComponent
import javax.swing.JPanel

/**
 * The selected entry: level, time and channel on the first line, the message below it, and then
 * tabs for the trace, the context and the extra as indented JSON, and the entry as it is in the file.
 */
class EntryDetailPanel(private val project: Project, parentDisposable: Disposable) {

    private enum class Tab { TRACE, CONTEXT, EXTRA, RAW }

    private val loading = BackgroundTask(parentDisposable)
    private val locator = SourceLocator(project.basePath?.let { Path.of(it) })

    private val levelLabel = JBLabel()
    private val timeLabel = JBLabel()
    private val channelLabel = JBLabel().apply { foreground = UIUtil.getContextHelpForeground() }
    private val fileLink = ActionLink("") { openLogFile() }

    private val messageArea = JBTextArea().apply {
        isEditable = false
        lineWrap = true
        wrapStyleWord = true
        isOpaque = false
        border = JBUI.Borders.empty()
        font = JBUI.Fonts.label().deriveFont(Font.BOLD, JBUI.Fonts.label().size2D + 1f)
    }

    /** The message grows up to a few lines; a longer one scrolls. */
    private val messageScroll = object : JBScrollPane(messageArea) {
        override fun getPreferredSize(): Dimension {
            val size = super.getPreferredSize()
            val max = messageArea.getFontMetrics(messageArea.font).height * MESSAGE_LINES + insets.top + insets.bottom
            return Dimension(size.width, minOf(size.height, max))
        }
    }.apply {
        border = JBUI.Borders.empty()
        isOpaque = false
        viewport.isOpaque = false
    }

    private val tracePanel = TracePanel(project)
    private val contextViewer = viewer(jsonFileType(), softWraps = false)
    private val extraViewer = viewer(jsonFileType(), softWraps = false)
    private val rawViewer = viewer(PlainTextFileType.INSTANCE, softWraps = true)
    private val tabs = JBTabbedPane()

    /** The tab the user chose last; errors open on their trace anyway. */
    private var preferredTab = Tab.CONTEXT
    private var shownTabs: List<Tab> = emptyList()
    private var updatingTabs = false

    private var shown: Pair<LogFile, EntryView>? = null

    private val cards = CardLayout()
    val component = JPanel(cards)

    init {
        val actions = DefaultActionGroup(CopyEntryAction())
        val toolbar = ActionManager.getInstance().createActionToolbar("LogSight.Detail", actions, true)
        toolbar.targetComponent = tabs
        toolbar.component.isOpaque = false

        val firstLine = JPanel(BorderLayout()).apply {
            isOpaque = false
            add(JPanel(FlowLayout(FlowLayout.LEFT, JBUI.scale(10), 0)).apply {
                isOpaque = false
                add(levelLabel)
                add(timeLabel)
                add(channelLabel)
            }, BorderLayout.WEST)
            add(JPanel(FlowLayout(FlowLayout.RIGHT, JBUI.scale(4), 0)).apply {
                isOpaque = false
                add(fileLink)
                add(toolbar.component)
            }, BorderLayout.EAST)
        }
        val header = JPanel(BorderLayout(0, JBUI.scale(6))).apply {
            border = JBUI.Borders.compound(
                JBUI.Borders.customLineBottom(JBUI.CurrentTheme.ToolWindow.borderColor()),
                JBUI.Borders.empty(6, 2, 8, 10),
            )
            add(firstLine, BorderLayout.NORTH)
            add(JPanel(BorderLayout()).apply {
                isOpaque = false
                border = JBUI.Borders.emptyLeft(10)
                add(messageScroll, BorderLayout.CENTER)
            }, BorderLayout.CENTER)
        }
        tabs.addChangeListener {
            if (!updatingTabs) shownTabs.getOrNull(tabs.selectedIndex)?.let { preferredTab = it }
        }

        val content = JPanel(BorderLayout()).apply {
            add(header, BorderLayout.NORTH)
            add(tabs, BorderLayout.CENTER)
        }
        component.add(JBPanelWithEmptyText().withEmptyText(LogSightBundle.message("detail.empty")), CARD_EMPTY)
        component.add(content, CARD_ENTRY)
        cards.show(component, CARD_EMPTY)
    }

    /** The file and entry asked for last: asking again for the same one (a live update) leaves the detail as it is. */
    private var requested: Pair<Path, LogEntryRef>? = null

    fun show(file: LogFile?, entry: LogEntryRef?) {
        val key = if (file == null || entry == null) null else file.path to entry
        if (key == requested) return
        requested = key
        if (file == null || entry == null) {
            loading.cancel()
            shown = null
            cards.show(component, CARD_EMPTY)
            return
        }
        loading.run({
            val raw = try {
                LogReader.read(file.path, entry)
            } catch (e: IOException) {
                e.message ?: ""
            }
            EntryView.build(EntryParser.parse(raw), entry.lineNumber, locator)
        }) { view -> withWriteIntent { display(file, view) } }
    }

    private fun display(file: LogFile, view: EntryView) {
        shown = file to view
        val entry = view.entry
        val header = entry.header
        val level = header?.level ?: LogLevel.UNKNOWN
        levelLabel.text = LevelStyle.label(level)
        levelLabel.foreground = LevelStyle.color(level)
        levelLabel.font = JBUI.Fonts.label().asBold()
        timeLabel.text = header?.datetime?.replace('T', ' ') ?: ""
        channelLabel.text = header?.channel ?: ""
        fileLink.text = "${file.name}:${view.lineNumber}"
        fileLink.toolTipText = LogSightBundle.message("detail.openLogFile")

        val title = entry.message.trim().ifEmpty {
            entry.exceptions.firstOrNull()?.let { listOf(it.className, it.message).filter(String::isNotEmpty).joinToString(": ") } ?: ""
        }
        messageArea.text = title
        messageArea.caretPosition = 0
        messageScroll.isVisible = title.isNotEmpty()

        tracePanel.show(view.trace)
        setText(contextViewer, view.contextJson)
        setText(extraViewer, view.extraJson)
        setText(rawViewer, entry.raw)

        val available = buildList {
            if (view.trace.isNotEmpty()) add(Tab.TRACE)
            if (view.contextJson != null) add(Tab.CONTEXT)
            if (view.extraJson != null) add(Tab.EXTRA)
            add(Tab.RAW)
        }
        val wanted = when {
            Tab.TRACE in available -> Tab.TRACE
            preferredTab in available -> preferredTab
            Tab.CONTEXT in available -> Tab.CONTEXT
            else -> available.first()
        }
        updatingTabs = true
        try {
            if (available != shownTabs) {
                tabs.removeAll()
                // JBTabbedPane adds its insets to the border of each component it is given: the viewers,
                // added again and again, would shrink every time. A new wrapper takes them instead.
                available.forEach { tab ->
                    tabs.addTab(tabTitle(tab), JPanel(BorderLayout()).apply { add(tabComponent(tab), BorderLayout.CENTER) })
                }
                shownTabs = available
            } else {
                available.forEachIndexed { i, tab -> tabs.setTitleAt(i, tabTitle(tab)) }
            }
            tabs.selectedIndex = available.indexOf(wanted)
        } finally {
            updatingTabs = false
        }
        cards.show(component, CARD_ENTRY)
        component.revalidate()
    }

    private fun tabTitle(tab: Tab): String = when (tab) {
        Tab.TRACE -> LogSightBundle.message("detail.tab.exception")
        Tab.CONTEXT -> LogSightBundle.message("detail.tab.context")
        Tab.EXTRA -> LogSightBundle.message("detail.tab.extra")
        Tab.RAW -> LogSightBundle.message("detail.tab.raw")
    }

    private fun tabComponent(tab: Tab): JComponent = when (tab) {
        Tab.TRACE -> tracePanel.component
        Tab.CONTEXT -> contextViewer
        Tab.EXTRA -> extraViewer
        Tab.RAW -> rawViewer
    }

    private fun setText(viewer: EditorTextField, text: String?) {
        viewer.text = text ?: ""
        viewer.editor?.let { editor ->
            editor.caretModel.moveToOffset(0)
            editor.scrollingModel.scrollVertically(0)
        }
    }

    private fun openLogFile() {
        val (file, view) = shown ?: return
        withWriteIntent {
            val virtualFile = LocalFileSystem.getInstance().refreshAndFindFileByNioFile(file.path) ?: return@withWriteIntent
            OpenFileDescriptor(project, virtualFile, view.lineNumber - 1, 0).navigate(true)
        }
    }

    private fun viewer(fileType: FileType, softWraps: Boolean): EditorTextField =
        EditorTextField(EditorFactory.getInstance().createDocument(""), project, fileType, true, false).apply {
            setFontInheritedFromLAF(false)
            addSettingsProvider { editor ->
                editor.setVerticalScrollbarVisible(true)
                editor.setHorizontalScrollbarVisible(true)
                editor.settings.isLineNumbersShown = false
                editor.settings.isFoldingOutlineShown = true
                editor.settings.isUseSoftWraps = softWraps
                editor.settings.isCaretRowShown = false
                editor.setBorder(JBUI.Borders.empty(4, 4))
            }
        }

    private fun jsonFileType(): FileType = FileTypeManager.getInstance().getStdFileType("JSON")

    private inner class CopyEntryAction : DumbAwareAction(
        LogSightBundle.message("detail.action.copyEntry"),
        null,
        AllIcons.Actions.Copy,
    ) {
        override fun actionPerformed(e: AnActionEvent) {
            val raw = shown?.second?.entry?.raw ?: return
            CopyPasteManager.getInstance().setContents(StringSelection(raw))
        }

        override fun update(e: AnActionEvent) {
            e.presentation.isEnabled = shown != null
        }

        override fun getActionUpdateThread() = ActionUpdateThread.EDT
    }

    private companion object {
        const val CARD_EMPTY = "empty"
        const val CARD_ENTRY = "entry"
        const val MESSAGE_LINES = 4
    }
}
