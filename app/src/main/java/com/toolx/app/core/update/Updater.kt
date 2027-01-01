package com.toolx.app.core.update

import android.app.DownloadManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.os.Environment
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data object UpToDate : UpdateState
    /** The release is out, but GitHub hasn't attached its APK yet. */
    data class NotReadyYet(val version: String) : UpdateState
    data class CheckFailed(val message: String) : UpdateState
    data class Available(val release: Release, val error: String? = null) : UpdateState
    /** [progress] is 0..1, or null before the size is known. */
    data class Downloading(val release: Release, val progress: Float?, val waiting: Boolean) : UpdateState
    data class Ready(val release: Release, val error: String? = null) : UpdateState
    data class Installing(val release: Release) : UpdateState
}

/**
 * Checks GitHub for a newer release, downloads its APK with the system download manager
 * (which carries on when the app is closed), and hands it to Android's installer. Android
 * always asks the user, and refuses an APK that isn't signed with ToolX's own key.
 */
object Updater {

    private const val KEY_AUTO = "auto"
    private const val KEY_LAST_CHECK = "last_check"
    private const val KEY_LATEST = "latest_json"
    private const val KEY_SKIPPED = "skipped"
    private const val KEY_SNOOZED_AT = "snoozed_at"
    private const val KEY_DOWNLOAD_ID = "download_id"
    private const val KEY_DOWNLOAD_VERSION = "download_version"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var app: Context
    private lateinit var prefs: SharedPreferences
    private var watcher: Job? = null

    var state by mutableStateOf<UpdateState>(UpdateState.Idle)
        private set
    /** Whether the update dialog should be showing. */
    var promptOpen by mutableStateOf(false)
        private set
    var autoCheck by mutableStateOf(true)
        private set
    var currentVersion = ""
        private set

    private val downloads get() = app.getSystemService(DownloadManager::class.java)
    private fun apkFile(version: String) = File(app.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "ToolX-$version.apk")

    fun init(context: Context) {
        if (::app.isInitialized) return
        app = context.applicationContext
        prefs = app.getSharedPreferences("updates", Context.MODE_PRIVATE)
        currentVersion = app.packageManager.getPackageInfo(app.packageName, 0).versionName.orEmpty()
        autoCheck = prefs.getBoolean(KEY_AUTO, true)

        // The last answer is kept, so an update (or a finished download) is still known offline.
        val known = prefs.getString(KEY_LATEST, null)?.let(UpdateRules::parse)
        if (known?.apkUrl != null && UpdateRules.isNewer(known.version, currentVersion)) {
            state = UpdateState.Available(known)
            if (prefs.getString(KEY_DOWNLOAD_VERSION, null) == known.version) watchDownload(known, resumed = true) else clearDownload()
        } else {
            clearDownload() // just updated: the APK is no longer needed
        }
    }

    fun changeAutoCheck(on: Boolean) {
        autoCheck = on
        prefs.edit().putBoolean(KEY_AUTO, on).apply()
    }

    /** Called whenever the app comes to the front. Quiet: says nothing unless there's an update. */
    fun onAppOpened() {
        // A debug build has another signature, so a release could never install over it.
        val debug = app.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0
        if (!autoCheck || debug) return
        if (UpdateRules.shouldCheck(System.currentTimeMillis(), prefs.getLong(KEY_LAST_CHECK, 0))) check(quiet = true)
        else promptIfDue()
    }

    fun checkNow() = check(quiet = false)

    private fun check(quiet: Boolean) {
        when (state) {
            is UpdateState.Checking, is UpdateState.Downloading, is UpdateState.Ready, is UpdateState.Installing -> {
                if (!quiet) promptOpen = state !is UpdateState.Checking else promptIfDue()
                return
            }
            else -> Unit
        }
        val before = state
        state = UpdateState.Checking
        scope.launch {
            try {
                val json = withContext(Dispatchers.IO) { fetch(UpdateRules.LATEST_URL) }
                val release = UpdateRules.parse(json) ?: throw IOException("GitHub sent an unexpected answer")
                val newer = UpdateRules.isNewer(release.version, currentVersion)
                // Without its APK yet, don't count this as a check: look again next time.
                if (!newer || release.apkUrl != null) {
                    prefs.edit().putString(KEY_LATEST, json).putLong(KEY_LAST_CHECK, System.currentTimeMillis()).apply()
                }
                state = when {
                    !newer -> UpdateState.UpToDate
                    release.apkUrl == null -> UpdateState.NotReadyYet(release.version)
                    else -> UpdateState.Available(release)
                }
                if (quiet) promptIfDue() else promptOpen = state is UpdateState.Available
            } catch (e: IOException) {
                state = if (quiet || before is UpdateState.Available) before else UpdateState.CheckFailed(reason(e))
            }
        }
    }

