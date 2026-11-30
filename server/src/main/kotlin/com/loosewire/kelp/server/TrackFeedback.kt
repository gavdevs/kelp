package com.loosewire.kelp.server

import com.loosewire.kelp.protocol.Feedback
import com.loosewire.kelp.protocol.FeedbackPermissions
import com.loosewire.kelp.protocol.FeedbackSnapshot
import com.loosewire.kelp.protocol.KelpErrorCategory
import com.loosewire.kelp.protocol.TrackSummary
import com.tidal.sdk.auth.CredentialsProvider
import kotlinx.coroutines.CancellationException

/**
 * TIDAL scope-derived feedback availability.
 *
 * The configured scopes are the first answer; credentials expose the scopes
 * TIDAL actually granted, and a 403 from an operation is the final authority.
 * Nothing here copies, stores, or logs a token.
 */
internal object FeedbackAccess {
    private val lock = Any()
    private var configuredScopes: Set<String> = buildConfiguredScopes()
    private var grantedScopes: Set<String>? = null
    private var grantedLoadAttempted = false
    private var signedIn = false
    private var generation = 0L
    private var deniedLikeReason: String? = null
    private var deniedDislikeReason: String? = null

    internal val likeScopes: Set<String> = setOf("collection.write", "w_usr")
    internal val dislikeScopes: Set<String> = setOf("w_usr", "recommendations.read")

    fun onSignedIn() {
        synchronized(lock) {
            generation += 1
            signedIn = true
            grantedScopes = null
            grantedLoadAttempted = false
            deniedLikeReason = null
            deniedDislikeReason = null
        }
    }

    fun onSignedOut() {
        synchronized(lock) {
            generation += 1
            signedIn = false
            grantedScopes = null
            grantedLoadAttempted = false
            deniedLikeReason = null
            deniedDislikeReason = null
        }
    }

    /** Load granted scopes once for the current session; failures fall back to configuration. */
    suspend fun loadGranted(credentialsProvider: CredentialsProvider) {
        val session = synchronized(lock) {
            if (!signedIn || grantedLoadAttempted) return
            grantedLoadAttempted = true
            generation
        }
        val result = try {
            credentialsProvider.getCredentials()
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            return
        }
        val credentials = result.successData ?: return
        synchronized(lock) {
            if (signedIn && generation == session) grantedScopes = credentials.grantedScopes
        }
    }

    fun permissions(): FeedbackPermissions {
        synchronized(lock) {
            if (!signedIn) return FeedbackPermissions()
            val scopes = grantedScopes ?: configuredScopes
            val missingLike = likeScopes - scopes
            val missingDislike = dislikeScopes - scopes
            return FeedbackPermissions(
                canLike = missingLike.isEmpty() && deniedLikeReason == null,
                canDislike = missingDislike.isEmpty() && deniedDislikeReason == null,
                likeReason = deniedLikeReason ?: if (missingLike.isNotEmpty()) {
                    "Liking needs TIDAL permission ${missingLike.sorted().joinToString()}"
                } else {
                    null
                },
                dislikeReason = deniedDislikeReason ?: if (missingDislike.isNotEmpty()) {
                    "Disliking needs TIDAL permission ${missingDislike.sorted().joinToString()}"
                } else {
                    null
                },
            )
        }
    }

    fun isSignedIn(): Boolean = synchronized(lock) { signedIn }

    fun denyLike(reason: String) {
        synchronized(lock) { deniedLikeReason = reason }
    }

    fun denyDislike(reason: String) {
        synchronized(lock) { deniedDislikeReason = reason }
    }

    internal fun forTests(
        scopes: Set<String>,
        signedIn: Boolean = true,
    ) {
        synchronized(lock) {
            configuredScopes = scopes
            grantedScopes = scopes
            grantedLoadAttempted = true
            this.signedIn = signedIn
            deniedLikeReason = null
            deniedDislikeReason = null
        }
    }

    internal fun resetForTests() {
        synchronized(lock) {
            configuredScopes = buildConfiguredScopes()
            grantedScopes = null
            grantedLoadAttempted = false
            signedIn = false
            deniedLikeReason = null
            deniedDislikeReason = null
        }
    }

    private fun buildConfiguredScopes(): Set<String> =
        BuildConfig.CLIENT_SCOPES
            .split(Regex("[,\\s]+"))
            .filter(String::isNotBlank)
            .toSet()
}

/**
 * Session-only feedback state. Confirmed sets answer the UI; the optimistic
 * overlay exists only while a write is in flight and is never returned as if
 * TIDAL had accepted it.
 */
