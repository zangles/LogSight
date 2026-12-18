package io.github.zangles.logsight.ui

import com.intellij.openapi.application.WriteIntentReadAction
import com.intellij.openapi.util.Computable

/**
 * Runs [block] on the EDT with the write-intent lock, which documents and editors need. Actions
 * get it from the platform; plain Swing callbacks and invokeLater do not, since 2026.x.
 */
internal fun <T> withWriteIntent(block: () -> T): T =
    WriteIntentReadAction.compute<T>(Computable { block() })
