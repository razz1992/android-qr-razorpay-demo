package com.example.myfirstapp.data

import android.os.Build
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

class AuthApiClient(
  private val baseUrlProvider: () -> String,
) {
  private val json = Json {
    ignoreUnknownKeys = true
    coerceInputValues = true
  }

  private fun normalizedBaseUrl(): String {
    val raw = baseUrlProvider().trim().trimEnd('/')
    require(raw.startsWith("http://") || raw.startsWith("https://")) {
      "Backend URL must start with http:// or https://"
    }
    return raw
  }

  private suspend fun request(
    method: String,
    path: String,
    bodyJson: JsonObject? = null,
    bearerToken: String? = null,
  ): String = withContext(Dispatchers.IO) {
    val url = URL("${normalizedBaseUrl()}$path")
    val conn = (url.openConnection() as HttpURLConnection).apply {
      requestMethod = method
      connectTimeout = 8000
      readTimeout = 15000
      setRequestProperty("Accept", "application/json")
      if (!bearerToken.isNullOrBlank()) {
        setRequestProperty("Authorization", "Bearer $bearerToken")
      }
      if (bodyJson != null) {
        doOutput = true
        setRequestProperty("Content-Type", "application/json; charset=utf-8")
      }
    }

    try {
      if (bodyJson != null) {
        conn.outputStream.use { out ->
          out.write(bodyJson.toString().toByteArray(Charsets.UTF_8))
        }
      }

      val statusCode = conn.responseCode
      val stream = if (statusCode in 200..299) conn.inputStream else conn.errorStream
      val responseText = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()

      if (statusCode !in 200..299) {
        val message = try {
          json.decodeFromString<ApiErrorResponse>(responseText).error
        } catch (_: Exception) {
          null
        }
        throw HttpApiException(statusCode, message ?: "Server returned HTTP $statusCode")
      }
      responseText
    } finally {
      conn.disconnect()
    }
  }

  private fun deviceLabel(): String = "${Build.MANUFACTURER} ${Build.MODEL}".trim().take(80)

  suspend fun register(email: String, displayName: String, password: String): Result<AuthSession> = runCatching {
    val body = buildJsonObject {
      put("email", email.trim())
      put("displayName", displayName.trim())
      put("password", password)
      put("deviceLabel", deviceLabel())
    }
    json.decodeFromString<AuthSession>(request("POST", "/auth/register", body))
  }

  suspend fun login(email: String, password: String): Result<AuthSession> = runCatching {
    val body = buildJsonObject {
      put("email", email.trim())
      put("password", password)
      put("deviceLabel", deviceLabel())
    }
    json.decodeFromString<AuthSession>(request("POST", "/auth/login", body))
  }

  suspend fun refresh(refreshToken: String): Result<AuthSession> = runCatching {
    val body = buildJsonObject {
      put("refreshToken", refreshToken)
      put("deviceLabel", deviceLabel())
    }
    json.decodeFromString<AuthSession>(request("POST", "/auth/refresh", body))
  }

  suspend fun logout(accessToken: String): Result<Unit> = runCatching {
    request("POST", "/auth/logout", bearerToken = accessToken)
  }
}

class HttpApiException(
  val statusCode: Int,
  override val message: String,
) : IOException(message)
