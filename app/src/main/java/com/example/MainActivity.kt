package com.example

import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import com.example.di.AppContainer
import com.example.domain.model.ThemeMode
import com.example.ui.navigation.BizChefsApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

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
        appContainer = AppContainer(applicationContext)
        val initialThemeMode = runBlocking(Dispatchers.IO) {
            appContainer.uiPreferences.settingsFlow.first().themeMode
        }
        val systemDark = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        val initialIsDark = when (initialThemeMode) {
            ThemeMode.DARK -> true
            ThemeMode.LIGHT -> false
            ThemeMode.SYSTEM -> systemDark
        }
        applySystemBars(initialIsDark)
        lifecycle.addObserver(sessionLifecycleObserver)
        setContent {
            BizChefsApp(
                container = appContainer,
                initialThemeMode = initialThemeMode,
                onDarkThemeResolved = ::applySystemBars
            )
        }
    }

    private fun applySystemBars(isDark: Boolean) {
        val barStyle = if (isDark) {
            SystemBarStyle.dark(Color.TRANSPARENT)
        } else {
            SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
        }
        enableEdgeToEdge(
            statusBarStyle = barStyle,
            navigationBarStyle = barStyle
        )
        window.setBackgroundDrawable(
            ColorDrawable(if (isDark) 0xFF10131A.toInt() else 0xFFF7F8FA.toInt())
        )
    }

    override fun onDestroy() {
        lifecycle.removeObserver(sessionLifecycleObserver)
        super.onDestroy()
        if (::appContainer.isInitialized) {
            appContainer.voiceController.release()
        }
    }
}
