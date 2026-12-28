package com.example.myfirstapp.data

import com.example.myfirstapp.ui.shop.formatRupees
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PaymentModelsTest {

  private val json = Json {
    ignoreUnknownKeys = true
    coerceInputValues = true
  }

  @Test
  fun parseOrderResponse_matchesBackendShape() {
    val raw = """
      {
        "order": {
          "id": "ord_abc123",
          "itemId": "random_test",
          "itemName": "Random Test Order (₹75)",
          "amountPaise": 7500,
          "amountRupees": 75,
          "currency": "INR",
          "status": "PARTIALLY_REFUNDED",
          "gatewayLinkId": "plink_123",
          "gatewayOrderId": "order_123",
          "gatewayPaymentId": "pay_123",
          "paymentUrl": "https://rzp.io/i/test",
          "refundedPaise": 2500,
          "refundedRupees": 25,
          "refundablePaise": 5000,
          "mismatchNote": null,
          "createdAt": "2026-12-25T10:00:00.000Z",
          "updatedAt": "2026-12-25T10:01:00.000Z",
          "refunds": [
            {
              "id": "ref_1",
              "orderId": "ord_abc123",
              "gatewayRefundId": "rfnd_1",
              "amountPaise": 2500,
              "amountRupees": 25,
              "status": "processed",
              "reason": "partial_test",
              "createdAt": "2026-12-25T10:01:00.000Z"
            }
          ]
        }
      }
    """.trimIndent()

    val parsed = json.decodeFromString<OrderResponse>(raw).order
    assertEquals("ord_abc123", parsed.id)
    assertEquals("PARTIALLY_REFUNDED", parsed.status)
    assertEquals(5000, parsed.refundablePaise)
    assertEquals(1, parsed.refunds.size)
    assertEquals("processed", parsed.refunds.first().status)
  }

  @Test
  fun parseHealthAndReconcile_matchesBackendShape() {
    val health = json.decodeFromString<BackendHealth>(
      """{"ok":true,"keyMode":"LIVE","razorpayConfigured":true,"webhookSecretConfigured":true,"counts":{"orders":3}}""",
    )
    assertTrue(health.ok && health.razorpayConfigured && health.webhookSecretConfigured)
    assertEquals("LIVE", health.keyMode)

    val qrOrder = json.decodeFromString<OrderResponse>(
      """{"order":{"id":"ord_qr1","itemId":"chai_pack","itemName":"Masala Chai Pack","amountPaise":4900,"amountRupees":49,"status":"PENDING_PAYMENT","paymentMode":"upi_qr","gatewayQrId":"qr_abc","qrImageUrl":"https://api.razorpay.com/v1/qr_codes/qr_abc/image"}}""",
    ).order
    assertEquals("upi_qr", qrOrder.paymentMode)
    assertEquals("qr_abc", qrOrder.gatewayQrId)

    val rec = json.decodeFromString<ReconcileResponse>(
      """{"checkedCount":4,"fixedCount":1,"mismatchCount":0,"details":[],"ranAt":"2026-12-25T10:02:00Z"}""",
    )
    assertEquals(4, rec.checkedCount)
    assertEquals(1, rec.fixedCount)
  }

  @Test
  fun formatRupees_handlesWholeAndFractionalAmounts() {
    assertEquals("49", formatRupees(49.0))
    assertEquals("49.50", formatRupees(49.5))
  }
}
