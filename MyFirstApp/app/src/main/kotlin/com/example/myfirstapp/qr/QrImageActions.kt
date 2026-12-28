package com.example.myfirstapp.qr

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

object QrImageActions {

  private const val CAMERA_DIR = "camera_captures"
  private const val SHARED_QR_DIR = "qr_images"
  private const val GALLERY_FOLDER = "MyFirstApp"

  fun createTempCameraUri(context: Context): Uri {
    val dir = File(context.cacheDir, CAMERA_DIR).apply { mkdirs() }
    // Clean up older temporary captures so cache size stays small.
    dir.listFiles()?.forEach { it.delete() }
    val imageFile = File(dir, "qr_capture_${System.currentTimeMillis()}.jpg")
    return FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", imageFile)
  }

  fun saveQrToGallery(context: Context, bitmap: Bitmap): Result<Uri> = runCatching {
    val fileName = "QR_${System.currentTimeMillis()}.png"

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
      val resolver = context.contentResolver
      val values = ContentValues().apply {
        put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
        put(MediaStore.Images.Media.MIME_TYPE, "image/png")
        put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/$GALLERY_FOLDER")
        put(MediaStore.Images.Media.IS_PENDING, 1)
      }

      val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
        ?: throw IOException("Could not create MediaStore entry.")

      try {
        resolver.openOutputStream(uri)?.use { out ->
          if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) {
            throw IOException("Failed to encode QR image as PNG.")
          }
        } ?: throw IOException("Could not open output stream.")

        values.clear()
        values.put(MediaStore.Images.Media.IS_PENDING, 0)
        resolver.update(uri, values, null, null)
        uri
      } catch (e: Exception) {
        resolver.delete(uri, null, null)
        throw e
      }
    } else {
      @Suppress("DEPRECATION")
      val picturesDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES)
      val appDir = File(picturesDir, GALLERY_FOLDER).apply { mkdirs() }
      val imageFile = File(appDir, fileName)

      FileOutputStream(imageFile).use { out ->
        if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) {
          throw IOException("Failed to encode QR image as PNG.")
        }
      }

      MediaScannerConnection.scanFile(
        context,
        arrayOf(imageFile.absolutePath),
        arrayOf("image/png"),
        null,
      )
      Uri.fromFile(imageFile)
    }
  }

  fun shareQrImage(context: Context, bitmap: Bitmap, contentText: String): Result<Unit> = runCatching {
    val dir = File(context.cacheDir, SHARED_QR_DIR).apply { mkdirs() }
    val imageFile = File(dir, "qr_${System.currentTimeMillis()}.png")

    FileOutputStream(imageFile).use { out ->
      if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) {
        throw IOException("Failed to encode QR image for sharing.")
      }
    }

    val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", imageFile)
    val shareIntent = Intent(Intent.ACTION_SEND).apply {
      type = "image/png"
      putExtra(Intent.EXTRA_STREAM, uri)
      putExtra(Intent.EXTRA_TEXT, contentText)
      clipData = ClipData.newRawUri("QR Code", uri)
      addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    val chooser = Intent.createChooser(shareIntent, "Share QR Code").apply {
      addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    context.startActivity(chooser)
  }

  fun copyToClipboard(context: Context, text: String) {
    val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return
    clipboard.setPrimaryClip(ClipData.newPlainText("QR Code", text))
  }
}
