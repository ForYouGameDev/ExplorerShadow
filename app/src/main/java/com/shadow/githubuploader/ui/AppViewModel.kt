package com.shadow.githubuploader.ui

import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.shadow.githubuploader.BuildConfig
import com.shadow.githubuploader.ShadowApp
import com.shadow.githubuploader.data.Settings
import com.shadow.githubuploader.data.ThemeMode
import com.shadow.githubuploader.github.AuthExpiredException
import com.shadow.githubuploader.github.DeviceCode
import com.shadow.githubuploader.github.DeviceFlowException
import com.shadow.githubuploader.github.GhBranch
import com.shadow.githubuploader.github.GhCommitInfo
import com.shadow.githubuploader.github.GhContent
import com.shadow.githubuploader.github.GhRepo
import com.shadow.githubuploader.github.GhUser
import com.shadow.githubuploader.storage.LocalEntry
import com.shadow.githubuploader.storage.LocalRoot
import com.shadow.githubuploader.storage.SafLocalFs
import com.shadow.githubuploader.upload.InvalidPathException
import com.shadow.githubuploader.upload.ItemStatus
import com.shadow.githubuploader.upload.JobStatus
import com.shadow.githubuploader.upload.PathValidator
import com.shadow.githubuploader.upload.Resolution
import com.shadow.githubuploader.upload.UploadJob
import com.shadow.githubuploader.upload.UploadScheduler
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import java.io.IOException
import java.util.UUID

enum class Screen { LOGIN, DASHBOARD, UPLOAD, CONFLICTS, SETTINGS, HISTORY }
enum class SortField { NAME, SIZE, TYPE, DATE }

data class Crumb(val docId: String, val name: String)

data class AuthUi(
    val user: GhUser? = null,
    val busy: Boolean = false,
    val deviceCode: DeviceCode? = null,
    val error: String? = null,
)

data class LocalUi(
    val roots: List<LocalRoot> = emptyList(),
    val root: LocalRoot? = null,
    val crumbs: List<Crumb> = emptyList(),
    val entries: List<LocalEntry> = emptyList(),
    val loading: Boolean = false,
    val error: String? = null,
    val query: String = "",
    val searchResults: List<LocalEntry>? = null,
    val searching: Boolean = false,
    val sort: SortField = SortField.NAME,
    val ascending: Boolean = true,
    val grid: Boolean = false,
    val selected: Map<String, LocalEntry> = emptyMap(),
    val selFiles: Int = 0,
    val selBytes: Long = 0,
    val selComputing: Boolean = false,
) {
    fun visible(): List<LocalEntry> {
        val base = searchResults ?: entries.filter { query.isBlank() || it.name.contains(query, ignoreCase = true) }
        val cmp: Comparator<LocalEntry> = when (sort) {
            SortField.NAME -> compareBy { it.name.lowercase() }
            SortField.SIZE -> compareBy { it.size }
            SortField.TYPE -> compareBy<LocalEntry> { it.extension }.thenBy { it.name.lowercase() }
            SortField.DATE -> compareBy { it.modified }
        }
        val ordered = if (ascending) base.sortedWith(cmp) else base.sortedWith(cmp.reversed())
        return ordered.sortedByDescending { it.isDir } // folders always first (stable)
    }
}

data class RemoteUi(
    val repos: List<GhRepo> = emptyList(),
    val reposLoading: Boolean = false,
    val repo: GhRepo? = null,
    val branches: List<GhBranch> = emptyList(),
    val branch: String? = null,
    val path: String = "",
    val entries: List<GhContent> = emptyList(),
    val loading: Boolean = false,
    val error: String? = null,
    val dirCommit: GhCommitInfo? = null,
    val entryCommits: Map<String, GhCommitInfo?> = emptyMap(),
    val recent: List<GhCommitInfo> = emptyList(),
)

class AppViewModel(app: Application) : AndroidViewModel(app) {
    private val c = (app as ShadowApp).container
    private val ctx: Context = app

