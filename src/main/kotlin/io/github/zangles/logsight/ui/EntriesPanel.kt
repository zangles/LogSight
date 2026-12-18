package io.github.zangles.logsight.ui

import com.intellij.icons.AllIcons
import com.intellij.openapi.Disposable
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.DefaultActionGroup
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.DumbAwareToggleAction
import com.intellij.openapi.ui.ComboBox
import com.intellij.openapi.util.Disposer
import com.intellij.ui.ColoredListCellRenderer
import com.intellij.ui.ColoredTableCellRenderer
import com.intellij.ui.DocumentAdapter
import com.intellij.ui.ScrollPaneFactory
import com.intellij.ui.SearchTextField
import com.intellij.ui.SimpleTextAttributes
import com.intellij.ui.components.JBCheckBox
import com.intellij.ui.components.JBLabel
import com.intellij.ui.table.JBTable
import com.intellij.util.Alarm
import com.intellij.util.ui.JBUI
import io.github.zangles.logsight.LogSightBundle
import io.github.zangles.logsight.files.GlobalSearch
import io.github.zangles.logsight.files.LogFile
import io.github.zangles.logsight.files.SearchHit
import io.github.zangles.logsight.files.SearchResult
import io.github.zangles.logsight.model.LogClock
import io.github.zangles.logsight.model.LogEntryRef
import io.github.zangles.logsight.model.LogLevel
import io.github.zangles.logsight.model.TimeBounds
import io.github.zangles.logsight.model.TimeFilter
import io.github.zangles.logsight.parser.EntryParser
import io.github.zangles.logsight.parser.LogIndex
import io.github.zangles.logsight.parser.LogIndexer
import io.github.zangles.logsight.parser.LogReader
import io.github.zangles.logsight.parser.LogTail
import io.github.zangles.logsight.parser.TailUpdate
import java.awt.BorderLayout
import java.awt.FlowLayout
import java.awt.Point
import java.awt.event.KeyAdapter
import java.awt.event.KeyEvent
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.io.IOException
import java.nio.file.Path
import java.text.NumberFormat
import java.time.Duration
import java.time.Instant
import java.util.BitSet
import javax.swing.DefaultComboBoxModel
import javax.swing.JList
import javax.swing.JPanel
import javax.swing.JTable
import javax.swing.JViewport
import javax.swing.ListSelectionModel
import javax.swing.SwingUtilities
import javax.swing.event.DocumentEvent
import javax.swing.table.AbstractTableModel

private val LOG = logger<EntriesPanel>()

/**
 * The entries of one log file: time, level, channel and the first line of the message, the newest
 * first. Only where each entry is gets kept; the message is read from the file when its row is shown.
 *
 * With *All files* ticked, a search looks in every log file and the table shows what it found, with
 * the file of each entry; a double-click opens the entry in its file.
 */
