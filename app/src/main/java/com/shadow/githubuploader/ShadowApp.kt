package com.shadow.githubuploader

import android.app.Application
import androidx.work.Configuration
import com.shadow.githubuploader.data.AppSettings
import com.shadow.githubuploader.data.TokenStore
import com.shadow.githubuploader.github.DeviceFlow
import com.shadow.githubuploader.github.GitHubApi
import com.shadow.githubuploader.storage.SafLocalFs
import com.shadow.githubuploader.upload.EngineSettings
import com.shadow.githubuploader.upload.JobStatus
import com.shadow.githubuploader.upload.UploadEngine
import com.shadow.githubuploader.upload.UploadNotifications
import com.shadow.githubuploader.upload.UploadPlanner
import com.shadow.githubuploader.upload.UploadRepository
import com.shadow.githubuploader.upload.UploadScheduler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File

/** Hand-rolled service locator; small enough that a DI framework would only add build time. */
class AppContainer(app: Application) {
    val tokens = TokenStore(app)
    val settings = AppSettings(app)
    val api = GitHubApi(GitHubApi.defaultClient(), tokenProvider = { tokens.load() })
    val deviceFlow = DeviceFlow(api)
    val fs = SafLocalFs(app)
    val planner = UploadPlanner(fs)
    val uploads = UploadRepository(File(app.filesDir, "uploads"))
    val engine = UploadEngine(
        api = api,
        repo = uploads,
        files = fs,
        settings = { settings.current().let { EngineSettings(it.concurrency, it.confirmReplace) } },
    )
}

class ShadowApp : Application(), Configuration.Provider {
    lateinit var container: AppContainer
        private set

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder().setMinimumLoggingLevel(android.util.Log.ERROR).build()

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        UploadNotifications.ensureChannel(this)
        container.uploads.load()
        // Resume uploads that were running when the process died. KEEP leaves live work untouched.
        appScope.launch {
            val wifiOnly = container.settings.current().wifiOnly
            container.uploads.jobs.value
                .filter { it.status == JobStatus.QUEUED }
                .forEach { UploadScheduler.enqueue(this@ShadowApp, it.id, wifiOnly, replace = false) }
        }
    }
}
