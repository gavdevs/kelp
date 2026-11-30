package com.loosewire.kelp.server

import android.content.ComponentName
import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.emptyPreferences
import com.loosewire.kelp.protocol.AlbumRequest
import com.loosewire.kelp.protocol.ArtistRequest
import com.loosewire.kelp.protocol.AuthState
import com.loosewire.kelp.protocol.ArtistReleasesRequest
import com.loosewire.kelp.protocol.ArtistTracksRequest
import com.loosewire.kelp.protocol.CollectionRequest
import com.loosewire.kelp.protocol.Feedback
import com.loosewire.kelp.protocol.PlaylistRequest
import com.loosewire.kelp.protocol.PlayerCommand
import com.loosewire.kelp.protocol.PlayerCommandRequest
import com.loosewire.kelp.protocol.SetTrackFeedbackRequest
import com.loosewire.kelp.protocol.StartPlaybackRequest
import com.loosewire.kelp.protocol.SearchRequest
import com.loosewire.kelp.protocol.SearchPageRequest
import com.loosewire.kelp.protocol.ServerActivity
import com.loosewire.kelp.protocol.TrackSummary
import com.loosewire.kelp.protocol.KelpError
import com.loosewire.kelp.protocol.KelpErrorCategory
import com.loosewire.kelp.protocol.KelpRemoteMethod
import com.thelightphone.sdk.SealedLightContext
import com.thelightphone.sdk.audio.LightAudioQueueSessions
import com.thelightphone.sdk.shared.LightResult
import java.io.IOException
import java.util.logging.Level
import java.util.logging.Logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.SerializationException

object KelpServiceMethods {
    private val logger = Logger.getLogger(KelpServiceMethods::class.java.name)
    private var loginActivityComponent = "com.loosewire.kelp/.server.LoginActivity"
    private lateinit var applicationContext: Context
    private val catalogLock = Any()
    private val playerLock = Any()
    @Volatile
    private var catalog: Catalog? = null
    @Volatile
    private var playerController: KelpPlayerController? = null
    private val continuousPlaybackKey = booleanPreferencesKey("playback_continuous")
    private val carPreferences by lazy { SealedLightContext(applicationContext).dataStore }
    private val carLibrary by lazy {
        KelpCarLibrary(
            currentCatalog = ::carCatalog,
            startPlayback = { catalog, request ->
                KelpPlayerController.requireBinderThread()
                synchronized(playerLock) {
                    if (carCatalog() !== catalog) {
                        false
                    } else {
                        val controller = currentPlayer()
                        if (controller == null) false else {
                            controller.start(request)
                            true
                        }
                    }
                }
            },
            continuousPlayback = {
                carPreferences.data.catch { error ->
                    if (error is IOException) emit(emptyPreferences()) else throw error
                }.first()[continuousPlaybackKey] ?: true
            },
        )
    }

    @Synchronized
    fun initialize(context: Context) {
        if (::applicationContext.isInitialized) return
        applicationContext = context.applicationContext
        RecentTracksStore.initialize(applicationContext)
        KelpPlayerController.initialize(
            applicationContext,
            continuousLoader = { track -> currentCatalog()?.similarTracks(track).orEmpty() },
            artworkLoader = { track -> currentCatalog()?.artworkUri(CatalogArtworkKind.Track, track.id) },
        )
        loginActivityComponent = ComponentName(
            context.applicationContext,
            LoginActivity::class.java,
        ).flattenToString()
    }

    fun initializeCatalog(catalog: Catalog?) {
        synchronized(catalogLock) {
            this.catalog = catalog
        }
    }

    internal fun configureCarLibrary() {
        LightAudioQueueSessions.configureLibrary(carLibrary)
    }

    private fun carCatalog(): Catalog? =
        if (KelpRuntime.currentAuthSnapshot().state == AuthState.Authenticated) currentCatalog() else null

    internal fun invalidateCatalog() {
        synchronized(catalogLock) { catalog = null }
    }

