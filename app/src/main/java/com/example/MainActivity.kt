package com.example

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import android.util.Log
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.CachedBranding
import com.example.data.PreferencesRepository
import com.example.data.ThemeMode
import com.example.firebase.authStateFlow
import com.example.ui.screens.AuthScreen
import com.example.ui.screens.StudySparkApp
import com.example.ui.theme.StudySparkTheme
import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flowOf

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        runCatching { enableEdgeToEdge() }
            .onFailure { Log.w(TAG, "enableEdgeToEdge failed", it) }

        val prefsResult = runCatching { PreferencesRepository(applicationContext) }
        val preferencesRepository = prefsResult.getOrNull()
        val prefsInitError = prefsResult.exceptionOrNull()?.let {
            "Preferences initialization error:\n${AnshAiApplication.formatError(it)}"
        }

        setContent {
            var retryTrigger by remember { mutableIntStateOf(0) }

            val startupResult = remember(retryTrigger) {
                if (prefsInitError != null) {
                    Result.failure<FirebaseAuth>(IllegalStateException(prefsInitError))
                } else {
                    AnshAiApplication.verifyStartup(applicationContext)
                }
            }

            val themeFlow = remember(preferencesRepository) {
                preferencesRepository?.themeMode?.catch { emit(ThemeMode.DARK) }
                    ?: flowOf(ThemeMode.DARK)
            }
            val brandingFlow = remember(preferencesRepository) {
                preferencesRepository?.cachedBranding?.catch { emit(CachedBranding()) }
                    ?: flowOf(CachedBranding())
            }

            val themeMode by themeFlow.collectAsStateWithLifecycle(initialValue = ThemeMode.DARK)
            val cachedBranding by brandingFlow.collectAsStateWithLifecycle(initialValue = CachedBranding())

            val darkTheme = when (themeMode) {
                ThemeMode.SYSTEM -> isSystemInDarkTheme()
                ThemeMode.LIGHT -> false
                ThemeMode.DARK -> true
            }

            StudySparkTheme(darkTheme = darkTheme) {
                Surface(modifier = Modifier.fillMaxSize()) {
                    val startupError = startupResult.exceptionOrNull()
                    val firebaseAuth = startupResult.getOrNull()

                    if (startupError != null || firebaseAuth == null || preferencesRepository == null) {
                        val exactErrorMessage = startupError?.let { AnshAiApplication.formatError(it) }
                            ?: AnshAiApplication.startupError
                            ?: "Unknown startup initialization error."
                        StartupErrorScreen(
                            errorMessage = exactErrorMessage,
                            onRetry = { retryTrigger++ }
                        )
                    } else {
                        val authFlow = remember(firebaseAuth) {
                            firebaseAuth.authStateFlow().catch { error ->
                                Log.e(TAG, "Auth state stream error", error)
                                emit(null)
                            }
                        }
                        val initialUser = remember(firebaseAuth) {
                            runCatching { firebaseAuth.currentUser }.getOrNull()
                        }
                        val currentUser by authFlow.collectAsStateWithLifecycle(
                            initialValue = initialUser
                        )

                        val user = currentUser
                        if (user == null) {
                            AuthScreen(
                                cachedBranding = cachedBranding,
                                onAuthSuccess = { /* AuthStateListener drives navigation reactively */ }
                            )
                        } else {
                            // Key by uid so account switching cleanly disposes old Firestore listeners
                            key(user.uid) {
                                StudySparkApp(
                                    firebaseUser = user,
                                    preferencesRepository = preferencesRepository,
                                    themeMode = themeMode
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    companion object {
        private const val TAG = "MainActivity"
    }
}

@Composable
private fun StartupErrorScreen(
    errorMessage: String,
    onRetry: () -> Unit
) {
    val context = LocalContext.current
    Box(
        modifier = Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 520.dp)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.ErrorOutline,
                contentDescription = "Startup error",
                tint = MaterialTheme.colorScheme.error,
                modifier = Modifier.size(56.dp)
            )
            Text(
                text = "Startup Error",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onBackground
            )
            Text(
                text = "Ansh AI Chat could not finish starting up. Review the exact error below:",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.errorContainer
            ) {
                SelectionContainer {
                    Text(
                        text = errorMessage,
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.padding(16.dp)
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                OutlinedButton(
                    onClick = {
                        runCatching {
                            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            clipboard?.setPrimaryClip(ClipData.newPlainText("Startup Error", errorMessage))
                            Toast.makeText(context, "Error copied", Toast.LENGTH_SHORT).show()
                        }
                    },
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("startup_copy_error_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ContentCopy,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Copy Error")
                }
                Button(
                    onClick = onRetry,
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("startup_retry_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Retry")
                }
            }
        }
    }
}

