package com.roomsweep.app.update

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.roomsweep.app.core.UpdateInfo
import com.roomsweep.app.core.UpdateState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File

enum class UpdateStage { OFFER, DOWNLOADING, NEEDS_PERMISSION, KEY_MISMATCH, INSTALLING, FAILED }

data class UpdateUi(
    val info: UpdateInfo? = null,
    val installed: String = "",
    val stage: UpdateStage = UpdateStage.OFFER,
    /** 0..1, or null while the size is unknown. */
    val progress: Float? = 0f,
    val error: String? = null,
    /** "Later" was tapped: hidden until the app is opened again. */
    val dismissed: Boolean = false,
    /** A manual "Check for updates" is running. */
    val checking: Boolean = false,
    /** Result of the last manual check, shown under the button. */
    val checkMessage: String? = null,
)

/**
 * Lives as long as the screen (activity): a fresh one is created every time the app is opened,
 * so the update offer reappears on every launch until the user updates.
 */
class UpdateViewModel(app: Application) : AndroidViewModel(app) {
    private val updater = Updater(app)
    private val _ui = MutableStateFlow(UpdateUi(installed = updater.installedVersion()))
    val ui = _ui.asStateFlow()
    private var apk: File? = null
    private var job: Job? = null

    init {
        // Automatic check on every launch: quiet unless there is an update.
        viewModelScope.launch {
            val r = updater.checkStatus()
            val info = (r as? CheckResult.Done)?.status?.info
            if (info != null) _ui.update { it.copy(info = info) }
        }
        // Newer detection rules (camera names, makers) arrive without an app update.
        viewModelScope.launch { SignatureStore.refresh(app) }
    }

    fun later() = _ui.update { it.copy(dismissed = true) }

    /** "Check for updates" button: checks GitHub now and either shows the update popup or explains the result. */
    fun checkNow() {
        if (_ui.value.checking || _ui.value.stage == UpdateStage.DOWNLOADING) return
        _ui.update { it.copy(checking = true, checkMessage = null) }
        viewModelScope.launch {
            val r = updater.checkStatus()
            _ui.update { s ->
                when (r) {
                    is CheckResult.Failed -> s.copy(checking = false, checkMessage = r.message)
                    is CheckResult.Done -> when (r.status.state) {
                        UpdateState.AVAILABLE -> s.copy(
                            checking = false, info = r.status.info, dismissed = false,
                            stage = if (s.stage == UpdateStage.FAILED || s.stage == UpdateStage.INSTALLING) UpdateStage.OFFER else s.stage,
                            checkMessage = "Version ${r.status.latestVersion} is available.",
                        )
                        UpdateState.PREPARING -> s.copy(
                            checking = false,
                            checkMessage = "Version ${r.status.latestVersion} is being prepared. Try again in a few minutes.",
                        )
                        else -> s.copy(checking = false, checkMessage = "You're up to date — ${s.installed} is the latest version.")
                    }
                }
            }
        }
    }

    /** "Update now" button: shows the popup again (if it was dismissed) and starts the download. */
    fun updateNow(context: Context) {
        if (_ui.value.info == null) return checkNow()
        _ui.update { it.copy(dismissed = false) }
        startUpdate(context)
    }

    fun startUpdate(context: Context) {
        val info = _ui.value.info ?: return
        if (job?.isActive == true) return
        val ready = apk
        if (ready != null && ready.exists()) {
            tryInstall(context)
            return
        }
        _ui.update { it.copy(stage = UpdateStage.DOWNLOADING, progress = 0f, error = null) }
        job = viewModelScope.launch {
            try {
                val file = updater.download(info) { p -> _ui.update { it.copy(progress = p) } }
                if (!updater.isValidApk(file)) {
                    file.delete()
                    throw IllegalStateException("The downloaded file isn't a valid RoomSweep app.")
                }
                apk = file
                // Application context: the download may outlive the screen that started it.
                tryInstall(getApplication())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _ui.update { it.copy(stage = UpdateStage.FAILED, error = e.message ?: "Download failed") }
            }
        }
    }

    fun cancelDownload() {
        job?.cancel()
        _ui.update { it.copy(stage = UpdateStage.OFFER, progress = 0f) }
    }

    /** Hands the downloaded APK to Android's installer, or explains what is needed first. */
    fun tryInstall(context: Context) {
        val file = apk ?: return startUpdate(context)
        when {
            !updater.canInstall() -> _ui.update { it.copy(stage = UpdateStage.NEEDS_PERMISSION) }
            updater.signedDifferently(file) -> _ui.update { it.copy(stage = UpdateStage.KEY_MISMATCH) }
            else -> {
                _ui.update { it.copy(stage = UpdateStage.INSTALLING) }
                try {
                    updater.install(context, file)
                } catch (e: Exception) {
                    _ui.update { it.copy(stage = UpdateStage.FAILED, error = "Couldn't open the installer: ${e.message}") }
                }
            }
        }
    }

    /** Called when the app comes back to the front (e.g. from the "Install unknown apps" setting). */
    fun onResume(context: Context) {
        if (_ui.value.stage == UpdateStage.NEEDS_PERMISSION && updater.canInstall()) tryInstall(context)
    }

    fun permissionIntent() = updater.installPermissionIntent()
    fun uninstallIntent() = updater.uninstallIntent()
}
