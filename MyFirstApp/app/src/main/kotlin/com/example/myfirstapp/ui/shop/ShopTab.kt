package com.example.myfirstapp.ui.shop

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.myfirstapp.R
import com.example.myfirstapp.data.PaymentOrder
import com.example.myfirstapp.qr.QrImageActions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun ShopTab(
  state: ShopUiState,
  onBackendUrlChange: (String) -> Unit,
  onPaymentModeChange: (PaymentMode) -> Unit,
  onConnect: () -> Unit,
  onLogin: (email: String, password: String) -> Unit,
  onRegister: (email: String, displayName: String, password: String) -> Unit,
  onLogout: () -> Unit,
  onClearAuthError: () -> Unit,
  onCreateCatalogOrder: (String) -> Unit,
  onCreateRandomOrder: () -> Unit,
  onSelectOrder: (PaymentOrder) -> Unit,
  onClearActiveOrder: () -> Unit,
  onRefreshOrder: (String) -> Unit,
  onReconcile: () -> Unit,
  onRefund: (orderId: String, amountRupees: Double?, reason: String) -> Unit,
  onMessage: (String) -> Unit,
  onConsumeMessage: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  var refundTarget by remember { mutableStateOf<PaymentOrder?>(null) }

  // Load backend health, catalog, and orders when opening the tab.
  LaunchedEffect(Unit) {
    if (state.health == null && !state.isConnecting) {
      onConnect()
    }
  }

  // Forward ViewModel status messages to the Snackbar.
  LaunchedEffect(state.statusMessage) {
    val msg = state.statusMessage ?: return@LaunchedEffect
    onMessage(msg)
    onConsumeMessage()
  }

  // Auto-poll while an order is waiting for payment or refund webhook confirmation.
  val activeOrder = state.activeOrder
  LaunchedEffect(state.isSignedIn, activeOrder?.id, activeOrder?.status) {
    if (state.isSignedIn && activeOrder != null && (activeOrder.status == "PENDING_PAYMENT" || activeOrder.status == "REFUND_INITIATED")) {
      while (true) {
        delay(3000)
        onRefreshOrder(activeOrder.id)
      }
    }
  }

  Column(
    modifier = modifier
      .fillMaxSize()
      .verticalScroll(rememberScrollState())
      .padding(16.dp),
    verticalArrangement = Arrangement.spacedBy(16.dp),
  ) {
    // 1. Backend connection card
    Card(
      modifier = Modifier.fillMaxWidth(),
      colors = CardDefaults.cardColors(
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
      ),
    ) {
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Text("Payment Backend", style = MaterialTheme.typography.titleMedium)
          val health = state.health
          StatusBadge(
            text = when {
              state.isConnecting -> "Connecting..."
              health != null && health.razorpayConfigured -> "Connected (${health.keyMode})"
              health != null -> "Keys missing"
              else -> "Offline"
            },
            isPositive = health != null && health.razorpayConfigured,
            isError = health == null && state.connectionError != null,
          )
        }

        OutlinedTextField(
          value = state.backendUrl,
          onValueChange = onBackendUrlChange,
          label = { Text("Backend URL (LAN or trycloudflare.com)") },
          singleLine = true,
          modifier = Modifier.fillMaxWidth(),
        )

        if (state.connectionError != null) {
          Text(
            text = state.connectionError,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
          )
        }

        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          Button(
            onClick = onConnect,
            enabled = !state.isConnecting,
            modifier = Modifier.weight(1f),
          ) {
            if (state.isConnecting) {
              CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
              Spacer(modifier = Modifier.width(8.dp))
            }
            Text("Connect / Refresh")
          }
          if (state.isAdmin) {
            OutlinedButton(
              onClick = onReconcile,
              enabled = !state.isBusy && state.health != null,
            ) {
              Text("Reconcile")
            }
          }
        }
      }
    }

    // 2. Auth gate (Shop requires login; Scan/Generate/History remain offline guest-accessible)
    val session = state.authSession
    if (session == null) {
      AuthCard(
        isLoading = state.isAuthenticating,
        errorMessage = state.authError,
        onLogin = onLogin,
        onRegister = onRegister,
        onClearError = onClearAuthError,
      )
    } else {
      Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
          containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ),
      ) {
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Column(modifier = Modifier.weight(1f)) {
            Row(
              horizontalArrangement = Arrangement.spacedBy(8.dp),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Text(session.user.displayName, style = MaterialTheme.typography.titleSmall)
              StatusBadge(
                text = session.user.role.uppercase(),
                isPositive = state.isAdmin,
              )
            }
            Text(
              session.user.email,
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          }
          TextButton(onClick = onLogout) {
            Text("Sign Out")
          }
        }
      }

    // 3. Active Order QR / Status Card
    if (activeOrder != null) {
      ActiveOrderCard(
        order = activeOrder,
        qrBitmap = state.activeOrderQr,
        isBusy = state.isBusy,
        canRefund = state.isAdmin,
        onClose = onClearActiveOrder,
        onRefresh = { onRefreshOrder(activeOrder.id) },
        onOpenLink = { url ->
          runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
          }.onFailure {
            onMessage("Could not open payment link.")
          }
        },
        onSaveQr = { bitmap ->
          scope.launch {
            val result = withContext(Dispatchers.IO) {
              QrImageActions.saveQrToGallery(context, bitmap)
            }
            result.fold(
              onSuccess = { onMessage("Saved payment QR to Pictures/MyFirstApp") },
              onFailure = { onMessage("Could not save QR: ${it.message ?: "error"}") },
            )
          }
        },
        onShareQr = { bitmap ->
          scope.launch {
            val result = withContext(Dispatchers.IO) {
              QrImageActions.shareQrImage(
                context,
                bitmap,
                activeOrder.qrContent ?: activeOrder.paymentUrl ?: activeOrder.id,
              )
            }
            result.onFailure { onMessage("Could not share QR: ${it.message ?: "error"}") }
          }
        },
        onRefundClick = { refundTarget = activeOrder },
      )
    }

    // 3. Catalog + Random ₹1–₹200 test order
    Card(
      modifier = Modifier.fillMaxWidth(),
      colors = CardDefaults.cardColors(
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
      ),
    ) {
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        Text("Test Store (No Login)", style = MaterialTheme.typography.titleMedium)

        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          PaymentMode.entries.forEach { mode ->
            FilterChip(
              selected = state.paymentMode == mode,
              onClick = { onPaymentModeChange(mode) },
              label = { Text(mode.label) },
            )
          }
        }

        Text(
          text = if (state.paymentMode == PaymentMode.UPI_QR) {
            "UPI QR generates a real Razorpay QR scannable in GPay / PhonePe / Paytm (requires Razorpay Live Mode)."
          } else {
            "Pay Link opens Razorpay checkout in Chrome (works in Test Mode with success@razorpay)."
          },
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        Button(
          onClick = onCreateRandomOrder,
          enabled = !state.isBusy && state.health?.razorpayConfigured == true,
          modifier = Modifier.fillMaxWidth(),
        ) {
          Icon(
            painter = painterResource(R.drawable.ic_qr_code),
            contentDescription = null,
            modifier = Modifier.size(18.dp),
          )
          Spacer(modifier = Modifier.width(8.dp))
          Text("Random Test Order (₹1–₹200)")
        }

        if (state.catalog.isEmpty()) {
          Text(
            text = "Connect to payment-backend to load catalog items.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        } else {
          state.catalog.forEach { item ->
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Column(modifier = Modifier.weight(1f)) {
                Text(item.name, style = MaterialTheme.typography.bodyLarge)
                if (item.description.isNotBlank()) {
                  Text(
                    item.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                  )
                }
              }
              Spacer(modifier = Modifier.width(8.dp))
              OutlinedButton(
                onClick = { onCreateCatalogOrder(item.id) },
                enabled = !state.isBusy && state.health?.razorpayConfigured == true,
              ) {
                Text("₹${item.amountRupees}")
              }
            }
          }
        }
      }
    }

    // 4. Recent orders list
    if (state.orders.isNotEmpty()) {
      Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
          containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ),
      ) {
        Column(
          modifier = Modifier
            .fillMaxWidth()
            .padding(16.dp),
          verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          Text("Recent Orders", style = MaterialTheme.typography.titleMedium)
          state.orders.take(15).forEach { order ->
            Surface(
              shape = RoundedCornerShape(12.dp),
              color = if (order.id == activeOrder?.id) {
                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f)
              } else {
                MaterialTheme.colorScheme.surface
              },
              modifier = Modifier
                .fillMaxWidth()
                .clickable { onSelectOrder(order) },
            ) {
              Row(
                modifier = Modifier
                  .fillMaxWidth()
                  .padding(12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
              ) {
                Column(modifier = Modifier.weight(1f)) {
                  Text(
                    text = order.itemName,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                  )
                  Text(
                    text = "${order.id} • ₹${formatRupees(order.amountRupees)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                  )
                }
                Spacer(modifier = Modifier.width(8.dp))
                StatusBadge(
                  text = order.status,
                  isPositive = order.status == "PAID" || order.status == "REFUNDED",
                  isError = order.status == "FAILED" || order.status == "EXPIRED",
                )
              }
            }
          }
        }
      }
    }
    }
  }

  refundTarget?.let { target ->
    RefundDialog(
      order = target,
      onDismiss = { refundTarget = null },
      onConfirm = { amount, reason ->
        refundTarget = null
        onRefund(target.id, amount, reason)
      },
    )
  }
}

