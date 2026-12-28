package com.example.myfirstapp.ui.qr

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.myfirstapp.data.QrEntryType
import com.example.myfirstapp.data.QrHistoryEntry
import com.example.myfirstapp.data.QrHistoryRepository
import com.example.myfirstapp.qr.QrCodeCodec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class QrTab(val label: String) {
  SCAN("Scan"),
  GENERATE("Generate"),
  SHOP("Shop"),
  HISTORY("History"),
}

enum class HistoryFilter(val label: String) {
  ALL("All"),
  SCANNED("Scanned"),
  GENERATED("Generated"),
}

sealed interface ScanUiState {
  data object Idle : ScanUiState
  data object Scanning : ScanUiState
  data class Success(val content: String, val previewBitmap: Bitmap?) : ScanUiState
  data class Error(val message: String, val previewBitmap: Bitmap?) : ScanUiState
}

data class GenerateUiState(
  val inputText: String = "",
  val generatedText: String? = null,
  val qrBitmap: Bitmap? = null,
  val isGenerating: Boolean = false,
  val errorMessage: String? = null,
)

class QrAppViewModel(
  private val historyRepository: QrHistoryRepository,
) : ViewModel() {

  private val _activeTab = MutableStateFlow(QrTab.SCAN)
  val activeTab: StateFlow<QrTab> = _activeTab.asStateFlow()

  private val _scanState = MutableStateFlow<ScanUiState>(ScanUiState.Idle)
  val scanState: StateFlow<ScanUiState> = _scanState.asStateFlow()

  private val _generateState = MutableStateFlow(GenerateUiState())
  val generateState: StateFlow<GenerateUiState> = _generateState.asStateFlow()

  private val _historyFilter = MutableStateFlow(HistoryFilter.ALL)
  val historyFilter: StateFlow<HistoryFilter> = _historyFilter.asStateFlow()

  val historyEntries: StateFlow<List<QrHistoryEntry>> = historyRepository.entries

  init {
    viewModelScope.launch {
      historyRepository.load()
    }
  }

  fun selectTab(tab: QrTab) {
    _activeTab.value = tab
  }

  fun selectHistoryFilter(filter: HistoryFilter) {
    _historyFilter.value = filter
  }

  fun scanFromUri(context: Context, uri: Uri) {
    val appContext = context.applicationContext
    _scanState.value = ScanUiState.Scanning

    viewModelScope.launch {
      val result = withContext(Dispatchers.IO) {
        try {
          val bitmap = QrCodeCodec.loadSampledBitmap(appContext, uri)
            ?: return@withContext ScanUiState.Error(
              message = "Could not load the selected image.",
              previewBitmap = null,
            )

          val decoded = QrCodeCodec.decodeQrFromBitmap(bitmap)
          if (decoded != null) {
            ScanUiState.Success(content = decoded, previewBitmap = bitmap)
          } else {
            ScanUiState.Error(
              message = "No QR code found in this image. Try a clearer photo or crop closer to the code.",
              previewBitmap = bitmap,
            )
          }
        } catch (e: Exception) {
          Log.e("QrAppViewModel", "Failed to scan image from URI: $uri", e)
          ScanUiState.Error(
            message = "Failed to read the image. Please try another photo.",
            previewBitmap = null,
          )
        }
      }

      _scanState.value = result
      if (result is ScanUiState.Success) {
        historyRepository.add(result.content, QrEntryType.SCANNED)
      }
    }
  }

  fun clearScanResult() {
    _scanState.value = ScanUiState.Idle
  }

  fun updateGenerateInput(text: String) {
    _generateState.update { it.copy(inputText = text, errorMessage = null) }
  }

  fun generateQr(recordHistory: Boolean = true) {
    val text = _generateState.value.inputText.trim()
    if (text.isEmpty()) {
      _generateState.update {
        it.copy(errorMessage = "Enter some text or a link first.")
      }
      return
    }

    _generateState.update { it.copy(isGenerating = true, errorMessage = null) }

    viewModelScope.launch {
      val outcome = withContext(Dispatchers.Default) {
        runCatching { QrCodeCodec.generateQrBitmap(text) }
      }

      outcome.fold(
        onSuccess = { bitmap ->
          _generateState.update {
            it.copy(
              generatedText = text,
              qrBitmap = bitmap,
              isGenerating = false,
              errorMessage = null,
            )
          }
          if (recordHistory) {
            historyRepository.add(text, QrEntryType.GENERATED)
          }
        },
        onFailure = { error ->
          _generateState.update {
            it.copy(
              isGenerating = false,
              errorMessage = error.message ?: "Could not generate QR code for this text.",
            )
          }
        },
      )
    }
  }

  fun openInGenerator(text: String) {
    _generateState.update {
      it.copy(inputText = text, errorMessage = null)
    }
    _activeTab.value = QrTab.GENERATE
    generateQr(recordHistory = false)
  }

  fun deleteHistoryEntry(id: String) {
    viewModelScope.launch {
      historyRepository.delete(id)
    }
  }

  fun clearHistory() {
    viewModelScope.launch {
      historyRepository.clearAll()
    }
  }
}
