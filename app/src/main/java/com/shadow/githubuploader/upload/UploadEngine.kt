package com.shadow.githubuploader.upload

import com.shadow.githubuploader.github.AuthExpiredException
import com.shadow.githubuploader.github.GitHubApi
import com.shadow.githubuploader.github.GitHubException
import com.shadow.githubuploader.github.GhTreeEntry
import com.shadow.githubuploader.github.NonRetryableIOException
import com.shadow.githubuploader.github.RateLimitException
import com.shadow.githubuploader.storage.FileAccess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.FileNotFoundException
import java.io.IOException

data class EngineSettings(val concurrency: Int, val confirmReplace: Boolean)

sealed interface Outcome {
    data object Completed : Outcome
    data object NeedsResolution : Outcome
    data class Failed(val message: String) : Outcome
    /** Transient (network) problem; try again later. */
    data class Retry(val message: String) : Outcome
}

/**
 * Uploads a [UploadJob] as ONE commit using the Git Data API:
 *
 *  1. compare selected paths with the branch head (conflict detection)
 *  2. create a blob per file (streamed, bounded memory, resumable: blob shas are persisted)
 *  3. create tree(s) on top of the head's tree (base_tree => nothing else is touched or deleted)
 *  4. create ONE commit whose parent is the head we just fetched
 *  5. fast-forward the branch ref (force=false). If GitHub reports a non-fast-forward the head is
 *     re-fetched, remote changes to our paths are checked for conflicts, and the tree is rebuilt.
 *  6. verify the commit and that the branch contains it
 */
