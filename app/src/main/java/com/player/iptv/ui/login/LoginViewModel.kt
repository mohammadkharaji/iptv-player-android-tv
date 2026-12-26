package com.player.iptv.ui.login

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.player.iptv.IptvApplication
import com.player.iptv.R
import com.player.iptv.core.session.SessionManager
import com.player.iptv.core.session.WatchProgressManager
import com.player.iptv.data.api.ApiClient
import com.player.iptv.data.db.AppDatabase
import com.player.iptv.data.repository.AuthRepository
import com.player.iptv.data.repository.AuthResult
import com.player.iptv.data.repository.IptvRepository
import com.player.iptv.data.repository.SyncProgress
import com.player.iptv.tv.TvChannelManager
import com.player.iptv.tv.TvChannelSyncScheduler
import com.player.iptv.tv.WatchNextManager
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed class LoginUiState {
    object Idle : LoginUiState()

    object Authenticating : LoginUiState()

    data class Syncing(
        val message: String,
        val progress: Int,
    ) : LoginUiState()

    object Success : LoginUiState()

    data class Error(
        val message: String,
    ) : LoginUiState()
}

class LoginViewModel
    @JvmOverloads
    constructor(
        application: Application,
        private val sessionManager: SessionManager =
            (application as? IptvApplication)?.container?.sessionManager ?: SessionManager(application),
        private val database: AppDatabase =
            (application as? IptvApplication)?.container?.database ?: AppDatabase.getDatabase(application),
        private val authRepository: AuthRepository =
            (application as? IptvApplication)?.container?.authRepository
                ?: AuthRepository(sessionManager, context = application),
        private val iptvRepository: IptvRepository =
            (application as? IptvApplication)?.container?.iptvRepository
                ?: IptvRepository(database, sessionManager, context = application),
        private val watchProgressManager: WatchProgressManager =
            (application as? IptvApplication)?.container?.watchProgressManager ?: WatchProgressManager(
                application,
                database.watchProgressDao(),
            ),
        private val onSyncCompleted: (Application) -> Unit = { appCtx ->
            TvChannelSyncScheduler.enqueueImmediateSync(appCtx)
            TvChannelSyncScheduler.schedulePeriodicSync(appCtx)
        },
        private val onClearLauncherState: (Application) -> Unit = { appCtx ->
            TvChannelManager.clearAllChannels(appCtx)
            WatchNextManager.clearAll(appCtx)
        },
        private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    ) : AndroidViewModel(application) {
        private val _uiState = MutableStateFlow<LoginUiState>(LoginUiState.Idle)
        val uiState: StateFlow<LoginUiState> = _uiState.asStateFlow()

        private val _savedServerUrl = MutableStateFlow("")
        val savedServerUrl: StateFlow<String> = _savedServerUrl.asStateFlow()

        private val _savedUsername = MutableStateFlow("")
        val savedUsername: StateFlow<String> = _savedUsername.asStateFlow()

        private val _savedPassword = MutableStateFlow("")
        val savedPassword: StateFlow<String> = _savedPassword.asStateFlow()

        private val _deviceMacAddress = MutableStateFlow("")
        val deviceMacAddress: StateFlow<String> = _deviceMacAddress.asStateFlow()

        init {
            viewModelScope.launch {
                sessionManager.ensureLoaded()
                _savedServerUrl.value = sessionManager.serverUrl
                _savedUsername.value = sessionManager.username
                _savedPassword.value = sessionManager.password
                _deviceMacAddress.value =
                    withContext(ioDispatcher) {
                        sessionManager.getDeviceMacAddress(getApplication())
                    }
            }
        }

        fun loginAndSync(
            serverUrl: String,
            username: String,
            pass: String,
        ) {
            if (_uiState.value is LoginUiState.Authenticating || _uiState.value is LoginUiState.Syncing) {
                return
            }
            val trimmedRaw = serverUrl.trim()
            val trimmedUser = username.trim()
            val trimmedPass = pass.trim()
            val app = getApplication<Application>()

            if (trimmedRaw.isEmpty() || trimmedUser.isEmpty() || trimmedPass.isEmpty()) {
                _uiState.value = LoginUiState.Error(app.getString(R.string.login_error_empty_fields))
                return
            }

            val trimmedUrl =
                try {
                    ApiClient.normalizeAndValidateBaseUrl(trimmedRaw, app)
                } catch (e: IllegalArgumentException) {
                    _uiState.value =
                        LoginUiState.Error(
                            e.message ?: app.getString(R.string.login_error_invalid_server),
                        )
                    return
                }

            viewModelScope.launch {
                sessionManager.ensureLoaded()
                val previousUser = sessionManager.username
                val previousServer = sessionManager.serverUrl.trim().trimEnd('/')
                val newServerNormalized = trimmedUrl.trimEnd('/')
                val accountChanged =
                    previousUser.isNotEmpty() &&
                        (
                            !previousUser.equals(trimmedUser, ignoreCase = false) ||
                                !previousServer.equals(newServerNormalized, ignoreCase = true)
                        )

                _uiState.value = LoginUiState.Authenticating
                when (val authResult = authRepository.login(trimmedUrl, trimmedUser, trimmedPass)) {
                    is AuthResult.Success -> {
                        if (accountChanged) {
                            val appCtx = getApplication<Application>()
                            withContext(ioDispatcher) {
                                watchProgressManager.clearAll()
                                database.clearAllTables()
                                onClearLauncherState(appCtx)
                            }
                        }

                        // Start data sync
                        iptvRepository.syncAll().collect { progress ->
                            when (progress) {
                                is SyncProgress.Progress -> {
                                    _uiState.value = LoginUiState.Syncing(progress.step, progress.percentage)
                                }
                                is SyncProgress.Completed -> {
                                    onSyncCompleted(getApplication())
                                    _uiState.value = LoginUiState.Success
                                }
                                is SyncProgress.Failed -> {
                                    _uiState.value =
                                        LoginUiState.Error(
                                            app.getString(R.string.login_error_sync_incomplete, progress.error),
                                        )
                                }
                                else -> {}
                            }
                        }
                    }
                    is AuthResult.Error -> {
                        _uiState.value = LoginUiState.Error(authResult.message)
                    }
                }
            }
        }

        companion object {
            private val nonHttpColonSchemeRegex = Regex("^[a-zA-Z][a-zA-Z0-9+.-]*:(?!\\d+(/|$))")

            fun isCleartextHttpInput(rawUrl: String): Boolean {
                val trimmed = rawUrl.trim()
                if (trimmed.isEmpty()) return false
                if (trimmed.contains("://")) {
                    return trimmed.substringBefore("://").equals("http", ignoreCase = true)
                }
                return !nonHttpColonSchemeRegex.containsMatchIn(trimmed)
            }
        }
    }
