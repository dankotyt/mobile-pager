package com.pager.app.auth

import android.Manifest
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.util.Base64
import android.util.Log
import android.widget.Button
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.pager.app.R
import com.pager.app.alert.AlertService
import com.pager.app.dispatcher.DispatcherActivity
import com.pager.app.duty.DutyActivity
import net.openid.appauth.AppAuthConfiguration
import net.openid.appauth.AuthorizationException
import net.openid.appauth.AuthorizationRequest
import net.openid.appauth.AuthorizationResponse
import net.openid.appauth.AuthorizationService
import net.openid.appauth.AuthorizationServiceConfiguration
import net.openid.appauth.ResponseTypeValues
import net.openid.appauth.connectivity.ConnectionBuilder
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Экран входа: две кнопки — "Войти как дежурный" и "Войти как диспетчер".
 */
class MainActivity : AppCompatActivity() {

    private lateinit var authService: AuthorizationService
    private lateinit var dutyButton: Button
    private lateinit var dispatcherButton: Button
    private lateinit var registerButton: Button

    private var pendingRole: String? = null

    private val notificationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (!granted) Log.w("MainActivity", "Разрешение на уведомления не выдано")
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        authService = AuthorizationService(this, AppAuthConfiguration.Builder()
            .setConnectionBuilder(DevConnectionBuilder)
            .build())

        dutyButton = findViewById(R.id.dutyLoginButton)
        dispatcherButton = findViewById(R.id.dispatcherLoginButton)
        registerButton = findViewById(R.id.registerButton)
        dutyButton.setOnClickListener { startLogin("duty") }
        dispatcherButton.setOnClickListener { startLogin("dispatcher") }
        registerButton.setOnClickListener {
            startActivity(Intent(this, RegisterActivity::class.java))
        }

        handleAuthResponseIfPresent(intent)

        val fromLogout = intent?.getBooleanExtra("logged_out", false) == true
        if (!fromLogout && hasValidSession()) {
            val role = savedRole() ?: "duty"
            onLoginSuccess(role)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleAuthResponseIfPresent(intent)

        val fromLogout = intent.getBooleanExtra("logged_out", false)
        if (!fromLogout && hasValidSession()) {
            val role = savedRole() ?: "duty"
            onLoginSuccess(role)
        }
    }

    private fun hasValidSession(): Boolean =
        getSharedPreferences("auth", MODE_PRIVATE).getString("access_token", null) != null

    private fun savedRole(): String? =
        getSharedPreferences("auth", MODE_PRIVATE).getString("role", null)

    private fun startLogin(role: String) {
        getSharedPreferences("auth", MODE_PRIVATE).edit().clear().apply()

        pendingRole = role
        val serviceConfig = AuthorizationServiceConfiguration(
            Uri.parse(Config.AUTH_ENDPOINT),
            Uri.parse(Config.TOKEN_ENDPOINT)
        )
        val request = AuthorizationRequest.Builder(
            serviceConfig,
            Config.CLIENT_ID,
            ResponseTypeValues.CODE,
            Uri.parse(Config.REDIRECT_URI)
        )
            .setScope("openid profile")
            .setPrompt("login")
            .build()

        val completedIntent = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
        )
        val canceledIntent = PendingIntent.getActivity(
            this, 1, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
        )
        authService.performAuthorizationRequest(request, completedIntent, canceledIntent)
    }

    private fun handleAuthResponseIfPresent(intent: Intent) {
        val response = AuthorizationResponse.fromIntent(intent) ?: return
        val role = pendingRole ?: savedRole() ?: "duty"
        authService.performTokenRequest(response.createTokenExchangeRequest()) { tokenResponse, ex ->
            val accessToken = tokenResponse?.accessToken
            if (accessToken == null) {
                Log.e("MainActivity", "Ошибка обмена токена", ex)
                runOnUiThread { toast("Не удалось войти") }
                return@performTokenRequest
            }
            val userId = extractClaim(accessToken, "preferred_username")
                ?: extractClaim(accessToken, "sub")
            val roles = extractRoles(accessToken)
            if (userId == null) {
                Log.e("MainActivity", "Не удалось извлечь userId из токена")
                runOnUiThread { toast("Ошибка токена") }
                return@performTokenRequest
            }
            if (!roles.contains(role)) {
                runOnUiThread {
                    toast(
                        if (role == "dispatcher") "У вас нет прав диспетчера"
                        else "У вас нет прав дежурного"
                    )
                }
                return@performTokenRequest
            }
            saveSession(accessToken, userId, role)
            runOnUiThread { onLoginSuccess(role) }
        }
    }

    private fun saveSession(token: String, userId: String, role: String) {
        getSharedPreferences("auth", MODE_PRIVATE).edit()
            .putString("access_token", token)
            .putString("user_id", userId)
            .putString("role", role)
            .apply()
    }

    private fun onLoginSuccess(role: String) {
        requestRuntimePermissionsAndStartService()
        navigateToRoleScreen(role)
    }

    private fun requestRuntimePermissionsAndStartService() {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }

        val pm = getSystemService(POWER_SERVICE) as PowerManager
        if (!pm.isIgnoringBatteryOptimizations(packageName)) {
            try {
                startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                    data = Uri.parse("package:$packageName")
                })
            } catch (e: Exception) {
                Log.w("MainActivity", "Не удалось открыть экран исключений батареи", e)
            }
        }

        AlertService.start(this)
    }

    private fun navigateToRoleScreen(role: String) {
        val target = if (role == "dispatcher") DispatcherActivity::class.java else DutyActivity::class.java
        startActivity(Intent(this, target))
        finish()
    }

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_SHORT).show()

    private fun extractClaim(jwt: String, claim: String): String? = try {
        JSONObject(decodeJwtPayload(jwt)).optString(claim).ifEmpty { null }
    } catch (e: Exception) {
        null
    }

    private fun extractRoles(jwt: String): List<String> = try {
        val realmAccess = JSONObject(decodeJwtPayload(jwt)).optJSONObject("realm_access")
        val rolesArr: JSONArray = realmAccess?.optJSONArray("roles") ?: JSONArray()
        (0 until rolesArr.length()).map { rolesArr.getString(it) }
    } catch (e: Exception) {
        Log.e("MainActivity", "Не удалось разобрать роли из JWT", e)
        emptyList()
    }

    private fun decodeJwtPayload(jwt: String): String {
        val parts = jwt.split(".")
        require(parts.size >= 2) { "Некорректный JWT" }
        var payloadB64 = parts[1].replace('-', '+').replace('_', '/')
        when (payloadB64.length % 4) {
            2 -> payloadB64 += "=="
            3 -> payloadB64 += "="
        }
        return String(Base64.decode(payloadB64, Base64.DEFAULT))
    }

    override fun onDestroy() {
        authService.dispose()
        super.onDestroy()
    }

    companion object {
        val DevConnectionBuilder = ConnectionBuilder { uri ->
            val conn = URL(uri.toString()).openConnection() as HttpURLConnection
            conn.connectTimeout = 15_000
            conn.readTimeout = 15_000
            conn
        }
    }
}
