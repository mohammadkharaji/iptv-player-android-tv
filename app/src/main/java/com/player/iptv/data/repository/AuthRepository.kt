package com.player.iptv.data.repository

import android.content.Context
import com.google.gson.Gson
import com.player.iptv.R
import com.player.iptv.core.session.SessionManager
import com.player.iptv.data.api.ApiClient
import com.player.iptv.data.api.XtreamGson
import com.player.iptv.data.model.LoginResponse
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

sealed class AuthResult {
    data class Success(
        val response: LoginResponse,
    ) : AuthResult()

    data class Error(
        val message: String,
    ) : AuthResult()
}

class AuthRepository(
    private val sessionManager: SessionManager,
    private val gson: Gson = XtreamGson.gson,
    private val context: Context? = null,
) {
    suspend fun login(
        serverUrl: String,
        username: String,
        password: String,
    ): AuthResult =
        withContext(Dispatchers.IO) {
            try {
                val normalizedUrl = ApiClient.normalizeAndValidateBaseUrl(serverUrl, context).trimEnd('/')
                val api = ApiClient.getApiService(normalizedUrl)
                val response = api.authenticate(username, password)

                if (response.isSuccessful && response.body() != null) {
                    val loginResponse = gson.fromJson(response.body(), LoginResponse::class.java)

                    val userInfo = loginResponse?.userInfo
                    if (
                        loginResponse != null &&
                        userInfo != null &&
                        userInfo.auth == 1 &&
                        userInfo.status.equals("Active", ignoreCase = true)
                    ) {
                        // Save normalized session URL so stream builders always have a scheme
                        sessionManager.saveSession(normalizedUrl, username, password, loginResponse)
                        AuthResult.Success(loginResponse)
                    } else {
                        val fallbackInvalid =
                            context?.getString(
                                R.string.auth_error_invalid_credentials_or_inactive,
                            ) ?: "نام کاربری یا رمز عبور نامعتبر است یا اکانت فعال نیست"
                        val errorMsg = userInfo?.message ?: fallbackInvalid
                        AuthResult.Error(errorMsg)
                    }
                } else {
                    val code = response.code()
                    if (code == 404 || code == 401) {
                        val fallbackMsg = "نام کاربری یا رمز عبور نادرست است یا حساب منقضی شده (کد $code)"
                        val msg =
                            context?.getString(R.string.auth_error_unauthorized_or_expired, code)
                                ?: fallbackMsg
                        AuthResult.Error(msg)
                    } else {
                        val msg =
                            context?.getString(R.string.auth_error_http, code)
                                ?: "خطای ارتباط با سرور: کد $code"
                        AuthResult.Error(msg)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val unreachable =
                    context?.getString(R.string.auth_error_server_unreachable)
                        ?: "سرور در دسترس نیست"
                val detail = e.localizedMessage ?: unreachable
                val msg =
                    context?.getString(R.string.auth_error_connection, detail)
                        ?: "خطا در اتصال: $detail"
                AuthResult.Error(msg)
            }
        }

    fun isUserLoggedIn(): Boolean = sessionManager.isLoggedIn

    fun logout() {
        sessionManager.clearSession()
    }
}
