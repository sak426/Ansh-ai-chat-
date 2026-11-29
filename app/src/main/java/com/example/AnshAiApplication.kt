package com.example

import android.app.Application
import android.content.Context
import android.util.Log
import com.google.firebase.Firebase
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestore

/**
 * Custom Application class that safely initializes Firebase during process startup
 * and records any initialization error so MainActivity can display diagnostics
 * instead of crashing on launch.
 */
class AnshAiApplication : Application() {

    override fun onCreate() {
        super.onCreate()
        startupError = initializeStartupServices(this).exceptionOrNull()?.let { formatError(it) }
    }

    companion object {
        private const val TAG = "AnshAiApplication"

        @Volatile
        var startupError: String? = null
            private set

        fun verifyStartup(context: Context): Result<FirebaseAuth> {
            val result = initializeStartupServices(context.applicationContext)
            startupError = result.exceptionOrNull()?.let { formatError(it) }
            return result
        }

        private fun initializeStartupServices(appContext: Context): Result<FirebaseAuth> {
            return try {
                // 1. Ensure FirebaseApp is initialized
                if (FirebaseApp.getApps(appContext).isEmpty()) {
                    val initialized = FirebaseApp.initializeApp(appContext)
                    if (initialized == null && FirebaseApp.getApps(appContext).isEmpty()) {
                        val googleAppIdRes = appContext.resources.getIdentifier(
                            "google_app_id",
                            "string",
                            appContext.packageName
                        )
                        val detail = if (googleAppIdRes == 0) {
                            "Firebase config resource 'google_app_id' is missing from this APK. " +
                                "Ensure app/google-services.json is committed and processed by the " +
                                "com.google.gms.google-services plugin during the build."
                        } else {
                            "FirebaseApp.initializeApp() returned null. Verify app/google-services.json " +
                                "matches applicationId '${appContext.packageName}'."
                        }
                        Log.e(TAG, detail)
                        return Result.failure(IllegalStateException(detail))
                    }
                }

                // 2. Verify Firebase Auth is accessible
                val auth = Firebase.auth

                // 3. Verify Firestore database configuration is accessible
                val databaseId = runCatching {
                    appContext.getString(R.string.firestore_database_id)
                }.getOrElse { error ->
                    throw IllegalStateException(
                        "Missing firestore_database_id resource in firebase_applet_config.xml",
                        error
                    )
                }
                if (databaseId.isBlank()) {
                    FirebaseFirestore.getInstance()
                } else {
                    FirebaseFirestore.getInstance(databaseId)
                }

                Result.success(auth)
            } catch (t: Throwable) {
                Log.e(TAG, "Startup initialization failed", t)
                Result.failure(t)
            }
        }

        fun formatError(t: Throwable): String {
            val primary = "${t.javaClass.simpleName}: ${t.message ?: "Unknown startup error"}"
            val cause = t.cause
            return if (cause != null && cause !== t) {
                "$primary\n\nCaused by ${cause.javaClass.simpleName}: ${cause.message ?: cause.toString()}"
            } else {
                primary
            }
        }
    }
}
