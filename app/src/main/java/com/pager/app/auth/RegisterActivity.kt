package com.pager.app.auth

import android.os.Bundle
import android.widget.Button
import android.widget.EditText
import android.widget.RadioGroup
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.pager.app.R
import org.json.JSONObject
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL

/**
 * Экран регистрации: имя пользователя, пароль, выбор роли (дежурный/диспетчер).
 * Отправляет запрос на /api/auth/register сервера.
 */
class RegisterActivity : AppCompatActivity() {

    private lateinit var usernameInput: EditText
    private lateinit var passwordInput: EditText
    private lateinit var roleGroup: RadioGroup
    private lateinit var registerButton: Button
    private lateinit var backToLoginButton: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_register)

        usernameInput = findViewById(R.id.usernameInput)
        passwordInput = findViewById(R.id.passwordInput)
        roleGroup = findViewById(R.id.roleGroup)
        registerButton = findViewById(R.id.registerButton)
        backToLoginButton = findViewById(R.id.backToLoginButton)

        registerButton.setOnClickListener { register() }
        backToLoginButton.setOnClickListener { finish() }
    }

    private fun register() {
        val username = usernameInput.text.toString().trim()
        val password = passwordInput.text.toString()
        val role = if (roleGroup.checkedRadioButtonId == R.id.roleDispatcher) "dispatcher" else "duty"

        if (username.length < 3) {
            Toast.makeText(this, "Имя пользователя не менее 3 символов", Toast.LENGTH_SHORT).show()
            return
        }
        if (password.length < 6) {
            Toast.makeText(this, "Пароль не менее 6 символов", Toast.LENGTH_SHORT).show()
            return
        }

        registerButton.isEnabled = false
        registerButton.text = "Регистрация..."

        Thread {
            try {
                val url = URL("${Config.SERVER_URL}/api/auth/register")
                val conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    setRequestProperty("Content-Type", "application/json")
                    connectTimeout = 10000
                    readTimeout = 10000
                    doOutput = true
                }

                val body = JSONObject().apply {
                    put("username", username)
                    put("password", password)
                    put("role", role)
                }.toString()

                OutputStreamWriter(conn.outputStream).use { it.write(body) }

                val responseCode = conn.responseCode
                val responseText = conn.inputStream.bufferedReader().readText()

                runOnUiThread {
                    if (responseCode == 200) {
                        Toast.makeText(
                            this,
                            "Регистрация успешна! Войдите в приложение.",
                            Toast.LENGTH_LONG
                        ).show()
                        finish()
                    } else {
                        val error = try {
                            JSONObject(responseText).optString("error", "Ошибка сервера")
                        } catch (_: Exception) {
                            "Ошибка сервера"
                        }
                        Toast.makeText(this, error, Toast.LENGTH_LONG).show()
                    }
                    registerButton.isEnabled = true
                    registerButton.text = "Зарегистрироваться"
                }
            } catch (e: Exception) {
                runOnUiThread {
                    Toast.makeText(
                        this,
                        "Ошибка подключения к серверу: ${e.message}",
                        Toast.LENGTH_LONG
                    ).show()
                    registerButton.isEnabled = true
                    registerButton.text = "Зарегистрироваться"
                }
            }
        }.start()
    }
}
