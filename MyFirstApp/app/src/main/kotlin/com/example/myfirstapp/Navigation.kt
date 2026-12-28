package com.example.myfirstapp

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.ui.NavDisplay
import com.example.myfirstapp.data.FileQrHistoryRepository
import com.example.myfirstapp.data.KeystoreTokenStore
import com.example.myfirstapp.ui.qr.QrAppScreen
import com.example.myfirstapp.ui.qr.QrAppViewModel
import com.example.myfirstapp.ui.shop.ShopViewModel
import java.io.File

@Composable
fun MainNavigation() {
  val backStack = rememberNavBackStack(Main)
  val appContext = LocalContext.current.applicationContext

  NavDisplay(
    backStack = backStack,
    onBack = { backStack.removeLastOrNull() },
    entryProvider =
      entryProvider {
        entry<Main> {
          val qrViewModel: QrAppViewModel = viewModel {
            QrAppViewModel(
              FileQrHistoryRepository(File(appContext.filesDir, "qr_history.json")),
            )
          }
          val shopViewModel: ShopViewModel = viewModel {
            ShopViewModel(
              prefs = appContext.getSharedPreferences("payment_prefs", Context.MODE_PRIVATE),
              tokenStore = KeystoreTokenStore(
                appContext.getSharedPreferences("auth_secure_prefs", Context.MODE_PRIVATE),
              ),
            )
          }
          QrAppScreen(viewModel = qrViewModel, shopViewModel = shopViewModel)
        }
      },
  )
}