    val settings: StateFlow<Settings> = c.settings.flow.stateIn(viewModelScope, SharingStarted.Eagerly, Settings())
    val jobs = c.uploads.jobs

    private val _screen = MutableStateFlow(if (c.tokens.hasToken()) Screen.DASHBOARD else Screen.LOGIN)
    val screen = _screen.asStateFlow()
    private val _activeJob = MutableStateFlow<String?>(null)
    val activeJobId = _activeJob.asStateFlow()

    private val _auth = MutableStateFlow(AuthUi())
    val auth = _auth.asStateFlow()
    private val _local = MutableStateFlow(LocalUi())
    val local = _local.asStateFlow()
    private val _remote = MutableStateFlow(RemoteUi())
    val remote = _remote.asStateFlow()
    private val _busy = MutableStateFlow<String?>(null)
    val busy = _busy.asStateFlow()
    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val messages = _messages.asSharedFlow()

    private var loginJob: Job? = null
    private var totalsJob: Job? = null
    private var searchJob: Job? = null
    private val dirCache = HashMap<String, Pair<Int, Long>>()
    private val commitGate = Semaphore(2)
    private val seenCompleted = HashSet<String>()

    private val rootPrefs = ctx.getSharedPreferences("local_roots", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }

    init {
        c.api.onRateLimitWait = { ms -> _messages.tryEmit("GitHub rate limit – waiting ${ms / 1000}s") }
        loadRoots()
        if (_screen.value == Screen.DASHBOARD) afterSignIn()
        viewModelScope.launch {
            c.uploads.jobs.collect { list ->
                val justDone = list.filter { it.status == JobStatus.COMPLETED && seenCompleted.add(it.id) }
                val r = _remote.value
                if (justDone.any { it.fullName == r.repo?.fullName && it.branch == r.branch }) {
                    refreshRemote()
                }
            }
        }
    }

    // ============================================================ navigation

    fun go(s: Screen) { _screen.value = s }
    fun openJob(id: String) {
        _activeJob.value = id
        val job = c.uploads.get(id)
        _screen.value = if (job?.status == JobStatus.NEEDS_RESOLUTION) Screen.CONFLICTS else Screen.UPLOAD
    }

    fun back() {
        _screen.value = if (_screen.value == Screen.CONFLICTS) Screen.UPLOAD else Screen.DASHBOARD
    }

    // ============================================================ auth

    fun effectiveClientId(): String = settings.value.clientIdOverride.ifBlank { BuildConfig.GITHUB_CLIENT_ID }

    fun saveClientId(id: String) = viewModelScope.launch { c.settings.setClientId(id) }

    fun startLogin() {
        loginJob?.cancel()
        loginJob = viewModelScope.launch {
            val clientId = effectiveClientId()
            if (clientId.isBlank()) {
                _auth.value = AuthUi(error = "Enter the Client ID of your GitHub OAuth App first (see README).")
                return@launch
            }
            _auth.value = AuthUi(busy = true)
            try {
                val code = c.deviceFlow.start(clientId)
                _auth.update { it.copy(deviceCode = code) }
                val token = c.deviceFlow.awaitToken(clientId, code)
                c.tokens.save(token)
                val user = c.api.currentUser()
                _auth.value = AuthUi(user = user)
                _screen.value = Screen.DASHBOARD
                afterSignIn()
            } catch (e: CancellationException) {
                throw e
            } catch (e: DeviceFlowException) {
                _auth.value = AuthUi(error = e.message)
            } catch (e: Exception) {
                c.tokens.clear()
                _auth.value = AuthUi(error = describe(e))
            }
        }
    }

    fun cancelLogin() {
        loginJob?.cancel()
        _auth.value = AuthUi()
    }

    fun logout() {
        loginJob?.cancel()
        // Stop anything still running; paused uploads can be resumed after signing in again.
        c.uploads.jobs.value.filter { !it.isFinished }.forEach { pause(it.id) }
        c.tokens.clear()
        _auth.value = AuthUi()
        _remote.value = RemoteUi()
        _screen.value = Screen.LOGIN
    }

