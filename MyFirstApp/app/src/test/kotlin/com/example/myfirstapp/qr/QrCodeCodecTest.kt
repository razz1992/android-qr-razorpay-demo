package com.example.myfirstapp.qr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class QrCodeCodecTest {

  private fun matrixToPixels(
    width: Int,
    height: Int,
    isDark: (x: Int, y: Int) -> Boolean,
    invert: Boolean = false,
  ): IntArray {
    val black = 0xFF000000.toInt()
    val white = 0xFFFFFFFF.toInt()
    val pixels = IntArray(width * height)
    for (y in 0 until height) {
      val row = y * width
      for (x in 0 until width) {
        val dark = isDark(x, y) xor invert
        pixels[row + x] = if (dark) black else white
      }
    }
    return pixels
  }

  @Test
  fun encodeAndDecode_roundTripStandardQr() {
    val expected = "https://example.com/hello?a=1&b=2"
    val matrix = QrCodeCodec.encodeQrMatrix(expected, sizePx = 512, margin = 2)
    val pixels = matrixToPixels(matrix.width, matrix.height, { x, y -> matrix.get(x, y) })

    val decoded = QrCodeCodec.decodeQrFromPixels(matrix.width, matrix.height, pixels)
    assertEquals(expected, decoded)
  }

  @Test
  fun encodeAndDecode_roundTripInvertedQr() {
    val expected = "Inverted dark-mode QR text"
    val matrix = QrCodeCodec.encodeQrMatrix(expected, sizePx = 512, margin = 2)
    val pixels = matrixToPixels(matrix.width, matrix.height, { x, y -> matrix.get(x, y) }, invert = true)

    val decoded = QrCodeCodec.decodeQrFromPixels(matrix.width, matrix.height, pixels)
    assertEquals(expected, decoded)
  }

  @Test
  fun decode_blankImageReturnsNull() {
    val width = 200
    val height = 200
    val whitePixels = IntArray(width * height) { 0xFFFFFFFF.toInt() }

    assertNull(QrCodeCodec.decodeQrFromPixels(width, height, whitePixels))
  }

  @Test(expected = IllegalArgumentException::class)
  fun encode_blankContentThrows() {
    QrCodeCodec.encodeQrMatrix("   ")
  }
}
