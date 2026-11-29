package xyz.cmplx.recall

import android.app.Activity
import android.util.Base64
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import org.json.JSONObject

/** A Google sign-in: the ID token the Worker checks, whose it is, and when it stops working. */
data class SignedIn(val idToken: String, val email: String, val expiresAt: Long)

/**
 * Sign in with Google through Credential Manager (Android's one API for passwords, passkeys and
 * federated sign-in). The token asked for is a Google ID token for the *Web* OAuth client, because
 * that's the audience the Worker accepts (src/worker/google.ts); the Android client in the same
 * Google Cloud project is what lets this app ask for it.
 *
 * An ID token lasts about an hour. When it runs out, [signIn] with silent = true gets a new one
 * without any UI for an account that has signed in before; only if that fails does the app show the
 * button again. Both need an Activity, which is why MainActivity runs them, not the ViewModel.
 */
object GoogleAuth {
    /** From local.properties (googleWebClientId), through BuildConfig; see build.gradle.kts. */
    val WEB_CLIENT_ID: String = BuildConfig.GOOGLE_WEB_CLIENT_ID

    /** Throws (GetCredentialException and friends) when the person cancels or no account fits. */
    suspend fun signIn(activity: Activity, silent: Boolean): SignedIn {
        val option = if (silent) {
            // Only accounts that have used this app before, and pick one without asking if there's one.
            GetGoogleIdOption.Builder()
                .setServerClientId(WEB_CLIENT_ID)
                .setFilterByAuthorizedAccounts(true)
                .setAutoSelectEnabled(true)
                .build()
        } else {
            // The "Sign in with Google" button flow: shows every Google account on the phone.
            GetSignInWithGoogleOption.Builder(WEB_CLIENT_ID).build()
        }
        val request = GetCredentialRequest.Builder().addCredentialOption(option).build()
        val credential = CredentialManager.create(activity).getCredential(activity, request).credential
        check(credential is CustomCredential && credential.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
            "Unexpected sign-in result: ${credential.type}"
        }
        val google = GoogleIdTokenCredential.createFrom(credential.data)
        return SignedIn(google.idToken, google.id.lowercase(), expiry(google.idToken))
    }

    /** The token's `exp` in epoch millis. The phone only reads it to know when to renew; the Worker verifies it. */
    fun expiry(idToken: String): Long {
        val payload = idToken.split(".").getOrNull(1) ?: return 0
        val json = String(Base64.decode(payload, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP))
        return JSONObject(json).optLong("exp") * 1000
    }
}
