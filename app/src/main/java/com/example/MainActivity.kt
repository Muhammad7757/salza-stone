package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ui.SalzaMainScreen
import com.example.ui.SalzaViewModel
import com.example.ui.theme.SalzaTheme

class MainActivity : ComponentActivity() {
    private val viewModel: SalzaViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val themeMode by viewModel.themeMode.collectAsStateWithLifecycle()
            SalzaTheme(themeMode = themeMode) {
                SalzaMainScreen(viewModel = viewModel)
            }
        }
    }
}
