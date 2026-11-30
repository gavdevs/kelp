package com.loosewire.kelp.protocol

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class FeedbackContractTest {
    @Test
    fun bothFeedbackTypesAndUndoRoundTripThroughRpc() {
        for (feedback in Feedback.entries) {
            for (on in listOf(true, false)) {
                val request = SetTrackFeedbackRequest("12345", feedback, on)
                val method = KelpRemoteMethod.SetTrackFeedback
                assertEquals(request, method.decodeRequest(method.encodeRequest(request)))
            }
        }
    }

    @Test
    fun unknownAndIndependentStatesSurviveFeedbackResponse() {
        val method = KelpRemoteMethod.SetTrackFeedback
        for (liked in listOf(null, false, true)) {
            for (disliked in listOf(null, false, true)) {
                val snapshot = FeedbackSnapshot("12345", liked, disliked)
                assertEquals(snapshot, method.decodeResponse(method.encodeResponse(snapshot)))
            }
        }
    }

    @Test
    fun unknownPlaybackIsNotDecodedAsUnlikedOrUnblocked() {
        val method = KelpRemoteMethod.GetPlayback
        val decoded = method.decodeResponse(method.encodeResponse(PlaybackSnapshot()))
        assertNull(decoded.liked)
        assertNull(decoded.disliked)
        // A snapshot from before feedback was introduced is also unknown.
        val oldSnapshot = method.decodeResponse("{}")
        assertNull(oldSnapshot.liked)
        assertNull(oldSnapshot.disliked)
    }

    @Test
    fun playbackAndAuthCarryFeedbackPermissionsAndIndependentStates() {
        val permissions = FeedbackPermissions(
            canLike = true,
            canDislike = false,
            dislikeReason = "Dislike is not permitted: missing w_usr permission.",
        )
        val playback = PlaybackSnapshot(
            liked = true,
            disliked = true,
            feedbackPermissions = permissions,
        )
        val playbackMethod = KelpRemoteMethod.GetPlayback
        assertEquals(playback, playbackMethod.decodeResponse(playbackMethod.encodeResponse(playback)))
        val auth = AuthSnapshot(AuthState.Authenticated, feedbackPermissions = permissions)
        val authMethod = KelpRemoteMethod.GetAuthSnapshot
        assertEquals(auth, authMethod.decodeResponse(authMethod.encodeResponse(auth)))
    }
}
