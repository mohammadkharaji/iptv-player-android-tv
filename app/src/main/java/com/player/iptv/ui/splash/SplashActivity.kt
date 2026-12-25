package com.player.iptv.ui.splash

import android.annotation.SuppressLint
import android.content.Intent
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.player.iptv.IptvApplication
import com.player.iptv.ui.home.HomeActivity
import com.player.iptv.ui.login.LoginActivity
import kotlinx.coroutines.launch

@SuppressLint("CustomSplashScreen")
class SplashActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val sessionManager = (application as IptvApplication).container.sessionManager
        lifecycleScope.launch {
            sessionManager.ensureLoaded()
            val destination =
                if (sessionManager.isLoggedIn) {
                    HomeActivity::class.java
                } else {
                    LoginActivity::class.java
                }
            startActivity(Intent(this@SplashActivity, destination))
            finish()
        }
    }
}