internal class TrackFeedbackStore {
    private val lock = Any()
    private var generation = 0L
    private var stateVersion = 0L
    private val liked = mutableSetOf<String>()
    private val likedAbsent = mutableSetOf<String>()
    private var likedComplete = false
    private var savedChainStarted = false
    private var savedChainCursor: String? = null
    private val blocked = mutableSetOf<String>()
    private val blockedAbsent = mutableSetOf<String>()
    private var blockedComplete = false
    private var blockedLoading = false
    private val metadata = mutableMapOf<String, TrackSummary>()
    private val likedLookupsInFlight = mutableSetOf<String>()
    private val optimisticLiked = mutableMapOf<String, Boolean>()
    private val optimisticBlocked = mutableMapOf<String, Boolean>()

    fun rememberTrack(track: TrackSummary) {
        synchronized(lock) {
            if (FeedbackAccess.isSignedIn()) metadata[track.id] = track
        }
    }

    fun rememberTracks(tracks: List<TrackSummary>, readVersion: Long? = null) {
        if (tracks.isEmpty()) return
        synchronized(lock) {
            if (!FeedbackAccess.isSignedIn() ||
                (readVersion != null && readVersion != stateVersion)
            ) return
            for (track in tracks) metadata[track.id] = track
        }
    }

    fun readVersion(): Long = synchronized(lock) { stateVersion }

    /**
     * A saved-songs page proves its own ids are liked. Absence is only known
     * after a traversal that started at the first page and reached the end.
     */
    fun observeSavedTracks(
        ids: List<String>,
        requestCursor: String?,
        nextCursor: String?,
        hasMore: Boolean = nextCursor != null,
        readVersion: Long = this.readVersion(),
    ) {
        synchronized(lock) {
            // A saved-songs response that lands after sign-out or a confirmed write
            // must not repopulate or roll back the newer state.
            if (stateVersion != readVersion ||
                !FeedbackAccess.isSignedIn()
            ) {
                return
            }
            for (id in ids) {
                liked += id
                likedAbsent -= id
            }
            if (requestCursor == null) {
                savedChainStarted = true
                savedChainCursor = nextCursor
                if (!hasMore) likedComplete = true
            } else if (savedChainStarted && requestCursor == savedChainCursor) {
                savedChainCursor = nextCursor
                if (!hasMore) likedComplete = true
            }
        }
    }

    fun stateFor(trackId: String?): TrackFeedbackState {
        if (trackId == null || !FeedbackAccess.isSignedIn()) {
            return TrackFeedbackState(liked = null, disliked = null)
        }
        return synchronized(lock) {
            TrackFeedbackState(
                liked = when {
                    trackId in liked -> true
                    trackId in likedAbsent || likedComplete -> false
                    else -> null
                },
                disliked = when {
                    trackId in blocked -> true
                    trackId in blockedAbsent || blockedComplete -> false
                    else -> null
                },
            )
        }
    }

    /** Test-visible pending overlay; production snapshots never read this. */
    internal fun optimisticStateFor(trackId: String): TrackFeedbackState = synchronized(lock) {
        val confirmed = stateForLocked(trackId)
        TrackFeedbackState(
            liked = optimisticLiked[trackId] ?: confirmed.liked,
            disliked = optimisticBlocked[trackId] ?: confirmed.disliked,
        )
    }