    fun dispatch(methodId: String, payload: String?): LightResult<String> = try {
        when (methodId) {
            KelpRemoteMethod.GetAuthSnapshot.id -> LightResult.Success(
                KelpRemoteMethod.GetAuthSnapshot.encodeResponse(
                    KelpRuntime.currentAuthSnapshot(),
                ),
            )

            KelpRemoteMethod.GetLoginActivity.id -> LightResult.Success(
                KelpRemoteMethod.GetLoginActivity.encodeResponse(
                    ServerActivity(loginActivityComponent),
                ),
            )

            KelpRemoteMethod.Logout.id -> {
                KelpPlayerController.requireBinderThread()
                synchronized(playerLock) {
                    playerController?.release()
                    runBlocking { KelpRuntime.logout() }
                    playerController = null
                    synchronized(catalogLock) { catalog = null }
                }
                LightResult.Success(
                    KelpRemoteMethod.Logout.encodeResponse(KelpRuntime.currentAuthSnapshot()),
                )
            }

            KelpRemoteMethod.GetCollection.id -> {
                val request = KelpRemoteMethod.GetCollection.decodeRequest(payload ?: "{}")
                handleCatalog(
                    operation = { it.collection(request.cursor) },
                    encode = KelpRemoteMethod.GetCollection::encodeResponse,
                )
            }

            KelpRemoteMethod.GetArtists.id -> {
                val request = KelpRemoteMethod.GetArtists.decodeRequest(payload ?: "{}")
                handleCatalog(
                    operation = { it.artists(request.cursor) },
                    encode = KelpRemoteMethod.GetArtists::encodeResponse,
                )
            }

            KelpRemoteMethod.GetTracks.id -> {
                val request = KelpRemoteMethod.GetTracks.decodeRequest(payload ?: "{}")
                handleCatalog(
                    operation = { it.tracks(request.cursor) },
                    encode = KelpRemoteMethod.GetTracks::encodeResponse,
                )
            }

            KelpRemoteMethod.GetHome.id -> handleCatalog(
                operation = Catalog::home,
                encode = KelpRemoteMethod.GetHome::encodeResponse,
            )

            KelpRemoteMethod.Search.id -> {
                val request = KelpRemoteMethod.Search.decodeRequest(payload ?: "{}")
                if (request.query.isBlank()) {
                    failure(
                        KelpErrorCategory.Protocol,
                        "Enter something to search for.",
                        LightResult.ErrorCode.InvalidParameters,
                    )
                } else {
                    handleSearch(request)
                }
            }

            KelpRemoteMethod.SearchPage.id -> {
                val request = KelpRemoteMethod.SearchPage.decodeRequest(payload ?: "{}")
                if (request.query.isBlank()) {
                    failure(
                        KelpErrorCategory.Protocol,
                        "Enter something to search for.",
                        LightResult.ErrorCode.InvalidParameters,
                    )
                } else {
                    handleSearchPage(request)
                }
            }

            KelpRemoteMethod.GetArtistDetail.id -> {
                val request = KelpRemoteMethod.GetArtistDetail.decodeRequest(payload ?: "{}")
                handleArtistDetail(request)
            }

            KelpRemoteMethod.GetArtistReleases.id -> {
                val request = KelpRemoteMethod.GetArtistReleases.decodeRequest(payload ?: "{}")
                handleArtistReleases(request)
            }

            KelpRemoteMethod.GetArtistTracks.id -> {
                val request = KelpRemoteMethod.GetArtistTracks.decodeRequest(payload ?: "{}")
                handleArtistTracks(request)
            }

            KelpRemoteMethod.GetAlbumDetail.id -> {
                val request = KelpRemoteMethod.GetAlbumDetail.decodeRequest(payload ?: "{}")
                handleAlbumDetail(request)
            }

            KelpRemoteMethod.GetPlaylistDetail.id -> {
                val request = KelpRemoteMethod.GetPlaylistDetail.decodeRequest(payload ?: "{}")
                handlePlaylistDetail(request)
            }

            KelpRemoteMethod.GetPlayback.id -> handleGetPlayback()

            KelpRemoteMethod.StartPlayback.id -> {
                val request = KelpRemoteMethod.StartPlayback.decodeRequest(payload ?: "{}")
                handleStartPlayback(request)
            }

            KelpRemoteMethod.ControlPlayback.id -> {
                val request = KelpRemoteMethod.ControlPlayback.decodeRequest(payload ?: "{}")
                handlePlayerCommand(request)
            }

            KelpRemoteMethod.SetTrackFeedback.id -> {
                val request = KelpRemoteMethod.SetTrackFeedback.decodeRequest(payload ?: "{}")
                handleSetTrackFeedback(request)
            }

            else -> failure(
                KelpErrorCategory.Protocol,
                "Kelp does not support this server request.",
                LightResult.ErrorCode.InvalidParameters,
            )
        }
    } catch (error: SerializationException) {
        logger.warning(
            "Invalid Kelp RPC payload for method $methodId: ${error.javaClass.simpleName}",
        )
        failure(
            KelpErrorCategory.Protocol,
            "Kelp received an invalid request.",
            LightResult.ErrorCode.InvalidParameters,
        )
    } catch (error: Exception) {
        logger.severe("Kelp RPC failed for method $methodId: ${error.javaClass.simpleName}")
        failure(KelpErrorCategory.Unavailable, "The Kelp server could not complete the request.")
    }

