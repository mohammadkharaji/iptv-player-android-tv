package com.player.iptv.data.repository

import com.google.gson.Gson
import com.player.iptv.core.session.SessionManager
import com.player.iptv.data.api.ApiClient
import com.player.iptv.data.model.LoginResponse
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

sealed class AuthResult {
    data class Success(val response: LoginResponse) : AuthResult()
    data class Error(val message: String) : AuthResult()
}

class AuthRepository(
    private val sessionManager: SessionManager,
    private val gson: Gson = Gson()
) {

    suspend fun login(serverUrl: String, username: String, password: String): AuthResult =
        withContext(Dispatchers.IO) {
            try {
                val api = ApiClient.getApiService(serverUrl)
                val response = api.authenticate(username, password)

                if (response.isSuccessful && response.body() != null) {
                    val loginResponse = gson.fromJson(response.body(), LoginResponse::class.java)

                    val userInfo = loginResponse.userInfo
                    if (userInfo != null && userInfo.auth == 1 && userInfo.status.equals("Active", ignoreCase = true)) {
                        // Save session
                        sessionManager.saveSession(serverUrl, username, password, loginResponse)
                        AuthResult.Success(loginResponse)
                    } else {
                        val errorMsg = userInfo?.message ?: "نام کاربری یا رمز عبور نامعتبر است یا اکانت فعال نیست"
                        AuthResult.Error(errorMsg)
                    }
                } else {
                    val code = response.code()
                    if (code == 404 || code == 401) {
                        AuthResult.Error("نام کاربری یا رمز عبور نادرست است یا حساب منقضی شده (کد $code)")
                    } else {
                        AuthResult.Error("خطای ارتباط با سرور: کد $code")
                    }
                }
            } catch (e: Exception) {
                AuthResult.Error("خطا در اتصال: ${e.localizedMessage ?: "سرور در دسترس نیست"}")
            }
        }

    fun isUserLoggedIn(): Boolean = sessionManager.isLoggedIn

    fun logout() {
        sessionManager.clearSession()
    }
}