    private fun afterSignIn() {
        launchSafe {
            if (_auth.value.user == null) _auth.update { it.copy(user = c.api.currentUser()) }
            loadRepos(restoreLast = true)
        }
    }

    // ============================================================ settings

    fun setTheme(v: ThemeMode) = viewModelScope.launch { c.settings.setTheme(v) }
    fun setConcurrency(v: Int) = viewModelScope.launch { c.settings.setConcurrency(v) }
    fun setWifiOnly(v: Boolean) = viewModelScope.launch { c.settings.setWifiOnly(v) }
    fun setConfirmReplace(v: Boolean) = viewModelScope.launch { c.settings.setConfirmReplace(v) }
    fun setDefaultBranch(v: String) = viewModelScope.launch { c.settings.setDefaultBranch(v) }
    fun setAddGitkeep(v: Boolean) = viewModelScope.launch { c.settings.setAddGitkeep(v) }
    fun clearHistory() { c.uploads.clearHistory(); toast("Upload history cleared") }

    // ============================================================ local storage

    private fun loadRoots() {
        val saved = rootPrefs.getString("trees", null)
        val trees = saved?.let { runCatching { json.decodeFromString(ListSerializer(String.serializer()), it) }.getOrNull() }.orEmpty()
        val valid = trees.filter { c.fs.hasPermission(it) }.map { LocalRoot(it, c.fs.rootLabel(it)) }
        val roots = valid + LocalRoot(LocalRoot.PICKED, "Picked files")
        _local.update { it.copy(roots = roots) }
        saveRoots()
        roots.firstOrNull()?.let { openRoot(it) }
    }

    private fun saveRoots() {
        val trees = _local.value.roots.filter { !it.isPicked }.map { it.treeUri }
        rootPrefs.edit().putString("trees", json.encodeToString(ListSerializer(String.serializer()), trees)).apply()
    }

    fun addTree(uri: Uri) {
        c.fs.takePermission(uri)
        val key = uri.toString()
        if (_local.value.roots.none { it.treeUri == key }) {
            val root = LocalRoot(key, c.fs.rootLabel(key))
            _local.update { it.copy(roots = it.roots.filter { r -> !r.isPicked } + root + it.roots.filter { r -> r.isPicked }) }
            saveRoots()
        }
        openRoot(_local.value.roots.first { it.treeUri == key })
    }

    fun removeRoot(root: LocalRoot) {
        if (root.isPicked) return
        c.fs.releasePermission(Uri.parse(root.treeUri))
        _local.update { it.copy(roots = it.roots - root, selected = it.selected.filterValues { e -> e.treeUri != root.treeUri }) }
        saveRoots()
        recomputeTotals()
        if (_local.value.root == root) _local.value.roots.firstOrNull()?.let { openRoot(it) }
    }

    fun addPickedFiles(uris: List<Uri>) {
        if (uris.isEmpty()) return
        uris.forEach { c.fs.takePermission(it, write = false) }
        val set = loadPicked().toMutableList()
        uris.map { it.toString() }.forEach { if (it !in set) set += it }
        rootPrefs.edit().putString("picked", json.encodeToString(ListSerializer(String.serializer()), set)).apply()
        val picked = _local.value.roots.first { it.isPicked }
        openRoot(picked)
    }

    private fun loadPicked(): List<String> =
        rootPrefs.getString("picked", null)?.let { runCatching { json.decodeFromString(ListSerializer(String.serializer()), it) }.getOrNull() }.orEmpty()

    fun removePicked(entry: LocalEntry) {
        val set = loadPicked() - entry.uri
        rootPrefs.edit().putString("picked", json.encodeToString(ListSerializer(String.serializer()), set)).apply()
        _local.update { it.copy(selected = it.selected - entry.uri) }
        recomputeTotals()
        openRoot(_local.value.roots.first { r -> r.isPicked })
    }

