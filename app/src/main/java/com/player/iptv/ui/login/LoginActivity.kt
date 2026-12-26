package com.player.iptv.ui.login

import android.content.Intent
import android.os.Bundle
import android.view.View
import androidx.appcompat.app.AppCompatActivity
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.player.iptv.R
import com.player.iptv.databinding.ActivityLoginBinding
import com.player.iptv.ui.home.HomeActivity
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

class LoginActivity : AppCompatActivity() {
    private lateinit var binding: ActivityLoginBinding
    private lateinit var viewModel: LoginViewModel
    private var initialFocusAssigned = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityLoginBinding.inflate(layoutInflater)
        setContentView(binding.root)

        viewModel = ViewModelProvider(this)[LoginViewModel::class.java]

        initViews()
        observeViewModel()
    }

    private fun initViews() {
        binding.etServerUrl.doAfterTextChanged { text ->
            updateHttpNotice(text?.toString().orEmpty())
        }

        binding.btnConnect.setOnClickListener {
            viewModel.loginAndSync(
                binding.etServerUrl.text.toString(),
                binding.etUsername.text.toString(),
                binding.etPassword.text.toString(),
            )
        }

        updateHttpNotice(
            binding.etServerUrl.text
                ?.toString()
                .orEmpty(),
        )
        binding.etServerUrl.requestFocus()
    }

    private fun updateHttpNotice(rawUrl: String) {
        binding.tvHttpNotice.visibility =
            if (LoginViewModel.isCleartextHttpInput(rawUrl)) View.VISIBLE else View.GONE
    }

    private fun maybeUpdateInitialFocus() {
        if (initialFocusAssigned) return
        val hasUrl = !binding.etServerUrl.text.isNullOrBlank()
        val hasUser = !binding.etUsername.text.isNullOrBlank()
        val hasPass = !binding.etPassword.text.isNullOrBlank()
        if (hasUrl && hasUser && hasPass) {
            initialFocusAssigned = true
            binding.btnConnect.requestFocus()
        }
    }

    private fun observeViewModel() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    viewModel.deviceMacAddress.collectLatest { mac ->
                        if (mac.isNotBlank()) {
                            binding.tvDeviceMac.text = mac
                        }
                    }
                }

                launch {
                    viewModel.savedServerUrl.collectLatest { savedUrl ->
                        if (savedUrl.isNotBlank() && binding.etServerUrl.text.isNullOrBlank()) {
                            binding.etServerUrl.setText(savedUrl)
                            updateHttpNotice(savedUrl)
                            maybeUpdateInitialFocus()
                        }
                    }
                }

                launch {
                    viewModel.savedUsername.collectLatest { savedUser ->
                        if (savedUser.isNotBlank() && binding.etUsername.text.isNullOrBlank()) {
                            binding.etUsername.setText(savedUser)
                            maybeUpdateInitialFocus()
                        }
                    }
                }

                launch {
                    viewModel.savedPassword.collectLatest { savedPass ->
                        if (savedPass.isNotBlank() && binding.etPassword.text.isNullOrBlank()) {
                            binding.etPassword.setText(savedPass)
                            maybeUpdateInitialFocus()
                        }
                    }
                }

                launch {
                    viewModel.uiState.collectLatest { state ->
                        when (state) {
                            is LoginUiState.Idle -> {
                                binding.progressBar.visibility = View.GONE
                                binding.tvStatus.visibility = View.GONE
                                binding.btnConnect.isEnabled = true
                            }
                            is LoginUiState.Authenticating -> {
                                binding.progressBar.visibility = View.VISIBLE
                                binding.progressBar.isIndeterminate = true
                                binding.tvStatus.visibility = View.VISIBLE
                                binding.tvStatus.text = getString(R.string.login_authenticating)
                                binding.btnConnect.isEnabled = false
                            }
                            is LoginUiState.Syncing -> {
                                binding.progressBar.visibility = View.VISIBLE
                                binding.progressBar.isIndeterminate = false
                                binding.progressBar.progress = state.progress
                                binding.tvStatus.visibility = View.VISIBLE
                                binding.tvStatus.text =
                                    getString(R.string.login_sync_progress, state.message, state.progress)
                                binding.btnConnect.isEnabled = false
                            }
                            is LoginUiState.Success -> {
                                binding.progressBar.visibility = View.GONE
                                binding.tvStatus.visibility = View.VISIBLE
                                binding.tvStatus.text = getString(R.string.login_success)

                                val intent = Intent(this@LoginActivity, HomeActivity::class.java)
                                startActivity(intent)
                                finish()
                            }
                            is LoginUiState.Error -> {
                                binding.progressBar.visibility = View.GONE
                                binding.tvStatus.visibility = View.VISIBLE
                                binding.tvStatus.text = state.message
                                binding.btnConnect.isEnabled = true
                            }
                        }
                    }
                }
            }
        }
    }
}
