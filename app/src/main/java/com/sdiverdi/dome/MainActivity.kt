package com.sdiverdi.dome

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.sdiverdi.dome.ui.HomeScreen
import com.sdiverdi.dome.ui.theme.DoMeTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            DoMeTheme {
                HomeScreen()
            }
        }
    }
}
