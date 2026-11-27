package com.player.iptv.ui.login

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.ProgressBar
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import com.player.iptv.R
import com.player.iptv.ui.home.HomeActivity
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

class LoginActivity : AppCompatActivity() {

    private lateinit var viewModel: LoginViewModel

    private lateinit var etServerUrl: EditText
    private lateinit var etUsername: EditText
    private lateinit var etPassword: EditText
    private lateinit var btnConnect: Button
    private lateinit var tvStatus: TextView
    private lateinit var tvDeviceMac: TextView
    private lateinit var progressBar: ProgressBar

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_login)

        viewModel = ViewModelProvider(this)[LoginViewModel::class.java]

        initViews()
        observeViewModel()
    }

    private fun initViews() {
        etServerUrl = findViewById(R.id.etServerUrl)
        etUsername = findViewById(R.id.etUsername)
        etPassword = findViewById(R.id.etPassword)
        btnConnect = findViewById(R.id.btnConnect)
        tvStatus = findViewById(R.id.tvStatus)
        tvDeviceMac = findViewById(R.id.tvDeviceMac)
        progressBar = findViewById(R.id.progressBar)

        tvDeviceMac.text = viewModel.deviceMacAddress

        val sessionManager = com.player.iptv.core.session.SessionManager(this)
        val savedUrl = sessionManager.serverUrl
        val savedUser = sessionManager.username
        val savedPass = sessionManager.password

        if (savedUrl.isNotBlank()) etServerUrl.setText(savedUrl)
        if (savedUser.isNotBlank()) etUsername.setText(savedUser)
        if (savedPass.isNotBlank()) etPassword.setText(savedPass)

        btnConnect.setOnClickListener {
            viewModel.loginAndSync(
                etServerUrl.text.toString(),
                etUsername.text.toString(),
                etPassword.text.toString()
            )
        }

        // Give initial focus to connect button if fields are already filled, otherwise URL
        if (etServerUrl.text.isNotBlank() && etUsername.text.isNotBlank() && etPassword.text.isNotBlank()) {
            btnConnect.requestFocus()
        } else {
            etServerUrl.requestFocus()
        }
    }

    private fun observeViewModel() {
        lifecycleScope.launch {
            viewModel.uiState.collectLatest { state ->
                when (state) {
                    is LoginUiState.Idle -> {
                        progressBar.visibility = View.GONE
                        tvStatus.visibility = View.GONE
                        btnConnect.isEnabled = true
                    }
                    is LoginUiState.Authenticating -> {
                        progressBar.visibility = View.VISIBLE
                        progressBar.isIndeterminate = true
                        tvStatus.visibility = View.VISIBLE
                        tvStatus.text = "در حال اعتبارسنجی اکانت..."
                        btnConnect.isEnabled = false
                    }
                    is LoginUiState.Syncing -> {
                        progressBar.visibility = View.VISIBLE
                        progressBar.isIndeterminate = false
                        progressBar.progress = state.progress
                        tvStatus.visibility = View.VISIBLE
                        tvStatus.text = "${state.message} (${state.progress}%)"
                        btnConnect.isEnabled = false
                    }
                    is LoginUiState.Success -> {
                        progressBar.visibility = View.GONE
                        tvStatus.visibility = View.VISIBLE
                        tvStatus.text = "ورود موفقیت‌آمیز بود! در حال بارگذاری منو..."

                        val intent = Intent(this@LoginActivity, HomeActivity::class.java)
                        startActivity(intent)
                        finish()
                    }
                    is LoginUiState.Error -> {
                        progressBar.visibility = View.GONE
                        tvStatus.visibility = View.VISIBLE
                        tvStatus.text = state.message
                        btnConnect.isEnabled = true
                    }
                }
            }
        }
    }
}