    suspend fun set(
        api: FeedbackApi,
        trackId: String,
        feedback: Feedback,
        on: Boolean,
    ): FeedbackSnapshot {
        if (trackId.isBlank()) {
            throw TidalCatalogException(
                KelpErrorCategory.Protocol,
                "Kelp could not identify that song.",
            )
        }
        if (!FeedbackAccess.isSignedIn()) {
            throw TidalCatalogException(
                KelpErrorCategory.Authentication,
                "Please sign in to TIDAL again.",
            )
        }
        val startGeneration = synchronized(lock) { generation }
        val permissions = FeedbackAccess.permissions()
        if (feedback == Feedback.LIKE && !permissions.canLike) {
            throw TidalCatalogException(
                KelpErrorCategory.Permission,
                permissions.likeReason ?: "Liking songs is not available for this TIDAL account.",
            )
        }
        if (feedback == Feedback.DISLIKE && !permissions.canDislike) {
            throw TidalCatalogException(
                KelpErrorCategory.Permission,
                permissions.dislikeReason ?: "Disliking songs is not available for this TIDAL account.",
            )
        }

        when (feedback) {
            Feedback.LIKE -> {
                val info = synchronized(lock) { metadata[trackId] }
                if (info != null && synchronized(lock) { stateForLocked(trackId).liked == null } &&
                    canTargetLookup(info.title, info.artistName)
                ) {
                    resolveLikedState(api, info.id, info.title, info.artistName)
                }
            }
            Feedback.DISLIKE -> ensureBlockedHydrated(api)
        }

        if (!FeedbackAccess.isSignedIn() || synchronized(lock) { generation != startGeneration }) {
            throw TidalCatalogException(
                KelpErrorCategory.Authentication,
                "Your TIDAL session ended before the change was saved. Please sign in again.",
            )
        }
        synchronized(lock) {
            if (feedback == Feedback.LIKE) {
                optimisticLiked[trackId] = on
            } else {
                optimisticBlocked[trackId] = on
            }
        }

        try {
            when (feedback) {
                Feedback.LIKE -> if (on) {
                    api.addToCollection(trackId)
                } else {
                    api.removeFromCollection(trackId)
                }
                Feedback.DISLIKE -> if (on) {
                    api.addRecommendationBlock(trackId)
                } else {
                    api.removeRecommendationBlock(trackId)
                }
            }
        } catch (error: Throwable) {
            synchronized(lock) {
                if (feedback == Feedback.LIKE) {
                    optimisticLiked.remove(trackId)
                } else {
                    optimisticBlocked.remove(trackId)
                }
            }
            if (error is TidalCatalogException && error.statusCode == 403) {
                when (feedback) {
                    Feedback.LIKE -> FeedbackAccess.denyLike(
                        "Like is not permitted (collection.write / w_usr).",
                    )
                    Feedback.DISLIKE -> FeedbackAccess.denyDislike(
                        "Dislike is not permitted (w_usr / recommendations.read).",
                    )
                }
            }
            throw error
        }

        synchronized(lock) {
            if (generation != startGeneration) {
                if (feedback == Feedback.LIKE) {
                    optimisticLiked.remove(trackId)
                } else {
                    optimisticBlocked.remove(trackId)
                }
                throw TidalCatalogException(
                    KelpErrorCategory.Authentication,
                    "Your TIDAL session ended before the change was saved. Please sign in again.",
                )
            }
            when (feedback) {
                Feedback.LIKE -> {
                    optimisticLiked.remove(trackId)
                    if (on) {
                        liked += trackId
                        likedAbsent -= trackId
                    } else {
                        liked -= trackId
                        likedAbsent += trackId
                    }
                }
                Feedback.DISLIKE -> {
                    optimisticBlocked.remove(trackId)
                    if (on) {
                        blocked += trackId
                        blockedAbsent -= trackId
                    } else {
                        blocked -= trackId
                        blockedAbsent += trackId
                    }
                }
            }
            stateVersion += 1
        }

        if (feedback == Feedback.DISLIKE) {
            ensureBlockedHydrated(api, force = true)
            // A just-accepted write is authoritative for its track even if the
            // follow-up list read has not caught up yet.
            synchronized(lock) {
                if (generation == startGeneration) {
                    if (on) {
                        blocked += trackId
                        blockedAbsent -= trackId
                    } else {
                        blocked -= trackId
                        blockedAbsent += trackId
                    }
                }
            }
        }
        return FeedbackSnapshot(
            trackId = trackId,
            liked = stateFor(trackId).liked,
            disliked = stateFor(trackId).disliked,
        )
    }

    /**
     * Establish display state for a playing track. The block list is bounded and
     * read once per session; a like is resolved through the targeted title and
     * artist filter rather than by paging the collection.
     */
    suspend fun hydrateForDisplay(api: FeedbackApi, track: TrackSummary) {
        if (!FeedbackAccess.isSignedIn()) return
        if (FeedbackAccess.permissions().canDislike) {
            ensureBlockedHydrated(api)
        }
        val lookup = FeedbackAccess.permissions().canLike &&
            canTargetLookup(track.title, track.artistName) &&
            FeedbackAccess.isSignedIn() &&
            synchronized(lock) {
                stateForLocked(track.id).liked == null && likedLookupsInFlight.add(track.id)
            }
        if (lookup) {
            try {
                resolveLikedState(api, track.id, track.title, track.artistName)
            } finally {
                synchronized(lock) { likedLookupsInFlight.remove(track.id) }
            }
        }
    }

