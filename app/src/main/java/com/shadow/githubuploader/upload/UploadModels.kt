package com.shadow.githubuploader.upload

import kotlinx.serialization.Serializable

@Serializable
enum class ItemStatus { PENDING, UPLOADING, DONE, SKIPPED, FAILED, REJECTED }

@Serializable
enum class JobStatus { PLANNED, QUEUED, RUNNING, PAUSED, NEEDS_RESOLUTION, COMPLETED, FAILED, CANCELLED }

@Serializable
enum class Resolution { NONE, REPLACE, KEEP_REMOTE }

@Serializable
enum class ConflictKind {
    /** The path already exists in the repository with different content. */
    EXISTS_DIFFERENT,

    /** The path changed on the remote branch after this upload was planned. */
    REMOTE_MODIFIED,
}

@Serializable
data class UploadItem(
    val id: Int,
    /** content:// document uri; blank for generated empty files such as .gitkeep. */
    val uri: String,
    val name: String,
    val remotePath: String,
    val size: Long,
    val status: ItemStatus = ItemStatus.PENDING,
    val bytesDone: Long = 0,
    val blobSha: String? = null,
    val localSha: String? = null,
    /** Blob sha that existed remotely when the user last saw it (null = path did not exist). */
    val remoteShaAtPlan: String? = null,
    val conflict: ConflictKind? = null,
    val resolution: Resolution = Resolution.NONE,
    val error: String? = null,
) {
    val isActive: Boolean get() = status != ItemStatus.REJECTED && status != ItemStatus.SKIPPED
    val needsResolution: Boolean get() = conflict != null && resolution == Resolution.NONE
}

@Serializable
data class UploadJob(
    val id: String,
    val owner: String,
    val repo: String,
    val branch: String,
    /** If set, [branch] is created from this branch when the commit is made. */
    val newBranchFrom: String? = null,
    val destDir: String = "",
    val message: String,
    val items: List<UploadItem>,
    val warnings: List<String> = emptyList(),
    val status: JobStatus = JobStatus.PLANNED,
    val preflightDone: Boolean = false,
    val baseCommitSha: String? = null,
    val createdAt: Long,
    val finishedAt: Long? = null,
    val commitSha: String? = null,
    val commitUrl: String? = null,
    val error: String? = null,
    val statusNote: String? = null,
) {
    val fullName: String get() = "$owner/$repo"
    val uploadable: List<UploadItem> get() = items.filter { it.isActive }
    val totalBytes: Long get() = uploadable.sumOf { it.size }
    val doneBytes: Long
        get() = uploadable.sumOf { if (it.blobSha != null || it.status == ItemStatus.DONE) it.size else it.bytesDone }
    val overallProgress: Float
        get() = if (totalBytes == 0L) {
            if (uploadable.isEmpty()) 0f else uploadable.count { it.blobSha != null || it.status == ItemStatus.DONE }.toFloat() / uploadable.size
        } else (doneBytes.toFloat() / totalBytes).coerceIn(0f, 1f)
    val conflicts: List<UploadItem> get() = items.filter { it.needsResolution }
    val failed: List<UploadItem> get() = items.filter { it.status == ItemStatus.FAILED }
    val isFinished: Boolean
        get() = status == JobStatus.COMPLETED || status == JobStatus.CANCELLED || status == JobStatus.FAILED
}

/** GitHub rejects files over 100 MiB in a push; the blob API is limited to the same size. */
const val MAX_FILE_BYTES = 100L * 1024 * 1024
const val WARN_FILE_BYTES = 50L * 1024 * 1024
const val MAX_FILES_PER_JOB = 20_000
