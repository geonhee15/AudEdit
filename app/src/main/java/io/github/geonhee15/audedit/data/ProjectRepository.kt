package io.github.geonhee15.audedit.data

import android.content.Context
import io.github.geonhee15.audedit.model.Project
import io.github.geonhee15.audedit.model.newId
import org.json.JSONObject
import java.io.File

/**
 * Projects live in app-private storage, one directory each:
 * `project.json`, `audio/` (imported, recorded and generated sources) and
 * `renders/` (processed versions of sources, which can always be regenerated).
 */
class ProjectRepository(context: Context) {
    private val root = File(context.filesDir, "projects").apply { mkdirs() }

    private fun dir(id: String) = File(root, id)

    fun audioDir(id: String) = File(dir(id), "audio").apply { mkdirs() }

    fun renderDir(id: String) = File(dir(id), "renders").apply { mkdirs() }

    fun newAudioFile(id: String): File = File(audioDir(id), "${newId()}.wav")

    fun list(): List<Project> =
        (root.listFiles() ?: emptyArray())
            .filter { it.isDirectory }
            .mapNotNull { load(it.name) }
            .sortedByDescending { it.modifiedAt }

    fun load(id: String): Project? {
        val file = File(dir(id), "project.json")
        if (!file.exists()) return null
        return runCatching { Project.fromJson(JSONObject(file.readText())) }.getOrNull()
    }

    @Synchronized
    fun save(project: Project) {
        val d = dir(project.id).apply { mkdirs() }
        val tmp = File(d, "project.json.tmp")
        tmp.writeText(project.toJson().toString())
        val target = File(d, "project.json")
        if (!tmp.renameTo(target)) {
            target.writeText(tmp.readText())
            tmp.delete()
        }
    }

    fun create(name: String): Project = Project(name = name).also { save(it) }

    fun delete(id: String) {
        dir(id).deleteRecursively()
    }

    fun rename(id: String, name: String) {
        val p = load(id) ?: return
        save(p.copy(name = name, modifiedAt = System.currentTimeMillis()))
    }

    fun duplicate(id: String, name: String): Project? {
        val p = load(id) ?: return null
        val now = System.currentTimeMillis()
        val copy = p.copy(id = newId(), name = name, createdAt = now, modifiedAt = now)
        dir(id).copyRecursively(dir(copy.id), overwrite = true)
        save(copy)
        return copy
    }

    /** Deletes audio the project no longer points at. Only safe when no undo history is alive. */
    fun cleanup(project: Project) {
        val sources = project.referencedSources()
        audioDir(project.id).listFiles()?.forEach { if (it.name !in sources) it.delete() }
        val renders = project.referencedRenders()
        renderDir(project.id).listFiles()?.forEach { if (it.name !in renders) it.delete() }
    }
}
