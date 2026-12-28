package com.example.myfirstapp.ui.shop

import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.myfirstapp.data.AuthApiClient
import com.example.myfirstapp.data.AuthSession
import com.example.myfirstapp.data.BackendHealth
import com.example.myfirstapp.data.CatalogItem
import com.example.myfirstapp.data.InMemoryTokenStore
import com.example.myfirstapp.data.PaymentApiClient
import com.example.myfirstapp.data.PaymentOrder
import com.example.myfirstapp.data.TokenStore
import com.example.myfirstapp.qr.QrCodeCodec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

const val DEFAULT_BACKEND_URL = "http://192.168.1.5:9968"
private const val PREF_BACKEND_URL = "backend_url"

enum class PaymentMode(val apiValue: String, val label: String) {
  UPI_QR("upi_qr", "UPI QR"),
  PAYMENT_LINK("payment_link", "Pay Link"),
}

data class ShopUiState(
  val backendUrl: String = DEFAULT_BACKEND_URL,
  val paymentMode: PaymentMode = PaymentMode.UPI_QR,
  val authSession: AuthSession? = null,
  val isAuthenticating: Boolean = false,
  val authError: String? = null,
  val health: BackendHealth? = null,
  val isConnecting: Boolean = false,
  val connectionError: String? = null,
  val catalog: List<CatalogItem> = emptyList(),
  val orders: List<PaymentOrder> = emptyList(),
  val activeOrder: PaymentOrder? = null,
  val activeOrderQr: Bitmap? = null,
  val isBusy: Boolean = false,
  val statusMessage: String? = null,
) {
  val isSignedIn: Boolean get() = authSession != null
  val isAdmin: Boolean get() = authSession?.user?.role == "admin"
}

