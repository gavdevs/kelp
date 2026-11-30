package com.loosewire.kelp.server

import android.content.Context
import android.net.Uri
import android.webkit.CookieManager
import com.loosewire.kelp.protocol.AuthSnapshot
import com.loosewire.kelp.protocol.AuthState
import com.loosewire.kelp.protocol.FeedbackPermissions
import com.tidal.sdk.auth.TidalAuth
import com.tidal.sdk.auth.model.AuthConfig
import com.tidal.sdk.auth.model.AuthResult
import com.tidal.sdk.auth.model.LoginConfig
import com.tidal.sdk.auth.model.QueryParameter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

object KelpRuntime {
    private val snapshotLock = Any()
    private var authSnapshot = AuthSnapshot(AuthState.MissingConfiguration)
    @Volatile
    private var tidalAuth: TidalAuth? = null
    @Volatile
    private var streamingAuthInstance: TidalStreamingAuth? = null

    fun initialize(context: Context) {
        if (streamingAuthInstance == null) {
            streamingAuthInstance = TidalStreamingAuth(context)
        }
        if (tidalAuth != null) return
        if (BuildConfig.CLIENT_ID.isBlank() || BuildConfig.REDIRECT_URI.isBlank()) {
            update(AuthState.MissingConfiguration)
            return
        }

        runCatching {
            TidalAuth.getInstance(
                AuthConfig(
                    clientId = BuildConfig.CLIENT_ID,
                    clientSecret = null,
                    scopes = BuildConfig.CLIENT_SCOPES
                        .split(Regex("[,\\s]+"))
                        .filter(String::isNotBlank)
                        .toSet(),
                    credentialsKey = CREDENTIALS_KEY,
                    enableCertificatePinning = true,
                ),
                context.applicationContext,
            )
        }.onSuccess { instance ->
            tidalAuth = instance
            val loggedIn = instance.credentialsProvider.isUserLoggedIn()
            if (loggedIn) FeedbackAccess.onSignedIn() else FeedbackAccess.onSignedOut()
            update(if (loggedIn) AuthState.Authenticated else AuthState.Unauthenticated)
        }.onFailure { error ->
            updateError(error.userMessage("Could not initialize TIDAL"))
        }
    }

    /**
     * Report Authenticated only when BOTH sessions exist. If the developer-app
     * (catalog) login succeeded but the first-party (playback) sign-in was
     * interrupted, drop back to Unauthenticated so the SIGN IN row reappears;
     * the chained login then skips straight to the playback step.
     */
    fun currentAuthSnapshot(): AuthSnapshot {
        val snapshot = synchronized(snapshotLock) {
            if (authSnapshot.state == AuthState.Authenticated &&
                streamingAuthInstance?.isAuthorized() != true
            ) {
                authSnapshot.copy(state = AuthState.Unauthenticated)
            } else {
                authSnapshot
            }
        }
        val permissions = if (snapshot.state == AuthState.Authenticated) {
            val provider = tidalAuth?.credentialsProvider
            if (provider == null) {
                FeedbackPermissions()
            } else {
                // Credentials expose granted scopes without exposing the token itself.
                // A short timeout keeps the binder responsive if the token store stalls.
                runBlocking {
                    withTimeoutOrNull(FeedbackPermissionLoadTimeoutMillis) {
                        FeedbackAccess.loadGranted(provider)
                    }
                }
                FeedbackAccess.permissions()
            }
        } else {
            FeedbackPermissions()
        }
        return snapshot.copy(feedbackPermissions = permissions)
    }

    fun tidalAuth(): TidalAuth? = tidalAuth

    fun authenticationFailed() {
        FeedbackAccess.onSignedOut()
        TrackFeedback.onSignOut()
        KelpServiceMethods.invalidateCatalog()
        update(AuthState.Unauthenticated)
    }

    fun loginUri(): Uri? {
        val auth = tidalAuth?.auth ?: return null
        return runCatching {
            auth.initializeLogin(
                BuildConfig.REDIRECT_URI,
                LoginConfig(
                    customParams = setOf(QueryParameter(key = "appMode", value = "android")),
                ),
            )
        }.onFailure { error ->
            updateError(error.userMessage("Could not start sign in"))
        }.getOrNull()
    }

