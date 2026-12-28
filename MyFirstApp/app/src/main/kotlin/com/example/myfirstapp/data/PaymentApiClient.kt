package com.example.myfirstapp.data

import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

class PaymentApiClient(
  private val baseUrlProvider: () -> String,
  private val accessTokenProvider: () -> String? = { null },
  private val refreshAccessToken: suspend (failedAccessToken: String?) -> Boolean = { false },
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

  private suspend fun executeRaw(
    method: String,
    path: String,
    bodyJson: JsonObject? = null,
    requiresAuth: Boolean = true,
    allowRetry: Boolean = true,
  ): Pair<ByteArray, String> {
    val tokenUsed = if (requiresAuth) accessTokenProvider() else null
    val result = withContext(Dispatchers.IO) {
      val url = URL("${normalizedBaseUrl()}$path")
      val conn = (url.openConnection() as HttpURLConnection).apply {
        requestMethod = method
        connectTimeout = 8000
        readTimeout = 15000
        setRequestProperty("Accept", "application/json, image/*")
        if (!tokenUsed.isNullOrBlank()) {
          setRequestProperty("Authorization", "Bearer $tokenUsed")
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
        val bytes = stream?.use { it.readBytes() } ?: ByteArray(0)
        Triple(statusCode, bytes, conn.contentType ?: "application/json")
      } finally {
        conn.disconnect()
      }
    }

    val (statusCode, bytes, contentType) = result
    if (statusCode == 401 && requiresAuth && allowRetry) {
      if (refreshAccessToken(tokenUsed)) {
        return executeRaw(method, path, bodyJson, requiresAuth = true, allowRetry = false)
      }
    }

    if (statusCode !in 200..299) {
      val text = bytes.toString(Charsets.UTF_8)
      val message = try {
        json.decodeFromString<ApiErrorResponse>(text).error
      } catch (_: Exception) {
        null
      }
      throw HttpApiException(statusCode, message ?: "Server returned HTTP $statusCode")
    }

    return bytes to contentType
  }

  private suspend fun requestJson(
    method: String,
    path: String,
    bodyJson: JsonObject? = null,
    requiresAuth: Boolean = true,
  ): String {
    val (bytes, _) = executeRaw(method, path, bodyJson, requiresAuth)
    return bytes.toString(Charsets.UTF_8)
  }

  suspend fun checkHealth(): Result<BackendHealth> = runCatching {
    json.decodeFromString<BackendHealth>(requestJson("GET", "/health", requiresAuth = false))
  }

  suspend fun fetchCatalog(): Result<List<CatalogItem>> = runCatching {
    json.decodeFromString<CatalogResponse>(requestJson("GET", "/catalog", requiresAuth = false)).items
  }

  suspend fun fetchOrders(): Result<List<PaymentOrder>> = runCatching {
    json.decodeFromString<OrdersListResponse>(requestJson("GET", "/orders")).orders
  }

  suspend fun fetchOrder(orderId: String): Result<PaymentOrder> = runCatching {
    json.decodeFromString<OrderResponse>(requestJson("GET", "/orders/$orderId")).order
  }

  suspend fun createCatalogOrder(itemId: String, mode: String = "upi_qr"): Result<PaymentOrder> = runCatching {
    val body = buildJsonObject {
      put("itemId", itemId)
      put("mode", mode)
    }
    json.decodeFromString<OrderResponse>(requestJson("POST", "/orders", body)).order
  }

  suspend fun createRandomOrder(mode: String = "upi_qr"): Result<PaymentOrder> = runCatching {
    val body = buildJsonObject {
      put("random", true)
      put("mode", mode)
    }
    json.decodeFromString<OrderResponse>(requestJson("POST", "/orders", body)).order
  }

  suspend fun fetchOrderQrImageBytes(orderId: String): Result<ByteArray> = runCatching {
    val (bytes, _) = executeRaw("GET", "/orders/$orderId/qr-image", requiresAuth = true)
    bytes
  }

  suspend fun refundOrder(
    orderId: String,
    amountRupees: Double? = null,
    reason: String = "android_test_refund",
  ): Result<PaymentOrder> = runCatching {
    val body = buildJsonObject {
      if (amountRupees != null) {
        put("amountRupees", amountRupees)
      }
      put("reason", reason)
    }
    json.decodeFromString<OrderResponse>(requestJson("POST", "/orders/$orderId/refund", body)).order
  }

  suspend fun runReconcile(): Result<ReconcileResponse> = runCatching {
    json.decodeFromString<ReconcileResponse>(requestJson("POST", "/reconcile"))
  }
}
