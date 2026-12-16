package com.player.iptv.ui.login

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.player.iptv.IptvApplication
import com.player.iptv.core.session.SessionManager
import com.player.iptv.data.repository.AuthRepository
import com.player.iptv.data.repository.AuthResult
import com.player.iptv.data.repository.IptvRepository
import com.player.iptv.data.repository.SyncProgress
import com.player.iptv.tv.TvChannelSyncScheduler
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

sealed class LoginUiState {
    object Idle : LoginUiState()
    object Authenticating : LoginUiState()
    data class Syncing(val message: String, val progress: Int) : LoginUiState()
    object Success : LoginUiState()
    data class Error(val message: String) : LoginUiState()
}

class LoginViewModel(application: Application) : AndroidViewModel(application) {

    private val sessionManager = SessionManager(application)
    private val authRepository = AuthRepository(sessionManager)
    private val iptvRepository = IptvRepository(
        (application as IptvApplication).database,
        sessionManager
    )

    private val _uiState = MutableStateFlow<LoginUiState>(LoginUiState.Idle)
    val uiState: StateFlow<LoginUiState> = _uiState.asStateFlow()

    val deviceMacAddress: String = sessionManager.getDeviceMacAddress(application)

    fun loginAndSync(serverUrl: String, username: String, pass: String) {
        val trimmedRaw = serverUrl.trim()
        val trimmedUser = username.trim()
        val trimmedPass = pass.trim()

        if (trimmedRaw.isEmpty() || trimmedUser.isEmpty() || trimmedPass.isEmpty()) {
            _uiState.value = LoginUiState.Error("لطفاً تمام فیلدها را تکمیل کنید")
            return
        }

        val trimmedUrl = if (!trimmedRaw.startsWith("http://", ignoreCase = true) && !trimmedRaw.startsWith("https://", ignoreCase = true)) {
            "http://$trimmedRaw"
        } else {
            trimmedRaw
        }

        viewModelScope.launch {
            _uiState.value = LoginUiState.Authenticating
            when (val authResult = authRepository.login(trimmedUrl, trimmedUser, trimmedPass)) {
                is AuthResult.Success -> {
                    // Start data sync
                    iptvRepository.syncAll { progress ->
                        when (progress) {
                            is SyncProgress.Progress -> {
                                _uiState.value = LoginUiState.Syncing(progress.step, progress.percentage)
                            }
                            is SyncProgress.Completed -> {
                                TvChannelSyncScheduler.enqueueImmediateSync(getApplication())
                                _uiState.value = LoginUiState.Success
                            }
                            is SyncProgress.Failed -> {
                                _uiState.value = LoginUiState.Error("همگام‌سازی ناقص: ${progress.error}")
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
}
