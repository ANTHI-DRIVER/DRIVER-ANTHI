package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import com.example.ui.RutaPilotMainShell
import com.example.ui.RutaPilotViewModel
import com.example.ui.theme.RutaPilotTheme

class MainActivity : ComponentActivity() {
  private val viewModel: RutaPilotViewModel by viewModels()

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge()
    setContent {
      RutaPilotTheme {
        Surface(
          modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
        ) {
          RutaPilotMainShell(viewModel = viewModel)
        }
      }
    }
  }

  override fun onResume() {
    super.onResume()
    viewModel.startLicenseWatchdog()
  }

  override fun onPause() {
    viewModel.stopLicenseWatchdog()
    super.onPause()
  }
}