    suspend fun ensureBlockedHydrated(api: FeedbackApi, force: Boolean = false) {
        val (startGeneration, startVersion) = synchronized(lock) {
            // A successful read is kept for the session; a failed read may retry.
            if ((!force && blockedComplete) || blockedLoading) return
            blockedLoading = true
            generation to stateVersion
        }
        try {
            val ids = api.blockedTrackIds()
            synchronized(lock) {
                if (generation == startGeneration && stateVersion == startVersion) {
                    blocked.clear()
                    blocked += ids
                    blockedAbsent.clear()
                    blockedComplete = true
                }
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: TidalCatalogException) {
            if (error.category == KelpErrorCategory.Permission) {
                FeedbackAccess.denyDislike(
                    "Dislike is not permitted: recommendation-block read access (recommendations.read / r_usr).",
                )
            }
        } catch (_: Exception) {
            // Leave the block state unknown; a failed read is not evidence of absence.
        } finally {
            synchronized(lock) { blockedLoading = false }
        }
    }

    fun onSignOut() {
        synchronized(lock) {
            generation += 1
            stateVersion += 1
            liked.clear()
            likedAbsent.clear()
            likedComplete = false
            savedChainStarted = false
            savedChainCursor = null
            blocked.clear()
            blockedAbsent.clear()
            blockedComplete = false
            blockedLoading = false
            metadata.clear()
            likedLookupsInFlight.clear()
            optimisticLiked.clear()
            optimisticBlocked.clear()
        }
    }

    internal fun resetForTests() = onSignOut()

    private suspend fun resolveLikedState(
        api: FeedbackApi,
        trackId: String,
        title: String,
        artist: String,
    ) {
        val (startGeneration, startVersion) = synchronized(lock) {
            generation to stateVersion
        }
        val lookup = try {
            api.lookupLikedTrackIds(title = title, artist = artist)
        } catch (error: CancellationException) {
            throw error
        } catch (error: TidalCatalogException) {
            if (error.category == KelpErrorCategory.Authentication) throw error
            return
        } catch (_: Exception) {
            return
        }
        if (lookup !is LikedLookup.Complete) return
        synchronized(lock) {
            if (generation != startGeneration || stateVersion != startVersion) return
            if (trackId in lookup.ids) {
                liked += trackId
                likedAbsent -= trackId
            } else {
                liked -= trackId
                likedAbsent += trackId
            }
        }
    }

    /** Mapper fallbacks are not a trustworthy filter query; leave those states unknown. */
    private fun canTargetLookup(title: String, artist: String): Boolean =
        title.isNotBlank() &&
            artist.isNotBlank() &&
            title != "Untitled" &&
            artist != "Unknown Artist"

    private fun stateForLocked(trackId: String): TrackFeedbackState = TrackFeedbackState(
        liked = when {
            trackId in liked -> true
            trackId in likedAbsent || likedComplete -> false
            else -> null
        },
        disliked = when {
            trackId in blocked -> true
            trackId in blockedAbsent || blockedComplete -> false
            else -> null
        },
    )
}

/** Process-wide state used by both catalog writes and playback snapshots. */
internal object TrackFeedback {
    private val store = TrackFeedbackStore()

    fun rememberTrack(track: TrackSummary) = store.rememberTrack(track)

    fun rememberTracks(tracks: List<TrackSummary>, readVersion: Long? = null) =
        store.rememberTracks(tracks, readVersion)

    fun readVersion(): Long = store.readVersion()

    fun observeSavedTracks(
        ids: List<String>,
        requestCursor: String?,
        nextCursor: String?,
        hasMore: Boolean = nextCursor != null,
        readVersion: Long = store.readVersion(),
    ) = store.observeSavedTracks(ids, requestCursor, nextCursor, hasMore, readVersion)

    fun stateFor(trackId: String?): TrackFeedbackState = store.stateFor(trackId)

    fun optimisticStateFor(trackId: String): TrackFeedbackState =
        store.optimisticStateFor(trackId)

    suspend fun set(
        api: FeedbackApi,
        trackId: String,
        feedback: Feedback,
        on: Boolean,
    ): FeedbackSnapshot = store.set(api, trackId, feedback, on)

    suspend fun hydrateForDisplay(api: FeedbackApi, track: TrackSummary) =
        store.hydrateForDisplay(api, track)

    suspend fun ensureBlockedHydrated(api: FeedbackApi, force: Boolean = false) =
        store.ensureBlockedHydrated(api, force)

    fun onSignOut() = store.onSignOut()

    internal fun resetForTests() = store.resetForTests()
}
