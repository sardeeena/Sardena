package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ui.SardenaApp
import com.example.ui.SardenaViewModel
import com.example.ui.theme.SardenaOpsTheme

class MainActivity : ComponentActivity() {
    companion object { const val EXTRA_CONVERSATION_ID = "sardena.conversation_id" }
    private val viewModel: SardenaViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val state by viewModel.uiState.collectAsStateWithLifecycle()
            SardenaOpsTheme(darkTheme = state.isDarkTheme) {
                SardenaApp(viewModel = viewModel, initialConversationId = intent.getStringExtra(EXTRA_CONVERSATION_ID))
            }
        }
    }

    override fun onStop() {
        viewModel.onAppBackgrounded()
        super.onStop()
    }

    override fun onStart() {
        super.onStart()
        viewModel.onAppResumed()
    }
}
