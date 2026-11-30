package com.loosewire.kelp.server

import com.loosewire.kelp.protocol.Feedback
import com.loosewire.kelp.protocol.KelpErrorCategory
import com.loosewire.kelp.protocol.TrackSummary
import com.tidal.sdk.auth.CredentialsProvider
import com.tidal.sdk.auth.model.AuthResult
import com.tidal.sdk.auth.model.Credentials
import com.tidal.sdk.common.TidalMessage
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.emptyFlow
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TrackFeedbackTest {
    @BeforeTest
    fun reset() = runBlocking {
        KelpRuntime.resetAuthStateForTests()
        TrackFeedback.resetForTests()
        FeedbackAccess.forTests(FeedbackAccess.likeScopes + FeedbackAccess.dislikeScopes)
    }

    @AfterTest
    fun cleanUp() = runBlocking {
        TrackFeedback.resetForTests()
        FeedbackAccess.resetForTests()
        KelpRuntime.resetAuthStateForTests()
    }

    @Test
    fun likeAndDislikeStayIndependent() = runBlocking {
        val api = FakeFeedbackApi()
        TrackFeedback.rememberTrack(track("42"))
        TrackFeedback.ensureBlockedHydrated(api)

        val liked = TrackFeedback.set(api, "42", Feedback.LIKE, on = true)
        assertEquals(true, liked.liked)
        assertEquals(false, liked.disliked)

        val disliked = TrackFeedback.set(api, "42", Feedback.DISLIKE, on = true)
        assertEquals(true, disliked.liked)
        assertEquals(true, disliked.disliked)

        val unliked = TrackFeedback.set(api, "42", Feedback.LIKE, on = false)
        assertEquals(false, unliked.liked)
        assertEquals(true, unliked.disliked)
        assertEquals(
            listOf("collection+:42", "block+:42", "collection-:42"),
            api.writes,
        )
    }

    @Test
    fun anUnreadStateStaysUnknownAfterAnUnrelatedWrite() = runBlocking {
        val api = FakeFeedbackApi()
        TrackFeedback.rememberTrack(track("42"))

        val result = TrackFeedback.set(api, "42", Feedback.LIKE, on = true)

        assertEquals(true, result.liked)
        assertNull(result.disliked)
    }

    @Test
    fun coldMissUsesTargetedTitleAndArtistLookup() = runBlocking {
        val api = FakeFeedbackApi()
        api.lookupResult = LikedLookup.Complete(setOf("42"))
        TrackFeedback.rememberTrack(track("42"))

        val result = TrackFeedback.set(api, "42", Feedback.LIKE, on = true)

        assertEquals(listOf("Song" to "Artist"), api.lookupCalls)
        assertEquals(true, result.liked)
        assertEquals(listOf("collection+:42"), api.writes)
        assertTrue(api.blockReads == 0)
    }

    @Test
    fun playbackHydrationResolvesTargetedLikesAndTheBoundedBlockList() = runBlocking {
        val api = FakeFeedbackApi()
        api.lookupResult = LikedLookup.Complete(setOf("42"))
        api.blocked += "99"

        TrackFeedback.hydrateForDisplay(api, track("42"))

        assertEquals(listOf("Song" to "Artist"), api.lookupCalls)
        assertEquals(true, TrackFeedback.stateFor("42").liked)
        assertEquals(false, TrackFeedback.stateFor("42").disliked)
        assertEquals(true, TrackFeedback.stateFor("99").disliked)
        assertEquals(1, api.blockReads)

        TrackFeedback.hydrateForDisplay(api, track("42"))
        assertEquals(1, api.lookupCalls.size)
        assertEquals(1, api.blockReads)
    }

    @Test
    fun coldLookupMatchesTheRequestedIdNotJustATitleHit() = runBlocking {
        val api = FakeFeedbackApi()
        api.lookupResult = LikedLookup.Complete(setOf("43"))

        TrackFeedback.hydrateForDisplay(api, track("42"))

        assertEquals(false, TrackFeedback.stateFor("42").liked)
    }

    @Test
    fun playbackHydrationIsSkippedAfterSignOut() = runBlocking {
        FeedbackAccess.forTests(setOf("collection.write", "w_usr"), signedIn = false)
        val api = FakeFeedbackApi()

        TrackFeedback.hydrateForDisplay(api, track("42"))

        assertTrue(api.lookupCalls.isEmpty())
        assertEquals(0, api.blockReads)
    }

    @Test
    fun lookupIndeterminateNeverBecomesAGuessedFalse() = runBlocking {
        val api = FakeFeedbackApi()
        api.lookupResult = LikedLookup.Indeterminate
        TrackFeedback.rememberTrack(track("42"))
        TrackFeedback.set(api, "42", Feedback.LIKE, on = true)
        // The write succeeded, so this is now a real true; the pre-write lookup
        // did not manufacture a false answer.
        assertTrue(api.lookupCalls.isNotEmpty())
        assertEquals(true, TrackFeedback.stateFor("42").liked)
    }

    @Test
    fun partialSavedPagesDoNotInferAbsence() = runBlocking {
        TrackFeedback.observeSavedTracks(
            ids = emptyList(),
            requestCursor = null,
            nextCursor = "page-2",
        )
        assertNull(TrackFeedback.stateFor("42").liked)

        TrackFeedback.observeSavedTracks(
            ids = emptyList(),
            requestCursor = "elsewhere",
            nextCursor = null,
        )
        assertNull(TrackFeedback.stateFor("42").liked)

        TrackFeedback.observeSavedTracks(
            ids = emptyList(),
            requestCursor = "page-2",
            nextCursor = null,
        )
        assertEquals(false, TrackFeedback.stateFor("42").liked)
    }

    @Test
    fun savedPageHydratesPositiveEvidenceWithoutCompletingTheSet() = runBlocking {
        TrackFeedback.observeSavedTracks(
            ids = listOf("42"),
            requestCursor = null,
            nextCursor = "page-2",
        )
        assertEquals(true, TrackFeedback.stateFor("42").liked)
        assertNull(TrackFeedback.stateFor("43").liked)
    }

    @Test
    fun staleSavedPageCannotReLikeAfterAConfirmedUnlike() = runBlocking {
        TrackFeedback.observeSavedTracks(
            ids = listOf("42"),
            requestCursor = null,
            nextCursor = null,
        )
        assertEquals(true, TrackFeedback.stateFor("42").liked)
        val readVersion = TrackFeedback.readVersion()

        TrackFeedback.set(FakeFeedbackApi(), "42", Feedback.LIKE, on = false)

        TrackFeedback.observeSavedTracks(
            ids = listOf("42"),
            requestCursor = null,
            nextCursor = null,
            readVersion = readVersion,
        )
        assertEquals(false, TrackFeedback.stateFor("42").liked)
    }

    @Test
    fun staleSavedPageFromBeforeSignOutCannotRepopulateANewSession() = runBlocking {
        val staleVersion = TrackFeedback.readVersion()
        TrackFeedback.onSignOut()
        FeedbackAccess.forTests(FeedbackAccess.likeScopes + FeedbackAccess.dislikeScopes)

        TrackFeedback.observeSavedTracks(
            ids = listOf("42"),
            requestCursor = null,
            nextCursor = null,
            readVersion = staleVersion,
        )

        assertNull(TrackFeedback.stateFor("42").liked)
    }

    @Test
    fun optimisticStateRollsBackOnFailure() = runBlocking {
        val api = FakeFeedbackApi()
        var duringWrite: Boolean? = null
        api.onWrite = { duringWrite = TrackFeedback.optimisticStateFor("42").liked }
        api.writeFailure = TidalCatalogException(KelpErrorCategory.Server, "safe", 503)

        assertFailsWith<TidalCatalogException> {
            TrackFeedback.set(api, "42", Feedback.LIKE, on = true)
        }

        assertEquals(true, duringWrite)
        assertNull(TrackFeedback.optimisticStateFor("42").liked)
        assertNull(TrackFeedback.stateFor("42").liked)
        assertEquals(1, api.writes.size)
    }

    @Test
    fun cancellationRollsBackOptimisticState() = runBlocking {
        val api = FakeFeedbackApi()
        api.writeFailure = CancellationException("cancelled")

        assertFailsWith<CancellationException> {
            TrackFeedback.set(api, "42", Feedback.LIKE, on = true)
        }

        assertNull(TrackFeedback.optimisticStateFor("42").liked)
        assertNull(TrackFeedback.stateFor("42").liked)
    }

    @Test
    fun signOutDuringWriteCannotRepopulateState() = runBlocking {
        val api = FakeFeedbackApi()
        api.onWrite = { TrackFeedback.onSignOut() }

        assertFailsWith<TidalCatalogException> {
            TrackFeedback.set(api, "42", Feedback.LIKE, on = true)
        }

        assertNull(TrackFeedback.optimisticStateFor("42").liked)
        assertNull(TrackFeedback.stateFor("42").liked)
    }

    @Test
    fun likingRejectedWith403PersistsTheDenial() = runBlocking {
        val api = FakeFeedbackApi()
        api.writeFailure = TidalCatalogException(
            KelpErrorCategory.Permission,
            "not permitted",
            403,
        )

        assertFailsWith<TidalCatalogException> {
            TrackFeedback.set(api, "42", Feedback.LIKE, on = true)
        }

        assertFalse(FeedbackAccess.permissions().canLike)
        assertTrue(FeedbackAccess.permissions().likeReason?.isNotBlank() == true)
        assertEquals(1, api.writes.size)
    }

    @Test
    fun blockLimitDoesNotRetryAndLeavesStateUnchanged() = runBlocking {
        val api = FakeFeedbackApi()
        TrackFeedback.ensureBlockedHydrated(api)
        val before = TrackFeedback.stateFor("42").disliked
        api.writeFailure = TidalCatalogException(
            KelpErrorCategory.LimitReached,
            "block list full",
            409,
        )

        assertFailsWith<TidalCatalogException> {
            TrackFeedback.set(api, "42", Feedback.DISLIKE, on = true)
        }

        assertEquals(before, TrackFeedback.stateFor("42").disliked)
        assertEquals(before, TrackFeedback.optimisticStateFor("42").disliked)
        assertEquals(1, api.writes.size)
        assertEquals(1, api.blockReads)
    }

    @Test
    fun blockListIsHydratedAtMostOnceAndAgainAfterAWrite() = runBlocking {
        val api = FakeFeedbackApi()
        TrackFeedback.ensureBlockedHydrated(api)
        TrackFeedback.ensureBlockedHydrated(api)
        assertEquals(1, api.blockReads)

        TrackFeedback.set(api, "42", Feedback.DISLIKE, on = true)

        assertEquals(2, api.blockReads)
        assertEquals(true, TrackFeedback.stateFor("42").disliked)
    }

    @Test
    fun failedBlockReadLeavesTheStateUnknown() = runBlocking {
        val api = FakeFeedbackApi()
        api.blockReadFailure = IOException("network")
        TrackFeedback.ensureBlockedHydrated(api)

        assertNull(TrackFeedback.stateFor("42").disliked)
        assertNull(TrackFeedback.stateFor("42").liked)
    }

    @Test
    fun signOutClearsAllFeedbackState() = runBlocking {
        TrackFeedback.observeSavedTracks(listOf("42"), requestCursor = null, nextCursor = null)
        TrackFeedback.ensureBlockedHydrated(FakeFeedbackApi())
        assertEquals(true, TrackFeedback.stateFor("42").liked)

        TrackFeedback.onSignOut()

        assertNull(TrackFeedback.stateFor("42").liked)
        assertNull(TrackFeedback.stateFor("42").disliked)
    }

    @Test
    fun missingScopesDisableTheControlsWithNamedPermissions() = runBlocking {
        FeedbackAccess.forTests(setOf("w_usr"))
        val partial = FeedbackAccess.permissions()
        assertFalse(partial.canLike)
        assertTrue(partial.likeReason?.contains("collection.write") == true)
        assertFalse(partial.canDislike)
        assertTrue(partial.dislikeReason?.contains("recommendations.read") == true)

        FeedbackAccess.forTests(emptySet())
        val none = FeedbackAccess.permissions()
        assertFalse(none.canLike)
        assertFalse(none.canDislike)
        assertTrue(none.likeReason?.contains("w_usr") == true)
        assertTrue(none.dislikeReason?.contains("w_usr") == true)
    }

    @Test
    fun grantedScopesComeFromCredentialsRatherThanOnlyConfiguration() = runBlocking {
        FeedbackAccess.resetForTests()
        FeedbackAccess.onSignedIn()
        val granted = FeedbackAccess.likeScopes + FeedbackAccess.dislikeScopes
        val provider = object : CredentialsProvider {
            override val bus = emptyFlow<TidalMessage>()

            override suspend fun getCredentials(apiErrorSubStatus: String?): AuthResult<Credentials> =
                AuthResult.Success(
                    Credentials(
                        clientId = "client",
                        requestedScopes = granted,
                        clientUniqueKey = null,
                        grantedScopes = granted,
                        userId = "user",
                        expires = null,
                        token = null,
                    ),
                )

            override fun isUserLoggedIn(): Boolean = true
        }

        FeedbackAccess.loadGranted(provider)

        assertTrue(FeedbackAccess.permissions().canLike)
        assertTrue(FeedbackAccess.permissions().canDislike)
    }

    @Test
    fun signedOutPermissionsAreDisabledAndUnnamed() = runBlocking {
        FeedbackAccess.forTests(setOf("collection.write", "w_usr"), signedIn = false)
        val permissions = FeedbackAccess.permissions()
        assertFalse(permissions.canLike)
        assertFalse(permissions.canDislike)
        assertNull(permissions.likeReason)
        assertNull(permissions.dislikeReason)
    }

    @Test
    fun disabledPermissionFailsBeforeAnyNetworkWrite() = runBlocking {
        FeedbackAccess.forTests(setOf("w_usr"))
        val api = FakeFeedbackApi()

        val error = assertFailsWith<TidalCatalogException> {
            TrackFeedback.set(api, "42", Feedback.LIKE, on = true)
        }

        assertEquals(KelpErrorCategory.Permission, error.category)
        assertTrue(api.writes.isEmpty())
    }

    private fun track(id: String) = TrackSummary(
        id = id,
        title = "Song",
        artistName = "Artist",
        durationMs = 1_000L,
        explicit = false,
    )
}