    suspend fun finalizeLogin(redirectUri: Uri): Boolean {
        val auth = tidalAuth?.auth ?: run {
            update(AuthState.MissingConfiguration)
            return false
        }
        if (redirectUri.encodedQuery == null) {
            updateError("TIDAL returned an invalid sign-in response")
            return false
        }

        update(AuthState.Authenticating)
        return runCatching { auth.finalizeLogin(redirectUri.toString()) }
            .fold(
                onSuccess = { result ->
                    if (result is AuthResult.Success) {
                        FeedbackAccess.onSignedIn()
                        update(AuthState.Authenticated)
                        true
                    } else {
                        val message = (result as AuthResult.Failure).message?.toString()
                        updateError(message ?: "TIDAL sign in failed")
                        false
                    }
                },
                onFailure = { error ->
                    updateError(error.userMessage("TIDAL sign in failed"))
                    false
                },
            )
    }

    fun isRedirectUri(uri: Uri): Boolean {
        val expected = Uri.parse(BuildConfig.REDIRECT_URI)
        return uri.scheme.equals(expected.scheme, ignoreCase = true) &&
            uri.authority.equals(expected.authority, ignoreCase = true) &&
            uri.path == expected.path
    }

    // --- first-party streaming sign-in --------------------------------------------
    //
    // Full-length streams need a first-party token (see TidalStreamingAuth);
    // the developer-app login above stays in place for the catalog API. The
    // login screen chains both: WebView cookies carry the TIDAL session, so
    // step two normally confirms without re-entering credentials.

    fun developerLoggedIn(): Boolean =
        tidalAuth?.credentialsProvider?.isUserLoggedIn() == true

    fun streamingAuth(): TidalStreamingAuth? = streamingAuthInstance

    fun streamingNeedsLogin(): Boolean = streamingAuthInstance?.isAuthorized() != true

    fun streamingLoginUri(): Uri? = runCatching {
        streamingAuthInstance?.buildAuthorizeUri()
    }.onFailure { error ->
        updateError(error.userMessage("Could not start playback sign in"))
    }.getOrNull()

    fun isStreamingRedirectUri(uri: Uri): Boolean =
        streamingAuthInstance?.isRedirectUri(uri) == true

    suspend fun finalizeStreamingLogin(redirectUri: Uri): Boolean {
        val auth = streamingAuthInstance ?: run {
            update(AuthState.MissingConfiguration)
            return false
        }
        update(AuthState.Authenticating)
        return withContext(Dispatchers.IO) {
            runCatching { auth.finalizeLogin(redirectUri) }.fold(
                onSuccess = {
                    FeedbackAccess.onSignedIn()
                    update(AuthState.Authenticated)
                    true
                },
                onFailure = { error ->
                    updateError(error.userMessage("TIDAL playback sign in failed"))
                    false
                },
            )
        }
    }

    /**
     * Sign out of both TIDAL sessions: developer-app credentials (auth3
     * keyset) and the first-party playback tokens, plus the shared WebView
     * cookies so the next login starts with a clean slate.
     */
    suspend fun logout() {
        FeedbackAccess.onSignedOut()
        TrackFeedback.onSignOut()
        KelpServiceMethods.invalidateCatalog()
        streamingAuthInstance?.clearAll()
        withContext(Dispatchers.IO) {
            runCatching { tidalAuth?.auth?.logout() }
        }
        runCatching {
            CookieManager.getInstance().apply {
                removeAllCookies(null)
                flush()
            }
        }
        update(AuthState.Unauthenticated)
    }

    private fun update(state: AuthState) {
        synchronized(snapshotLock) {
            authSnapshot = AuthSnapshot(state)
        }
    }

    private fun updateError(message: String) {
        synchronized(snapshotLock) {
            authSnapshot = AuthSnapshot(AuthState.Error, message)
        }
    }

    private fun Throwable.userMessage(fallback: String): String =
        message?.takeIf(String::isNotBlank) ?: fallback

    private const val CREDENTIALS_KEY = "com.loosewire.kelp.credentials"
    private const val FeedbackPermissionLoadTimeoutMillis = 2_000L

    internal fun resetAuthStateForTests() {
        FeedbackAccess.onSignedOut()
        TrackFeedback.onSignOut()
        synchronized(snapshotLock) {
            authSnapshot = AuthSnapshot(AuthState.MissingConfiguration)
        }
    }
}
