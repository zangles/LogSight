package io.github.zangles.logsight.ui

import com.intellij.icons.AllIcons
import com.intellij.openapi.Disposable
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonShortcuts
import com.intellij.openapi.actionSystem.DefaultActionGroup
import com.intellij.openapi.actionSystem.Separator
import com.intellij.openapi.fileChooser.FileChooser
import com.intellij.openapi.fileChooser.FileChooserDescriptorFactory
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.project.DumbAwareToggleAction
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.ui.SimpleToolWindowPanel
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.text.StringUtil
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.ui.ColoredTreeCellRenderer
import com.intellij.ui.PopupHandler
import com.intellij.ui.ScrollPaneFactory
import com.intellij.ui.SimpleTextAttributes
import com.intellij.ui.TreeSpeedSearch
import com.intellij.ui.treeStructure.Tree
import com.intellij.util.text.DateFormatUtil
import com.intellij.util.ui.tree.TreeUtil
import io.github.zangles.logsight.LogSightBundle
import io.github.zangles.logsight.files.FileFailure
import io.github.zangles.logsight.files.LogFile
import io.github.zangles.logsight.files.LogFileOperations
import io.github.zangles.logsight.files.LogFiles
import io.github.zangles.logsight.files.LogFolder
import io.github.zangles.logsight.files.LogNode
import io.github.zangles.logsight.settings.LogSightSettings
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicBoolean
import javax.swing.JTree
import javax.swing.Timer
import javax.swing.tree.DefaultMutableTreeNode
import javax.swing.tree.DefaultTreeModel
import javax.swing.tree.TreePath
import javax.swing.tree.TreeSelectionModel

/**
 * The log files of the project's logs folder, in their folders, the most recently changed first.
 * Selecting a file tells [onFileSelected]. The selected file, or the files of the selected folder,
 * can be emptied or deleted.
 */
