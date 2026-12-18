package io.github.zangles.logsight.files

import io.github.zangles.logsight.model.LogEntryRef
import io.github.zangles.logsight.parser.EntryParser
import io.github.zangles.logsight.parser.LogIndex
import io.github.zangles.logsight.parser.LogIndexer
import io.github.zangles.logsight.parser.LogReader
import java.io.ByteArrayInputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path

/** An entry that holds the searched text, with the first line of its message. */
data class SearchHit(val file: LogFile, val entry: LogEntryRef, val summary: String) {
    /** The entry's date as text that sorts in time order (`2026-12-17 10:42:01.123456`). */
    val sortKey: String get() = entry.header?.datetime?.replace('T', ' ') ?: ""
}

data class SearchResult(
    /** Newest first. */
    val hits: List<SearchHit>,
    val filesWithHits: Int,
    /** True when the search stopped at the limit: there are more. */
    val truncated: Boolean,
    /** The date of the last entry of each file searched, to tell the time zone its dates are in. */
    val lastDates: Map<Path, String> = emptyMap(),
)

/** Looks for a text in the entries of many log files. */
object GlobalSearch {

    const val DEFAULT_LIMIT = 10_000

    /** Files up to this size are read whole, which is much faster than entry by entry. */
    private const val READ_WHOLE_BYTES = 64L * 1024 * 1024

    /**
     * The entries of [files] that hold [query], ignoring case. Files are searched in the order given
     * (the newest first is best: when the limit is hit, the recent entries are the ones kept).
     */
    fun search(
        files: List<LogFile>,
        query: String,
        limit: Int = DEFAULT_LIMIT,
        isCancelled: () -> Boolean = { false },
        progress: (filesDone: Int) -> Unit = {},
    ): SearchResult {
        val hits = ArrayList<SearchHit>()
        var filesWithHits = 0
        var truncated = false
        val lastDates = HashMap<Path, String>()
        for ((done, file) in files.withIndex()) {
            if (isCancelled()) break
            val before = hits.size
            try {
                truncated = searchFile(file, query, hits, limit, isCancelled) { date -> lastDates[file.path] = date }
            } catch (_: IOException) {
                // A file deleted or locked meanwhile: the others are still worth it.
            }
            if (hits.size > before) filesWithHits++
            progress(done + 1)
            if (truncated) break
        }
        hits.sortByDescending { it.sortKey }
        return SearchResult(hits, filesWithHits, truncated, lastDates)
    }

    /** Adds the hits of [file]; true if [limit] was reached. */
    private fun searchFile(
        file: LogFile,
        query: String,
        hits: MutableList<SearchHit>,
        limit: Int,
        isCancelled: () -> Boolean,
        lastDate: (String) -> Unit,
    ): Boolean {
        fun noteLastDate(index: LogIndex) {
            index.entries.lastOrNull { it.header != null }?.header?.datetime?.let(lastDate)
        }

        fun add(entry: LogEntryRef, text: String): Boolean {
            if (!text.contains(query, ignoreCase = true)) return false
            hits += SearchHit(file, entry, EntryParser.summary(text, maxLength = 300))
            return hits.size >= limit
        }

        if (Files.size(file.path) <= READ_WHOLE_BYTES) {
            val bytes = Files.readAllBytes(file.path)
            // Most files do not have the text at all: one look at the whole file skips them.
            if (!String(bytes, Charsets.UTF_8).contains(query, ignoreCase = true)) return false
            val index = LogIndexer.index(ByteArrayInputStream(bytes))
            noteLastDate(index)
            for (entry in index.entries) {
                if (isCancelled()) return false
                val end = minOf(entry.offset + entry.length, bytes.size.toLong()).toInt()
                if (add(entry, String(bytes, entry.offset.toInt(), end - entry.offset.toInt(), Charsets.UTF_8))) return true
            }
            return false
        }
        val index = LogIndexer.index(file.path)
        noteLastDate(index)
        LogReader(file.path).use { reader ->
            for (entry in index.entries) {
                if (isCancelled()) return false
                if (add(entry, reader.read(entry))) return true
            }
        }
        return false
    }
}
