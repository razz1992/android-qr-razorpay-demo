package com.example.myfirstapp.ui.qr

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.myfirstapp.R
import com.example.myfirstapp.qr.QrImageActions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun GenerateTab(
  state: GenerateUiState,
  onInputChange: (String) -> Unit,
  onGenerate: () -> Unit,
  onMessage: (String) -> Unit,
  modifier: Modifier = Modifier,
) {
  val context = LocalContext.current
  val scope = rememberCoroutineScope()

  fun performSave() {
    val bitmap = state.qrBitmap ?: return
    scope.launch {
      val result = withContext(Dispatchers.IO) {
        QrImageActions.saveQrToGallery(context, bitmap)
      }
      result.fold(
        onSuccess = { onMessage("Saved QR code to Pictures/MyFirstApp") },
        onFailure = { onMessage("Could not save image: ${it.message ?: "unknown error"}") },
      )
    }
  }

  val storagePermissionLauncher = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.RequestPermission(),
  ) { granted ->
    if (granted) {
      performSave()
    } else {
      onMessage("Storage permission is needed to save images on this Android version.")
    }
  }

  Column(
    modifier = modifier
      .fillMaxSize()
      .verticalScroll(rememberScrollState())
      .padding(16.dp),
    verticalArrangement = Arrangement.spacedBy(16.dp),
  ) {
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
        verticalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        Text(
          text = "Create a QR Code",
          style = MaterialTheme.typography.titleMedium,
        )

        OutlinedTextField(
          value = state.inputText,
          onValueChange = onInputChange,
          label = { Text("Text, URL, or message") },
          placeholder = { Text("https://example.com or any text") },
          minLines = 3,
          maxLines = 5,
          isError = state.errorMessage != null,
          supportingText = if (state.errorMessage != null) {
            { Text(state.errorMessage) }
          } else {
            null
          },
          modifier = Modifier.fillMaxWidth(),
        )

        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(12.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Button(
            onClick = onGenerate,
            enabled = !state.isGenerating,
            modifier = Modifier.weight(1f),
          ) {
            if (state.isGenerating) {
              CircularProgressIndicator(
                modifier = Modifier.size(18.dp),
                strokeWidth = 2.dp,
              )
              Spacer(modifier = Modifier.width(8.dp))
              Text("Generating...")
            } else {
              Icon(
                painter = painterResource(R.drawable.ic_qr_code),
                contentDescription = null,
                modifier = Modifier.size(18.dp),
              )
              Spacer(modifier = Modifier.width(8.dp))
              Text("Generate QR")
            }
          }

          if (state.inputText.isNotEmpty()) {
            TextButton(onClick = { onInputChange("") }) {
              Text("Clear")
            }
          }
        }
      }
    }

    val bitmap = state.qrBitmap
    val encodedText = state.generatedText
    if (bitmap != null && encodedText != null) {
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
          horizontalAlignment = Alignment.CenterHorizontally,
          verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
          Box(
            modifier = Modifier
              .fillMaxWidth(0.78f)
              .aspectRatio(1f)
              .clip(RoundedCornerShape(16.dp))
              .background(Color.White)
              .padding(12.dp),
            contentAlignment = Alignment.Center,
          ) {
            Image(
              bitmap = bitmap.asImageBitmap(),
              contentDescription = "Generated QR code",
              contentScale = ContentScale.Fit,
              filterQuality = FilterQuality.None,
              modifier = Modifier.fillMaxSize(),
            )
          }

          Text(
            text = encodedText,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
          )

          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            Button(
              onClick = {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                  performSave()
                } else {
                  val hasPermission = ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.WRITE_EXTERNAL_STORAGE,
                  ) == PackageManager.PERMISSION_GRANTED
                  if (hasPermission) {
                    performSave()
                  } else {
                    storagePermissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                  }
                }
              },
              modifier = Modifier.weight(1f),
            ) {
              Icon(
                painter = painterResource(R.drawable.ic_save),
                contentDescription = null,
                modifier = Modifier.size(18.dp),
              )
              Spacer(modifier = Modifier.width(6.dp))
              Text("Save")
            }

            OutlinedButton(
              onClick = {
                scope.launch {
                  val result = withContext(Dispatchers.IO) {
                    QrImageActions.shareQrImage(context, bitmap, encodedText)
                  }
                  result.onFailure {
                    onMessage("Could not share image: ${it.message ?: "unknown error"}")
                  }
                }
              },
              modifier = Modifier.weight(1f),
            ) {
              Icon(
                painter = painterResource(R.drawable.ic_share),
                contentDescription = null,
                modifier = Modifier.size(18.dp),
              )
              Spacer(modifier = Modifier.width(6.dp))
              Text("Share")
            }

            OutlinedButton(
              onClick = {
                QrImageActions.copyToClipboard(context, encodedText)
                onMessage("Copied to clipboard")
              },
            ) {
              Icon(
                painter = painterResource(R.drawable.ic_copy),
                contentDescription = "Copy text",
                modifier = Modifier.size(18.dp),
              )
            }
          }
        }
      }
    }
  }
}