class FilesTreePanel(
    private val project: Project,
    parentDisposable: Disposable,
    /** Files about to be deleted: whatever has them open should let go. */
    private val onBeforeDelete: (List<Path>) -> Unit,
    private val onFileSelected: (LogFile?) -> Unit,
) : SimpleToolWindowPanel(true, true) {

    private val settings = LogSightSettings.getInstance(project)
    private val model = DefaultTreeModel(DefaultMutableTreeNode())
    private val tree = Tree(model)
    private val scan = BackgroundTask(parentDisposable)
    private val changeFiles = BackgroundTask(parentDisposable)

    /** The folder as of the last scan. */
    private var root: LogFolder? = null
    private var firstScan = true

    /** True while the tree is rebuilt: the selection comes and goes, and only the end result counts. */
    private var updating = false

    /** Whether the folder is looked at every second for new and changed files. */
    private var live = true

    /** A scan is running; a poll waits for it rather than piling up. */
    private val scanning = AtomicBoolean(false)

    // Only while the tool window is on screen, so a hidden LogSight costs nothing.
    private val pollTimer = Timer(POLL_MS) { if (live && isShowing) refresh(poll = true) }

    init {
        tree.isRootVisible = false
        tree.showsRootHandles = true
        tree.selectionModel.selectionMode = TreeSelectionModel.SINGLE_TREE_SELECTION
        tree.cellRenderer = Renderer()
        TreeSpeedSearch.installOn(tree, true) { path -> (TreeUtil.getLastUserObject(path) as? LogNode)?.name ?: "" }
        tree.addTreeSelectionListener { if (!updating) onFileSelected(selectedFile()) }

        val clear = ClearAction()
        val delete = DeleteAction()
        delete.registerCustomShortcutSet(CommonShortcuts.getDelete(), tree)
        val actions = DefaultActionGroup(
            RefreshAction(), ChooseFolderAction(), CollapseAllAction(), Separator.getInstance(), PauseAction(), Separator.getInstance(), clear, delete,
        )
        PopupHandler.installPopupMenu(tree, DefaultActionGroup(clear, delete), "LogSight.FilesPopup")
        val toolbar = ActionManager.getInstance().createActionToolbar("LogSight.Files", actions, true)
        toolbar.targetComponent = tree
        setToolbar(toolbar.component)
        setContent(ScrollPaneFactory.createScrollPane(tree, true))

        project.messageBus.connect(parentDisposable).subscribe(LogSightSettings.TOPIC, LogSightSettings.Listener {
            firstScan = true
            refresh()
        })
        refresh()
        pollTimer.start()
        Disposer.register(parentDisposable) { pollTimer.stop() }
    }

    fun selectedFile(): LogFile? = TreeUtil.getLastUserObject(tree.selectionPath) as? LogFile

    /** Every log file of the last scan, the most recently changed first. */
    fun allFiles(): List<LogFile> = root?.files()?.sortedByDescending { it.modified }?.toList().orEmpty()

    /** Selects the file at [path], if the tree has it. */
    fun selectFile(path: Path) {
        val node = TreeUtil.treeNodeTraverser(model.root as DefaultMutableTreeNode)
            .find { ((it as DefaultMutableTreeNode).userObject as? LogFile)?.path == path } as DefaultMutableTreeNode? ?: return
        TreeUtil.selectPath(tree, TreePath(node.path), true)
    }

    /**
     * Reads the folder again, keeping what is expanded and selected. A [poll] (the live update) is
     * skipped while another scan is running.
     */
    fun refresh(poll: Boolean = false) {
        if (poll && scanning.get()) return
        val folder = settings.logsFolder
        if (!poll) tree.emptyText.text = LogSightBundle.message("files.scanning")
        scanning.set(true)
        scan.run({
            try {
                folder?.let(LogFiles::scan)
            } finally {
                scanning.set(false)
            }
        }) { root -> show(folder, root) }
    }

    private fun show(folder: Path?, root: LogFolder?) {
        this.root = root
        // Only sizes and dates changed (a log growing): the nodes are updated where they are, so the tree does not move.
        if (root != null && !firstScan && updateInPlace(root)) {
            onFileSelected(selectedFile())
            return
        }
        val expanded = if (firstScan) null else expandedFolders()
        val selected = selectedFile()?.path

        updating = true
        val rootNode = DefaultMutableTreeNode(root)
        root?.children?.forEach { addNode(rootNode, it) }
        model.setRoot(rootNode)

        tree.emptyText.clear()
        when {
            root == null -> {
                tree.emptyText.text = LogSightBundle.message("files.noFolder", folder?.toString() ?: "storage/logs")
                tree.emptyText.appendSecondaryText(LogSightBundle.message("files.chooseFolder"), SimpleTextAttributes.LINK_PLAIN_ATTRIBUTES) { chooseFolder() }
            }
            root.children.isEmpty() -> tree.emptyText.text = LogSightBundle.message("files.empty")
        }

        if (expanded == null) {
            TreeUtil.expandAll(tree)
        } else {
            TreeUtil.treeNodeTraverser(rootNode).forEach { node ->
                val folderNode = (node as DefaultMutableTreeNode).userObject as? LogFolder ?: return@forEach
                if (folderNode.path in expanded) tree.expandPath(TreePath(node.path))
            }
        }
        firstScan = false

        // The same file again, or the newest one on the first look.
        val toSelect = selected ?: root?.files()?.maxByOrNull { it.modified }?.path
        val node = toSelect?.let { path ->
            TreeUtil.treeNodeTraverser(rootNode).find { ((it as DefaultMutableTreeNode).userObject as? LogFile)?.path == path }
        } as DefaultMutableTreeNode?
        if (node != null) TreeUtil.selectPath(tree, TreePath(node.path), false)
        updating = false
        onFileSelected(selectedFile())
    }

    /**
     * Puts the scanned files and folders in the nodes they already have, when the tree holds the
     * same ones in the same order. False when something was added, removed or moved.
     */
    private fun updateInPlace(root: LogFolder): Boolean {
        val rootNode = model.root as? DefaultMutableTreeNode ?: return false
        val nodes = TreeUtil.treeNodeTraverser(rootNode).map { it as DefaultMutableTreeNode }.filter { it !== rootNode }.toList()
        val fresh = ArrayList<LogNode>()
        fun flatten(folder: LogFolder) {
            folder.children.forEach {
                fresh += it
                if (it is LogFolder) flatten(it)
            }
        }
        flatten(root)
        val same = nodes.size == fresh.size && nodes.indices.all { i ->
            val old = nodes[i].userObject as? LogNode
            old != null && old.path == fresh[i].path && old::class == fresh[i]::class
        }
        if (!same) return false
        rootNode.userObject = root
        nodes.forEachIndexed { i, node ->
            if (node.userObject != fresh[i]) {
                node.userObject = fresh[i]
                model.nodeChanged(node)
            }
        }
        return true
    }

    private fun addNode(parent: DefaultMutableTreeNode, item: LogNode) {
        val node = DefaultMutableTreeNode(item)
        parent.add(node)
        if (item is LogFolder) item.children.forEach { addNode(node, it) }
    }

    private fun expandedFolders(): Set<Path> =
        TreeUtil.collectExpandedUserObjects(tree).filterIsInstance<LogFolder>().map { it.path }.toSet()

    private fun chooseFolder() {
        val descriptor = FileChooserDescriptorFactory.createSingleFolderDescriptor()
            .withTitle(LogSightBundle.message("files.chooseFolder.title"))
        val current = settings.logsFolder?.let { LocalFileSystem.getInstance().findFileByNioFile(it) }
        val chosen = FileChooser.chooseFile(descriptor, project, current) ?: return
        settings.chooseLogsFolder(chosen.toNioPath())
    }

    /**
     * Closes every folder but those on the way to the selected file: its entries are the ones shown,
     * and a selection hidden in a closed folder would move to the folder, leaving no file selected.
     */
    private fun collapseAll() {
        val keep = tree.selectionPath?.takeIf { TreeUtil.getLastUserObject(it) is LogFile }
        updating = true
        try {
            for (row in tree.rowCount - 1 downTo 0) {
                val path = tree.getPathForRow(row) ?: continue
                if (keep != null && path.isDescendant(keep)) continue
                tree.collapsePath(path)
            }
        } finally {
            updating = false
        }
        keep?.let { tree.scrollPathToVisible(it) }
    }

    private inner class CollapseAllAction : DumbAwareAction(
        LogSightBundle.message("files.action.collapseAll"),
        LogSightBundle.message("files.action.collapseAll.description"),
        AllIcons.Actions.Collapseall,
    ) {
        override fun actionPerformed(e: AnActionEvent) = collapseAll()
        override fun getActionUpdateThread() = ActionUpdateThread.EDT
    }

    private inner class RefreshAction : DumbAwareAction(
        LogSightBundle.message("files.action.refresh"),
        null,
        AllIcons.Actions.Refresh,
    ) {
        override fun actionPerformed(e: AnActionEvent) = refresh()
        override fun getActionUpdateThread() = ActionUpdateThread.EDT
    }

    private inner class PauseAction : DumbAwareToggleAction(
        LogSightBundle.message("files.action.pause"),
        LogSightBundle.message("files.action.pause.description"),
        AllIcons.Actions.Pause,
    ) {
        override fun isSelected(e: AnActionEvent) = !live

        override fun setSelected(e: AnActionEvent, state: Boolean) {
            live = !state
            if (live) refresh(poll = true)
        }

        override fun getActionUpdateThread() = ActionUpdateThread.EDT
    }

    private inner class ChooseFolderAction : DumbAwareAction(
        LogSightBundle.message("files.action.chooseFolder"),
        null,
        AllIcons.Actions.MenuOpen,
    ) {
        override fun actionPerformed(e: AnActionEvent) = chooseFolder()
        override fun getActionUpdateThread() = ActionUpdateThread.EDT
    }

    /** What an action on the selection works on: the selected file, or every file of the selected folder. */
    private class Target(val node: LogNode, val files: List<LogFile>)

    private fun target(): Target? {
        val node = TreeUtil.getLastUserObject(tree.selectionPath) as? LogNode ?: return null
        val files = when (node) {
            is LogFile -> listOf(node)
            is LogFolder -> node.files().toList()
        }
        return Target(node, files).takeIf { files.isNotEmpty() }
    }

    /** Asks first, then empties or deletes the files of [target] off the EDT and reads the folder again. */
    private fun change(target: Target, delete: Boolean) {
        val prefix = if (delete) "files.delete" else "files.clear"
        val message = when (val node = target.node) {
            is LogFile -> LogSightBundle.message("$prefix.confirm.file", node.name, StringUtil.formatFileSize(node.size))
            is LogFolder -> LogSightBundle.message("$prefix.confirm.folder", target.files.size, node.name)
        }
        val answer = Messages.showYesNoDialog(
            project,
            message,
            LogSightBundle.message("$prefix.title"),
            LogSightBundle.message("$prefix.yes"),
            Messages.getCancelButton(),
            Messages.getWarningIcon(),
        )
        if (answer != Messages.YES) return

        val paths = target.files.map { it.path }
        if (delete) onBeforeDelete(paths)
        changeFiles.run({ if (delete) LogFileOperations.delete(paths) else LogFileOperations.clear(paths) }) { failures ->
            refresh()
            if (failures.isNotEmpty()) showFailures(failures, delete)
        }
    }

    private fun showFailures(failures: List<FileFailure>, delete: Boolean) {
        val details = failures.take(MAX_FAILURES_SHOWN).joinToString("\n") { "${it.path.fileName}: ${it.reason}" } +
            if (failures.size > MAX_FAILURES_SHOWN) "\n…" else ""
        Messages.showErrorDialog(
            project,
            LogSightBundle.message(if (delete) "files.delete.failed" else "files.clear.failed", failures.size) + "\n\n" + details,
            LogSightBundle.message(if (delete) "files.delete.title" else "files.clear.title"),
        )
    }

    private abstract inner class ChangeFilesAction(textKey: String, descriptionKey: String, icon: javax.swing.Icon, private val delete: Boolean) :
        DumbAwareAction(LogSightBundle.message(textKey), LogSightBundle.message(descriptionKey), icon) {

        override fun update(e: AnActionEvent) {
            e.presentation.isEnabled = target() != null
        }

        override fun actionPerformed(e: AnActionEvent) {
            target()?.let { change(it, delete) }
        }

        override fun getActionUpdateThread() = ActionUpdateThread.EDT
    }

    private inner class ClearAction : ChangeFilesAction("files.action.clear", "files.action.clear.description", AllIcons.Actions.GC, delete = false)

    private inner class DeleteAction : ChangeFilesAction("files.action.delete", "files.action.delete.description", AllIcons.General.Delete, delete = true)

    private class Renderer : ColoredTreeCellRenderer() {
        override fun customizeCellRenderer(
            tree: JTree,
            value: Any?,
            selected: Boolean,
            expanded: Boolean,
            leaf: Boolean,
            row: Int,
            hasFocus: Boolean,
        ) {
            when (val item = (value as? DefaultMutableTreeNode)?.userObject) {
                is LogFolder -> {
                    icon = AllIcons.Nodes.Folder
                    append(item.name)
                    append("  " + DateFormatUtil.formatPrettyDateTime(item.modified), SimpleTextAttributes.GRAYED_SMALL_ATTRIBUTES)
                }
                is LogFile -> {
                    icon = AllIcons.FileTypes.Text
                    append(item.name)
                    append(
                        "  " + StringUtil.formatFileSize(item.size) + " · " + DateFormatUtil.formatPrettyDateTime(item.modified),
                        SimpleTextAttributes.GRAYED_SMALL_ATTRIBUTES,
                    )
                }
            }
        }
    }

    private companion object {
        /** How often the folder is looked at for changes. */
        const val POLL_MS = 1000

        const val MAX_FAILURES_SHOWN = 10
    }
}
