package com.dashkotlin

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.viewmodel.compose.viewModel
import com.dashkotlin.data.AppStrings
import com.dashkotlin.data.LocalAppStrings
import com.dashkotlin.ui.screens.MainScreen
import com.dashkotlin.ui.theme.DashKotlinTheme
import com.dashkotlin.viewmodel.TelemetryViewModel
import java.util.Locale

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val viewModel: TelemetryViewModel = viewModel()
            val uiLanguage by viewModel.uiLanguage.collectAsState()

            // Форматы чисел и дат вне Compose (%.1f, DateTimeFormatter без локали)
            // должны следовать выбранному языку интерфейса, а не языку системы.
            SideEffect { Locale.setDefault(uiLanguage.locale) }

            CompositionLocalProvider(
                LocalAppStrings provides AppStrings.forLanguage(uiLanguage)
            ) {
                DashKotlinTheme {
                    Surface(
                        modifier = Modifier.fillMaxSize(),
                        color = MaterialTheme.colorScheme.background
                    ) {
                        MainScreen(viewModel = viewModel)
                    }
                }
            }
        }
    }
}
