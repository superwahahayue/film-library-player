package com.muvio.player

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.viewmodel.compose.viewModel
import com.muvio.player.ui.MuvioApp
import com.muvio.player.ui.MuvioTheme
import com.muvio.player.ui.MuvioViewModel

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MuvioTheme {
                val vm: MuvioViewModel = viewModel()
                MuvioApp(vm)
            }
        }
    }
}
