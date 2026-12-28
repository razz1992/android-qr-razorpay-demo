package com.example.myfirstapp.qr

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.util.Log
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.EncodeHintType
import com.google.zxing.NotFoundException
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.WriterException
import com.google.zxing.common.BitMatrix
import com.google.zxing.common.GlobalHistogramBinarizer
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel

object QrCodeCodec {

  private const val TAG = "QrCodeCodec"
  private const val DEFAULT_MAX_DIMENSION_PX = 1600
  private const val DEFAULT_QR_SIZE_PX = 1024
  private const val DEFAULT_QR_MARGIN = 2

  /**
   * Encodes [content] into a ZXing [BitMatrix].
   * Exposed separately so pure JVM unit tests can verify encoding without Android [Bitmap].
   */
  internal fun encodeQrMatrix(
    content: String,
    sizePx: Int = DEFAULT_QR_SIZE_PX,
    margin: Int = DEFAULT_QR_MARGIN,
  ): BitMatrix {
    require(content.isNotBlank()) { "Input text cannot be empty." }

    val hints = mapOf(
      EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M,
      EncodeHintType.CHARACTER_SET to "UTF-8",
      EncodeHintType.MARGIN to margin,
    )
    return QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, sizePx, sizePx, hints)
  }

  /**
   * Generates a crisp black-and-white QR code [Bitmap] for [content].
   * Throws [IllegalArgumentException] if [content] is blank or [WriterException] if encoding fails.
   */
  fun generateQrBitmap(
    content: String,
    sizePx: Int = DEFAULT_QR_SIZE_PX,
    margin: Int = DEFAULT_QR_MARGIN,
  ): Bitmap {
    val matrix = encodeQrMatrix(content, sizePx, margin)
    val width = matrix.width
    val height = matrix.height
    val pixels = IntArray(width * height)
    for (y in 0 until height) {
      val rowOffset = y * width
      for (x in 0 until width) {
        pixels[rowOffset + x] = if (matrix.get(x, y)) Color.BLACK else Color.WHITE
      }
    }

    return Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply {
      setPixels(pixels, 0, width, 0, 0, width, height)
    }
  }

  /**
   * Decodes a QR code from raw ARGB pixel data.
   * Tries multiple binarizers and an inverted pass to handle photos of screens and dark-mode codes.
   */
  internal fun decodeQrFromPixels(width: Int, height: Int, pixels: IntArray): String? {
    if (width <= 0 || height <= 0 || pixels.size < width * height) return null

    val source = RGBLuminanceSource(width, height, pixels)
    val reader = QRCodeReader()
    val hints = mapOf(
      DecodeHintType.TRY_HARDER to true,
      DecodeHintType.CHARACTER_SET to "UTF-8",
      DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE),
    )

    val attempts = listOf(
      BinaryBitmap(HybridBinarizer(source)),
      BinaryBitmap(GlobalHistogramBinarizer(source)),
      BinaryBitmap(HybridBinarizer(source.invert())),
      BinaryBitmap(GlobalHistogramBinarizer(source.invert())),
    )

    for (attempt in attempts) {
      try {
        return reader.decode(attempt, hints).text
      } catch (_: NotFoundException) {
        reader.reset()
      } catch (_: Exception) {
        reader.reset()
      }
    }
    return null
  }

  /**
   * Decodes a QR code from [bitmap], returning the decoded text or `null` if no QR code is found.
   */
  fun decodeQrFromBitmap(bitmap: Bitmap): String? {
    val softwareBitmap =
      if (bitmap.config == Bitmap.Config.ARGB_8888) {
        bitmap
      } else {
        bitmap.copy(Bitmap.Config.ARGB_8888, false) ?: return null
      }

    val width = softwareBitmap.width
    val height = softwareBitmap.height
    val pixels = IntArray(width * height)
    softwareBitmap.getPixels(pixels, 0, width, 0, 0, width, height)

    return decodeQrFromPixels(width, height, pixels)
  }

  /**
   * Safely loads a downsampled software ARGB_8888 bitmap from [uri].
   * Uses [ImageDecoder] on API 28+ (handles EXIF orientation, HEIC, AVIF, JPEG, PNG, WebP)
   * and falls back to two-pass [BitmapFactory] decoding on older Android versions.
   */
  fun loadSampledBitmap(
    context: Context,
    uri: Uri,
    maxDimensionPx: Int = DEFAULT_MAX_DIMENSION_PX,
  ): Bitmap? {
    val resolver = context.contentResolver

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
      try {
        val source = ImageDecoder.createSource(resolver, uri)
        return ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
          decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
          decoder.isMutableRequired = false
          val maxSide = maxOf(info.size.width, info.size.height)
          if (maxSide > maxDimensionPx) {
            val scale = maxDimensionPx.toFloat() / maxSide
            decoder.setTargetSize(
              (info.size.width * scale).toInt().coerceAtLeast(1),
              (info.size.height * scale).toInt().coerceAtLeast(1),
            )
          }
        }
      } catch (e: Exception) {
        Log.w(TAG, "ImageDecoder failed for $uri, falling back to BitmapFactory", e)
      }
    }

    return try {
      val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
      // NOTE: decodeStream returns null when inJustDecodeBounds=true, so do NOT use `?.use { ... } ?: return null`.
      val boundsStream = resolver.openInputStream(uri) ?: return null
      boundsStream.use { stream ->
        BitmapFactory.decodeStream(stream, null, bounds)
      }

      if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

      val sampleSize = calculateInSampleSize(bounds.outWidth, bounds.outHeight, maxDimensionPx)
      val decodeOptions = BitmapFactory.Options().apply {
        inSampleSize = sampleSize
        inPreferredConfig = Bitmap.Config.ARGB_8888
      }

      val decodeStream = resolver.openInputStream(uri) ?: return null
      decodeStream.use { stream ->
        BitmapFactory.decodeStream(stream, null, decodeOptions)
      }
    } catch (e: Exception) {
      Log.e(TAG, "BitmapFactory failed to load $uri", e)
      null
    }
  }

  private fun calculateInSampleSize(width: Int, height: Int, maxDimensionPx: Int): Int {
    var inSampleSize = 1
    while (width / inSampleSize > maxDimensionPx || height / inSampleSize > maxDimensionPx) {
      inSampleSize *= 2
    }
    return inSampleSize
  }
}