    fun openRoot(root: LocalRoot) {
        searchJob?.cancel()
        _local.update { it.copy(root = root, query = "", searchResults = null, searching = false, error = null) }
        if (root.isPicked) {
            _local.update { it.copy(crumbs = listOf(Crumb("", root.label)), loading = true) }
            viewModelScope.launch {
                val entries = loadPicked().mapNotNull { c.fs.describe(it, LocalRoot.PICKED) }
                _local.update { it.copy(entries = entries, loading = false) }
            }
        } else {
            val id = SafLocalFs.rootDocId(root.treeUri)
            _local.update { it.copy(crumbs = listOf(Crumb(id, root.label))) }
            reloadLocal()
        }
    }

    fun openFolder(entry: LocalEntry) {
        if (!entry.isDir) return
        _local.update { it.copy(crumbs = it.crumbs + Crumb(entry.docId, entry.name), query = "", searchResults = null) }
        reloadLocal()
    }

    fun goToCrumb(index: Int) {
        _local.update { it.copy(crumbs = it.crumbs.take(index + 1), query = "", searchResults = null) }
        if (_local.value.root?.isPicked == true) openRoot(_local.value.root!!) else reloadLocal()
    }

    /** True if there was a parent folder to go to. */
    fun localUp(): Boolean {
        val s = _local.value
        if (s.crumbs.size <= 1) return false
        goToCrumb(s.crumbs.size - 2)
        return true
    }

