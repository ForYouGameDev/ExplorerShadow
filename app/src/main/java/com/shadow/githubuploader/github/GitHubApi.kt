package com.shadow.githubuploader.github

import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.Call
import okhttp3.Callback
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Non-2xx answer from GitHub that is not retryable. [message] is safe to show (never contains tokens). */
class GitHubException(val status: Int, message: String) : Exception(message)

/** I/O problem that retrying cannot fix (for example the local file changed or vanished). */
open class NonRetryableIOException(message: String) : IOException(message)

/** Token missing, revoked or expired (HTTP 401). The user must sign in again. */
class AuthExpiredException : Exception("GitHub rejected the saved sign-in. Please sign in again.")

/** Rate limit that would require waiting longer than we are willing to. */
class RateLimitException(val waitMs: Long) :
    Exception("GitHub rate limit reached. Try again in about ${(waitMs / 60_000).coerceAtLeast(1)} min.")

val GhJson = Json {
    ignoreUnknownKeys = true
    explicitNulls = false
    encodeDefaults = true
    isLenient = true
}

/**
 * Thin, testable GitHub REST client. The OAuth token is only attached to requests that go to
 * [apiBase]; it is never logged.
 */
class GitHubApi(
    private val client: OkHttpClient,
    private val tokenProvider: () -> String?,
    private val apiBase: String = "https://api.github.com",
    private val oauthBase: String = "https://github.com",
    private val requireHttps: Boolean = true,
    private val sleeper: suspend (Long) -> Unit = { delay(it) },
    private val nowMs: () -> Long = { System.currentTimeMillis() },
) {
    /** Called (from any thread) when we pause for a rate limit; the UI may show it. */
    @Volatile
    var onRateLimitWait: ((waitMs: Long) -> Unit)? = null

    // ------------------------------------------------------------------ transport

    private suspend fun Call.await(): Response = suspendCancellableCoroutine { cont ->
        cont.invokeOnCancellation { cancel() }
        enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (cont.isActive) cont.resumeWithException(e)
            }

            override fun onResponse(call: Call, response: Response) {
                if (cont.isActive) cont.resume(response) else response.close()
            }
        })
    }

    private fun checkUrl(url: HttpUrl) {
        if (requireHttps) require(url.isHttps) { "Refusing non-HTTPS URL" }
    }

    private fun apiUrl(path: String): HttpUrl =
        apiBase.toHttpUrl().newBuilder().addPathSegments(path.trim('/')).build()

    private fun authed(url: HttpUrl): Request.Builder {
        val token = tokenProvider() ?: throw AuthExpiredException()
        return Request.Builder().url(url)
            .header("Authorization", "Bearer $token")
            .header("Accept", "application/vnd.github+json")
            .header("X-GitHub-Api-Version", "2022-11-28")
            .header("User-Agent", "ShadowGitHubUploader")
    }

    /** ms to wait if [resp] is a rate-limit answer, else null. */
    private fun rateLimitDelayMs(resp: Response): Long? {
        if (resp.code != 403 && resp.code != 429) return null
        resp.header("Retry-After")?.trim()?.toLongOrNull()?.let { return (it + 1) * 1000 }
        if (resp.header("X-RateLimit-Remaining") == "0") {
            val reset = resp.header("X-RateLimit-Reset")?.toLongOrNull()
            if (reset != null) return (reset * 1000 - nowMs() + 1000).coerceAtLeast(1000)
        }
        val text = try { resp.peekBody(4096).string() } catch (_: IOException) { "" }
        if (text.contains("rate limit", ignoreCase = true) || text.contains("abuse", ignoreCase = true)) return 60_000
        return null
    }

    /**
     * Sends the request built by [build] (rebuilt for every attempt so streaming bodies can be re-read).
     * Retries I/O errors, 5xx, and rate limits (honouring Retry-After / X-RateLimit-Reset).
     * 4xx answers are returned to the caller; 401 throws [AuthExpiredException].
     */
    private suspend fun send(maxAttempts: Int = 6, build: () -> Request): Response {
        var attempt = 0
        while (true) {
            attempt++
            val req = build()
            checkUrl(req.url)
            val resp = try {
                client.newCall(req).await()
            } catch (e: IOException) {
                if (e is NonRetryableIOException || e is java.io.FileNotFoundException || attempt >= maxAttempts) throw e
                sleeper(backoffMs(attempt))
                continue
            }
            if (resp.code == 401) {
                resp.close()
                throw AuthExpiredException()
            }
            val wait = rateLimitDelayMs(resp)
            if (wait != null) {
                resp.close()
                if (attempt >= maxAttempts || wait > MAX_RATE_WAIT_MS) throw RateLimitException(wait)
                onRateLimitWait?.invoke(wait)
                sleeper(wait)
                continue
            }
            if (resp.code >= 500 && attempt < maxAttempts) {
                resp.close()
                sleeper(backoffMs(attempt))
                continue
            }
            return resp
        }
    }

    private fun backoffMs(attempt: Int): Long = minOf(30_000L, 1000L shl (attempt - 1).coerceAtMost(5))

    private fun failure(resp: Response): GitHubException {
        val raw = try { resp.body?.string().orEmpty() } catch (_: IOException) { "" }
        val msg = try { GhJson.decodeFromString<ApiError>(raw).message } catch (_: Exception) { null }
        resp.close()
        return GitHubException(resp.code, "GitHub ${resp.code}: ${msg ?: "request failed"}")
    }

    private suspend inline fun <reified T> getJson(path: String, query: Map<String, String> = emptyMap()): T {
        val url = apiUrl(path).newBuilder().apply { query.forEach { (k, v) -> addQueryParameter(k, v) } }.build()
        val resp = send { authed(url).get().build() }
        resp.use {
            if (!it.isSuccessful) throw failure(it)
            return GhJson.decodeFromString(it.body!!.string())
        }
    }

    private suspend inline fun <reified T> getJsonOrNull(path: String, query: Map<String, String> = emptyMap()): T? {
        val url = apiUrl(path).newBuilder().apply { query.forEach { (k, v) -> addQueryParameter(k, v) } }.build()
        val resp = send { authed(url).get().build() }
        resp.use {
            if (it.code == 404 || it.code == 409) return null
            if (!it.isSuccessful) throw failure(it)
            return GhJson.decodeFromString(it.body!!.string())
        }
    }

    private suspend inline fun <reified B, reified T> postJson(path: String, body: B): T {
        val json = GhJson.encodeToString(body)
        val resp = send { authed(apiUrl(path)).post(json.toRequestBody(JSON)).build() }
        resp.use {
            if (!it.isSuccessful) throw failure(it)
            return GhJson.decodeFromString(it.body!!.string())
        }
    }

    // ------------------------------------------------------------------ OAuth device flow

    suspend fun requestDeviceCode(clientId: String, scope: String = "repo"): DeviceCode {
        val url = oauthBase.toHttpUrl().newBuilder().addPathSegments("login/device/code").build()
        val body = FormBody.Builder().add("client_id", clientId).add("scope", scope).build()
        val resp = send(maxAttempts = 3) {
            Request.Builder().url(url).header("Accept", "application/json")
                .header("User-Agent", "ShadowGitHubUploader").post(body).build()
        }
        resp.use {
            val parsed = GhJson.decodeFromString<DeviceCodeResponse>(it.body?.string().orEmpty().ifBlank { "{}" })
            if (parsed.error != null || parsed.deviceCode == null || parsed.userCode == null) {
                throw GitHubException(it.code, deviceErrorMessage(parsed.error, parsed.errorDescription))
            }
            return DeviceCode(
                deviceCode = parsed.deviceCode,
                userCode = parsed.userCode,
                verificationUri = parsed.verificationUri ?: "https://github.com/login/device",
                expiresInSeconds = parsed.expiresIn ?: 900,
                intervalSeconds = parsed.interval ?: 5,
            )
        }
    }

    suspend fun pollToken(clientId: String, deviceCode: String): PollResult {
        val url = oauthBase.toHttpUrl().newBuilder().addPathSegments("login/oauth/access_token").build()
        val body = FormBody.Builder()
            .add("client_id", clientId)
            .add("device_code", deviceCode)
            .add("grant_type", "urn:ietf:params:oauth:grant-type:device_code")
            .build()
        val resp = send(maxAttempts = 3) {
            Request.Builder().url(url).header("Accept", "application/json")
                .header("User-Agent", "ShadowGitHubUploader").post(body).build()
        }
        resp.use {
            val parsed = GhJson.decodeFromString<TokenResponse>(it.body?.string().orEmpty().ifBlank { "{}" })
            if (!parsed.accessToken.isNullOrBlank()) return PollResult.Success(parsed.accessToken)
            return when (parsed.error) {
                "authorization_pending" -> PollResult.Pending
                "slow_down" -> PollResult.SlowDown(parsed.interval)
                "expired_token" -> PollResult.Expired
                "access_denied" -> PollResult.Denied
                else -> PollResult.Failed(deviceErrorMessage(parsed.error, parsed.errorDescription))
            }
        }
    }

    private fun deviceErrorMessage(error: String?, description: String?): String = when (error) {
        "device_flow_disabled" -> "Device Flow is not enabled for this OAuth App. Enable it in the app's settings on GitHub."
        "incorrect_client_credentials" -> "The OAuth Client ID is not valid."
        "unsupported_grant_type", "incorrect_device_code" -> "GitHub rejected the login request ($error)."
        null -> "Unexpected response from GitHub."
        else -> "GitHub login error: $error${description?.let { " – $it" } ?: ""}"
    }

    // ------------------------------------------------------------------ account / repos

    suspend fun currentUser(): GhUser = getJson("user")

    suspend fun listAllRepos(maxPages: Int = 30): List<GhRepo> {
        val out = ArrayList<GhRepo>()
        for (page in 1..maxPages) {
            val chunk: List<GhRepo> = getJson(
                "user/repos",
                mapOf(
                    "per_page" to "100", "page" to page.toString(), "sort" to "pushed",
                    "affiliation" to "owner,collaborator,organization_member",
                ),
            )
            out += chunk
            if (chunk.size < 100) break
        }
        return out
    }

    suspend fun listBranches(owner: String, repo: String, maxPages: Int = 10): List<GhBranch> {
        val out = ArrayList<GhBranch>()
        for (page in 1..maxPages) {
            val chunk: List<GhBranch> = getJson(
                "repos/$owner/$repo/branches", mapOf("per_page" to "100", "page" to page.toString()),
            )
            out += chunk
            if (chunk.size < 100) break
        }
        return out
    }

    suspend fun listContents(owner: String, repo: String, path: String, ref: String): List<GhContent> {
        val p = "repos/$owner/$repo/contents" + if (path.isBlank()) "" else "/${path.trim('/')}"
        return getJsonOrNull<List<GhContent>>(p, mapOf("ref" to ref)) ?: emptyList()
    }

    suspend fun latestCommit(owner: String, repo: String, branch: String, path: String?): GhCommitInfo? {
        val q = mutableMapOf("sha" to branch, "per_page" to "1")
        if (!path.isNullOrBlank()) q["path"] = path
        return getJson<List<GhCommitInfo>>("repos/$owner/$repo/commits", q).firstOrNull()
    }

    suspend fun recentCommits(owner: String, repo: String, branch: String, count: Int = 20): List<GhCommitInfo> =
        getJson("repos/$owner/$repo/commits", mapOf("sha" to branch, "per_page" to count.toString()))

    // ------------------------------------------------------------------ git data

    /** Head commit sha of [branch], or null if the branch does not exist. */
    suspend fun branchHead(owner: String, repo: String, branch: String): String? =
        getJsonOrNull<GhRef>("repos/$owner/$repo/git/ref/heads/$branch")?.obj?.sha

    suspend fun getCommit(owner: String, repo: String, sha: String): GhGitCommit =
        getJson("repos/$owner/$repo/git/commits/$sha")

    suspend fun getTree(owner: String, repo: String, sha: String, recursive: Boolean): GhTree =
        getJson("repos/$owner/$repo/git/trees/$sha", if (recursive) mapOf("recursive" to "1") else emptyMap())

    /** Streams [body] (a base64 JSON blob document) so large files never sit in memory. */
    suspend fun createBlob(owner: String, repo: String, body: () -> RequestBody): String {
        val url = apiUrl("repos/$owner/$repo/git/blobs")
        val resp = send { authed(url).post(body()).build() }
        resp.use {
            if (!it.isSuccessful) throw failure(it)
            return GhJson.decodeFromString<GhShaRef>(it.body!!.string()).sha
        }
    }

    suspend fun createTree(owner: String, repo: String, baseTree: String?, entries: List<GhTreeEntry>): String =
        postJson<CreateTreeRequest, GhShaRef>("repos/$owner/$repo/git/trees", CreateTreeRequest(baseTree, entries)).sha

    suspend fun createCommit(owner: String, repo: String, message: String, tree: String, parents: List<String>): GhGitCommit =
        postJson("repos/$owner/$repo/git/commits", CreateCommitRequest(message, tree, parents))

    suspend fun createRef(owner: String, repo: String, branch: String, sha: String) {
        postJson<CreateRefRequest, GhRef>("repos/$owner/$repo/git/refs", CreateRefRequest("refs/heads/$branch", sha))
    }

    /** Fast-forward only: never sends force=true. */
    suspend fun updateRef(owner: String, repo: String, branch: String, sha: String): UpdateRefResult {
        val json = GhJson.encodeToString(UpdateRefRequest(sha, force = false))
        val url = apiUrl("repos/$owner/$repo/git/refs/heads/$branch")
        val resp = send { authed(url).patch(json.toRequestBody(JSON)).build() }
        resp.use {
            if (it.isSuccessful) return UpdateRefResult.Ok
            val raw = it.body?.string().orEmpty()
            val msg = try { GhJson.decodeFromString<ApiError>(raw).message.orEmpty() } catch (_: Exception) { "" }
            if (it.code == 422 && msg.contains("fast forward", ignoreCase = true)) return UpdateRefResult.NotFastForward
            if (it.code == 422 && msg.contains("protected", ignoreCase = true)) {
                throw GitHubException(it.code, "Branch is protected: $msg")
            }
            throw GitHubException(it.code, "GitHub ${it.code}: ${msg.ifBlank { "could not update branch" }}")
        }
    }

    /** Status of [head] relative to [base]: "ahead" or "identical" means [base] is an ancestor of [head]. */
    suspend fun compare(owner: String, repo: String, base: String, head: String): String =
        getJson<GhCompare>("repos/$owner/$repo/compare/$base...$head").status

    suspend fun contentSha(owner: String, repo: String, path: String, ref: String): String? {
        val url = apiUrl("repos/$owner/$repo/contents/${path.trim('/')}").newBuilder().addQueryParameter("ref", ref).build()
        val resp = send { authed(url).get().build() }
        resp.use {
            if (it.code == 404) return null
            if (!it.isSuccessful) throw failure(it)
            val text = it.body!!.string()
            return if (text.trimStart().startsWith("[")) "dir" else GhJson.decodeFromString<GhContent>(text).sha
        }
    }

    sealed interface PollResult {
        data class Success(val token: String) : PollResult
        data object Pending : PollResult
        data class SlowDown(val newIntervalSeconds: Int?) : PollResult
        data object Expired : PollResult
        data object Denied : PollResult
        data class Failed(val message: String) : PollResult
    }

    sealed interface UpdateRefResult {
        data object Ok : UpdateRefResult
        data object NotFastForward : UpdateRefResult
    }

    companion object {
        private val JSON = "application/json; charset=utf-8".toMediaType()
        private const val MAX_RATE_WAIT_MS = 15 * 60_000L

        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(120, TimeUnit.SECONDS)
            .writeTimeout(300, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .followRedirects(true)
            .followSslRedirects(false) // never follow https -> http
            .build()
    }
}