class ShopViewModel(
  private val prefs: SharedPreferences,
  private val tokenStore: TokenStore = InMemoryTokenStore(),
) : ViewModel() {

  private val _uiState = MutableStateFlow(
    ShopUiState(
      backendUrl = prefs.getString(PREF_BACKEND_URL, DEFAULT_BACKEND_URL)
        ?.let { if (it == "http://192.168.1.5:3000") DEFAULT_BACKEND_URL else it }
        ?: DEFAULT_BACKEND_URL,
      authSession = tokenStore.load(),
    ),
  )
  val uiState: StateFlow<ShopUiState> = _uiState.asStateFlow()

  private val refreshMutex = Mutex()
  private val authApiClient = AuthApiClient { _uiState.value.backendUrl }
  private val apiClient = PaymentApiClient(
    baseUrlProvider = { _uiState.value.backendUrl },
    accessTokenProvider = { _uiState.value.authSession?.accessToken },
    refreshAccessToken = ::refreshSession,
  )

  fun updateBackendUrl(url: String) {
    _uiState.update { it.copy(backendUrl = url, connectionError = null, authError = null) }
  }

  fun selectPaymentMode(mode: PaymentMode) {
    _uiState.update { it.copy(paymentMode = mode) }
  }

  fun consumeStatusMessage() {
    _uiState.update { it.copy(statusMessage = null) }
  }

  fun clearAuthError() {
    _uiState.update { it.copy(authError = null) }
  }

  private fun saveBackendUrl(): String {
    val trimmed = _uiState.value.backendUrl.trim().trimEnd('/')
    prefs.edit().putString(PREF_BACKEND_URL, trimmed).apply()
    _uiState.update { it.copy(backendUrl = trimmed) }
    return trimmed
  }

  private fun clearAuthState(message: String? = null) {
    tokenStore.clear()
    _uiState.update {
      it.copy(
        authSession = null,
        isAuthenticating = false,
        authError = message,
        orders = emptyList(),
        activeOrder = null,
        activeOrderQr = null,
      )
    }
  }

  private suspend fun refreshSession(failedAccessToken: String?): Boolean = refreshMutex.withLock {
    val current = _uiState.value.authSession ?: return@withLock false
    if (failedAccessToken != null && current.accessToken != failedAccessToken) {
      // Another in-flight request already rotated the session tokens.
      return@withLock true
    }

    val result = authApiClient.refresh(current.refreshToken)
    result.fold(
      onSuccess = { newSession ->
        tokenStore.save(newSession)
        _uiState.update { it.copy(authSession = newSession, authError = null) }
        true
      },
      onFailure = {
        clearAuthState("Session expired. Please sign in again.")
        false
      },
    )
  }

  fun login(email: String, password: String) {
    saveBackendUrl()
    _uiState.update { it.copy(isAuthenticating = true, authError = null) }
    viewModelScope.launch {
      authApiClient.login(email, password).fold(
        onSuccess = { session ->
          tokenStore.save(session)
          _uiState.update {
            it.copy(
              authSession = session,
              isAuthenticating = false,
              authError = null,
              statusMessage = "Signed in as ${session.user.displayName}",
            )
          }
          connectAndRefresh()
        },
        onFailure = { err ->
          _uiState.update {
            it.copy(
              isAuthenticating = false,
              authError = err.message ?: "Sign in failed.",
            )
          }
        },
      )
    }
  }

  fun register(email: String, displayName: String, password: String) {
    saveBackendUrl()
    _uiState.update { it.copy(isAuthenticating = true, authError = null) }
    viewModelScope.launch {
      authApiClient.register(email, displayName, password).fold(
        onSuccess = { session ->
          tokenStore.save(session)
          _uiState.update {
            it.copy(
              authSession = session,
              isAuthenticating = false,
              authError = null,
              statusMessage = "Account created • Signed in as ${session.user.displayName}",
            )
          }
          connectAndRefresh()
        },
        onFailure = { err ->
          _uiState.update {
            it.copy(
              isAuthenticating = false,
              authError = err.message ?: "Registration failed.",
            )
          }
        },
      )
    }
  }

  fun logout() {
    val accessToken = _uiState.value.authSession?.accessToken
    clearAuthState()
    _uiState.update { it.copy(statusMessage = "Signed out") }
    if (!accessToken.isNullOrBlank()) {
      viewModelScope.launch {
        authApiClient.logout(accessToken)
      }
    }
  }

  fun connectAndRefresh() {
    saveBackendUrl()
    _uiState.update { it.copy(isConnecting = true, connectionError = null) }

    viewModelScope.launch {
      val healthResult = apiClient.checkHealth()
      healthResult.fold(
        onSuccess = { health ->
          val catalog = apiClient.fetchCatalog().getOrDefault(emptyList())
          val signedIn = _uiState.value.authSession != null
          val orders = if (signedIn) apiClient.fetchOrders().getOrDefault(emptyList()) else emptyList()
          val currentActive = if (signedIn) {
            _uiState.value.activeOrder?.let { existing ->
              orders.find { it.id == existing.id }
            } ?: _uiState.value.activeOrder
          } else {
            null
          }

          val qrBitmap = currentActive?.let { resolveOrderQr(it) }
          _uiState.update {
            it.copy(
              health = health,
              isConnecting = false,
              connectionError = null,
              catalog = catalog,
              orders = if (_uiState.value.authSession != null) orders else emptyList(),
              activeOrder = if (_uiState.value.authSession != null) currentActive else null,
              activeOrderQr = if (_uiState.value.authSession != null) (qrBitmap ?: it.activeOrderQr) else null,
            )
          }
        },
        onFailure = { err ->
          _uiState.update {
            it.copy(
              health = null,
              isConnecting = false,
              connectionError = err.message ?: "Could not reach backend.",
            )
          }
        },
      )
    }
  }

  fun createCatalogOrder(itemId: String) {
    val mode = _uiState.value.paymentMode.apiValue
    createOrderInternal { apiClient.createCatalogOrder(itemId, mode) }
  }

  fun createRandomOrder() {
    val mode = _uiState.value.paymentMode.apiValue
    createOrderInternal { apiClient.createRandomOrder(mode) }
  }

  private fun createOrderInternal(call: suspend () -> Result<PaymentOrder>) {
    _uiState.update { it.copy(isBusy = true, connectionError = null) }
    viewModelScope.launch {
      val result = call()
      result.fold(
        onSuccess = { order ->
          val qrBitmap = resolveOrderQr(order)
          val updatedOrders = buildList {
            add(order)
            addAll(_uiState.value.orders.filterNot { it.id == order.id })
          }
          _uiState.update {
            it.copy(
              isBusy = false,
              activeOrder = order,
              activeOrderQr = qrBitmap,
              orders = updatedOrders,
              statusMessage = "Order created (${order.paymentMode}) for ₹${formatRupees(order.amountRupees)}",
            )
          }
        },
        onFailure = { err ->
          _uiState.update {
            it.copy(
              isBusy = false,
              statusMessage = err.message ?: "Could not create order.",
            )
          }
        },
      )
    }
  }

  fun selectOrder(order: PaymentOrder) {
    viewModelScope.launch {
      val qrBitmap = resolveOrderQr(order)
      _uiState.update {
        it.copy(activeOrder = order, activeOrderQr = qrBitmap)
      }
      refreshOrder(order.id, silent = true)
    }
  }

  fun clearActiveOrder() {
    _uiState.update { it.copy(activeOrder = null, activeOrderQr = null) }
  }

  fun refreshOrder(orderId: String, silent: Boolean = false) {
    if (_uiState.value.authSession == null) return
    viewModelScope.launch {
      val previousStatus = _uiState.value.activeOrder?.takeIf { it.id == orderId }?.status
      val result = apiClient.fetchOrder(orderId)
      result.fold(
        onSuccess = { updated ->
          val updatedList = _uiState.value.orders.map { if (it.id == updated.id) updated else it }
          val message = when {
            previousStatus != null && previousStatus != updated.status ->
              "Order ${updated.id} updated: ${updated.status}"
            !silent -> "Status: ${updated.status}"
            else -> null
          }
          val qrBitmap =
            if (_uiState.value.activeOrder?.id == updated.id && _uiState.value.activeOrderQr != null) {
              _uiState.value.activeOrderQr
            } else {
              resolveOrderQr(updated)
            }
          _uiState.update { state ->
            state.copy(
              activeOrder = if (state.activeOrder?.id == updated.id) updated else state.activeOrder,
              activeOrderQr = if (state.activeOrder?.id == updated.id) qrBitmap else state.activeOrderQr,
              orders = if (updatedList.any { it.id == updated.id }) updatedList else listOf(updated) + updatedList,
              statusMessage = message ?: state.statusMessage,
            )
          }
        },
        onFailure = { err ->
          if (!silent) {
            _uiState.update { it.copy(statusMessage = err.message ?: "Could not refresh order.") }
          }
        },
      )
    }
  }

  fun runReconcile() {
    _uiState.update { it.copy(isBusy = true) }
    viewModelScope.launch {
      val result = apiClient.runReconcile()
      result.fold(
        onSuccess = { rec ->
          val orders = apiClient.fetchOrders().getOrDefault(_uiState.value.orders)
          val updatedActive = _uiState.value.activeOrder?.let { active ->
            orders.find { it.id == active.id } ?: active
          }
          _uiState.update {
            it.copy(
              isBusy = false,
              orders = orders,
              activeOrder = updatedActive,
              statusMessage = "Reconciled: checked ${rec.checkedCount}, fixed ${rec.fixedCount}, mismatches ${rec.mismatchCount}",
            )
          }
        },
        onFailure = { err ->
          _uiState.update {
            it.copy(
              isBusy = false,
              statusMessage = err.message ?: "Reconciliation failed.",
            )
          }
        },
      )
    }
  }

  fun refundOrder(orderId: String, amountRupees: Double?, reason: String) {
    _uiState.update { it.copy(isBusy = true) }
    viewModelScope.launch {
      val result = apiClient.refundOrder(orderId, amountRupees, reason.ifBlank { "android_test_refund" })
      result.fold(
        onSuccess = { updated ->
          val updatedList = _uiState.value.orders.map { if (it.id == updated.id) updated else it }
          _uiState.update {
            it.copy(
              isBusy = false,
              activeOrder = if (it.activeOrder?.id == updated.id) updated else it.activeOrder,
              orders = updatedList,
              statusMessage = "Refund requested • Status: ${updated.status}",
            )
          }
        },
        onFailure = { err ->
          _uiState.update {
            it.copy(
              isBusy = false,
              statusMessage = err.message ?: "Refund failed.",
            )
          }
        },
      )
    }
  }

  private suspend fun resolveOrderQr(order: PaymentOrder): Bitmap? {
    if (!order.qrContent.isNullOrBlank()) {
      return withContext(Dispatchers.Default) {
        runCatching { QrCodeCodec.generateQrBitmap(order.qrContent, sizePx = 768, margin = 2) }.getOrNull()
      }
    }
    if (order.paymentMode == "upi_qr" && !order.qrImageUrl.isNullOrBlank()) {
      val bytes = apiClient.fetchOrderQrImageBytes(order.id).getOrNull() ?: return null
      return withContext(Dispatchers.Default) {
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
      }
    }
    if (!order.paymentUrl.isNullOrBlank()) {
      return withContext(Dispatchers.Default) {
        runCatching { QrCodeCodec.generateQrBitmap(order.paymentUrl, sizePx = 768, margin = 2) }.getOrNull()
      }
    }
    return null
  }
}

internal fun formatRupees(value: Double): String {
  return if (value % 1.0 == 0.0) {
    value.toInt().toString()
  } else {
    String.format(java.util.Locale.US, "%.2f", value)
  }
}
