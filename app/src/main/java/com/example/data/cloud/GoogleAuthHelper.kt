package com.example.data.cloud

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.util.Log
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.NoCredentialException
import com.example.R
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential.Companion.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.auth.auth
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext

/**
 * Jetpack Credential Manager helper for Salza Stone ERP.
 *
 * Implements:
 * - Non-blocking silent returning-user sign-in via GetGoogleIdOption (preserves offline Room access)
 * - Explicit interactive Google Sign-In via GetSignInWithGoogleOption
 * - Separate cancellation handling and clean Firebase + CredentialManager sign-out
 */
object GoogleAuthHelper {
    private const val TAG = "GoogleAuthHelper"

    sealed interface AuthOutcome {
        data class SignedIn(val uid: String, val email: String?) : AuthOutcome
        data object Cancelled : AuthOutcome
        data object NoSavedSession : AuthOutcome
        data class Failed(val message: String) : AuthOutcome
    }

    private fun resolveWebClientId(context: Context): String? {
        return runCatching {
            context.getString(R.string.default_web_client_id).trim()
        }.getOrNull()?.takeIf { it.isNotBlank() }
    }

    private fun findActivity(context: Context): Activity? {
        return generateSequence(context) { (it as? ContextWrapper)?.baseContext }
            .filterIsInstance<Activity>()
            .firstOrNull()
    }

    suspend fun attemptSilentSignIn(
        context: Context,
        credentialManager: CredentialManager = CredentialManager.create(context)
    ): AuthOutcome {
        val currentUser = runCatching { Firebase.auth.currentUser }.getOrNull()
        if (currentUser != null) {
            return AuthOutcome.SignedIn(currentUser.uid, currentUser.email)
        }

        val clientId = resolveWebClientId(context)
            ?: return AuthOutcome.NoSavedSession

        return try {
            val googleIdOption = GetGoogleIdOption.Builder()
                .setFilterByAuthorizedAccounts(true)
                .setServerClientId(clientId)
                .setAutoSelectEnabled(true)
                .build()
            val request = GetCredentialRequest.Builder()
                .addCredentialOption(googleIdOption)
                .build()
            val targetContext = findActivity(context) ?: context
            val result = credentialManager.getCredential(targetContext, request)
            handleCredential(result.credential)
        } catch (e: NoCredentialException) {
            Log.d(TAG, "No cached Google credential available; continuing in offline Room mode.")
            AuthOutcome.NoSavedSession
        } catch (e: GetCredentialCancellationException) {
            Log.d(TAG, "Silent Google Sign-In dismissed; continuing in offline Room mode.")
            AuthOutcome.Cancelled
        } catch (e: Exception) {
            Log.w(TAG, "Silent Google Sign-In unavailable: ${e.message}")
            AuthOutcome.NoSavedSession
        }
    }

    suspend fun signInInteractively(
        context: Context,
        credentialManager: CredentialManager = CredentialManager.create(context)
    ): AuthOutcome {
        val clientId = resolveWebClientId(context)
            ?: return AuthOutcome.Failed("Google Sign-In configuration (default_web_client_id) is missing.")

        return try {
            val signInOption = GetSignInWithGoogleOption.Builder(serverClientId = clientId)
                .build()
            val request = GetCredentialRequest.Builder()
                .addCredentialOption(signInOption)
                .build()
            val targetContext = findActivity(context) ?: context
            val result = credentialManager.getCredential(targetContext, request)
            handleCredential(result.credential)
        } catch (e: GetCredentialCancellationException) {
            Log.w(TAG, "Google Sign-In flow cancelled or dismissed: ${e.message}", e)
            AuthOutcome.Cancelled
        } catch (e: Exception) {
            Log.e(TAG, "Google Sign-In failed", e)
            AuthOutcome.Failed(e.localizedMessage ?: "Google Sign-In failed.")
        }
    }

    private suspend fun handleCredential(credential: androidx.credentials.Credential): AuthOutcome {
        if (credential is CustomCredential && credential.type == TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
            val googleIdTokenCredential = GoogleIdTokenCredential.createFrom(credential.data)
            val firebaseCred = GoogleAuthProvider.getCredential(googleIdTokenCredential.idToken, null)
            val authResult = Firebase.auth.signInWithCredential(firebaseCred).await()
            val user = authResult.user
            return if (user != null) {
                AuthOutcome.SignedIn(user.uid, user.email)
            } else {
                AuthOutcome.Failed("Firebase user missing after Google Sign-In.")
            }
        }
        return AuthOutcome.Failed("Unexpected credential type returned.")
    }

    suspend fun signOut(
        credentialManager: CredentialManager,
        firebaseAuth: FirebaseAuth? = null
    ) {
        withContext(NonCancellable) {
            try {
                credentialManager.clearCredentialState(ClearCredentialStateRequest())
            } catch (e: Exception) {
                Log.w(TAG, "Failed to clear credential state: ${e.message}")
            } finally {
                runCatching { (firebaseAuth ?: Firebase.auth).signOut() }
            }
        }
    }
}
