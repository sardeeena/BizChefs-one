package com.example

import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.os.Bundle
import android.view.View
import android.view.ViewTreeObserver
import androidx.core.graphics.drawable.toDrawable
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.annotation.VisibleForTesting
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import com.example.di.AppContainer
import com.example.domain.model.ThemeMode
import com.example.ui.navigation.BizChefsApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {

    private lateinit var appContainer: AppContainer
    private var resolvedInitialThemeMode by mutableStateOf<ThemeMode?>(null)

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
        appContainer = containerFactory(applicationContext)

        // Apply DayNight-aligned bars immediately without blocking the main thread.
        applySystemBars(resolveIsDark(ThemeMode.SYSTEM))

        val contentView: View = findViewById(android.R.id.content)
        val preDrawListener = object : ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                if (resolvedInitialThemeMode != null || isFinishing || isDestroyed) {
                    if (contentView.viewTreeObserver.isAlive) {
                        contentView.viewTreeObserver.removeOnPreDrawListener(this)
                    }
                    return true
                }
                return false
            }
        }
        contentView.viewTreeObserver.addOnPreDrawListener(preDrawListener)

        lifecycle.addObserver(sessionLifecycleObserver)
        setContent {
            val initialTheme = resolvedInitialThemeMode
            if (initialTheme != null) {
                BizChefsApp(
                    container = appContainer,
                    initialThemeMode = initialTheme,
                    onDarkThemeResolved = ::applySystemBars
                )
            }
        }

        lifecycleScope.launch {
            val loadedThemeMode = try {
                withContext(Dispatchers.IO) {
                    appContainer.uiPreferences.settingsFlow.first().themeMode
                }
            } catch (_: Exception) {
                ThemeMode.SYSTEM
            }
            applySystemBars(resolveIsDark(loadedThemeMode))
            resolvedInitialThemeMode = loadedThemeMode
            if (contentView.viewTreeObserver.isAlive) {
                contentView.viewTreeObserver.removeOnPreDrawListener(preDrawListener)
            }
            contentView.invalidate()
        }
    }

    private fun resolveIsDark(themeMode: ThemeMode): Boolean {
        val systemDark = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        return when (themeMode) {
            ThemeMode.DARK -> true
            ThemeMode.LIGHT -> false
            ThemeMode.SYSTEM -> systemDark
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
            (if (isDark) 0xFF10131A.toInt() else 0xFFF7F8FA.toInt()).toDrawable()
        )
    }

    override fun onDestroy() {
        lifecycle.removeObserver(sessionLifecycleObserver)
        super.onDestroy()
        if (::appContainer.isInitialized) {
            appContainer.voiceController.release()
        }
    }

    companion object {
        @VisibleForTesting
        internal var containerFactory: (Context) -> AppContainer = { AppContainer.sharedInstance(it) }
    }
}
