package com.example.myebookapp

import android.content.Context
import android.os.Build
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * The version check reads a small update.json committed to the repository
 * itself (raw.githubusercontent.com), because that host is awake around the
 * clock. The project server is not — it sleeps when idle — so asking it meant
 * most checks timed out and reported an error that looked like a broken update
 * path rather than a sleeping machine. It still serves the APK as a mirror.
 * Nothing about the library, the reader or the user leaves the device; the
 * request only fetches that one file.
 */
object UpdateChecker {
    const val INDEX_URL = "https://raw.githubusercontent.com/LastHope84/LivreCat/main/update.json"
    const val EXPERIMENTAL_URL = "https://raw.githubusercontent.com/LastHope84/LivreCat/main/experimental.json"

    data class Release(
        val versionName: String,
        val url: String?,
        val versionCode: Int? = null,
        val experimental: Boolean = false
    )

    data class State(
        val checking: Boolean = false,
        val current: String = "",
        val latest: String? = null,
        val url: String? = null,
        val newer: Boolean = false,
        val error: String? = null,
        val experimental: Boolean = false
    )

    private val mutableState = MutableStateFlow(State())
    val state: StateFlow<State> = mutableState

    fun currentVersion(context: Context): String = runCatching {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty()
    }.getOrDefault("")

    fun currentVersionCode(context: Context): Int = runCatching {
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) info.longVersionCode.toInt()
        else @Suppress("DEPRECATION") info.versionCode
    }.getOrDefault(0)

    suspend fun check(context: Context, includeExperimental: Boolean = false): State {
        val current = currentVersion(context)
        val currentCode = currentVersionCode(context)
        mutableState.value = mutableState.value.copy(checking = true, current = current, error = null)
        val stable = fetch(INDEX_URL, experimental = false)
        val experimental = if (includeExperimental) {
            fetch(EXPERIMENTAL_URL, experimental = true).getOrNull()
        } else null
        val release = pickRelease(stable.getOrNull(), experimental)
        val next = if (release != null) {
            State(
                checking = false,
                current = current,
                latest = release.versionName,
                url = release.url,
                newer = isNewerRelease(release, current, currentCode),
                experimental = release.experimental
            )
        } else {
            State(
                checking = false,
                current = current,
                error = stable.exceptionOrNull()?.localizedMessage
                    ?: "The update server could not be reached."
            )
        }
        mutableState.value = next
        return next
    }

    /** Splits "v1.19.7" into numbers so 1.19.10 sorts after 1.19.9. */
    fun versionParts(raw: String): List<Int> =
        raw.trim().removePrefix("v").split('.', '-', '+')
            .mapNotNull { part -> part.takeWhile { it.isDigit() }.toIntOrNull() }

    private fun compareVersions(left: String, right: String): Int? {
        val a = versionParts(left)
        val b = versionParts(right)
        if (a.isEmpty() || b.isEmpty()) return null
        for (i in 0 until maxOf(a.size, b.size)) {
            val l = a.getOrElse(i) { 0 }
            val r = b.getOrElse(i) { 0 }
            if (l != r) return l.compareTo(r)
        }
        return 0
    }

    fun isNewer(latest: String, current: String): Boolean =
        (compareVersions(latest, current) ?: 0) > 0

    /** Version codes break ties when a pre-release and a stable build share a version name. */
    fun isNewerRelease(latest: Release, currentName: String, currentCode: Int): Boolean {
        val byName = compareVersions(latest.versionName, currentName) ?: return false
        if (byName != 0) return byName > 0
        val latestCode = latest.versionCode ?: return false
        return currentCode > 0 && latestCode > currentCode
    }

    /** Picks the newest release from the stable and optional experimental files. */
    fun pickRelease(stable: Release?, experimental: Release?): Release? {
        if (stable == null) return experimental
        if (experimental == null) return stable
        val byName = compareVersions(experimental.versionName, stable.versionName) ?: 0
        if (byName != 0) return if (byName > 0) experimental else stable
        val experimentalCode = experimental.versionCode ?: 0
        val stableCode = stable.versionCode ?: 0
        if (experimentalCode != stableCode) {
            return if (experimentalCode > stableCode) experimental else stable
        }
        // Exact tie: prefer the stable release.
        return if (experimental.experimental && !stable.experimental) stable else experimental
    }

    suspend fun fetch(url: String = INDEX_URL, experimental: Boolean = false): Result<Release> =
        withContext(Dispatchers.IO) {
            runCatching {
                val connection = (URL(url).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 8000
                    readTimeout = 8000
                    requestMethod = "GET"
                    setRequestProperty("Accept", "application/json")
                }
                try {
                    if (connection.responseCode !in 200..299) {
                        error("The update server answered ${connection.responseCode}.")
                    }
                    val body = connection.inputStream.bufferedReader().use { it.readText() }
                    val json = JSONObject(body)
                    val version = json.optString("versionName", "").trim()
                    if (version.isBlank()) error("The update file has no version.")
                    Release(
                        versionName = version,
                        url = json.optString("url").takeIf { it.isNotBlank() },
                        versionCode = json.optInt("versionCode", 0).takeIf { it > 0 },
                        experimental = experimental || json.optBoolean("experimental", false)
                    )
                } finally {
                    connection.disconnect()
                }
            }
        }
}