    private fun handleSearch(request: SearchRequest): LightResult<String> = handleCatalog(
        operation = { it.search(request.query.trim()) },
        encode = KelpRemoteMethod.Search::encodeResponse,
    )

    private fun handleSearchPage(request: SearchPageRequest): LightResult<String> = handleCatalog(
        operation = { it.searchPage(request.query.trim(), request.section, request.cursor) },
        encode = KelpRemoteMethod.SearchPage::encodeResponse,
    )

    private fun handleArtistDetail(request: ArtistRequest): LightResult<String> = handleCatalog(
        operation = { it.artistDetail(request.artist) },
        encode = KelpRemoteMethod.GetArtistDetail::encodeResponse,
    )

    private fun handleArtistReleases(request: ArtistReleasesRequest): LightResult<String> = handleCatalog(
        operation = { it.artistReleases(request.artist, request.section, request.cursor) },
        encode = KelpRemoteMethod.GetArtistReleases::encodeResponse,
    )

    private fun handleArtistTracks(request: ArtistTracksRequest): LightResult<String> = handleCatalog(
        operation = { it.artistTracks(request.artist, request.cursor) },
        encode = KelpRemoteMethod.GetArtistTracks::encodeResponse,
    )

    private fun handleAlbumDetail(request: AlbumRequest): LightResult<String> = handleCatalog(
        operation = { it.albumDetail(request.album) },
        encode = KelpRemoteMethod.GetAlbumDetail::encodeResponse,
    )

    private fun handlePlaylistDetail(request: PlaylistRequest): LightResult<String> = handleCatalog(
        operation = { it.playlistDetail(request.playlist) },
        encode = KelpRemoteMethod.GetPlaylistDetail::encodeResponse,
    )

    private fun handleStartPlayback(request: StartPlaybackRequest): LightResult<String> =
        withPlayer { controller ->
            if (request.tracks.isEmpty() || request.startIndex !in request.tracks.indices) {
                failure(
                    KelpErrorCategory.Protocol,
                    "Choose a valid song to start playback.",
                    LightResult.ErrorCode.InvalidParameters,
                )
            } else {
                LightResult.Success(
                    KelpRemoteMethod.StartPlayback.encodeResponse(controller.start(request)),
                )
            }
        }

    /**
     * Playback polling also answers "is this track liked or blocked?". The
     * targeted reads are awaited (not cache-only) and bounded by the catalog
     * timeout; the player lock is not held while they run.
     */
    private fun handleGetPlayback(): LightResult<String> {
        KelpPlayerController.requireBinderThread()
        val track = synchronized(playerLock) { currentPlayer()?.currentTrack() }
        if (track != null && FeedbackAccess.isSignedIn()) {
            hydrateFeedback(track)
        }
        return synchronized(playerLock) {
            val controller = currentPlayer() ?: return failure(
                KelpErrorCategory.Unavailable,
                "The TIDAL player is not available yet.",
            )
            LightResult.Success(
                KelpRemoteMethod.GetPlayback.encodeResponse(controller.snapshot()),
            )
        }
    }

    private fun hydrateFeedback(track: TrackSummary) {
        val cat = currentCatalog() ?: return
        try {
            runBlocking {
                withTimeout(collectionTimeoutMillis) {
                    cat.hydrateFeedback(track)
                }
            }
        } catch (_: TimeoutCancellationException) {
            // Polling still returns the confirmed cache; another poll can retry.
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            // Feedback enrichment is best effort and never fails playback polling.
        }
    }

    private fun handlePlayerCommand(request: PlayerCommandRequest): LightResult<String> =
        withPlayer { controller ->
            val snapshot = runBlocking {
                withTimeout(collectionTimeoutMillis) {
                    controller.control(request.command, request.positionMs)
                }
            }
            LightResult.Success(KelpRemoteMethod.ControlPlayback.encodeResponse(snapshot))
        }