    private fun reason(e: IOException): String = when (e) {
        is java.net.UnknownHostException, is java.net.ConnectException -> "No internet connection."
        is java.net.SocketTimeoutException -> "GitHub took too long to answer."
        else -> e.message ?: "Couldn't reach GitHub."
    }

    private fun promptIfDue() {
        val release = releaseOf(state) ?: return
        if (UpdateRules.shouldPrompt(
                release, currentVersion, prefs.getString(KEY_SKIPPED, null),
                prefs.getLong(KEY_SNOOZED_AT, 0), System.currentTimeMillis(),
            ) && state !is UpdateState.Downloading
        ) promptOpen = true
    }

    private fun releaseOf(s: UpdateState): Release? = when (s) {
        is UpdateState.Available -> s.release
        is UpdateState.Downloading -> s.release
        is UpdateState.Ready -> s.release
        is UpdateState.Installing -> s.release
        else -> null
    }

    fun openPrompt() { promptOpen = true }
    fun hidePrompt() { promptOpen = false }

    /** Ask again tomorrow. */
    fun later() {
        promptOpen = false
        prefs.edit().putLong(KEY_SNOOZED_AT, System.currentTimeMillis()).apply()
    }

    /** Don't ask about this version again; Settings still offers it. */
    fun skip(release: Release) {
        promptOpen = false
        prefs.edit().putString(KEY_SKIPPED, release.version).apply()
    }

    // ---------- Download ----------

    fun download(release: Release) {
        val url = release.apkUrl ?: return
        clearDownload()
        try {
            val id = downloads.enqueue(
                DownloadManager.Request(Uri.parse(url))
                    .setTitle("ToolX ${release.version}")
                    .setDescription("Downloading the update")
                    .setMimeType("application/vnd.android.package-archive")
                    .setDestinationInExternalFilesDir(app, Environment.DIRECTORY_DOWNLOADS, apkFile(release.version).name),
            )
            // Choosing Update cancels an earlier Later or Skip.
            prefs.edit().putLong(KEY_DOWNLOAD_ID, id).putString(KEY_DOWNLOAD_VERSION, release.version)
                .remove(KEY_SNOOZED_AT).remove(KEY_SKIPPED).apply()
            watchDownload(release)
        } catch (e: RuntimeException) { // storage missing, or the phone's download manager is disabled
            state = UpdateState.Available(release, "Couldn't start the download: ${e.message}")
        }
    }

    fun cancelDownload() {
        val release = releaseOf(state)
        clearDownload()
        if (release != null) state = UpdateState.Available(release)
        promptOpen = false
    }

    private fun clearDownload() {
        watcher?.cancel()
        val id = prefs.getLong(KEY_DOWNLOAD_ID, -1)
        if (id >= 0) runCatching { downloads.remove(id) }
        prefs.edit().remove(KEY_DOWNLOAD_ID).remove(KEY_DOWNLOAD_VERSION).apply()
        app.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
            ?.listFiles { f -> f.name.startsWith("ToolX-") && f.name.endsWith(".apk") }?.forEach { it.delete() }
    }

    private class Progress(val status: Int, val done: Long, val total: Long, val reason: Int)

    private fun query(id: Long): Progress? =
        downloads.query(DownloadManager.Query().setFilterById(id))?.use { c ->
            if (!c.moveToFirst()) return@use null
            fun long(col: String) = c.getLong(c.getColumnIndexOrThrow(col))
            Progress(
                long(DownloadManager.COLUMN_STATUS).toInt(),
                long(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR),
                long(DownloadManager.COLUMN_TOTAL_SIZE_BYTES),
                long(DownloadManager.COLUMN_REASON).toInt(),
            )
        }

