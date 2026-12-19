package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.room.Room
import com.example.audio.AudioDecoder
import com.example.audio.AudioExporter
import com.example.audio.AudioPlayer
import com.example.audio.AudioRecorder
import com.example.data.AppDatabase
import com.example.data.PatchRepository
import com.example.data.ThemePreferences
import com.example.ui.SonoForgeApp
import com.example.ui.SonoForgeViewModel
import com.example.ui.theme.SonoForgeTheme
import com.example.ui.theme.ThemeMode
import com.squareup.moshi.Moshi

class MainActivity : ComponentActivity() {

    private val database by lazy {
        Room.databaseBuilder(applicationContext, AppDatabase::class.java, "sonoforge.db")
            .fallbackToDestructiveMigration(dropAllTables = true)
            .build()
    }

    private val viewModel: SonoForgeViewModel by viewModels {
        val moshi = Moshi.Builder().build()
        SonoForgeViewModel.Factory(
            decoder = AudioDecoder(applicationContext),
            recorder = AudioRecorder(),
            player = AudioPlayer(),
            exporter = AudioExporter(applicationContext, moshi),
            repository = PatchRepository(database.patchDao(), moshi),
            themePrefs = ThemePreferences(applicationContext),
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val themeMode by viewModel.themeMode.collectAsStateWithLifecycle()
            val darkTheme = when (themeMode) {
                ThemeMode.LIGHT -> false
                ThemeMode.DARK -> true
                ThemeMode.AUTO -> isSystemInDarkTheme()
            }

            LaunchedEffect(darkTheme) {
                val style = if (darkTheme) {
                    SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                } else {
                    SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
                }
                enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
            }

            SonoForgeTheme(darkTheme = darkTheme) {
                SonoForgeApp(viewModel = viewModel)
            }
        }
    }

    override fun onStop() {
        super.onStop()
        viewModel.stopAllPlayback()
    }
}
