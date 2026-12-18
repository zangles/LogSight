package io.github.zangles.logsight.settings

import com.intellij.openapi.components.BaseState
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.SimplePersistentStateComponent
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage
import com.intellij.openapi.components.StoragePathMacros
import com.intellij.openapi.project.Project
import com.intellij.util.messages.Topic
import java.nio.file.InvalidPathException
import java.nio.file.Path

/**
 * Settings of a project: which folder holds its logs. Kept in the workspace file, which is not
 * shared, because the path only makes sense on this computer.
 */
@Service(Service.Level.PROJECT)
@State(name = "LogSight", storages = [Storage(StoragePathMacros.WORKSPACE_FILE)])
class LogSightSettings(private val project: Project) : SimplePersistentStateComponent<LogSightSettings.SettingsState>(SettingsState()) {

    class SettingsState : BaseState() {
        /** Null: [defaultLogsFolder]. */
        var logsFolder by string()
    }

    /** The folder the tree shows: the chosen one, or `storage/logs` of the project. */
    val logsFolder: Path?
        get() = state.logsFolder?.let(::toPath) ?: defaultLogsFolder()

    fun defaultLogsFolder(): Path? = project.basePath?.let(::toPath)?.resolve("storage")?.resolve("logs")

    fun chooseLogsFolder(folder: Path?) {
        val stored = folder?.toString()?.takeIf { folder != defaultLogsFolder() }
        if (stored == state.logsFolder) return
        state.logsFolder = stored
        project.messageBus.syncPublisher(TOPIC).logsFolderChanged()
    }

    private fun toPath(text: String): Path? = try {
        Path.of(text)
    } catch (_: InvalidPathException) {
        null
    }

    fun interface Listener {
        fun logsFolderChanged()
    }

    companion object {
        @Topic.ProjectLevel
        val TOPIC = Topic(Listener::class.java)

        fun getInstance(project: Project): LogSightSettings = project.getService(LogSightSettings::class.java)
    }
}