    private fun watchDownload(release: Release, resumed: Boolean = false) {
        watcher?.cancel()
        state = UpdateState.Downloading(release, null, waiting = false)
        watcher = scope.launch {
            val id = prefs.getLong(KEY_DOWNLOAD_ID, -1)
            while (true) {
                val p = withContext(Dispatchers.IO) { query(id) }
                when (p?.status) {
                    null -> { failDownload(release, "The download was cancelled."); return@launch }
                    DownloadManager.STATUS_FAILED -> {
                        failDownload(
                            release,
                            if (p.reason == DownloadManager.ERROR_INSUFFICIENT_SPACE) "Not enough free space for the download."
                            else "The download failed. Try again.",
                        )
                        return@launch
                    }
                    DownloadManager.STATUS_SUCCESSFUL -> {
                        if (withContext(Dispatchers.IO) { isIntact(release) }) {
                            state = UpdateState.Ready(release)
                            // After a restart, respect an earlier "Later".
                            if (resumed) promptIfDue() else promptOpen = true
                        } else failDownload(release, "The download was damaged. Try again.")
                        return@launch
                    }
                    else -> state = UpdateState.Downloading(
                        release,
                        if (p.total > 0) (p.done.toFloat() / p.total).coerceIn(0f, 1f) else null,
                        waiting = p.status == DownloadManager.STATUS_PAUSED,
                    )
                }
                delay(500)
            }
        }
    }

    private fun failDownload(release: Release, message: String) {
        state = UpdateState.Available(release, message)
        clearDownload() // last: it cancels the coroutine this runs in
    }

    /** Checks the file against the size and SHA-256 GitHub lists for it. */
    private fun isIntact(release: Release): Boolean {
        val file = apkFile(release.version)
        if (!file.exists() || (release.apkSize > 0 && file.length() != release.apkSize)) return false
        val expected = release.sha256 ?: return true
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(1 shl 16)
            while (true) { val n = input.read(buf); if (n < 0) break; digest.update(buf, 0, n) }
        }
        return digest.digest().joinToString("") { "%02x".format(it) } == expected
    }

    // ---------- Install ----------

    fun install(release: Release) {
        state = UpdateState.Installing(release)
        scope.launch {
            try {
                withContext(Dispatchers.IO) { commit(apkFile(release.version)) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                state = UpdateState.Ready(release, "Couldn't start the installer: ${e.message}")
            }
        }
    }

    private fun commit(apk: File) {
        val installer = app.packageManager.packageInstaller
        // Leftovers from an installer screen that was dismissed hold a full copy of the APK each.
        installer.mySessions.forEach { runCatching { installer.abandonSession(it.sessionId) } }
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(app.packageName)
            setSize(apk.length())
        }
        val id = installer.createSession(params)
        installer.openSession(id).use { session ->
            session.openWrite("toolx.apk", 0, apk.length()).use { out ->
                apk.inputStream().use { it.copyTo(out, 1 shl 16) }
                session.fsync(out)
            }
            // The installer adds its answer to this intent, so it has to be mutable.
            val mutable = if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
            val callback = PendingIntent.getBroadcast(
                app, id, Intent(app, UpdateInstallReceiver::class.java), PendingIntent.FLAG_UPDATE_CURRENT or mutable,
            )
            session.commit(callback.intentSender)
        }
    }

    internal fun onInstallStatus(intent: Intent) {
        val release = releaseOf(state)
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                // Android's own "Update this app?" screen (after "allow from this source" the first time).
                @Suppress("DEPRECATION")
                val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                if (confirm != null) app.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                if (release != null) state = UpdateState.Ready(release)
            }
            PackageInstaller.STATUS_SUCCESS -> Unit // Android has already replaced and closed the app
            PackageInstaller.STATUS_FAILURE_ABORTED -> if (release != null) state = UpdateState.Ready(release)
            PackageInstaller.STATUS_FAILURE_STORAGE -> if (release != null) state = UpdateState.Ready(release, "Not enough free space to install.")
            else -> if (release != null) {
                val why = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
                state = UpdateState.Ready(release, "Android couldn't install it" + (why?.let { ": $it" } ?: "."))
            }
        }
    }

    private fun fetch(url: String): String {
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 10_000
            conn.readTimeout = 10_000
            conn.useCaches = false
            conn.setRequestProperty("Accept", "application/vnd.github+json")
            conn.setRequestProperty("User-Agent", "ToolX") // GitHub refuses requests without one
            val code = conn.responseCode
            if (code == 403 || code == 429) throw IOException("GitHub is limiting requests. Try again in an hour.")
            if (code != 200) throw IOException("GitHub answered $code.")
            return conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }
}

/** Receives the installer's progress for [Updater]. Not exported: only this app's own PendingIntent reaches it. */
class UpdateInstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        Updater.init(context)
        Updater.onInstallStatus(intent)
    }
}
