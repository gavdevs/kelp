package com.loosewire.kelp

import com.loosewire.kelp.protocol.AuthSnapshot
import com.loosewire.kelp.protocol.Feedback
import com.loosewire.kelp.protocol.FeedbackPermissions
import com.loosewire.kelp.protocol.FeedbackSnapshot
import com.loosewire.kelp.protocol.KelpError
import com.loosewire.kelp.protocol.KelpErrorCategory
import com.loosewire.kelp.protocol.Page
import com.loosewire.kelp.protocol.PlaybackSnapshot
import com.loosewire.kelp.protocol.PlayerCommand
import com.loosewire.kelp.protocol.ReleaseSummary
import com.loosewire.kelp.protocol.ServerActivity
import com.loosewire.kelp.protocol.TrackSummary
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class PlayerViewModelTest {
    private val dispatcher = StandardTestDispatcher()

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun seekUsesActualPlaybackDurationInsteadOfCatalogDuration() = runTest(dispatcher) {
        val client = PlayerFakeTideClient(
            PlaybackSnapshot(
                current = TrackSummary(
                    id = "track",
                    title = "Track",
                    artistName = "Artist",
                    durationMs = 240_000L,
                    explicit = false,
                ),
                durationMs = 30_000L,
            ),
        )
        val viewModel = PlayerViewModel(client)
        viewModel.refresh()
        runCurrent()

        viewModel.seekTo(0.5f)
        advanceTimeBy(121L)
        runCurrent()

        assertEquals(15_000L, client.lastSeekPositionMs)
    }

    @Test
    fun failedRefreshKeepsNowPlayingAndSuccessfulRefreshClearsTheError() = runTest(dispatcher) {
        val playback = PlaybackSnapshot(
            current = TrackSummary("track", "Track", "Artist", 240_000, false),
            positionMs = 30_000,
            isPlaying = true,
        )
        val client = PlayerFakeTideClient(playback)
        val viewModel = PlayerViewModel(client)
        viewModel.refresh()
        runCurrent()
        val failure = KelpError(KelpErrorCategory.Timeout, "Could not reach the player.")
        client.refreshFailure = failure
        viewModel.refresh()
        runCurrent()

        assertEquals(playback, viewModel.state.value.playback)
        assertEquals(failure, viewModel.state.value.error)
        assertFalse(viewModel.state.value.loading)

        client.refreshFailure = null
        viewModel.refresh()
        runCurrent()
        assertNull(viewModel.state.value.error)
        assertEquals(playback.current, viewModel.state.value.playback?.current)
    }

    @Test
    fun likeWaitsForRpcAndIgnoresDuplicatePress() = runTest(dispatcher) {
        val pending = CompletableDeferred<KelpClientResult<FeedbackSnapshot>>()
        val client = PlayerFakeTideClient(snapshot("track"), feedbackDeferred = pending)
        val viewModel = PlayerViewModel(client)
        viewModel.refresh()
        runCurrent()

        viewModel.setFeedback(Feedback.LIKE)
        runCurrent()
        assertNotNull(viewModel.state.value.feedback.pending)
        assertEquals(false, viewModel.state.value.feedback.liked)
        assertEquals(
            "Liking…",
            viewModel.state.value.feedback.likeLabel(FeedbackPermissions(canLike = true)),
        )

        viewModel.setFeedback(Feedback.LIKE)
        runCurrent()
        assertEquals(1, client.feedbackCalls)

        pending.complete(KelpClientResult.Success(FeedbackSnapshot("track", true, false)))
        runCurrent()

        assertNull(viewModel.state.value.feedback.pending)
        assertEquals(true, viewModel.state.value.feedback.liked)
    }

    @Test
    fun failedFeedbackRestoresPreviousStateAndShowsOneActionLine() = runTest(dispatcher) {
        val client = PlayerFakeTideClient(snapshot("track", liked = true))
        val viewModel = PlayerViewModel(client)
        viewModel.refresh()
        runCurrent()
        client.feedbackResult = KelpClientResult.Failure(
            KelpError(KelpErrorCategory.Network, "Could not reach TIDAL."),
        )

        viewModel.setFeedback(Feedback.LIKE)
        runCurrent()

        val feedback = viewModel.state.value.feedback
        assertEquals(true, feedback.liked)
        assertNull(feedback.pending)
        assertNotNull(feedback.failure)
        assertEquals(Feedback.LIKE, feedback.failure.feedback)
        assertFalse(feedback.failure.on)
        assertTrue(feedback.failure.message().startsWith("Unlike failed:"))

        client.refreshFailure = null
        client.playback = snapshot("track", liked = true)
        viewModel.refresh()
        runCurrent()
        assertNotNull(viewModel.state.value.feedback.failure)
    }

    @Test
    fun permissionFailureDisablesOnlyTheRejectedControl() = runTest(dispatcher) {
        val client = PlayerFakeTideClient(snapshot("track", liked = true, disliked = false))
        val viewModel = PlayerViewModel(client)
        viewModel.refresh()
        runCurrent()
        client.feedbackResult = KelpClientResult.Failure(
            KelpError(KelpErrorCategory.Permission, "Not permitted."),
        )

        viewModel.setFeedback(Feedback.LIKE)
        runCurrent()
        viewModel.setFeedback(Feedback.LIKE)
        runCurrent()

        val feedback = viewModel.state.value.feedback
        assertTrue(feedback.likeDenied)
        assertFalse(feedback.dislikeDenied)
        assertEquals(1, client.feedbackCalls)
        assertEquals("Like unavailable", feedback.likeLabel(snapshot("track").feedbackPermissions))
        assertTrue(feedback.dislikeAvailable(snapshot("track").feedbackPermissions))
    }

    @Test
    fun authenticationFailureClearsShownFeedbackAndAsksToSignIn() = runTest(dispatcher) {
        val client = PlayerFakeTideClient(snapshot("track", liked = true, disliked = true))
        val viewModel = PlayerViewModel(client)
        viewModel.refresh()
        runCurrent()
        client.feedbackResult = KelpClientResult.Failure(
            KelpError(KelpErrorCategory.Authentication, "Sign in to TIDAL again."),
        )

        viewModel.setFeedback(Feedback.LIKE)
        runCurrent()

        val feedback = viewModel.state.value.feedback
        assertTrue(feedback.signInRequired)
        assertNull(feedback.liked)
        assertNull(feedback.disliked)
        assertTrue(feedback.failure!!.message().contains("sign in to TIDAL again"))
        val permissions = FeedbackPermissions(canLike = true, canDislike = true)
        assertEquals("Like unavailable", feedback.likeLabel(permissions))
        assertEquals("Dislike unavailable", feedback.dislikeLabel(permissions))

        client.playback = snapshot("track", liked = true, disliked = true)
        viewModel.refresh()
        runCurrent()
        assertNull(viewModel.state.value.feedback.liked)
        assertNull(viewModel.state.value.feedback.disliked)
        assertTrue(viewModel.state.value.feedback.signInRequired)
    }

    @Test
    fun blockLimitFailureExplainsTheLimitAndLeavesStateAlone() = runTest(dispatcher) {
        val client = PlayerFakeTideClient(snapshot("track", liked = false, disliked = false))
        val viewModel = PlayerViewModel(client)
        viewModel.refresh()
        runCurrent()
        client.feedbackResult = KelpClientResult.Failure(
            KelpError(KelpErrorCategory.LimitReached, "Maximum number of blocks exceeded."),
        )

        viewModel.setFeedback(Feedback.DISLIKE)
        runCurrent()

        val feedback = viewModel.state.value.feedback
        assertEquals(false, feedback.disliked)
        assertNull(feedback.pending)
        assertTrue(feedback.failure!!.message().contains("blocked-song limit"))
        assertFalse(feedback.dislikeDenied)
        assertEquals(0, client.controlCalls)
    }

    @Test
    fun missingPermissionRefusesBothPressesAndLabelsControlsUnavailable() = runTest(dispatcher) {
        val client = PlayerFakeTideClient(
            snapshot("track", permissions = FeedbackPermissions()),
        )
        val viewModel = PlayerViewModel(client)
        viewModel.refresh()
        runCurrent()

        viewModel.setFeedback(Feedback.LIKE)
        viewModel.setFeedback(Feedback.DISLIKE)
        runCurrent()

        assertEquals(0, client.feedbackCalls)
        val permissions = FeedbackPermissions()
        assertEquals("Like unavailable", viewModel.state.value.feedback.likeLabel(permissions))
        assertEquals("Dislike unavailable", viewModel.state.value.feedback.dislikeLabel(permissions))
    }

    @Test
    fun unknownFeedbackIsLabelledUnknownAndNeverPresentedAsFalse() {
        val feedback = PlayerViewModel.FeedbackUiState(trackId = "track")
        val permissions = FeedbackPermissions(canLike = true, canDislike = true)

        assertNull(feedback.liked)
        assertNull(feedback.disliked)
        assertEquals("Like (unknown)", feedback.likeLabel(permissions))
        assertEquals("Dislike (unknown)", feedback.dislikeLabel(permissions))
        assertTrue(feedback.likeAvailable(permissions))
    }

    @Test
    fun newDislikeRefreshesServerAdvancedQueueWithoutSendingAnotherNext() = runTest(dispatcher) {
        val client = PlayerFakeTideClient(snapshot("one", disliked = false))
        client.nextPlayback = snapshot("two", disliked = false)
        client.feedbackResult = KelpClientResult.Success(FeedbackSnapshot("one", false, true))
        val viewModel = PlayerViewModel(client)
        viewModel.refresh()
        runCurrent()

        viewModel.setFeedback(Feedback.DISLIKE)
        runCurrent()

        assertEquals(0, client.controlCalls)
        assertEquals("two", viewModel.state.value.playback?.current?.id)

        val undoClient = PlayerFakeTideClient(snapshot("one", disliked = true))
        undoClient.feedbackResult = KelpClientResult.Success(FeedbackSnapshot("one", false, false))
        val undoViewModel = PlayerViewModel(undoClient)
        undoViewModel.refresh()
        runCurrent()
        undoViewModel.setFeedback(Feedback.DISLIKE)
        runCurrent()
        assertEquals(0, undoClient.controlCalls)
        assertEquals("one", undoViewModel.state.value.playback?.current?.id)

        val failedClient = PlayerFakeTideClient(snapshot("one", disliked = false))
        failedClient.feedbackResult = KelpClientResult.Failure(
            KelpError(KelpErrorCategory.Server, "Server error."),
        )
        val failedViewModel = PlayerViewModel(failedClient)
        failedViewModel.refresh()
        runCurrent()
        failedViewModel.setFeedback(Feedback.DISLIKE)
        runCurrent()
        assertEquals(0, failedClient.controlCalls)
    }

    @Test
    fun pollingCannotErasePendingOrAcceptedFeedback() = runTest(dispatcher) {
        val pending = CompletableDeferred<KelpClientResult<FeedbackSnapshot>>()
        val client = PlayerFakeTideClient(snapshot("track", liked = false), feedbackDeferred = pending)
        val viewModel = PlayerViewModel(client)
        viewModel.refresh()
        runCurrent()
        viewModel.setFeedback(Feedback.LIKE)
        runCurrent()

        client.playback = snapshot("track", liked = false)
        viewModel.refresh()
        runCurrent()
        assertNotNull(viewModel.state.value.feedback.pending)
        assertEquals(false, viewModel.state.value.feedback.liked)

        viewModel.control(PlayerCommand.TogglePlayPause)
        runCurrent()
        assertNotNull(viewModel.state.value.feedback.pending)

        pending.complete(KelpClientResult.Success(FeedbackSnapshot("track", true, false)))
        runCurrent()
        assertEquals(true, viewModel.state.value.feedback.liked)

        client.playback = snapshot("track", liked = false)
        viewModel.refresh()
        runCurrent()
        assertEquals(true, viewModel.state.value.feedback.liked)
        assertNull(viewModel.state.value.feedback.pending)
    }

    @Test
    fun trackTransitionDiscardsFeedbackForThePreviousTrack() = runTest(dispatcher) {
        val pending = CompletableDeferred<KelpClientResult<FeedbackSnapshot>>()
        val client = PlayerFakeTideClient(snapshot("one", liked = false), feedbackDeferred = pending)
        val viewModel = PlayerViewModel(client)
        viewModel.refresh()
        runCurrent()
        viewModel.setFeedback(Feedback.LIKE)
        runCurrent()
        assertNotNull(viewModel.state.value.feedback.pending)

        client.playback = snapshot("two", liked = false)
        viewModel.refresh()
        runCurrent()

        assertEquals("two", viewModel.state.value.feedback.trackId)
        assertNull(viewModel.state.value.feedback.pending)
        assertEquals(false, viewModel.state.value.feedback.liked)

        pending.complete(KelpClientResult.Success(FeedbackSnapshot("one", true, false)))
        runCurrent()

        assertEquals("two", viewModel.state.value.feedback.trackId)
        assertEquals(false, viewModel.state.value.feedback.liked)
        assertNull(viewModel.state.value.feedback.failure)
    }

    @Test
    fun unknownPressResolvesTheTrueStateBeforeChoosingUnlike() = runTest(dispatcher) {
        val client = PlayerFakeTideClient(snapshot("track", liked = null))
        val viewModel = PlayerViewModel(client)
        viewModel.refresh()
        runCurrent()
        assertNull(viewModel.state.value.feedback.liked)
        client.playback = snapshot("track", liked = true)
        client.feedbackResult = KelpClientResult.Success(FeedbackSnapshot("track", false, false))

        viewModel.setFeedback(Feedback.LIKE)
        assertTrue(viewModel.state.value.feedback.pending!!.resolving)
        runCurrent()

        assertEquals(false, client.lastFeedbackOn)
        assertEquals(false, viewModel.state.value.feedback.liked)
    }

    @Test
    fun inconclusiveUnknownPressDoesNotWriteOrGuessFalse() = runTest(dispatcher) {
        val client = PlayerFakeTideClient(snapshot("track", liked = null))
        val viewModel = PlayerViewModel(client)
        viewModel.refresh()
        runCurrent()

        viewModel.setFeedback(Feedback.LIKE)
        runCurrent()

        assertEquals(0, client.feedbackCalls)
        assertNull(viewModel.state.value.feedback.liked)
        assertNull(viewModel.state.value.feedback.pending)
        assertTrue(viewModel.state.value.feedback.failure!!.message().contains("unknown"))
    }
}

