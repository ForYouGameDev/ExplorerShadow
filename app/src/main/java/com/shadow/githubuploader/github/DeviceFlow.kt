package com.shadow.githubuploader.github

import kotlinx.coroutines.delay

/** Why the login ended without a token. */
class DeviceFlowException(val reason: Reason, message: String) : Exception(message) {
    enum class Reason { EXPIRED, DENIED, FAILED }
}

/**
 * GitHub OAuth Device Authorization Flow.
 *
 * 1. [GitHubApi.requestDeviceCode] -> user code + verification URL (shown to the user).
 * 2. Poll no faster than `interval` seconds. `slow_down` adds 5 s (or uses the interval GitHub
 *    returns); `authorization_pending` keeps waiting; `expired_token` / `access_denied` end the flow.
 */
class DeviceFlow(
    private val api: GitHubApi,
    private val sleeper: suspend (Long) -> Unit = { delay(it) },
    private val nowMs: () -> Long = { System.currentTimeMillis() },
) {
    suspend fun start(clientId: String): DeviceCode = api.requestDeviceCode(clientId)

    /** Suspends until the user authorises; returns the access token. Cancel the coroutine to abort. */
    suspend fun awaitToken(clientId: String, code: DeviceCode): String {
        var intervalSec = code.intervalSeconds.coerceAtLeast(1)
        val deadline = nowMs() + code.expiresInSeconds * 1000L
        while (true) {
            sleeper(intervalSec * 1000L)
            if (nowMs() > deadline) {
                throw DeviceFlowException(DeviceFlowException.Reason.EXPIRED, "The code expired. Start again.")
            }
            when (val r = api.pollToken(clientId, code.deviceCode)) {
                is GitHubApi.PollResult.Success -> return r.token
                GitHubApi.PollResult.Pending -> Unit
                is GitHubApi.PollResult.SlowDown -> intervalSec = maxOf(intervalSec + 5, r.newIntervalSeconds ?: 0)
                GitHubApi.PollResult.Expired ->
                    throw DeviceFlowException(DeviceFlowException.Reason.EXPIRED, "The code expired. Start again.")
                GitHubApi.PollResult.Denied ->
                    throw DeviceFlowException(DeviceFlowException.Reason.DENIED, "Authorization was denied.")
                is GitHubApi.PollResult.Failed ->
                    throw DeviceFlowException(DeviceFlowException.Reason.FAILED, r.message)
            }
        }
    }
}
