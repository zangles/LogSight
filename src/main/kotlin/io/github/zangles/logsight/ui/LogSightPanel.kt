package io.github.zangles.logsight.ui

import com.intellij.ide.util.PropertiesComponent
import com.intellij.openapi.Disposable
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.Splitter
import com.intellij.openapi.wm.ToolWindow
import com.intellij.openapi.wm.ToolWindowFactory
import com.intellij.ui.OnePixelSplitter
import com.intellij.ui.content.ContentFactory
import com.intellij.util.ui.JBUI
import java.awt.event.ComponentAdapter
import java.awt.event.ComponentEvent

class LogSightToolWindowFactory : ToolWindowFactory, DumbAware {
    override fun createToolWindowContent(project: Project, toolWindow: ToolWindow) {
        val panel = LogSightPanel(project, toolWindow.disposable)
        toolWindow.contentManager.addContent(ContentFactory.getInstance().createContent(panel.component, null, false))
    }
}

/**
 * The files on the left, the entries of the selected file in the middle and the selected entry on
 * their right, or below them when the tool window is too narrow for three columns.
 */
class LogSightPanel(project: Project, parentDisposable: Disposable) {

    private val detail = EntryDetailPanel(project, parentDisposable)
    private val entries: EntriesPanel = EntriesPanel(
        parentDisposable,
        allFiles = { files.allFiles() },
        onEntrySelected = { file, entry -> detail.show(file, entry) },
        onOpenFile = { file -> files.selectFile(file.path) },
    )
    private val files: FilesTreePanel = FilesTreePanel(
        project,
        parentDisposable,
        onBeforeDelete = { paths -> entries.release(paths) },
        onFileSelected = { file -> entries.showFile(file) },
    )

    // Neither side goes below 15%: honoring minimum sizes would leave the divider almost nowhere to go.
    private val entriesAndDetail = OnePixelSplitter(false, 0.6f, 0.15f, 0.85f).apply {
        setHonorComponentsMinimumSize(false)
        firstComponent = entries.component
        secondComponent = detail.component
    }
    private var updatingLayout = false

    val component = OnePixelSplitter(false, "LogSight.FilesSplit", 0.2f).apply {
        firstComponent = files
        secondComponent = entriesAndDetail
    }

    init {
        entriesAndDetail.proportion = savedProportion(vertical = false)
        entriesAndDetail.addPropertyChangeListener(Splitter.PROP_PROPORTION) {
            if (!updatingLayout) PropertiesComponent.getInstance().setValue(proportionKey(entriesAndDetail.orientation), entriesAndDetail.proportion.toString())
        }
        entriesAndDetail.addComponentListener(object : ComponentAdapter() {
            override fun componentResized(e: ComponentEvent) = updateLayout()
        })
    }

    /** The detail on the right when there is room for it, below otherwise; with some slack so it does not flip back and forth at the edge. */
    private fun updateLayout() {
        val width = entriesAndDetail.width
        if (width <= 0) return
        val vertical = if (entriesAndDetail.orientation) width < JBUI.scale(SIDE_BY_SIDE_WIDTH) else width < JBUI.scale(SIDE_BY_SIDE_WIDTH - 120)
        if (vertical == entriesAndDetail.orientation) return
        updatingLayout = true
        try {
            entriesAndDetail.orientation = vertical
            entriesAndDetail.proportion = savedProportion(vertical)
        } finally {
            updatingLayout = false
        }
    }

    private fun proportionKey(vertical: Boolean) = if (vertical) "LogSight.EntriesDetail.Below" else "LogSight.EntriesDetail.Beside"

    private fun savedProportion(vertical: Boolean): Float =
        PropertiesComponent.getInstance().getValue(proportionKey(vertical))?.toFloatOrNull()?.takeIf { it in 0.15f..0.85f }
            ?: if (vertical) 0.55f else 0.6f

    private companion object {
        /** Wide enough for the entries' columns and a readable detail next to them. */
        const val SIDE_BY_SIDE_WIDTH = 1000
    }
}
