package com.loosewire.kelp.protocol

import kotlinx.serialization.Serializable

@Serializable
enum class Feedback {
    LIKE,
    DISLIKE,
}

@Serializable
data class SetTrackFeedbackRequest(
    val trackId: String,
    val feedback: Feedback,
    val on: Boolean,
)

/** Null means the account's state has not been established, never false. */
@Serializable
data class FeedbackSnapshot(
    val trackId: String,
    val liked: Boolean? = null,
    val disliked: Boolean? = null,
)

@Serializable
data class FeedbackPermissions(
    val canLike: Boolean = false,
    val canDislike: Boolean = false,
    val likeReason: String? = null,
    val dislikeReason: String? = null,
)