    fun reloadLocal() {
        val s = _local.value
        val root = s.root ?: return
        if (root.isPicked) return openRoot(root)
        val docId = s.crumbs.lastOrNull()?.docId ?: return
        _local.update { it.copy(loading = true, error = null) }
        viewModelScope.launch {
            try {
                val list = c.fs.list(root.treeUri, docId)
                _local.update { it.copy(entries = list, loading = false) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _local.update { it.copy(entries = emptyList(), loading = false, error = e.message ?: "Cannot read this folder") }
            }
        }
    }

    fun createFolder(name: String) {
        val s = _local.value
        val root = s.root ?: return
        val clean = name.trim()
        if (clean.isEmpty() || !PathValidator.isSafeName(clean)) return toast("Invalid folder name")
        viewModelScope.launch {
            try {
                val made = c.fs.createFolder(root.treeUri, s.crumbs.last().docId, clean)
                if (made == null) toast("Could not create the folder here") else reloadLocal()
            } catch (e: Exception) {
                toast("Could not create the folder: ${e.message}")
            }
        }
    }

    fun setQuery(q: String) {
        _local.update { it.copy(query = q, searchResults = if (q.isBlank()) null else it.searchResults) }
    }

    /** Searches the current folder and everything below it. */
    fun searchSubfolders() {
        val s = _local.value
        val root = s.root ?: return
        val q = s.query.trim()
        if (q.isEmpty() || root.isPicked) return
        searchJob?.cancel()
        _local.update { it.copy(searching = true) }
        searchJob = viewModelScope.launch {
            val found = ArrayList<LocalEntry>()
            var scanned = 0
            try {
                val queue = ArrayDeque<String>().apply { add(s.crumbs.last().docId) }
                while (queue.isNotEmpty() && scanned < 5000 && found.size < 500) {
                    currentCoroutineContext().ensureActive()
                    for (e in c.fs.list(root.treeUri, queue.removeFirst())) {
                        scanned++
                        if (e.name.contains(q, ignoreCase = true)) found += e
                        if (e.isDir) queue.add(e.docId)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
            }
            _local.update { it.copy(searchResults = found, searching = false) }
            if (scanned >= 5000) toast("Search stopped after 5000 items")
        }
    }

    fun setSort(f: SortField) = _local.update {
        if (it.sort == f) it.copy(ascending = !it.ascending) else it.copy(sort = f, ascending = true)
    }

    fun toggleGrid() = _local.update { it.copy(grid = !it.grid) }

    // ---- selection

    fun toggleSelect(e: LocalEntry) {
        _local.update { it.copy(selected = if (e.uri in it.selected) it.selected - e.uri else it.selected + (e.uri to e)) }
        recomputeTotals()
    }

    fun selectAllVisible() {
        _local.update { s -> s.copy(selected = s.selected + s.visible().associateBy { it.uri }) }
        recomputeTotals()
    }

    fun clearSelection() {
        _local.update { it.copy(selected = emptyMap(), selFiles = 0, selBytes = 0, selComputing = false) }
        totalsJob?.cancel()
    }

    private fun recomputeTotals() {
        totalsJob?.cancel()
        val sel = _local.value.selected.values.toList()
        val loose = sel.filter { !it.isDir }
        val dirs = sel.filter { it.isDir }
        var files = loose.size
        var bytes = loose.sumOf { it.size }
        _local.update { it.copy(selFiles = files, selBytes = bytes, selComputing = dirs.isNotEmpty()) }
        if (dirs.isEmpty()) return
        totalsJob = viewModelScope.launch {
            for (d in dirs) {
                val (f, b) = dirTotals(d)
                files += f; bytes += b
                _local.update { it.copy(selFiles = files, selBytes = bytes) }
            }
            _local.update { it.copy(selComputing = false) }
        }
    }

    private suspend fun dirTotals(dir: LocalEntry): Pair<Int, Long> {
        dirCache[dir.uri]?.let { return it }
        var files = 0
        var bytes = 0L
        suspend fun walk(e: LocalEntry, depth: Int) {
            currentCoroutineContext().ensureActive()
            for (ch in c.fs.list(e.treeUri, e.docId)) {
                if (ch.isDir) { if (depth < 64) walk(ch, depth + 1) } else { files++; bytes += ch.size }
            }
        }
        try {
            walk(dir, 0)
        } catch (e: CancellationException) {
            throw e
        } catch (_: IOException) {
        }
        return (files to bytes).also { dirCache[dir.uri] = it }
    }

    // ============================================================ GitHub browsing

    private fun loadRepos(restoreLast: Boolean) {
        _remote.update { it.copy(reposLoading = true, error = null) }
        launchSafe(onError = { m -> _remote.update { it.copy(reposLoading = false, error = m) } }) {
            val repos = c.api.listAllRepos()
            _remote.update { it.copy(repos = repos, reposLoading = false) }
            if (restoreLast) {
                val s = settings.value
                repos.firstOrNull { it.fullName == s.lastRepo }?.let { selectRepo(it, preferredBranch = s.lastBranch) }
            }
        }
    }

    fun refreshRepos() = loadRepos(restoreLast = false)

    fun selectRepo(repo: GhRepo, preferredBranch: String? = null) {
        _remote.update { it.copy(repo = repo, branches = emptyList(), branch = null, path = "", entries = emptyList(), dirCommit = null, entryCommits = emptyMap(), recent = emptyList(), error = null) }
        launchSafe(onError = { m -> _remote.update { it.copy(error = m) } }) {
            val branches = c.api.listBranches(repo.owner.login, repo.name)
            val names = branches.map { it.name }
            val wanted = listOf(preferredBranch, settings.value.defaultBranch, repo.defaultBranch)
                .firstOrNull { !it.isNullOrBlank() && it in names } ?: names.firstOrNull()
            _remote.update { it.copy(branches = branches, branch = wanted) }
            c.settings.setLast(repo.fullName, wanted.orEmpty())
            if (wanted != null) { loadRemoteDir(""); loadRecent() }
            else _remote.update { it.copy(error = "This repository has no branches yet. Create a first commit on GitHub (for example a README), then refresh.") }
        }
    }

    fun selectBranch(name: String) {
        _remote.update { it.copy(branch = name, path = "", entries = emptyList(), entryCommits = emptyMap()) }
        viewModelScope.launch { c.settings.setLast(_remote.value.repo?.fullName.orEmpty(), name) }
        loadRemoteDir("")
        loadRecent()
    }

    fun createBranch(name: String) {
        val r = _remote.value
        val repo = r.repo ?: return
        val from = r.branch ?: return
        if (!validBranchName(name)) return toast("Invalid branch name")
        launchSafe {
            val head = c.api.branchHead(repo.owner.login, repo.name, from) ?: throw IOException("Source branch not found")
            c.api.createRef(repo.owner.login, repo.name, name, head)
            val branches = c.api.listBranches(repo.owner.login, repo.name)
            _remote.update { it.copy(branches = branches) }
            selectBranch(name)
            toast("Branch '$name' created from '$from'")
        }
    }

    fun openRemoteDir(path: String) = loadRemoteDir(path)

    fun remoteUp(): Boolean {
        val p = _remote.value.path
        if (p.isEmpty()) return false
        loadRemoteDir(p.substringBeforeLast('/', ""))
        return true
    }

    fun refreshRemote() {
        loadRemoteDir(_remote.value.path)
        loadRecent()
    }

    private fun loadRemoteDir(path: String) {
        val r = _remote.value
        val repo = r.repo ?: return
        val branch = r.branch ?: return
        _remote.update { it.copy(path = path, loading = true, error = null, dirCommit = null) }
        launchSafe(onError = { m -> _remote.update { it.copy(loading = false, error = m) } }) {
            val list = c.api.listContents(repo.owner.login, repo.name, path, branch)
                .sortedWith(compareByDescending<GhContent> { it.type == "dir" }.thenBy { it.name.lowercase() })
            _remote.update { it.copy(entries = list, loading = false) }
            val dirCommit = runCatching { c.api.latestCommit(repo.owner.login, repo.name, branch, path.ifBlank { null }) }.getOrNull()
            _remote.update { it.copy(dirCommit = dirCommit) }
        }
    }

    fun ensureEntryCommit(path: String) {
        val r = _remote.value
        val repo = r.repo ?: return
        val branch = r.branch ?: return
        if (r.entryCommits.containsKey(path)) return
        _remote.update { it.copy(entryCommits = it.entryCommits + (path to null)) }
        viewModelScope.launch {
            val info = try {
                commitGate.withPermit { c.api.latestCommit(repo.owner.login, repo.name, branch, path) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            _remote.update { it.copy(entryCommits = it.entryCommits + (path to info)) }
        }
    }

    private fun loadRecent() {
        val r = _remote.value
        val repo = r.repo ?: return
        val branch = r.branch ?: return
        viewModelScope.launch {
            try {
                val list = c.api.recentCommits(repo.owner.login, repo.name, branch, 20)
                _remote.update { it.copy(recent = list) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
            }
        }
    }

    // ============================================================ uploads

    fun startUpload(destination: String, message: String, newBranch: String?, addGitkeep: Boolean) {
        val r = _remote.value
        val repo = r.repo ?: return toast("Choose a repository first")
        val branch = r.branch ?: return toast("Choose a branch first")
        val selection = _local.value.selected.values.toList()
        if (selection.isEmpty()) return toast("Select files or folders first")
        val newName = newBranch?.trim()?.takeIf { it.isNotEmpty() }
        if (newName != null && !validBranchName(newName)) return toast("Invalid branch name")
        viewModelScope.launch {
            _busy.value = "Reading selected files…"
            try {
                val dest = PathValidator.normalizeDestination(destination)
                val plan = c.planner.plan(selection, dest, addGitkeep)
                if (plan.items.none { it.status != ItemStatus.REJECTED }) {
                    toast(plan.warnings.firstOrNull() ?: "Nothing to upload")
                    return@launch
                }
                val job = UploadJob(
                    id = UUID.randomUUID().toString(),
                    owner = repo.owner.login,
                    repo = repo.name,
                    branch = newName ?: branch,
                    newBranchFrom = if (newName != null) branch else null,
                    destDir = dest,
                    message = message.ifBlank { "Upload ${plan.items.count { it.status != ItemStatus.REJECTED }} file(s) via Shadow GitHub Uploader" },
                    items = plan.items,
                    warnings = plan.warnings,
                    status = JobStatus.QUEUED,
                    createdAt = System.currentTimeMillis(),
                )
                c.uploads.put(job)
                UploadScheduler.enqueue(ctx, job.id, settings.value.wifiOnly)
                clearSelection()
                openJob(job.id)
            } catch (e: CancellationException) {
                throw e
            } catch (e: InvalidPathException) {
                toast(e.message ?: "Invalid destination path")
            } catch (e: Exception) {
                toast(describe(e))
            } finally {
                _busy.value = null
            }
        }
    }

    fun pause(id: String) {
        c.uploads.update(id) { if (it.isFinished) it else it.copy(status = JobStatus.PAUSED, statusNote = "Paused") }
        UploadScheduler.stop(ctx, id)
    }

    fun resume(id: String) {
        c.uploads.update(id) { it.copy(status = JobStatus.QUEUED, error = null, statusNote = "Queued") }
        UploadScheduler.enqueue(ctx, id, settings.value.wifiOnly)
    }

    fun cancel(id: String) {
        c.uploads.update(id) { it.copy(status = JobStatus.CANCELLED, statusNote = "Cancelled", finishedAt = System.currentTimeMillis()) }
        UploadScheduler.stop(ctx, id)
    }

    fun retryFailed(id: String) {
        c.uploads.update(id) { j ->
            j.copy(
                status = JobStatus.QUEUED, error = null, statusNote = "Queued", finishedAt = null,
                items = j.items.map { if (it.status == ItemStatus.FAILED) it.copy(status = ItemStatus.PENDING, error = null, bytesDone = 0) else it },
            )
        }
        UploadScheduler.enqueue(ctx, id, settings.value.wifiOnly)
    }

    fun removeJob(id: String) {
        UploadScheduler.stop(ctx, id)
        c.uploads.remove(id)
        if (_activeJob.value == id) { _activeJob.value = null; _screen.value = Screen.DASHBOARD }
    }

    fun resolve(jobId: String, itemId: Int, r: Resolution) {
        c.uploads.updateItem(jobId, itemId, com.shadow.githubuploader.upload.Persist.FORCE) { it.copy(resolution = r) }
    }

    fun resolveAll(jobId: String, r: Resolution) {
        c.uploads.update(jobId) { j -> j.copy(items = j.items.map { if (it.needsResolution) it.copy(resolution = r) else it }) }
    }

    /** After the user decided every conflict, run the job again. */
    fun continueAfterResolution(jobId: String) {
        val job = c.uploads.get(jobId) ?: return
        if (job.conflicts.isNotEmpty()) return toast("Decide every file first")
        resume(jobId)
        _screen.value = Screen.UPLOAD
    }

    // ============================================================ helpers

    private fun validBranchName(n: String): Boolean =
        n.isNotBlank() && n.length <= 200 && Regex("^[A-Za-z0-9._/-]+$").matches(n) &&
            !n.startsWith("/") && !n.endsWith("/") && !n.contains("//") && !n.contains("..") &&
            !n.endsWith(".lock") && !n.startsWith("-") && !n.endsWith(".")

    fun toast(msg: String) { _messages.tryEmit(msg) }

    private fun describe(e: Throwable): String = when (e) {
        is AuthExpiredException -> {
            c.tokens.clear()
            _screen.value = Screen.LOGIN
            e.message ?: "Please sign in again."
        }
        is IOException -> "Network problem: ${e.message ?: "check your connection"}"
        else -> e.message ?: e.javaClass.simpleName
    }

    private fun launchSafe(onError: (String) -> Unit = { toast(it) }, block: suspend CoroutineScope.() -> Unit): Job =
        viewModelScope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                onError(describe(e))
            }
        }
}
