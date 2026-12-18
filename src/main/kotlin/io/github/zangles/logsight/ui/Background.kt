package io.github.zangles.logsight.ui

import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.util.Disposer
import com.intellij.util.concurrency.AppExecutorUtil
import java.util.concurrent.atomic.AtomicInteger

private val LOG = logger<BackgroundTask>()

/**
 * Runs work off the EDT and hands the result back on it. Starting again makes the results of the
 * runs before it go nowhere, so only the latest one is shown.
 */
class BackgroundTask(parent: Disposable) {

    @Volatile
    private var disposed = false

    init {
        Disposer.register(parent) { disposed = true }
    }

    private val generation = AtomicInteger()

    /** The run that [run] started last; a long [work] can check it to stop early. */
    fun isCurrent(run: Int): Boolean = generation.get() == run

    fun <T> run(work: (run: Int) -> T, onDone: (T) -> Unit) {
        val run = generation.incrementAndGet()
        AppExecutorUtil.getAppExecutorService().execute {
            val result = try {
                work(run)
            } catch (e: Exception) {
                LOG.warn(e)
                return@execute
            }
            ApplicationManager.getApplication().invokeLater({
                if (isCurrent(run) && !disposed) onDone(result)
            }, ModalityState.any())
        }
    }

    /** Drops the results of every run still going. */
    fun cancel() {
        generation.incrementAndGet()
    }
}
