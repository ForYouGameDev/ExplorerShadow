package com.shadow.githubuploader.upload

import com.shadow.githubuploader.storage.LocalEntry
import com.shadow.githubuploader.storage.LocalFs
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * Turns the user's selection (files and whole folders) into a flat list of [UploadItem]s with
 * validated repository paths. Folder structure is preserved: selecting `Photos/` uploads
 * `<dest>/Photos/...`. Oversized files are rejected here, before anything is sent.
 */
class UploadPlanner(private val fs: LocalFs) {

    data class Plan(val items: List<UploadItem>, val warnings: List<String>)

    suspend fun plan(selection: Collection<LocalEntry>, destDir: String, addGitkeepToEmptyFolders: Boolean): Plan {
        val dest = PathValidator.normalizeDestination(destDir)
        val items = ArrayList<UploadItem>()
        val warnings = ArrayList<String>()
        val seen = HashSet<String>()
        var capped = false

        fun addFile(uri: String, name: String, rel: String, size: Long) {
            if (items.size >= MAX_FILES_PER_JOB) {
                capped = true
                return
            }
            val id = items.size
            val path = try {
                PathValidator.join(dest, rel)
            } catch (e: InvalidPathException) {
                items += UploadItem(id, uri, name, rel, size, status = ItemStatus.REJECTED, error = e.message)
                return
            }
            when {
                !seen.add(path) ->
                    items += UploadItem(id, uri, name, path, size, status = ItemStatus.REJECTED, error = "Duplicate path in selection")
                size > MAX_FILE_BYTES ->
                    items += UploadItem(
                        id, uri, name, path, size, status = ItemStatus.REJECTED,
                        error = "Larger than GitHub's 100 MB limit (${formatSize(size)})",
                    )
                else -> {
                    if (size > WARN_FILE_BYTES) warnings += "$path is ${formatSize(size)}; GitHub warns above 50 MB."
                    items += UploadItem(id, uri, name, path, size)
                }
            }
        }

        suspend fun walk(entry: LocalEntry, rel: String, depth: Int) {
            currentCoroutineContext().ensureActive()
            if (!entry.isDir) {
                addFile(entry.uri, entry.name, rel, entry.size)
                return
            }
            if (depth > MAX_DEPTH) {
                warnings += "Skipped '$rel': folders are nested more than $MAX_DEPTH levels deep."
                return
            }
            val children = fs.list(entry.treeUri, entry.docId)
            if (children.isEmpty()) {
                if (addGitkeepToEmptyFolders) addFile("", ".gitkeep", "$rel/.gitkeep", 0)
                else warnings += "Empty folder '$rel' was skipped (Git cannot store empty folders)."
                return
            }
            for (child in children) walk(child, "$rel/${child.name}", depth + 1)
        }

        for (entry in selection) walk(entry, entry.name, 0)
        if (capped) warnings += "Only the first $MAX_FILES_PER_JOB files were added. Split the upload into smaller batches."
        val rejected = items.count { it.status == ItemStatus.REJECTED }
        if (rejected > 0) warnings += "$rejected file(s) were rejected and will not be uploaded."
        return Plan(items, warnings)
    }

    companion object {
        private const val MAX_DEPTH = 64
    }
}

fun formatSize(bytes: Long): String {
    if (bytes < 1024) return "$bytes B"
    val units = arrayOf("KB", "MB", "GB", "TB")
    var v = bytes.toDouble()
    var i = -1
    while (v >= 1024 && i < units.lastIndex) {
        v /= 1024; i++
    }
    return String.format(java.util.Locale.US, "%.1f %s", v, units[i])
}
