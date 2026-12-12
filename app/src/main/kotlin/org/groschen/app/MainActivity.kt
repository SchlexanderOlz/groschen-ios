package org.groschen.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.viewmodel.compose.viewModel
import org.groschen.app.ui.GroschenApp
import org.groschen.app.ui.GroschenViewModel
import org.groschen.app.ui.theme.GroschenTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val container = (application as GroschenApplication).container
        setContent {
            GroschenTheme {
                val vm: GroschenViewModel = viewModel(factory = GroschenViewModel.Factory(container))
                GroschenApp(viewModel = vm)
            }
        }
    }
}