class UploadEngine(
    private val api: GitHubApi,
    private val repo: UploadRepository,
    private val files: FileAccess,
    private val settings: suspend () -> EngineSettings,
    private val clock: () -> Long = { System.currentTimeMillis() },
) {

    suspend fun run(jobId: String): Outcome {
        val initial = repo.get(jobId) ?: return Outcome.Failed("Upload not found")
        if (initial.status == JobStatus.CANCELLED) return Outcome.Failed("Cancelled")
        if (initial.status == JobStatus.COMPLETED) return Outcome.Completed
        setStatus(jobId, JobStatus.RUNNING, note = "Starting", error = null)
        return try {
            val cfg = settings()
            if (!initial.preflightDone) {
                if (preflight(jobId, cfg) == Outcome.NeedsResolution) return Outcome.NeedsResolution
            }
            uploadBlobs(jobId, cfg)
            val afterBlobs = repo.get(jobId)!!
            val failed = afterBlobs.failed
            if (failed.isNotEmpty()) {
                val msg = "${failed.size} file(s) failed. Tap Retry to try them again."
                setStatus(jobId, JobStatus.FAILED, note = null, error = msg, finished = true)
                Outcome.Failed(msg)
            } else {
                commit(jobId)
            }
        } catch (e: CancellationException) {
            withContext(NonCancellable) { onInterrupted(jobId) }
            throw e
        } catch (e: AuthExpiredException) {
            fail(jobId, e.message ?: "Signed out")
        } catch (e: RateLimitException) {
            fail(jobId, e.message ?: "Rate limited")
        } catch (e: GitHubException) {
            fail(jobId, e.message ?: "GitHub error")
        } catch (e: NonRetryableIOException) {
            fail(jobId, e.message ?: "Local file error")
        } catch (e: IOException) {
            setStatus(jobId, JobStatus.QUEUED, note = "Waiting for network…", error = null)
            Outcome.Retry("Network problem: ${e.message ?: e.javaClass.simpleName}")
        } catch (e: PlanException) {
            fail(jobId, e.message ?: "Upload failed")
        } catch (e: Exception) {
            fail(jobId, "Unexpected error: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    private class PlanException(message: String) : Exception(message)

    // ------------------------------------------------------------------------------------------
    // 1. preflight: compare with remote
    // ------------------------------------------------------------------------------------------

    private suspend fun preflight(jobId: String, cfg: EngineSettings): Outcome {
        val job = repo.get(jobId)!!
        setNote(jobId, "Comparing with ${job.branch}")
        val head = resolveHead(job)
        val remote = RemoteIndex.load(api, job, head.sha)

        val results = HashMap<Int, UploadItem>()
        var checked = 0
        val toCheck = job.items.filter { it.status == ItemStatus.PENDING }
        for (item in toCheck) {
            val problem = remote.typeProblem(item.remotePath)
            if (problem != null) {
                results[item.id] = item.copy(status = ItemStatus.REJECTED, error = problem)
                continue
            }
            val remoteSha = remote.blobSha(item.remotePath)
            if (remoteSha == null) {
                results[item.id] = item.copy(remoteShaAtPlan = null)
            } else {
                val local = try {
                    withContext(Dispatchers.IO) { localSha(item) }
                } catch (e: FileNotFoundException) {
                    results[item.id] = item.copy(status = ItemStatus.FAILED, error = "File is no longer available")
                    continue
                } catch (e: NonRetryableIOException) {
                    results[item.id] = item.copy(status = ItemStatus.FAILED, error = e.message ?: "File changed while reading")
                    continue
                } catch (e: SecurityException) {
                    results[item.id] = item.copy(status = ItemStatus.FAILED, error = "Permission to this file was lost")
                    continue
                }
                results[item.id] = if (local == remoteSha) {
                    item.copy(status = ItemStatus.SKIPPED, localSha = local, remoteShaAtPlan = remoteSha, error = "Already up to date")
                } else {
                    item.copy(
                        localSha = local,
                        remoteShaAtPlan = remoteSha,
                        conflict = ConflictKind.EXISTS_DIFFERENT,
                        resolution = if (cfg.confirmReplace) Resolution.NONE else Resolution.REPLACE,
                    )
                }
            }
            if (++checked % 50 == 0) setNote(jobId, "Compared $checked of ${toCheck.size} files")
        }
        val updated = repo.update(jobId) { j ->
            j.copy(
                items = j.items.map { results[it.id] ?: it },
                baseCommitSha = head.sha,
                preflightDone = true,
            )
        }!!
        return if (updated.conflicts.isNotEmpty()) {
            setStatus(jobId, JobStatus.NEEDS_RESOLUTION, note = "${updated.conflicts.size} file(s) need a decision", error = null)
            Outcome.NeedsResolution
        } else {
            Outcome.Completed // preflight finished; caller continues
        }
    }

    private fun localSha(item: UploadItem): String =
        if (item.uri.isBlank()) GitHash.EMPTY_BLOB
        else files.open(item.uri).use { GitHash.blobSha(it, files.size(item.uri)) }

    // ------------------------------------------------------------------------------------------
    // 2. blobs
    // ------------------------------------------------------------------------------------------

    private suspend fun uploadBlobs(jobId: String, cfg: EngineSettings) {
        repo.update(jobId) { j ->
            j.copy(items = j.items.map {
                if (it.conflict != null && it.resolution == Resolution.KEEP_REMOTE && it.status != ItemStatus.SKIPPED) {
                    it.copy(status = ItemStatus.SKIPPED, error = "Kept remote version")
                } else it
            })
        }
        setNote(jobId, "Uploading files")
        val pending = repo.get(jobId)!!.items.filter {
            it.isActive && it.blobSha == null && !it.needsResolution
        }
        val sem = Semaphore(cfg.concurrency.coerceIn(1, 6))
        coroutineScope {
            pending.map { item -> async(Dispatchers.IO) { sem.withPermit { uploadOne(jobId, item.id) } } }.awaitAll()
        }
    }

    private suspend fun uploadOne(jobId: String, itemId: Int) {
        val job = repo.get(jobId) ?: return
        val item = job.items.first { it.id == itemId }
        repo.updateItem(jobId, itemId, Persist.NONE) { it.copy(status = ItemStatus.UPLOADING, bytesDone = 0, error = null) }
        try {
            val size = if (item.uri.isBlank()) 0L else files.size(item.uri)
            if (size > MAX_FILE_BYTES) {
                repo.updateItem(jobId, itemId, Persist.FORCE) {
                    it.copy(status = ItemStatus.FAILED, error = "Larger than GitHub's 100 MB limit (${formatSize(size)})")
                }
                return
            }
            val sha = api.createBlob(job.owner, job.repo) {
                // Rebuilt on every retry so the file is re-read from the start.
                BlobRequestBody(
                    open = { if (item.uri.isBlank()) ByteArrayInputStream(ByteArray(0)) else files.open(item.uri) },
                    size = if (item.uri.isBlank()) 0L else files.size(item.uri),
                ) { done -> repo.updateItem(jobId, itemId, Persist.NONE) { it.copy(bytesDone = done) } }
            }
            repo.updateItem(jobId, itemId, Persist.THROTTLED) {
                it.copy(status = ItemStatus.DONE, bytesDone = size, blobSha = sha, error = null)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: AuthExpiredException) {
            throw e
        } catch (e: RateLimitException) {
            throw e
        } catch (e: GitHubException) {
            markFailed(jobId, itemId, e.message ?: "GitHub error")
        } catch (e: FileNotFoundException) {
            markFailed(jobId, itemId, "File is no longer available")
        } catch (e: NonRetryableIOException) {
            markFailed(jobId, itemId, e.message ?: "File changed while uploading")
        } catch (e: SecurityException) {
            markFailed(jobId, itemId, "Permission to this file was lost")
        }
        // other IOExceptions (network) propagate: the whole job waits and retries
    }

    private fun markFailed(jobId: String, itemId: Int, msg: String) {
        repo.updateItem(jobId, itemId, Persist.FORCE) { it.copy(status = ItemStatus.FAILED, error = msg) }
    }

    // ------------------------------------------------------------------------------------------
    // 3-6. tree, commit, ref, verify
    // ------------------------------------------------------------------------------------------

    private suspend fun commit(jobId: String): Outcome {
        var attempt = 0
        while (true) {
            attempt++
            if (attempt > MAX_COMMIT_ATTEMPTS) {
                return fail(jobId, "The branch kept changing while uploading. Try again in a moment.")
            }
            val job = repo.get(jobId)!!
            setNote(jobId, if (attempt == 1) "Checking branch" else "Branch changed – rebuilding commit")
            val head = resolveHead(job)
            val headCommit = api.getCommit(job.owner, job.repo, head.sha)
            val uploads = job.items.filter {
                it.blobSha != null && it.status == ItemStatus.DONE &&
                    !(it.conflict != null && it.resolution == Resolution.KEEP_REMOTE)
            }

            if (head.sha != job.baseCommitSha) {
                val remote = RemoteIndex.load(api, job, head.sha, headCommit.tree.sha)
                val changed = HashMap<Int, UploadItem>()
                for (item in uploads) {
                    val cur = remote.blobSha(item.remotePath)
                    if (cur != item.remoteShaAtPlan && cur != item.blobSha) {
                        // Someone else changed (or created) this path after we last looked.
                        changed[item.id] = item.copy(
                            conflict = ConflictKind.REMOTE_MODIFIED,
                            resolution = Resolution.NONE,
                            remoteShaAtPlan = cur,
                        )
                    }
                }
                if (changed.isNotEmpty()) {
                    repo.update(jobId) { j -> j.copy(items = j.items.map { changed[it.id] ?: it }) }
                    setStatus(
                        jobId, JobStatus.NEEDS_RESOLUTION,
                        note = "${changed.size} file(s) changed on ${job.branch} while uploading", error = null,
                    )
                    return Outcome.NeedsResolution
                }
                repo.update(jobId) { it.copy(baseCommitSha = head.sha) }
            }

            val effective = uploads
            if (effective.isEmpty()) {
                repo.update(jobId) {
                    it.copy(
                        status = JobStatus.COMPLETED, finishedAt = clock(), error = null,
                        statusNote = "Nothing to upload – everything is already up to date",
                    )
                }
                return Outcome.Completed
            }

            setNote(jobId, "Creating commit")
            var treeSha = headCommit.tree.sha
            for (chunk in effective.chunked(TREE_CHUNK)) {
                treeSha = api.createTree(
                    job.owner, job.repo, treeSha,
                    chunk.map { GhTreeEntry(path = it.remotePath, mode = "100644", type = "blob", sha = it.blobSha) },
                )
            }
            if (treeSha == headCommit.tree.sha) {
                repo.update(jobId) {
                    it.copy(
                        status = JobStatus.COMPLETED, finishedAt = clock(), error = null,
                        statusNote = "Nothing changed – the files are identical to the branch",
                    )
                }
                return Outcome.Completed
            }
            val created = api.createCommit(job.owner, job.repo, job.message, treeSha, listOf(head.sha))

            // The ref update is not interruptible: either the branch moves or it does not.
            val refResult = withContext(NonCancellable) {
                setNote(jobId, "Updating ${job.branch}")
                if (head.targetExists) {
                    api.updateRef(job.owner, job.repo, job.branch, created.sha)
                } else {
                    try {
                        api.createRef(job.owner, job.repo, job.branch, created.sha)
                        GitHubApi.UpdateRefResult.Ok
                    } catch (e: GitHubException) {
                        if (e.status == 422 && e.message.orEmpty().contains("exist", ignoreCase = true)) {
                            GitHubApi.UpdateRefResult.NotFastForward // branch appeared meanwhile: rebuild on top of it
                        } else throw e
                    }
                }
            }
            if (refResult == GitHubApi.UpdateRefResult.NotFastForward) continue

            val url = created.htmlUrl ?: "https://github.com/${job.owner}/${job.repo}/commit/${created.sha}"
            withContext(NonCancellable) {
                repo.update(jobId) {
                    it.copy(
                        status = JobStatus.COMPLETED, finishedAt = clock(), commitSha = created.sha, commitUrl = url,
                        error = null, statusNote = "Committed ${created.sha.take(7)}",
                        newBranchFrom = null,
                    )
                }
            }
            verify(jobId, created.sha, treeSha)
            return Outcome.Completed
        }
    }

    private suspend fun verify(jobId: String, commitSha: String, expectedTree: String) {
        val job = repo.get(jobId) ?: return
        try {
            val c = api.getCommit(job.owner, job.repo, commitSha)
            if (c.tree.sha != expectedTree) {
                setNote(jobId, "Committed, but verification found a different tree – please check the repository")
                return
            }
            val relation = api.compare(job.owner, job.repo, commitSha, job.branch)
            if (relation != "identical" && relation != "ahead") {
                setNote(jobId, "Committed, but ${job.branch} does not contain the commit – please check the repository")
            } else {
                setNote(jobId, "Committed ${commitSha.take(7)} and verified")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            setNote(jobId, "Committed ${commitSha.take(7)}; verification could not be completed")
        }
    }

    // ------------------------------------------------------------------------------------------
    // helpers
    // ------------------------------------------------------------------------------------------

    private class Head(val sha: String, val targetExists: Boolean)

    private suspend fun resolveHead(job: UploadJob): Head {
        api.branchHead(job.owner, job.repo, job.branch)?.let { return Head(it, true) }
        val from = job.newBranchFrom
            ?: throw PlanException(
                "Branch '${job.branch}' was not found. If the repository is empty, create a first commit " +
                    "(for example a README) on GitHub, then try again.",
            )
        val fromHead = api.branchHead(job.owner, job.repo, from)
            ?: throw PlanException("Source branch '$from' was not found.")
        return Head(fromHead, false)
    }

    private fun setStatus(id: String, status: JobStatus, note: String?, error: String?, finished: Boolean = false) {
        repo.update(id) {
            it.copy(
                status = status, statusNote = note, error = error,
                finishedAt = if (finished) clock() else it.finishedAt,
            )
        }
    }

    private fun setNote(id: String, note: String) {
        repo.update(id, Persist.NONE) { it.copy(statusNote = note) }
    }

    private fun fail(id: String, message: String): Outcome {
        setStatus(id, JobStatus.FAILED, note = null, error = message, finished = true)
        return Outcome.Failed(message)
    }

    private fun onInterrupted(jobId: String) {
        val job = repo.get(jobId) ?: return
        if (job.status == JobStatus.PAUSED || job.status == JobStatus.CANCELLED) {
            repo.update(jobId) { j ->
                j.copy(items = j.items.map {
                    if (it.status == ItemStatus.UPLOADING) it.copy(status = ItemStatus.PENDING, bytesDone = 0) else it
                })
            }
            return
        }
        // Stopped by the system (constraints lost, process kill, replaced work): resumable.
        repo.update(jobId) { j ->
            j.copy(
                status = JobStatus.QUEUED, statusNote = "Interrupted – will resume",
                items = j.items.map {
                    if (it.status == ItemStatus.UPLOADING) it.copy(status = ItemStatus.PENDING, bytesDone = 0) else it
                },
            )
        }
    }

    /** Remote view of the branch's files, from one recursive tree call (or per-path lookups if truncated). */
    private class RemoteIndex(
        private val api: GitHubApi,
        private val job: UploadJob,
        private val commitSha: String,
        private val entries: Map<String, GhTreeEntry>?,
    ) {
        suspend fun blobSha(path: String): String? {
            if (entries != null) return entries[path]?.takeIf { it.type == "blob" }?.sha
            val sha = api.contentSha(job.owner, job.repo, path, commitSha)
            return if (sha == "dir") null else sha
        }

        /** Describes a file/folder clash, or null when the path can be written. */
        fun typeProblem(path: String): String? {
            val map = entries ?: return null
            if (map[path]?.type == "tree") return "A folder with this name already exists in the repository"
            var idx = path.indexOf('/')
            while (idx > 0) {
                val prefix = path.substring(0, idx)
                if (map[prefix]?.type == "blob") return "A file named '$prefix' exists where a folder is needed"
                idx = path.indexOf('/', idx + 1)
            }
            return null
        }

        companion object {
            suspend fun load(api: GitHubApi, job: UploadJob, commitSha: String, treeSha: String? = null): RemoteIndex {
                val tree = treeSha ?: api.getCommit(job.owner, job.repo, commitSha).tree.sha
                val t = api.getTree(job.owner, job.repo, tree, recursive = true)
                return RemoteIndex(api, job, commitSha, if (t.truncated) null else t.tree.associateBy { it.path })
            }
        }
    }

    private companion object {
        const val MAX_COMMIT_ATTEMPTS = 6
        const val TREE_CHUNK = 400
    }
}