@Composable
private fun ActiveOrderCard(
  order: PaymentOrder,
  qrBitmap: android.graphics.Bitmap?,
  isBusy: Boolean,
  canRefund: Boolean,
  onClose: () -> Unit,
  onRefresh: () -> Unit,
  onOpenLink: (String) -> Unit,
  onSaveQr: (android.graphics.Bitmap) -> Unit,
  onShareQr: (android.graphics.Bitmap) -> Unit,
  onRefundClick: () -> Unit,
) {
  Card(
    modifier = Modifier.fillMaxWidth(),
    colors = CardDefaults.cardColors(
      containerColor = if (order.status == "PAID") {
        MaterialTheme.colorScheme.primaryContainer
      } else {
        MaterialTheme.colorScheme.surfaceContainerHigh
      },
    ),
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .padding(16.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          text = "${order.itemName} • ₹${formatRupees(order.amountRupees)}",
          style = MaterialTheme.typography.titleMedium,
          modifier = Modifier.weight(1f),
        )
        TextButton(onClick = onClose) { Text("Close") }
      }

      StatusBadge(
        text = order.status,
        isPositive = order.status == "PAID" || order.status == "REFUNDED",
        isError = order.status == "FAILED" || order.status == "EXPIRED",
      )

      Text(
        text = buildString {
          append("Order: ${order.id} (${order.paymentMode})")
          if (order.gatewayQrId != null) append("\nQR ID: ${order.gatewayQrId}")
          if (order.gatewayPaymentId != null) append("\nPayment: ${order.gatewayPaymentId}")
          if (order.refundedPaise > 0) append("\nRefunded: ₹${formatRupees(order.refundedRupees)}")
        },
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )

      if (!order.mismatchNote.isNullOrBlank()) {
        Text(
          text = order.mismatchNote,
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.error,
        )
      }

      if (qrBitmap != null) {
        Box(
          modifier = Modifier
            .fillMaxWidth(0.72f)
            .aspectRatio(1f)
            .clip(RoundedCornerShape(16.dp))
            .background(Color.White)
            .padding(10.dp),
          contentAlignment = Alignment.Center,
        ) {
          Image(
            bitmap = qrBitmap.asImageBitmap(),
            contentDescription = "Order payment QR code",
            contentScale = ContentScale.Fit,
            filterQuality = FilterQuality.None,
            modifier = Modifier.fillMaxSize(),
          )
        }
      }

      if (qrBitmap != null) {
        Text(
          text = if (order.paymentMode == "upi_qr") {
            "Scan with GPay / PhonePe / Paytm / BHIM"
          } else {
            "Web payment link QR — tap Open Pay Link"
          },
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }

      val actionUrl = order.qrContent ?: order.paymentUrl
      val actionLabel = if (!order.qrContent.isNullOrBlank()) "Open in UPI App" else "Open Pay Link"
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        if (actionUrl != null) {
          Button(
            onClick = { onOpenLink(actionUrl) },
            modifier = Modifier.weight(1f),
          ) {
            Text(actionLabel)
          }
        }
        OutlinedButton(
          onClick = onRefresh,
          modifier = if (actionUrl == null) Modifier.fillMaxWidth() else Modifier,
        ) {
          Text("Refresh")
        }
      }

      if (qrBitmap != null) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          OutlinedButton(
            onClick = { onSaveQr(qrBitmap) },
            modifier = Modifier.weight(1f),
          ) {
            Icon(
              painter = painterResource(R.drawable.ic_save),
              contentDescription = null,
              modifier = Modifier.size(16.dp),
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text("Save QR")
          }
          OutlinedButton(
            onClick = { onShareQr(qrBitmap) },
            modifier = Modifier.weight(1f),
          ) {
            Icon(
              painter = painterResource(R.drawable.ic_share),
              contentDescription = null,
              modifier = Modifier.size(16.dp),
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text("Share QR")
          }
        }
      }

      if (canRefund && (order.status == "PAID" || order.status == "PARTIALLY_REFUNDED") && order.refundablePaise > 0) {
        OutlinedButton(
          onClick = onRefundClick,
          enabled = !isBusy,
          modifier = Modifier.fillMaxWidth(),
        ) {
          Text("Refund (up to ₹${formatRupees(order.refundablePaise / 100.0)})")
        }
      }
    }
  }
}

