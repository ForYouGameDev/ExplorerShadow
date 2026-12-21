package com.shadow.githubuploader.github

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class DeviceCodeResponse(
    @SerialName("device_code") val deviceCode: String? = null,
    @SerialName("user_code") val userCode: String? = null,
    @SerialName("verification_uri") val verificationUri: String? = null,
    @SerialName("expires_in") val expiresIn: Int? = null,
    val interval: Int? = null,
    val error: String? = null,
    @SerialName("error_description") val errorDescription: String? = null,
)

/** What the UI shows during device login. */
data class DeviceCode(
    val deviceCode: String,
    val userCode: String,
    val verificationUri: String,
    val expiresInSeconds: Int,
    val intervalSeconds: Int,
)

@Serializable
data class TokenResponse(
    @SerialName("access_token") val accessToken: String? = null,
    @SerialName("token_type") val tokenType: String? = null,
    val scope: String? = null,
    val interval: Int? = null,
    val error: String? = null,
    @SerialName("error_description") val errorDescription: String? = null,
)

@Serializable
data class GhUser(
    val login: String,
    val id: Long = 0,
    val name: String? = null,
    @SerialName("avatar_url") val avatarUrl: String? = null,
)

@Serializable
data class GhRepo(
    val id: Long,
    val name: String,
    @SerialName("full_name") val fullName: String,
    val private: Boolean = false,
    @SerialName("default_branch") val defaultBranch: String = "main",
    val description: String? = null,
    val owner: GhOwner,
    @SerialName("pushed_at") val pushedAt: String? = null,
    val permissions: GhPermissions? = null,
    val archived: Boolean = false,
)

@Serializable
data class GhOwner(val login: String)

@Serializable
data class GhPermissions(val push: Boolean = false, val admin: Boolean = false)

@Serializable
data class GhBranch(val name: String, val protected: Boolean = false)

@Serializable
data class GhRefObject(val sha: String, val type: String = "commit")

@Serializable
data class GhRef(val ref: String, @SerialName("object") val obj: GhRefObject)

@Serializable
data class GhShaRef(val sha: String)

@Serializable
data class GhGitCommit(
    val sha: String,
    val tree: GhShaRef,
    val parents: List<GhShaRef> = emptyList(),
    val message: String = "",
    @SerialName("html_url") val htmlUrl: String? = null,
)

@Serializable
data class GhTreeEntry(
    val path: String,
    val mode: String = "100644",
    val type: String = "blob",
    val sha: String? = null,
    val size: Long? = null,
)

@Serializable
data class GhTree(
    val sha: String,
    val tree: List<GhTreeEntry> = emptyList(),
    val truncated: Boolean = false,
)

@Serializable
data class GhContent(
    val name: String,
    val path: String,
    val sha: String,
    val size: Long = 0,
    val type: String, // "file" | "dir" | "symlink" | "submodule"
)

@Serializable
data class GhCommitInfo(
    val sha: String,
    @SerialName("html_url") val htmlUrl: String? = null,
    val commit: GhCommitDetail,
    val author: GhOwnerLite? = null,
)

@Serializable
data class GhOwnerLite(val login: String? = null)

@Serializable
data class GhCommitDetail(
    val message: String = "",
    val author: GhCommitAuthor? = null,
)

@Serializable
data class GhCommitAuthor(val name: String? = null, val date: String? = null)

@Serializable
data class GhCompare(val status: String)

// ---- request bodies ----
@Serializable
data class CreateTreeRequest(
    @SerialName("base_tree") val baseTree: String?,
    val tree: List<GhTreeEntry>,
)

@Serializable
data class CreateCommitRequest(
    val message: String,
    val tree: String,
    val parents: List<String>,
)

@Serializable
data class UpdateRefRequest(val sha: String, val force: Boolean = false)

@Serializable
data class CreateRefRequest(val ref: String, val sha: String)

@Serializable
data class ApiError(val message: String? = null)