private fun snapshot(
    trackId: String,
    liked: Boolean? = false,
    disliked: Boolean? = false,
    permissions: FeedbackPermissions = FeedbackPermissions(canLike = true, canDislike = true),
) = PlaybackSnapshot(
    current = TrackSummary(trackId, "Track $trackId", "Artist", 240_000, false),
    liked = liked,
    disliked = disliked,
    feedbackPermissions = permissions,
)

private class PlayerFakeTideClient(
    var playback: PlaybackSnapshot,
    var feedbackDeferred: CompletableDeferred<KelpClientResult<FeedbackSnapshot>>? = null,
) : KelpClient {
    var lastSeekPositionMs: Long? = null
        private set

    var refreshFailure: KelpError? = null
    var feedbackResult: KelpClientResult<FeedbackSnapshot>? = null
    var lastFeedbackOn: Boolean? = null
        private set
    var feedbackCalls = 0
        private set
    var nextPlayback: PlaybackSnapshot? = null
    var controlCalls = 0
        private set

    override suspend fun playback(): KelpClientResult<PlaybackSnapshot> =
        refreshFailure?.let { KelpClientResult.Failure(it) } ?: KelpClientResult.Success(playback)

    override suspend fun authSnapshot(): KelpClientResult<AuthSnapshot> = error("Not used")

    override suspend fun loginActivity(): KelpClientResult<ServerActivity> = error("Not used")

    override suspend fun collection(cursor: String?): KelpClientResult<Page<ReleaseSummary>> =
        error("Not used")

    override suspend fun seekPlayback(positionMs: Long): KelpClientResult<PlaybackSnapshot> {
        lastSeekPositionMs = positionMs
        return KelpClientResult.Success(playback.copy(positionMs = positionMs))
    }

    override suspend fun setTrackFeedback(
        trackId: String,
        feedback: Feedback,
        on: Boolean,
    ): KelpClientResult<FeedbackSnapshot> {
        feedbackCalls += 1
        lastFeedbackOn = on
        feedbackDeferred?.let { return withContext(NonCancellable) { it.await() } }
        val result = assertNotNull(feedbackResult)
        if (result is KelpClientResult.Success && feedback == Feedback.DISLIKE && on) {
            nextPlayback?.let { playback = it }
        }
        return result
    }

    override suspend fun controlPlayback(command: PlayerCommand): KelpClientResult<PlaybackSnapshot> {
        controlCalls += 1
        return KelpClientResult.Success(nextPlayback ?: playback)
    }
}
