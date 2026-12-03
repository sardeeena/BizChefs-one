package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import com.example.di.AppContainer
import com.example.ui.navigation.BizChefsApp
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private lateinit var appContainer: AppContainer

    private val sessionLifecycleObserver = object : DefaultLifecycleObserver {
        override fun onResume(owner: LifecycleOwner) {
            if (::appContainer.isInitialized) {
                lifecycleScope.launch {
                    appContainer.repository.checkInactivityTimeout()
                }
            }
        }

        override fun onStop(owner: LifecycleOwner) {
            if (::appContainer.isInitialized) {
                lifecycleScope.launch {
                    appContainer.repository.onAppBackgrounded()
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )
        appContainer = AppContainer(applicationContext)
        lifecycle.addObserver(sessionLifecycleObserver)
        setContent {
            BizChefsApp(container = appContainer)
        }
    }

    override fun onDestroy() {
        lifecycle.removeObserver(sessionLifecycleObserver)
        super.onDestroy()
        if (::appContainer.isInitialized) {
            appContainer.voiceController.release()
        }
    }
}
