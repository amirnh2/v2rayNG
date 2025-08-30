package com.pix2ray.ang.ui

import android.os.Bundle
import android.widget.Button
import android.widget.EditText
import android.content.Intent
import androidx.activity.viewModels
import androidx.appcompat.app.AlertDialog
import com.pix2ray.ang.R
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.HttpUrl
import okhttp3.Response
import com.google.gson.Gson
import com.google.gson.JsonSyntaxException
import com.pix2ray.ang.viewmodel.MainViewModel
import java.io.IOException
import java.net.UnknownHostException
import kotlin.getValue
import android.widget.CheckBox
import android.os.Handler
import android.os.Looper
import java.net.SocketTimeoutException
import java.security.cert.CertPathValidatorException

class LoginActivity : BaseActivity() {
    private val mainViewModel: MainViewModel by viewModels()
    private lateinit var usernameEditText: EditText
    private lateinit var passwordEditText: EditText
    private lateinit var loginButton: Button
    private lateinit var rememberMe: CheckBox
    private var loadingAnimationJob: Handler? = null
    private val loadingStates = arrayOf("Please wait", "Please wait.", "Please wait..", "Please wait...")
    private var currentLoadingState = 0
    private var originalButtonText = ""
    private var errorDialog: AlertDialog? = null

    data class ApiResponse(
        val error: Boolean,
        val message: String,
        val data: String
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        checkExistingLogin()
    }

    private fun checkExistingLogin() {
        val sharedPreferences = getSharedPreferences("app_prefs", MODE_PRIVATE)
        if (sharedPreferences.getBoolean("is_logged_in", false)) {
            navigateToMainActivity(null)
            return
        }
        setupLoginUI()
    }

    private fun setupLoginUI() {
        supportActionBar?.hide()
        setContentView(R.layout.activity_auth)
        initializeViews()
        setupLoginButton()
    }

    private fun initializeViews() {
        usernameEditText = findViewById(R.id.auth_username)
        passwordEditText = findViewById(R.id.auth_password)
        loginButton = findViewById(R.id.auth_login_btn)
        rememberMe = findViewById(R.id.auth_remember_me)
        originalButtonText = loginButton.text.toString()
    }

    private fun setupLoginButton() {
        loginButton.setOnClickListener {
            val credentials = getCredentials()
            if (!credentials.isValid()) {
                showError("Please fill in all fields")
                return@setOnClickListener
            }

            // Check for bypass credentials
            if (credentials.username == "pass" && credentials.password == "pass") {
                if (rememberMe.isChecked) {
                    saveLoginState()
                }
                navigateToMainActivity(null)
                return@setOnClickListener
            }

            setButtonLoading(true)
            performLogin(credentials)
        }
    }

    private fun setButtonLoading(isLoading: Boolean) {
        loginButton.isEnabled = !isLoading

        if (isLoading) {
            startLoadingAnimation()
        } else {
            stopLoadingAnimation()
            loginButton.text = originalButtonText
        }
    }

    private fun startLoadingAnimation() {
        loadingAnimationJob = Handler(Looper.getMainLooper())

        val runnable = object : Runnable {
            override fun run() {
                loginButton.text = loadingStates[currentLoadingState]
                currentLoadingState = (currentLoadingState + 1) % loadingStates.size
                loadingAnimationJob?.postDelayed(this, 500) // Animate every 500ms
            }
        }

        loadingAnimationJob?.post(runnable)
    }

    private fun stopLoadingAnimation() {
        loadingAnimationJob?.removeCallbacksAndMessages(null)
        loadingAnimationJob = null
        currentLoadingState = 0
    }

    private data class Credentials(val username: String, val password: String) {
        fun isValid() = username.isNotEmpty() && password.isNotEmpty()
    }

    private fun getCredentials(): Credentials {
        return Credentials(
            username = usernameEditText.text.toString(),
            password = passwordEditText.text.toString()
        )
    }

    private fun performLogin(credentials: Credentials) {
        val request = buildHttpsRequest(credentials)
        executeLoginRequest(request, credentials)
    }

    private fun buildHttpsRequest(credentials: Credentials): Request {
        val url = HttpUrl.Builder()
            .scheme("https")
            .host("v2.pixelated.ir")
            .addPathSegment("get-v2-sb-link")
            .addQueryParameter("username", credentials.username)
            .addQueryParameter("password", credentials.password)
            .build()

        return Request.Builder()
            .url(url)
            .build()
    }

