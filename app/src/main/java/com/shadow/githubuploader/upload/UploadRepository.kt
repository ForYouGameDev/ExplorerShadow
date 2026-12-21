package com.shadow.githubuploader.upload

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

enum class Persist { NONE, THROTTLED, FORCE }

/**
 * Source of truth for upload jobs. Every job is mirrored to `<dir>/<id>.json` (atomic write) so an
 * upload survives process death and can be resumed. Contains no secrets: only paths, shas, progress.
 */
class UploadRepository(private val dir: File, private val nowMs: () -> Long = { System.currentTimeMillis() }) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val lock = Any()
    private val lastPersist = HashMap<String, Long>()
    private val _jobs = MutableStateFlow<List<UploadJob>>(emptyList())
    val jobs: StateFlow<List<UploadJob>> = _jobs.asStateFlow()

    /** Loads persisted jobs. Jobs that were mid-run when the process died become QUEUED. */
    fun load() = synchronized(lock) {
        dir.mkdirs()
        val loaded = dir.listFiles { f -> f.extension == "json" }.orEmpty().mapNotNull { f ->
            try {
                var job = json.decodeFromString<UploadJob>(f.readText())
                if (job.status == JobStatus.RUNNING) job = job.copy(status = JobStatus.QUEUED)
                job.copy(items = job.items.map {
                    if (it.status == ItemStatus.UPLOADING) it.copy(status = ItemStatus.PENDING, bytesDone = 0) else it
                })
            } catch (_: Exception) {
                null // corrupt file: ignore
            }
        }
        _jobs.value = loaded.sortedByDescending { it.createdAt }
    }

    fun get(id: String): UploadJob? = _jobs.value.firstOrNull { it.id == id }

    fun put(job: UploadJob) = synchronized(lock) {
        _jobs.value = (_jobs.value.filterNot { it.id == job.id } + job).sortedByDescending { it.createdAt }
        write(job)
    }

    fun update(id: String, persist: Persist = Persist.FORCE, transform: (UploadJob) -> UploadJob): UploadJob? =
        synchronized(lock) {
            val current = _jobs.value.firstOrNull { it.id == id } ?: return null
            val next = transform(current)
            _jobs.value = _jobs.value.map { if (it.id == id) next else it }
            val now = nowMs()
            val due = persist == Persist.FORCE ||
                (persist == Persist.THROTTLED && now - (lastPersist[id] ?: 0L) >= 1000L)
            if (due) write(next)
            next
        }

    fun updateItem(id: String, itemId: Int, persist: Persist = Persist.THROTTLED, transform: (UploadItem) -> UploadItem) {
        update(id, persist) { job -> job.copy(items = job.items.map { if (it.id == itemId) transform(it) else it }) }
    }

    fun remove(id: String) = synchronized(lock) {
        _jobs.value = _jobs.value.filterNot { it.id == id }
        File(dir, "$id.json").delete()
        lastPersist.remove(id)
    }

    fun clearHistory() = synchronized(lock) {
        val (finished, active) = _jobs.value.partition { it.isFinished }
        finished.forEach { File(dir, "${it.id}.json").delete(); lastPersist.remove(it.id) }
        _jobs.value = active
    }

    private fun write(job: UploadJob) {
        dir.mkdirs()
        val tmp = File(dir, "${job.id}.json.tmp")
        tmp.writeText(json.encodeToString(job))
        Files.move(tmp.toPath(), File(dir, "${job.id}.json").toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        lastPersist[job.id] = nowMs()
    }
}
