package com.example.myfirstapp.ui.qr

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.myfirstapp.R
import com.example.myfirstapp.data.InMemoryQrHistoryRepository
import com.example.myfirstapp.data.QrEntryType
import com.example.myfirstapp.data.QrHistoryEntry
import com.example.myfirstapp.ui.shop.ShopTab
import com.example.myfirstapp.ui.shop.ShopViewModel
import com.example.myfirstapp.ui.theme.MyFirstAppTheme
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QrAppScreen(
  viewModel: QrAppViewModel,
  shopViewModel: ShopViewModel,
  modifier: Modifier = Modifier,
) {
  val context = LocalContext.current
  val activeTab by viewModel.activeTab.collectAsStateWithLifecycle()
  val scanState by viewModel.scanState.collectAsStateWithLifecycle()
  val generateState by viewModel.generateState.collectAsStateWithLifecycle()
  val historyEntries by viewModel.historyEntries.collectAsStateWithLifecycle()
  val historyFilter by viewModel.historyFilter.collectAsStateWithLifecycle()
  val shopState by shopViewModel.uiState.collectAsStateWithLifecycle()

  val snackbarHostState = remember { SnackbarHostState() }
  val scope = rememberCoroutineScope()
  var showClearDialog by remember { mutableStateOf(false) }

  fun showMessage(message: String) {
    scope.launch {
      snackbarHostState.currentSnackbarData?.dismiss()
      snackbarHostState.showSnackbar(message)
    }
  }

  Scaffold(
    modifier = modifier.fillMaxSize(),
    topBar = {
      CenterAlignedTopAppBar(
        title = {
          Text(
            text = when (activeTab) {
              QrTab.SCAN -> "QR Scanner"
              QrTab.GENERATE -> "QR Generator"
              QrTab.SHOP -> "Test Shop"
              QrTab.HISTORY -> "QR History"
            },
          )
        },
        actions = {
          if (activeTab == QrTab.HISTORY && historyEntries.isNotEmpty()) {
            IconButton(onClick = { showClearDialog = true }) {
              Icon(
                painter = painterResource(R.drawable.ic_delete),
                contentDescription = "Clear all history",
              )
            }
          }
        },
        colors = TopAppBarDefaults.topAppBarColors(
          containerColor = MaterialTheme.colorScheme.primaryContainer,
          titleContentColor = MaterialTheme.colorScheme.onPrimaryContainer,
          actionIconContentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        ),
      )
    },
    snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
    bottomBar = {
      NavigationBar {
        QrTab.entries.forEach { tab ->
          val iconRes = when (tab) {
            QrTab.SCAN -> R.drawable.ic_qr_scan
            QrTab.GENERATE -> R.drawable.ic_qr_code
            QrTab.SHOP -> R.drawable.ic_shop
            QrTab.HISTORY -> R.drawable.ic_history
          }
          NavigationBarItem(
            selected = activeTab == tab,
            onClick = { viewModel.selectTab(tab) },
            icon = {
              Icon(
                painter = painterResource(iconRes),
                contentDescription = tab.label,
              )
            },
            label = { Text(tab.label) },
          )
        }
      }
    },
  ) { innerPadding ->
    Box(
      modifier = Modifier
        .fillMaxSize()
        .padding(innerPadding),
    ) {
      when (activeTab) {
        QrTab.SCAN -> ScanTab(
          scanState = scanState,
          onImageSelected = { uri -> viewModel.scanFromUri(context, uri) },
          onClearResult = viewModel::clearScanResult,
          onShowAsQr = viewModel::openInGenerator,
          onMessage = ::showMessage,
        )

        QrTab.GENERATE -> GenerateTab(
          state = generateState,
          onInputChange = viewModel::updateGenerateInput,
          onGenerate = { viewModel.generateQr(recordHistory = true) },
          onMessage = ::showMessage,
        )

        QrTab.SHOP -> ShopTab(
          state = shopState,
          onBackendUrlChange = shopViewModel::updateBackendUrl,
          onPaymentModeChange = shopViewModel::selectPaymentMode,
          onConnect = shopViewModel::connectAndRefresh,
          onLogin = shopViewModel::login,
          onRegister = shopViewModel::register,
          onLogout = shopViewModel::logout,
          onClearAuthError = shopViewModel::clearAuthError,
          onCreateCatalogOrder = shopViewModel::createCatalogOrder,
          onCreateRandomOrder = shopViewModel::createRandomOrder,
          onSelectOrder = shopViewModel::selectOrder,
          onClearActiveOrder = shopViewModel::clearActiveOrder,
          onRefreshOrder = { id -> shopViewModel.refreshOrder(id, silent = true) },
          onReconcile = shopViewModel::runReconcile,
          onRefund = shopViewModel::refundOrder,
          onMessage = ::showMessage,
          onConsumeMessage = shopViewModel::consumeStatusMessage,
        )

        QrTab.HISTORY -> HistoryTab(
          entries = historyEntries,
          activeFilter = historyFilter,
          onFilterChange = viewModel::selectHistoryFilter,
          onShowAsQr = viewModel::openInGenerator,
          onDelete = { id ->
            viewModel.deleteHistoryEntry(id)
            showMessage("Removed from history")
          },
          onMessage = ::showMessage,
        )
      }
    }
  }

  if (showClearDialog) {
    AlertDialog(
      onDismissRequest = { showClearDialog = false },
      title = { Text("Clear all history?") },
      text = { Text("This will delete all saved scanned and generated QR code entries.") },
      confirmButton = {
        TextButton(
          onClick = {
            showClearDialog = false
            viewModel.clearHistory()
            showMessage("History cleared")
          },
        ) {
          Text("Clear")
        }
      },
      dismissButton = {
        TextButton(onClick = { showClearDialog = false }) {
          Text("Cancel")
        }
      },
    )
  }
}

@Preview(showBackground = true, showSystemUi = true)
@Composable
private fun QrAppScreenPreview() {
  val context = LocalContext.current
  val fakeRepo = InMemoryQrHistoryRepository(
    initialEntries = listOf(
      QrHistoryEntry("1", "https://developer.android.com", QrEntryType.SCANNED, System.currentTimeMillis()),
    ),
  )
  MyFirstAppTheme {
    QrAppScreen(
      viewModel = QrAppViewModel(fakeRepo),
      shopViewModel = ShopViewModel(context.getSharedPreferences("preview_prefs", android.content.Context.MODE_PRIVATE)),
    )
  }
}