@Composable
private fun StatusBadge(
  text: String,
  isPositive: Boolean = false,
  isError: Boolean = false,
) {
  val bg = when {
    isError -> MaterialTheme.colorScheme.errorContainer
    isPositive -> MaterialTheme.colorScheme.primaryContainer
    else -> MaterialTheme.colorScheme.tertiaryContainer
  }
  val fg = when {
    isError -> MaterialTheme.colorScheme.onErrorContainer
    isPositive -> MaterialTheme.colorScheme.onPrimaryContainer
    else -> MaterialTheme.colorScheme.onTertiaryContainer
  }
  Surface(color = bg, contentColor = fg, shape = RoundedCornerShape(99.dp)) {
    Text(
      text = text,
      style = MaterialTheme.typography.labelSmall,
      modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
    )
  }
}

@Composable
private fun RefundDialog(
  order: PaymentOrder,
  onDismiss: () -> Unit,
  onConfirm: (Double?, String) -> Unit,
) {
  val maxRupees = order.refundablePaise / 100.0
  var amountText by remember { mutableStateOf("") }
  var reasonText by remember { mutableStateOf("test_refund") }
  var errorText by remember { mutableStateOf<String?>(null) }

  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("Refund Order") },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
          text = "Leave amount blank to refund the full remaining balance (₹${formatRupees(maxRupees)}).",
          style = MaterialTheme.typography.bodySmall,
        )
        OutlinedTextField(
          value = amountText,
          onValueChange = {
            amountText = it
            errorText = null
          },
          label = { Text("Amount in ₹ (optional)") },
          keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
          singleLine = true,
          isError = errorText != null,
          supportingText = if (errorText != null) { { Text(errorText!!) } } else null,
        )
        OutlinedTextField(
          value = reasonText,
          onValueChange = { reasonText = it },
          label = { Text("Reason") },
          singleLine = true,
        )
      }
    },
    confirmButton = {
      TextButton(
        onClick = {
          val trimmed = amountText.trim()
          if (trimmed.isEmpty()) {
            onConfirm(null, reasonText)
          } else {
            val parsed = trimmed.toDoubleOrNull()
            if (parsed == null || parsed < 1.0 || parsed > maxRupees) {
              errorText = "Enter an amount between ₹1 and ₹${formatRupees(maxRupees)}"
            } else {
              onConfirm(parsed, reasonText)
            }
          }
        },
      ) {
        Text("Submit Refund")
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss) { Text("Cancel") }
    },
  )
}