class EntriesPanel(
    parentDisposable: Disposable,
    /** Every log file, the newest first, for a search in all of them. */
    private val allFiles: () -> List<LogFile>,
    private val onEntrySelected: (LogFile?, LogEntryRef?) -> Unit,
    /** Asks for [LogFile] to be the file shown (the tree selects it, which calls [showFile]). */
    private val onOpenFile: (LogFile) -> Unit,
) : Disposable {

    private enum class Column { TIME, FILE, LEVEL, CHANNEL, MESSAGE }

    /** An item of the level filter: a level (null: all of them) and how many entries have it. */
    private data class LevelOption(val level: LogLevel?, val count: Int)

    /** An item of the time filter: a filter, or (null) the item that asks for a range of dates. */
    private class TimeOption(val label: String, val filter: TimeFilter?) {
        override fun toString() = label
    }

    private val model = EntriesModel()
    private val table = JBTable(model)
    private val searchField = SearchTextField(false)
    private val allFilesBox = JBCheckBox(LogSightBundle.message("entries.search.allFiles"))
    private val levelCombo = ComboBox<LevelOption>()
    private val timeCombo = ComboBox<TimeOption>()
    private val statusLabel = JBLabel().apply {
        foreground = JBUI.CurrentTheme.ContextHelp.FOREGROUND
        border = JBUI.Borders.empty(0, 8)
    }
    private val loading = BackgroundTask(this)
    private val searching = BackgroundTask(this)
    private val searchAlarm = Alarm(Alarm.ThreadToUse.SWING_THREAD, this)
    private val tailing = BackgroundTask(this)

    /** A whole read of the file is running; changes to it wait for it instead of being read twice. */
    private var loadingFile = false

    /** True while the rows are refilled: the selection comes and goes, and only the end result counts. */
    private var refilling = false

    private var file: LogFile? = null
    private var reader: LogReader? = null

    /** The level shown; null: all. */
    private var selectedLevel: LogLevel? = null
    private var updatingLevels = false
    private var updatingScope = false

    /** The dates shown. */
    private var timeFilter: TimeFilter = TimeFilter.Any

    /** The last range of dates chosen, kept in the list to pick again; with what was typed for it. */
    private var customRange: TimeOption? = null
    private var rangeTexts = "" to ""
    private var updatingTimes = false

    /** An entry to select once its file is shown (after a double-click on a search result). */
    private var wanted: Pair<Path, Long>? = null

    val component = JPanel(BorderLayout())

    init {
        Disposer.register(parentDisposable, this)

        table.setShowGrid(false)
        table.intercellSpacing = JBUI.emptySize()
        table.tableHeader.reorderingAllowed = false
        table.selectionModel.selectionMode = ListSelectionModel.SINGLE_SELECTION
        table.setDefaultRenderer(Any::class.java, Renderer())
        table.emptyText.text = LogSightBundle.message("entries.noFile")
        configureColumns()
        table.selectionModel.addListSelectionListener { e ->
            if (!e.valueIsAdjusting && !refilling) selectionChanged()
        }
        table.addMouseListener(object : MouseAdapter() {
            override fun mouseClicked(e: MouseEvent) {
                if (SwingUtilities.isLeftMouseButton(e) && e.clickCount == 2) openSelectedInFile()
            }
        })
        table.addKeyListener(object : KeyAdapter() {
            override fun keyPressed(e: KeyEvent) {
                if (e.keyCode == KeyEvent.VK_ENTER) {
                    openSelectedInFile()
                    e.consume()
                }
            }
        })

        searchField.textEditor.emptyText.text = LogSightBundle.message("entries.search.placeholder")
        searchField.addDocumentListener(object : DocumentAdapter() {
            override fun textChanged(e: DocumentEvent) {
                searchAlarm.cancelAllRequests()
                searchAlarm.addRequest({ search() }, SEARCH_DELAY_MS)
            }
        })
        allFilesBox.toolTipText = LogSightBundle.message("entries.search.allFiles.tooltip")
        allFilesBox.addActionListener {
            if (updatingScope) return@addActionListener
            searchField.textEditor.emptyText.text = LogSightBundle.message(
                if (allFilesBox.isSelected) "entries.search.placeholder.all" else "entries.search.placeholder",
            )
            if (!allFilesBox.isSelected) {
                model.setResults(null)
                configureColumns()
                refreshLevels()
            }
            search()
        }

        levelCombo.renderer = LevelRenderer()
        levelCombo.addActionListener {
            if (updatingLevels) return@addActionListener
            selectedLevel = (levelCombo.selectedItem as? LevelOption)?.level
            applyFilter()
        }
        refreshLevels()

        timeCombo.toolTipText = LogSightBundle.message("time.tooltip")
        timeCombo.addActionListener {
            if (updatingTimes) return@addActionListener
            val option = timeCombo.selectedItem as? TimeOption ?: return@addActionListener
            val filter = option.filter
            if (filter == null) {
                // Once the list has closed.
                ApplicationManager.getApplication().invokeLater({ askForRange() }, ModalityState.stateForComponent(component))
            } else if (filter != timeFilter) {
                timeFilter = filter
                applyFilter()
            }
        }
        refreshTimes()

        val toolbar = ActionManager.getInstance().createActionToolbar("LogSight.Entries", DefaultActionGroup(NewestFirstToggle()), true)
        toolbar.targetComponent = table

        val searchRow = JPanel(BorderLayout()).apply {
            add(searchField.apply { border = JBUI.Borders.empty(2, 4) }, BorderLayout.CENTER)
            add(allFilesBox.apply { border = JBUI.Borders.empty(0, 4, 0, 8) }, BorderLayout.EAST)
        }
        val filterRow = JPanel(BorderLayout()).apply {
            add(JPanel(FlowLayout(FlowLayout.LEFT, JBUI.scale(4), 0)).apply {
                add(levelCombo)
                add(timeCombo)
                add(toolbar.component)
            }, BorderLayout.WEST)
            add(statusLabel, BorderLayout.EAST)
        }
        val top = JPanel(BorderLayout()).apply {
            border = JBUI.Borders.compound(
                JBUI.Borders.customLineBottom(JBUI.CurrentTheme.ToolWindow.borderColor()),
                JBUI.Borders.emptyBottom(2),
            )
            add(searchRow, BorderLayout.CENTER)
            add(filterRow, BorderLayout.SOUTH)
        }
        component.add(top, BorderLayout.NORTH)
        component.add(ScrollPaneFactory.createScrollPane(table, true), BorderLayout.CENTER)
    }

    /**
     * Shows the entries of [newFile]. The same file again with another size or date (it grew) reads
     * only what was added, keeping the selection and the scroll.
     */
    fun showFile(newFile: LogFile?) {
        if (newFile == file) return
        val samePath = newFile != null && newFile.path == file?.path
        file = newFile
        if (newFile != null && samePath && model.index != null && !loadingFile) {
            tail(newFile)
            return
        }
        if (!samePath) {
            // Another file: nothing of the last one stays on screen while this one loads,
            // and a search in all files ends, since a file was chosen.
            searching.cancel()
            leaveAllFiles()
            closeReader()
            model.setIndex(null)
            refreshLevels()
            updateStatus()
        }
        if (newFile == null) {
            loading.cancel()
            tailing.cancel()
            loadingFile = false
            table.emptyText.text = LogSightBundle.message("entries.noFile")
            onEntrySelected(null, null)
            return
        }
        load(newFile)
    }

    /** Reads the whole file. */
    private fun load(newFile: LogFile) {
        table.emptyText.text = LogSightBundle.message("entries.loading")
        tailing.cancel()
        loadingFile = true
        loading.run({ LogIndexer.index(newFile.path) }) { index ->
            loadingFile = false
            closeReader()
            reader = openReader(newFile.path)
            model.setIndex(index)
            refreshLevels()
            table.emptyText.text = LogSightBundle.message("entries.empty")
            if (searchField.text.isNotBlank()) search() else applyFilter(selectFirst = true)
        }
    }

    private class TailResult(val update: TailUpdate, val matches: BitSet?)

    /**
     * Reads what was added to the shown file and adds its entries; the entries of a file search are
     * searched too. A file that shrank or was replaced is read again whole.
     */
    private fun tail(target: LogFile) {
        val previous = model.index ?: return
        val query = searchField.text.trim().takeIf { it.isNotEmpty() && !allFilesBox.isSelected }
        tailing.run({
            val update = LogTail.update(target.path, previous) ?: return@run null
            val matches = if (query != null && update.changed) {
                BitSet().also { bits ->
                    LogReader(target.path).use { reader ->
                        for (i in update.firstChanged until update.index.entries.size) {
                            if (reader.read(update.index.entries[i]).contains(query, ignoreCase = true)) bits.set(i)
                        }
                    }
                }
            } else {
                null
            }
            TailResult(update, matches)
        }) { result ->
            if (file?.path != target.path) return@run
            when {
                result == null -> load(target)
                result.update.changed -> {
                    model.update(result.update, result.matches)
                    if (!model.global) {
                        refreshLevels()
                        applyFilter(live = true)
                    }
                }
            }
        }
    }

    private fun openReader(path: Path): LogReader? = try {
        LogReader(path)
    } catch (e: IOException) {
        LOG.info(e)
        null
    }

    private fun closeReader() {
        try {
            reader?.close()
        } catch (_: IOException) {
        }
        reader = null
    }

    private fun select(row: Int, scroll: Boolean = true) {
        table.selectionModel.setSelectionInterval(row, row)
        if (scroll) table.scrollRectToVisible(table.getCellRect(row, 0, true))
    }

    /** The file and byte offset of the selected entry, which stay the same when the rows change. */
    private fun selectedKey(): Pair<Path, Long>? {
        val row = table.selectedRow.takeIf { it >= 0 } ?: return null
        val entryFile = model.fileAt(row) ?: return null
        val entry = model.entryAt(row) ?: return null
        return entryFile.path to entry.offset
    }

    private fun selectionChanged() {
        val row = table.selectedRow
        if (row < 0) {
            onEntrySelected(if (model.global) null else file, null)
        } else {
            onEntrySelected(model.fileAt(row), model.entryAt(row))
        }
    }

    /** A search result opens in its file, with the entry selected. */
    private fun openSelectedInFile() {
        if (!model.global) return
        val row = table.selectedRow.takeIf { it >= 0 } ?: return
        val target = model.fileAt(row) ?: return
        val entry = model.entryAt(row) ?: return
        wanted = target.path to entry.offset
        leaveAllFiles()
        onOpenFile(target)
        // The same file as before is not shown again: show its entries here.
        if (target.path == file?.path) search()
    }

    private fun leaveAllFiles() {
        if (!allFilesBox.isSelected && !model.global) return
        updatingScope = true
        try {
            allFilesBox.isSelected = false
            searchField.textEditor.emptyText.text = LogSightBundle.message("entries.search.placeholder")
        } finally {
            updatingScope = false
        }
        model.setResults(null)
        configureColumns()
        refreshLevels()
    }

    // ---- filter and search

    private fun search() {
        val query = searchField.text.trim()
        if (query.isEmpty()) {
            searching.cancel()
            model.matches = null
            if (model.global) {
                model.setResults(null)
                configureColumns()
                refreshLevels()
            }
            applyFilter()
            return
        }
        if (allFilesBox.isSelected) searchAllFiles(query) else searchFile(query)
    }

    /** Finds the entries of the shown file that hold the search text, off the EDT, then shows only those. */
    private fun searchFile(query: String) {
        val index = model.index
        val path = file?.path
        if (index == null || path == null) return
        statusLabel.text = LogSightBundle.message("entries.searching")
        searching.run({ run ->
            val matches = BitSet(index.entries.size)
            LogReader(path).use { reader ->
                index.entries.forEachIndexed { i, entry ->
                    if (!searching.isCurrent(run)) return@run matches
                    if (reader.read(entry).contains(query, ignoreCase = true)) matches.set(i)
                }
            }
            matches
        }) { matches ->
            model.matches = matches
            applyFilter(selectFirst = true)
        }
    }

    private fun searchAllFiles(query: String) {
        val files = allFiles()
        statusLabel.text = LogSightBundle.message("entries.searchingFiles", 0, files.size)
        searching.run({ run ->
            GlobalSearch.search(
                files,
                query,
                isCancelled = { !searching.isCurrent(run) },
                progress = { done ->
                    ApplicationManager.getApplication().invokeLater({
                        if (searching.isCurrent(run)) statusLabel.text = LogSightBundle.message("entries.searchingFiles", done, files.size)
                    }, ModalityState.any())
                },
            )
        }) { result ->
            model.setResults(result)
            configureColumns()
            refreshLevels()
            table.emptyText.text = LogSightBundle.message("entries.noMatches")
            applyFilter(selectFirst = true)
        }
    }

    /**
     * Shows the rows that pass the level filter. The selected entry stays selected; after a new
     * file or search, [selectFirst] selects the first row instead of none. A [live] update (new
     * entries) keeps what is on screen where it is, or follows the new entries when the view is at
     * their end of the list (the top with the newest first).
     */
    private fun applyFilter(selectFirst: Boolean = false, live: Boolean = false) {
        val keep = wanted?.takeIf { !model.global && it.first == file?.path }?.also { wanted = null } ?: selectedKey()
        val viewport = table.parent as? JViewport
        val view = viewport?.viewPosition
        val atTop = view == null || view.y <= 0
        val atBottom = viewport != null && view != null && view.y + viewport.extentSize.height >= table.height - 1
        val rowsBefore = model.rowCount

        refilling = true
        try {
            model.filter(selectedLevel, timeFilter)
            val row = keep?.let { (path, offset) -> model.rowOf { f, e -> f?.path == path && e.offset == offset } } ?: -1
            when {
                row >= 0 -> select(row, scroll = !live)
                selectFirst && model.rowCount > 0 -> select(0)
            }
        } finally {
            refilling = false
        }
        updateStatus()
        selectionChanged()

        val added = model.rowCount - rowsBefore
        if (live && added > 0 && viewport != null && view != null) {
            viewport.parent?.validate()
            if (model.newestFirst) {
                if (!atTop) viewport.viewPosition = Point(view.x, view.y + added * table.rowHeight)
            } else if (atBottom) {
                table.scrollRectToVisible(table.getCellRect(model.rowCount - 1, 0, true))
            }
        }
    }

    /** Fills the level filter with the levels of what is shown and how many entries have each. */
    private fun refreshLevels() {
        val counts = model.levelCounts
        val options = buildList {
            add(LevelOption(null, counts.values.sum()))
            LogLevel.entries.reversed().filter { it != LogLevel.UNKNOWN }.forEach { level ->
                val count = counts[level] ?: 0
                // A chosen level stays even where there is none of it, so it applies to every file.
                if (count > 0 || level == selectedLevel) add(LevelOption(level, count))
            }
        }
        updatingLevels = true
        try {
            levelCombo.model = DefaultComboBoxModel(options.toTypedArray())
            levelCombo.selectedItem = options.first { it.level == selectedLevel }
        } finally {
            updatingLevels = false
        }
    }

    /** Fills the time filter: the usual spans, the last range chosen and the item to choose another. */
    private fun refreshTimes() {
        val options = buildList {
            add(TimeOption(LogSightBundle.message("time.any"), TimeFilter.Any))
            TIME_SPANS.forEach { (key, duration) -> add(TimeOption(LogSightBundle.message(key), TimeFilter.Last(duration))) }
            customRange?.let(::add)
            add(TimeOption(LogSightBundle.message("time.custom"), null))
        }
        updatingTimes = true
        try {
            timeCombo.model = DefaultComboBoxModel(options.toTypedArray())
            timeCombo.selectedItem = options.firstOrNull { it.filter == timeFilter } ?: options.first()
        } finally {
            updatingTimes = false
        }
    }

    private fun askForRange() {
        val dialog = TimeRangeDialog(component, rangeTexts.first, rangeTexts.second)
        if (dialog.showAndGet()) {
            rangeTexts = dialog.fromText to dialog.toText
            val range = TimeFilter.Range(dialog.from, dialog.to)
            val label = when {
                dialog.fromText.isEmpty() -> LogSightBundle.message("time.range.until", dialog.toText)
                dialog.toText.isEmpty() -> LogSightBundle.message("time.range.since", dialog.fromText)
                else -> LogSightBundle.message("time.range.between", dialog.fromText, dialog.toText)
            }
            customRange = TimeOption(label, range)
            timeFilter = range
            refreshTimes()
            applyFilter()
        } else {
            // Back to what was shown before.
            refreshTimes()
        }
    }

    /** Lets go of the files in [paths], which are about to be deleted. */
    fun release(paths: List<Path>) {
        if (file?.path !in paths) return
        loading.cancel()
        tailing.cancel()
        searching.cancel()
        loadingFile = false
        closeReader()
    }

    private fun updateStatus() {
        val results = model.results
        statusLabel.text = when {
            results != null -> {
                val total = results.hits.size
                val shown = if (model.rowCount == total) format(total) else LogSightBundle.message("entries.ofTotal", format(model.rowCount), format(total))
                LogSightBundle.message("entries.matchesInFiles", shown, results.filesWithHits) +
                    if (results.truncated) " " + LogSightBundle.message("entries.truncated") else ""
            }
            model.index == null -> ""
            else -> {
                val total = model.index?.entries?.size ?: 0
                if (model.rowCount == total) {
                    LogSightBundle.message("entries.count", format(total))
                } else {
                    LogSightBundle.message("entries.countFiltered", format(model.rowCount), format(total))
                }
            }
        }
    }

    private fun configureColumns() {
        model.columns.forEachIndexed { i, column ->
            val tableColumn = table.columnModel.getColumn(i)
            when (column) {
                Column.TIME -> tableColumn.apply { preferredWidth = JBUI.scale(150); maxWidth = JBUI.scale(220) }
                Column.FILE -> tableColumn.apply { preferredWidth = JBUI.scale(220); maxWidth = JBUI.scale(420) }
                Column.LEVEL -> tableColumn.apply { preferredWidth = JBUI.scale(90); maxWidth = JBUI.scale(120) }
                Column.CHANNEL -> tableColumn.apply { preferredWidth = JBUI.scale(140); maxWidth = JBUI.scale(320) }
                Column.MESSAGE -> tableColumn.preferredWidth = JBUI.scale(600)
            }
        }
    }

    private inner class NewestFirstToggle : DumbAwareToggleAction(
        LogSightBundle.message("entries.action.newestFirst"),
        null,
        AllIcons.ObjectBrowser.SortByType,
    ) {
        override fun isSelected(e: AnActionEvent) = model.newestFirst

        override fun setSelected(e: AnActionEvent, state: Boolean) {
            model.newestFirst = state
            applyFilter()
        }

        override fun getActionUpdateThread() = ActionUpdateThread.EDT
    }

    override fun dispose() = closeReader()

    // ---- table

    /**
     * The rows that pass the filter, in the order shown: the entries of the file, or with a search in
     * all files, what it found. Messages of the file's entries are read as their rows are drawn.
     */
    private inner class EntriesModel : AbstractTableModel() {
        var index: LogIndex? = null
            private set

        /** Entries of the file that hold the search text, by their position in it; null without a search. */
        var matches: BitSet? = null

        /** What a search in all files found; null when the table shows one file. */
        var results: SearchResult? = null
            private set

        val global: Boolean get() = results != null
        var newestFirst = true
        var levelCounts: Map<LogLevel, Int> = emptyMap()
            private set
        var columns: List<Column> = FILE_COLUMNS
            private set

        /** Positions of the rows, top to bottom: in the file's entries, or in the search results. */
        private var rows = IntArray(0)

        /** Messages of the rows already drawn, by position in the file. */
        private val summaries = object : LinkedHashMap<Int, String>(256, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, String>) = size > SUMMARY_CACHE
        }

        fun setIndex(newIndex: LogIndex?) {
            index = newIndex
            matches = null
            summaries.clear()
            if (global) return
            countLevels()
            rows = IntArray(0)
            fireTableDataChanged()
        }

        /** The file grew: [TailUpdate.firstChanged] and the entries after it are new or changed. */
        fun update(tail: TailUpdate, newMatches: BitSet?) {
            val first = tail.firstChanged
            index = tail.index
            summaries.keys.removeIf { it >= first }
            matches?.let { bits ->
                bits.clear(first, maxOf(first, bits.length()))
                newMatches?.let(bits::or)
            }
            if (!global) countLevels()
        }

        fun setResults(newResults: SearchResult?) {
            if (newResults == null && results == null) return
            results = newResults
            columns = if (newResults == null) FILE_COLUMNS else GLOBAL_COLUMNS
            countLevels()
            rows = IntArray(0)
            fireTableStructureChanged()
        }

        private fun countLevels() {
            val levels = results?.hits?.map { it.entry.level } ?: index?.entries?.map { it.level }.orEmpty()
            levelCounts = levels.groupingBy { it }.eachCount()
        }

        fun filter(level: LogLevel?, time: TimeFilter) {
            fun passes(entryLevel: LogLevel) = level == null || entryLevel == level
            val now = Instant.now()
            val results = results
            rows = if (results != null) {
                // Each file has its own clock.
                val boundsByFile = HashMap<Path, TimeBounds>()
                fun inTime(hit: SearchHit): Boolean {
                    val bounds = boundsByFile.getOrPut(hit.file.path) {
                        TimeBounds.of(time, LogClock.offset(results.lastDates[hit.file.path], hit.file.modified), now) ?: return true
                    }
                    return bounds.passes(hit.entry.header)
                }
                val hits = results.hits // newest first
                val order = if (newestFirst) hits.indices else hits.indices.reversed()
                order.filter { passes(hits[it].entry.level) && inTime(hits[it]) }.toIntArray()
            } else {
                val entries = index?.entries.orEmpty()
                val matches = matches
                val lastDate = entries.lastOrNull { it.header != null }?.header?.datetime
                val bounds = TimeBounds.of(time, LogClock.offset(lastDate, file?.modified ?: now.toEpochMilli()), now)
                val order = if (newestFirst) entries.indices.reversed() else entries.indices
                order.filter { i ->
                    passes(entries[i].level) && (matches == null || matches[i]) && (bounds == null || bounds.passes(entries[i].header))
                }.toIntArray()
            }
            fireTableDataChanged()
        }

        fun entryAt(row: Int): LogEntryRef? {
            val position = rows.getOrElse(row) { -1 }
            return results?.hits?.getOrNull(position)?.entry ?: if (global) null else index?.entries?.getOrNull(position)
        }

        fun fileAt(row: Int): LogFile? = if (global) results?.hits?.getOrNull(rows.getOrElse(row) { -1 })?.file else file

        fun rowOf(predicate: (LogFile?, LogEntryRef) -> Boolean): Int? =
            (0 until rowCount).firstOrNull { row -> entryAt(row)?.let { predicate(fileAt(row), it) } == true }

        override fun getRowCount() = rows.size
        override fun getColumnCount() = columns.size

        override fun getColumnName(column: Int): String = when (columns[column]) {
            Column.TIME -> LogSightBundle.message("entries.column.time")
            Column.FILE -> LogSightBundle.message("entries.column.file")
            Column.LEVEL -> LogSightBundle.message("entries.column.level")
            Column.CHANNEL -> LogSightBundle.message("entries.column.channel")
            Column.MESSAGE -> LogSightBundle.message("entries.column.message")
        }

        override fun getValueAt(row: Int, column: Int): Any {
            val entry = entryAt(row) ?: return ""
            return when (columns[column]) {
                Column.TIME -> entry.header?.datetime?.take(19)?.replace('T', ' ') ?: ""
                Column.FILE -> fileAt(row) ?: ""
                Column.LEVEL -> entry.level
                Column.CHANNEL -> entry.header?.channel ?: ""
                Column.MESSAGE -> results?.hits?.getOrNull(rows[row])?.summary ?: summary(rows[row], entry)
            }
        }

        private fun summary(position: Int, entry: LogEntryRef): String =
            summaries.getOrPut(position) {
                val text = try {
                    reader?.read(entry) ?: ""
                } catch (e: IOException) {
                    LOG.info(e)
                    ""
                }
                EntryParser.summary(text)
            }
    }

    private inner class Renderer : ColoredTableCellRenderer() {
        override fun customizeCellRenderer(table: JTable, value: Any?, selected: Boolean, hasFocus: Boolean, row: Int, column: Int) {
            toolTipText = null
            border = JBUI.Borders.empty(0, 4)
            val kind = model.columns.getOrNull(table.convertColumnIndexToModel(column))
            when {
                value is LogLevel -> append(LevelStyle.label(value), LevelStyle.attributes(value))
                value is LogFile -> {
                    append(value.name, SimpleTextAttributes.GRAYED_ATTRIBUTES)
                    toolTipText = value.path.toString()
                }
                else -> append(
                    value?.toString() ?: "",
                    if (kind == Column.MESSAGE) SimpleTextAttributes.REGULAR_ATTRIBUTES else SimpleTextAttributes.GRAYED_ATTRIBUTES,
                )
            }
        }
    }

    private class LevelRenderer : ColoredListCellRenderer<LevelOption>() {
        override fun customizeCellRenderer(list: JList<out LevelOption>, value: LevelOption?, index: Int, selected: Boolean, hasFocus: Boolean) {
            val option = value ?: return
            val level = option.level
            if (level == null) {
                append(LogSightBundle.message("entries.levels.all"))
            } else {
                append(level.name, LevelStyle.attributes(level))
            }
            append("  " + format(option.count), SimpleTextAttributes.GRAYED_ATTRIBUTES)
        }
    }

    private companion object {
        val FILE_COLUMNS = listOf(Column.TIME, Column.LEVEL, Column.CHANNEL, Column.MESSAGE)
        val GLOBAL_COLUMNS = listOf(Column.TIME, Column.FILE, Column.LEVEL, Column.CHANNEL, Column.MESSAGE)
        const val SEARCH_DELAY_MS = 300
        const val SUMMARY_CACHE = 5000

        /** The spans of the time filter, with the key of their name. */
        val TIME_SPANS = listOf(
            "time.last15m" to Duration.ofMinutes(15),
            "time.lastHour" to Duration.ofHours(1),
            "time.last24h" to Duration.ofHours(24),
            "time.last7d" to Duration.ofDays(7),
        )

        fun format(count: Int): String = NumberFormat.getIntegerInstance().format(count)
    }
}