    /**
     * Feedback writes share the sign-out lock, so a late write cannot repopulate
     * state after the credentials have been cleared.
     */
    private fun handleSetTrackFeedback(request: SetTrackFeedbackRequest): LightResult<String> {
        KelpPlayerController.requireBinderThread()
        return synchronized(playerLock) {
            val controller = currentPlayer()
            controller?.let { player ->
                runCatching { player.currentTrack() }.getOrNull()
                    ?.let(TrackFeedback::rememberTrack)
            }
            val result = handleCatalog(
                operation = { it.setTrackFeedback(request.trackId, request.feedback, request.on) },
                encode = KelpRemoteMethod.SetTrackFeedback::encodeResponse,
            )
            val currentTrackId = runCatching { controller?.currentTrack()?.id }.getOrNull()
            if (result is LightResult.Success && controller != null &&
                shouldAdvanceAfterDislike(
                    feedback = request.feedback,
                    on = request.on,
                    requestedTrackId = request.trackId,
                    currentTrackId = currentTrackId,
                )
            ) {
                // A block was saved; skipping is best effort and must not turn a
                // successful TIDAL write into a failed feedback response.
                val activeController = controller
                runCatching {
                    runBlocking {
                        withTimeout(collectionTimeoutMillis) {
                            activeController.control(PlayerCommand.Next, positionMs = null)
                        }
                    }
                }
            }
            result
        }
    }

    internal fun shouldAdvanceAfterDislike(
        feedback: Feedback,
        on: Boolean,
        requestedTrackId: String,
        currentTrackId: String?,
    ): Boolean = feedback == Feedback.DISLIKE &&
        on &&
        requestedTrackId == currentTrackId

    private fun withPlayer(
        block: (KelpPlayerController) -> LightResult<String>,
    ): LightResult<String> {
        KelpPlayerController.requireBinderThread()
        return synchronized(playerLock) {
            val controller = currentPlayer() ?: return failure(
                KelpErrorCategory.Unavailable,
                "The TIDAL player is not available yet.",
            )
            try {
                block(controller)
            } catch (_: TimeoutCancellationException) {
                failure(KelpErrorCategory.Timeout, "The player took too long to respond. Please retry.")
            } catch (error: TidalCatalogException) {
                failure(error.category, error.safeMessage)
            } catch (error: Exception) {
                logger.warning("TIDAL player request failed: ${error.javaClass.simpleName}")
                failure(KelpErrorCategory.Unavailable, "The TIDAL player could not complete that action.")
            }
        }
    }

    private fun <T> handleCatalog(
        operation: suspend (Catalog) -> T,
        encode: (T) -> String,
    ): LightResult<String> {
        val cat = currentCatalog() ?: return failure(
            KelpErrorCategory.Unavailable,
            "The TIDAL catalog is not available yet.",
        )
        return try {
            val result = runBlocking {
                withTimeout(collectionTimeoutMillis) {
                    operation(cat)
                }
            }
            LightResult.Success(encode(result))
        } catch (_: TimeoutCancellationException) {
            logger.log(Level.WARNING, "TIDAL catalog request timed out")
            failure(KelpErrorCategory.Timeout, "Loading from TIDAL timed out. Please retry.")
        } catch (error: TidalCatalogException) {
            if (error.category == KelpErrorCategory.Authentication) {
                KelpRuntime.authenticationFailed()
            }
            logger.warning(
                "TIDAL catalog request failed: category=${error.category}, status=${error.statusCode ?: "none"}",
            )
            val lightCode = if (
                error.category == KelpErrorCategory.Authentication ||
                error.category == KelpErrorCategory.Permission
            ) {
                LightResult.ErrorCode.NoPermission
            } else {
                LightResult.ErrorCode.Unknown
            }
            failure(error.category, error.safeMessage, lightCode)
        } catch (error: SerializationException) {
            logger.warning(
                "TIDAL catalog response could not be decoded: ${error.javaClass.simpleName}",
            )
            failure(
                KelpErrorCategory.Protocol,
                "TIDAL returned an incompatible catalog response. Please retry.",
            )
        } catch (_: IOException) {
            logger.log(Level.WARNING, "TIDAL catalog network request failed")
            failure(KelpErrorCategory.Network, "Could not reach TIDAL. Check your connection and retry.")
        }
    }

    private fun currentCatalog(): Catalog? {
        catalog?.let { return it }
        val provider = KelpRuntime.tidalAuth()?.credentialsProvider ?: return null
        return synchronized(catalogLock) {
            catalog ?: TidalCatalog(provider).also { catalog = it }
        }
    }

    private fun currentPlayer(): KelpPlayerController? {
        playerController?.let { return it }
        if (!::applicationContext.isInitialized) return null
        return KelpPlayerController(applicationContext).also { playerController = it }
    }

    private fun failure(
        category: KelpErrorCategory,
        message: String,
        code: LightResult.ErrorCode = LightResult.ErrorCode.Unknown,
    ): LightResult.Error = LightResult.Error(code, KelpError(category, message).encode())

    internal var collectionTimeoutMillis = 10_000L
        private set

    internal fun setCollectionTimeoutForTests(timeoutMillis: Long) {
        collectionTimeoutMillis = timeoutMillis
    }
}
