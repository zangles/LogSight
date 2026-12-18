package io.github.zangles.logsight.ui.detail

import com.intellij.icons.AllIcons
import com.intellij.openapi.fileEditor.OpenFileDescriptor
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.ui.CollectionListModel
import com.intellij.ui.ColoredListCellRenderer
import com.intellij.ui.ScrollPaneFactory
import com.intellij.ui.SimpleTextAttributes
import com.intellij.ui.components.JBList
import com.intellij.util.ui.JBUI
import io.github.zangles.logsight.LogSightBundle
import io.github.zangles.logsight.model.LogLevel
import io.github.zangles.logsight.ui.LevelStyle
import io.github.zangles.logsight.ui.withWriteIntent
import java.awt.Cursor
import java.awt.event.KeyAdapter
import java.awt.event.KeyEvent
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import javax.swing.JList
import javax.swing.ListSelectionModel
import javax.swing.SwingUtilities

/**
 * The exception, where it was thrown and its frames. A click on a frame opens its file at the
 * line; a click on the folded vendor frames shows them.
 */
class TracePanel(private val project: Project) {

    private val model = CollectionListModel<TraceRow>()
    private val list = JBList(model)

    val component = ScrollPaneFactory.createScrollPane(list, true)

    init {
        list.cellRenderer = Renderer()
        list.selectionMode = ListSelectionModel.SINGLE_SELECTION
        list.border = JBUI.Borders.empty(4, 0)
        list.addMouseListener(object : MouseAdapter() {
            override fun mouseClicked(e: MouseEvent) {
                if (!SwingUtilities.isLeftMouseButton(e)) return
                val index = rowAt(e) ?: return
                activate(index, focusEditor = e.clickCount >= 2)
            }
        })
        list.addMouseMotionListener(object : MouseAdapter() {
            override fun mouseMoved(e: MouseEvent) {
                val row = rowAt(e)?.let(model::getElementAt)
                val clickable = row is VendorFramesRow || (row is FrameRow && row.location?.path != null)
                list.cursor = if (clickable) Cursor.getPredefinedCursor(Cursor.HAND_CURSOR) else Cursor.getDefaultCursor()
            }
        })
        list.addKeyListener(object : KeyAdapter() {
            override fun keyPressed(e: KeyEvent) {
                if (e.keyCode == KeyEvent.VK_ENTER && list.selectedIndex >= 0) activate(list.selectedIndex, focusEditor = true)
            }
        })
    }

    fun show(rows: List<TraceRow>) {
        model.replaceAll(rows)
        if (rows.isNotEmpty()) list.ensureIndexIsVisible(0)
    }

    /** The row under the mouse; null below the last one. */
    private fun rowAt(e: MouseEvent): Int? {
        val index = list.locationToIndex(e.point)
        return index.takeIf { it >= 0 && list.getCellBounds(it, it)?.contains(e.point) == true }
    }

    private fun activate(index: Int, focusEditor: Boolean) {
        when (val row = model.getElementAt(index)) {
            is VendorFramesRow -> {
                model.remove(index)
                model.addAll(index, row.frames)
                list.selectedIndex = index
            }
            is FrameRow -> open(row, focusEditor)
            is ExceptionRow, null -> Unit
        }
    }

    private fun open(row: FrameRow, focusEditor: Boolean) {
        val location = row.location ?: return
        val path = location.path ?: return
        withWriteIntent {
            val file = LocalFileSystem.getInstance().refreshAndFindFileByNioFile(path) ?: return@withWriteIntent
            OpenFileDescriptor(project, file, maxOf((location.line ?: 1) - 1, 0), 0).navigate(focusEditor)
        }
    }

    private class Renderer : ColoredListCellRenderer<TraceRow>() {
        override fun customizeCellRenderer(list: JList<out TraceRow>, value: TraceRow?, index: Int, selected: Boolean, hasFocus: Boolean) {
            ipad = JBUI.insets(1, 8)
            when (value) {
                is ExceptionRow -> {
                    if (value.previous) {
                        append(LogSightBundle.message("detail.trace.previous") + "  ", SimpleTextAttributes.GRAYED_ITALIC_ATTRIBUTES)
                    }
                    val exception = value.exception
                    if (exception.className.isNotEmpty()) {
                        append(exception.className, SimpleTextAttributes(SimpleTextAttributes.STYLE_BOLD, LevelStyle.color(LogLevel.ERROR)))
                        if (exception.code.isNotEmpty() && exception.code != "0") {
                            append(" (code ${exception.code})", SimpleTextAttributes.GRAYED_ATTRIBUTES)
                        }
                        append(": ", SimpleTextAttributes.REGULAR_BOLD_ATTRIBUTES)
                    }
                    append(exception.message.lineSequence().joinToString(" ⏎ "), SimpleTextAttributes.REGULAR_BOLD_ATTRIBUTES)
                }
                is FrameRow -> {
                    append(value.label.padEnd(4) + " ", SimpleTextAttributes.GRAYED_ATTRIBUTES)
                    if (value.call.isNotEmpty()) {
                        append(value.call, if (value.vendor) SimpleTextAttributes.GRAYED_ATTRIBUTES else SimpleTextAttributes.REGULAR_ATTRIBUTES)
                        append("  ")
                    }
                    value.location?.let { location ->
                        val text = location.display + (location.line?.let { ":$it" } ?: "")
                        val style = when {
                            location.path == null -> SimpleTextAttributes.GRAYED_ATTRIBUTES
                            value.vendor -> SimpleTextAttributes(SimpleTextAttributes.STYLE_UNDERLINE, SimpleTextAttributes.GRAYED_ATTRIBUTES.fgColor)
                            else -> SimpleTextAttributes.LINK_ATTRIBUTES
                        }
                        append(text, style)
                    }
                }
                is VendorFramesRow -> {
                    icon = AllIcons.General.ArrowRight
                    append(LogSightBundle.message("detail.trace.vendorFrames", value.frames.size), SimpleTextAttributes.GRAYED_ITALIC_ATTRIBUTES)
                }
                null -> Unit
            }
        }
    }
}