private class FakeFeedbackApi : FeedbackApi {
    val writes = mutableListOf<String>()
    val lookupCalls = mutableListOf<Pair<String, String>>()
    val blocked = mutableSetOf<String>()
    var blockReads = 0
    var lookupResult: LikedLookup = LikedLookup.Indeterminate
    var writeFailure: Throwable? = null
    var blockReadFailure: Throwable? = null
    var onWrite: (() -> Unit)? = null

    override suspend fun addToCollection(trackId: String) = write("collection+:$trackId")

    override suspend fun removeFromCollection(trackId: String) = write("collection-:$trackId")

    override suspend fun addRecommendationBlock(trackId: String) = write("block+:$trackId") {
        blocked += trackId
    }

    override suspend fun removeRecommendationBlock(trackId: String) = write("block-:$trackId") {
        blocked -= trackId
    }

    override suspend fun lookupLikedTrackIds(title: String, artist: String): LikedLookup {
        lookupCalls += title to artist
        return lookupResult
    }

    override suspend fun blockedTrackIds(): Set<String> {
        blockReads += 1
        blockReadFailure?.let { throw it }
        return blocked.toSet()
    }

    private fun write(operation: String, mutate: () -> Unit = {}) {
        writes += operation
        onWrite?.invoke()
        writeFailure?.let { throw it }
        mutate()
    }
}
