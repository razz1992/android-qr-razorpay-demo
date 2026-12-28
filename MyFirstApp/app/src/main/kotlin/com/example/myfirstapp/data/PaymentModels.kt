package com.example.myfirstapp.data

import kotlinx.serialization.Serializable

@Serializable
data class BackendHealth(
  val ok: Boolean = false,
  val keyMode: String = "UNSET",
  val razorpayConfigured: Boolean = false,
  val webhookSecretConfigured: Boolean = false,
)

@Serializable
data class CatalogItem(
  val id: String,
  val name: String,
  val description: String = "",
  val amountRupees: Int,
  val amountPaise: Int,
  val currency: String = "INR",
)

@Serializable
data class CatalogResponse(
  val items: List<CatalogItem> = emptyList(),
)

@Serializable
data class PaymentRefund(
  val id: String,
  val orderId: String,
  val gatewayRefundId: String? = null,
  val amountPaise: Int,
  val amountRupees: Double,
  val status: String,
  val reason: String? = null,
  val createdAt: String = "",
)

@Serializable
data class PaymentOrder(
  val id: String,
  val itemId: String,
  val itemName: String,
  val amountPaise: Int,
  val amountRupees: Double,
  val currency: String = "INR",
  val status: String,
  val paymentMode: String = "payment_link",
  val gatewayLinkId: String? = null,
  val gatewayQrId: String? = null,
  val gatewayOrderId: String? = null,
  val gatewayPaymentId: String? = null,
  val paymentUrl: String? = null,
  val qrImageUrl: String? = null,
  val qrContent: String? = null,
  val refundedPaise: Int = 0,
  val refundedRupees: Double = 0.0,
  val refundablePaise: Int = 0,
  val mismatchNote: String? = null,
  val createdAt: String = "",
  val updatedAt: String = "",
  val refunds: List<PaymentRefund> = emptyList(),
)

@Serializable
data class OrderResponse(
  val order: PaymentOrder,
)

@Serializable
data class OrdersListResponse(
  val orders: List<PaymentOrder> = emptyList(),
)

@Serializable
data class ReconcileResponse(
  val checkedCount: Int = 0,
  val fixedCount: Int = 0,
  val mismatchCount: Int = 0,
  val ranAt: String = "",
)

@Serializable
data class ApiErrorResponse(
  val error: String? = null,
)