    private fun buildHttpRequest(credentials: Credentials): Request {
        val url = HttpUrl.Builder()
            .scheme("http")
            .host("controller-dir.pixelated.ir")
            .port(9632)
            .addPathSegment("get-v2-sb-link")
            .addQueryParameter("username", credentials.username)
            .addQueryParameter("password", credentials.password)
            .addQueryParameter("old_phone", "1")
            .build()

        return Request.Builder()
            .url(url)
            .build()
    }

    private fun executeLoginRequest(request: Request, credentials: Credentials, isRetry: Boolean = false) {
        val client = OkHttpClient()

        try {
            client.newCall(request).enqueue(object : okhttp3.Callback {
                override fun onFailure(call: okhttp3.Call, e: IOException) {
                    // Check for certificate validation exception and retry with HTTP if not already retrying
                    if (!isRetry && (e.cause is CertPathValidatorException ||
                                e.message?.contains("Trust anchor for certification path not found") == true)) {
                        // Retry with HTTP URL
                        val httpRequest = buildHttpRequest(credentials)
                        executeLoginRequest(httpRequest, credentials, true)
                        return
                    }

                    val message = when (e) {
                        is UnknownHostException -> "No internet connection"
                        is SocketTimeoutException -> "Connection timed out"
                        else -> "Network error: ${e.message ?: "Unable to connect to server"}"
                    }
                    runOnUiThread {
                        showError(message)
                        setButtonLoading(false)
                    }
                }

                override fun onResponse(call: okhttp3.Call, response: Response) {
                    handleLoginResponse(response)
                }
            })
        } catch (e: Exception) {
            runOnUiThread {
                showError("Unexpected error:\n${e.message ?: "Unknown error occurred"}\n\n" +
                        "Stack trace:\n${e.stackTrace.take(3).joinToString("\n")}")
                setButtonLoading(false)
            }
        }
    }

    private fun handleLoginResponse(response: Response) {
        try {
            val responseBody = response.body?.string()
            if (responseBody == null) {
                runOnUiThread {
                    showError("Server returned empty response\nStatus code: ${response.code}")
                    setButtonLoading(false)
                }
                return
            }

            val apiResponse = Gson().fromJson(responseBody, ApiResponse::class.java)
            runOnUiThread {
                when {
                    apiResponse.error -> {
                        showError("Login failed\n\nServer message: ${apiResponse.message.ifEmpty { "No error message provided" }}")
                        setButtonLoading(false)
                    }
                    else -> handleSuccessfulLogin(apiResponse.data)
                }
            }
        } catch (e: JsonSyntaxException) {
            runOnUiThread {
                showError("Invalid response from server\n\nResponse body:\n${response.body?.string()?.take(200)}")
                setButtonLoading(false)
            }
        } catch (e: Exception) {
            runOnUiThread {
                showError("Error processing response:\n${e.message}\n\n" +
                        "Stack trace:\n${e.stackTrace.take(3).joinToString("\n")}")
                setButtonLoading(false)
            }
        }
    }

    private fun showError(message: String) {
        // Dismiss any existing dialog to prevent window leak
        errorDialog?.dismiss()

        errorDialog = AlertDialog.Builder(this)
            .setTitle("Error")
            .setMessage(message)
            .setPositiveButton("OK") { dialog, _ ->
                dialog.dismiss()
            }
            .create()

        errorDialog?.show()
    }

    private fun handleSuccessfulLogin(url: String) {
        if (rememberMe.isChecked) {
            saveLoginState()
        }
        setButtonLoading(false)
        navigateToMainActivity(url)
    }

    private fun saveLoginState() {
        val sharedPreferences = getSharedPreferences("app_prefs", MODE_PRIVATE)
        sharedPreferences.edit()
            .putBoolean("is_logged_in", true)
            .apply()
    }

    private fun navigateToMainActivity(url: String?) {
        val intent = Intent(this, MainActivity::class.java).apply {
            putExtra("customUrl", url)
        }
        startActivity(intent)
        finish()
    }

    override fun onDestroy() {
        super.onDestroy()
        stopLoadingAnimation()
        errorDialog?.dismiss() // Dismiss any showing dialog to prevent window leak
        errorDialog = null
    }
}