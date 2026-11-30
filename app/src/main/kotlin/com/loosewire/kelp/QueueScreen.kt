package com.loosewire.kelp

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.viewModelScope
import com.loosewire.kelp.protocol.Feedback
import com.loosewire.kelp.protocol.FeedbackSnapshot
import com.loosewire.kelp.protocol.FeedbackPermissions
import com.loosewire.kelp.protocol.PlaybackSnapshot
import com.loosewire.kelp.protocol.PlayerCommand
import com.loosewire.kelp.protocol.RepeatMode
import com.loosewire.kelp.protocol.KelpError
import com.loosewire.kelp.protocol.KelpErrorCategory
import com.thelightphone.sdk.LightScreen
import com.thelightphone.sdk.LightViewModel
import com.thelightphone.sdk.SealedLightActivity
import com.thelightphone.sdk.SimpleLightScreen
import com.thelightphone.sdk.ui.LightBarButton
import com.thelightphone.sdk.ui.LightIcon
import com.thelightphone.sdk.ui.LightIconConfiguration
import com.thelightphone.sdk.ui.LightIcons
import com.thelightphone.sdk.ui.LightScrollView
import com.thelightphone.sdk.ui.LightText
import com.thelightphone.sdk.ui.LightTextVariant
import com.thelightphone.sdk.ui.LightTheme
import com.thelightphone.sdk.ui.LightThemeController
import com.thelightphone.sdk.ui.LightThemeTokens
import com.thelightphone.sdk.ui.LightTouchableProgressBar
import com.thelightphone.sdk.ui.LightTopBar
import com.thelightphone.sdk.ui.LightTopBarCenter
import com.thelightphone.sdk.ui.gridUnitsAsDp
import com.thelightphone.sdk.ui.lightClickable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class PlayerViewModel(
    private val kelpClient: KelpClient = BinderTideClient,
) : LightViewModel<Unit>() {
    data class PendingFeedback(
        val trackId: String,
        val feedback: Feedback,
        val on: Boolean,
        val resolving: Boolean = false,
    )

    data class FeedbackFailure(
        val feedback: Feedback,
        val on: Boolean,
        val error: KelpError,
    )

    data class FeedbackUiState(
        val trackId: String? = null,
        val liked: Boolean? = null,
        val disliked: Boolean? = null,
        val pending: PendingFeedback? = null,
        val failure: FeedbackFailure? = null,
        val likeDenied: Boolean = false,
        val dislikeDenied: Boolean = false,
        val signInRequired: Boolean = false,
        /** Set after an accepted write so a stale poll cannot undo it immediately. */
        val likedConfirmed: Boolean? = null,
        val dislikedConfirmed: Boolean? = null,
    )

    data class UiState(
        val playback: PlaybackSnapshot? = null,
        val loading: Boolean = true,
        val error: KelpError? = null,
        val feedback: FeedbackUiState = FeedbackUiState(),
    )

    private val _state = MutableStateFlow(UiState())
    val state = _state.asStateFlow()
    private var playbackRefreshJob: Job? = null
    private var seekJob: Job? = null
    private var requestCounter = 0L
    private var appliedRequest = 0L
    private var playbackMutations = 0

    override fun onScreenShow(screen: SimpleLightScreen<Unit>) {
        super.onScreenShow(screen)
        playbackRefreshJob?.cancel()
        playbackRefreshJob = viewModelScope.launch {
            while (isActive) {
                refreshPlayback()
                delay(PlaybackRefreshMillis)
            }
        }
    }

    override fun onScreenHide(screen: SimpleLightScreen<Unit>) {
        playbackRefreshJob?.cancel()
        playbackRefreshJob = null
        seekJob?.cancel()
        seekJob = null
        super.onScreenHide(screen)
    }

    fun refresh() {
        viewModelScope.launch { refreshPlayback() }
    }

    private suspend fun refreshPlayback() {
        if (playbackMutations > 0) return
        val requestId = nextRequestId()
        when (val result = kelpClient.playback()) {
            is KelpClientResult.Success -> applySnapshot(requestId, result.data)
            is KelpClientResult.Failure -> if (requestId > appliedRequest) {
                appliedRequest = requestId
                _state.value = _state.value.copy(
                    loading = false,
                    error = result.error,
                )
            }
        }
    }

    fun control(command: PlayerCommand) {
        playbackMutations += 1
        viewModelScope.launch {
            try {
                val requestId = nextRequestId()
                when (val result = kelpClient.controlPlayback(command)) {
                    is KelpClientResult.Success -> applySnapshot(requestId, result.data)
                    is KelpClientResult.Failure -> if (requestId > appliedRequest) {
                        appliedRequest = requestId
                        _state.value = _state.value.copy(error = result.error)
                    }
                }
            } finally {
                playbackMutations -= 1
            }
        }
    }

    fun setFeedback(feedback: Feedback) {
        val playback = _state.value.playback ?: return
        val trackId = playback.current?.id ?: return
        val current = _state.value.feedback
        val base = if (current.trackId == trackId) {
            current
        } else {
            FeedbackUiState(
                trackId = trackId,
                liked = playback.liked,
                disliked = playback.disliked,
            )
        }
        if (base.pending != null || base.signInRequired) return

        val available = when (feedback) {
            Feedback.LIKE -> base.likeAvailable(playback.feedbackPermissions)
            Feedback.DISLIKE -> base.dislikeAvailable(playback.feedbackPermissions)
        }
        if (!available) return

        val known = when (feedback) {
            Feedback.LIKE -> base.liked
            Feedback.DISLIKE -> base.disliked
        }
        val on = known != true
        _state.value = _state.value.copy(
            feedback = base.copy(
                pending = PendingFeedback(trackId, feedback, on, resolving = known == null),
                failure = null,
            ),
        )
        viewModelScope.launch {
            var desired = on
            if (known == null) {
                val requestId = nextRequestId()
                when (val result = kelpClient.playback()) {
                    is KelpClientResult.Failure -> {
                        applyFeedbackFailure(trackId, feedback, on, result.error)
                        return@launch
                    }
                    is KelpClientResult.Success -> {
                        if (_state.value.feedback.trackId != trackId) return@launch
                        if (result.data.current?.id != trackId) {
                            applySnapshot(requestId, result.data)
                            return@launch
                        }
                        val resolved = when (feedback) {
                            Feedback.LIKE -> result.data.liked
                            Feedback.DISLIKE -> result.data.disliked
                        }
                        if (resolved == null) {
                            applyFeedbackFailure(
                                trackId, feedback, on,
                                KelpError(
                                    KelpErrorCategory.Unavailable,
                                    "The song's feedback state is still unknown. Please retry.",
                                ),
                            )
                            return@launch
                        }
                        desired = !resolved
                        val current = _state.value.feedback
                        _state.value = _state.value.copy(
                            feedback = current.copy(
                                liked = result.data.liked,
                                disliked = result.data.disliked,
                                pending = PendingFeedback(trackId, feedback, desired),
                            ),
                        )
                    }
                }
            }
            when (val result = kelpClient.setTrackFeedback(trackId, feedback, desired)) {
                is KelpClientResult.Success ->
                    applyFeedbackSuccess(trackId, feedback, desired, result.data)
                is KelpClientResult.Failure ->
                    applyFeedbackFailure(trackId, feedback, desired, result.error)
            }
        }
    }

    fun seekTo(fraction: Float) {
        val playback = _state.value.playback ?: return
        val durationMs = playback.durationMs
        if (durationMs <= 0L) return

        val positionMs = (durationMs * fraction.coerceIn(0f, 1f)).toLong()
        _state.value = _state.value.copy(
            playback = playback.copy(positionMs = positionMs),
            error = null,
        )
        seekJob?.cancel()
        seekJob = viewModelScope.launch {
            playbackMutations += 1
            try {
                delay(SeekDebounceMillis)
                val requestId = nextRequestId()
                when (val result = kelpClient.seekPlayback(positionMs)) {
                    is KelpClientResult.Success -> applySnapshot(requestId, result.data)
                    is KelpClientResult.Failure -> if (requestId > appliedRequest) {
                        appliedRequest = requestId
                        _state.value = _state.value.copy(error = result.error)
                    }
                }
            } finally {
                playbackMutations -= 1
            }
        }
    }

    private fun applySnapshot(requestId: Long, snapshot: PlaybackSnapshot) {
        if (requestId <= appliedRequest) return
        appliedRequest = requestId

        val trackId = snapshot.current?.id
        val old = _state.value.feedback
        val feedback = if (old.trackId != trackId) {
            FeedbackUiState(
                trackId = trackId,
                liked = if (old.signInRequired) null else snapshot.liked,
                disliked = if (old.signInRequired) null else snapshot.disliked,
                likeDenied = old.likeDenied,
                dislikeDenied = old.dislikeDenied,
                signInRequired = old.signInRequired,
            )
        } else {
            old.merge(snapshot)
        }
        _state.value = UiState(
            playback = snapshot,
            loading = false,
            error = snapshot.error,
            feedback = feedback,
        )
    }

    private fun FeedbackUiState.merge(snapshot: PlaybackSnapshot): FeedbackUiState {
        if (pending != null) return this
        if (signInRequired) {
            return copy(
                liked = null,
                disliked = null,
                likedConfirmed = null,
                dislikedConfirmed = null,
            )
        }

        var nextLiked = snapshot.liked
        var likedConfirmed = likedConfirmed
        if (likedConfirmed != null) {
            if (nextLiked == likedConfirmed) likedConfirmed = null else nextLiked = likedConfirmed
        }

        var nextDisliked = snapshot.disliked
        var dislikedConfirmed = dislikedConfirmed
        if (dislikedConfirmed != null) {
            if (nextDisliked == dislikedConfirmed) {
                dislikedConfirmed = null
            } else {
                nextDisliked = dislikedConfirmed
            }
        }

        return copy(
            liked = nextLiked,
            disliked = nextDisliked,
            likedConfirmed = likedConfirmed,
            dislikedConfirmed = dislikedConfirmed,
        )
    }

    private fun applyFeedbackSuccess(
        trackId: String,
        feedback: Feedback,
        on: Boolean,
        snapshot: FeedbackSnapshot,
    ) {
        if (snapshot.trackId == trackId) {
            if (feedback == Feedback.LIKE) SavedSongsInvalidation.notifyChanged()
            // The server advances atomically with the accepted block. Never send
            // a second Next from the phone, which could skip the following song.
            if (feedback == Feedback.DISLIKE && on) refresh()
        }
        val current = _state.value.feedback
        if (current.trackId != trackId) return
        if (snapshot.trackId != trackId) {
            _state.value = _state.value.copy(
                feedback = current.copy(
                    pending = null,
                    failure = FeedbackFailure(
                        feedback,
                        on,
                        KelpError(
                            KelpErrorCategory.Protocol,
                            "Kelp received an invalid feedback response.",
                        ),
                    ),
                ),
            )
            return
        }

        val liked = if (feedback == Feedback.LIKE) snapshot.liked ?: on else current.liked
        val disliked = if (feedback == Feedback.DISLIKE) {
            snapshot.disliked ?: on
        } else {
            current.disliked
        }
        _state.value = _state.value.copy(
            feedback = current.copy(
                liked = liked,
                disliked = disliked,
                pending = null,
                failure = null,
                likedConfirmed = if (feedback == Feedback.LIKE) liked else current.likedConfirmed,
                dislikedConfirmed = if (feedback == Feedback.DISLIKE) {
                    disliked
                } else {
                    current.dislikedConfirmed
                },
            ),
        )
    }

    private fun applyFeedbackFailure(
        trackId: String,
        feedback: Feedback,
        on: Boolean,
        error: KelpError,
    ) {
        val current = _state.value.feedback
        if (current.trackId != trackId) return
        val failure = FeedbackFailure(feedback, on, error)
        val updated = when (error.category) {
            KelpErrorCategory.Authentication -> FeedbackUiState(
                trackId = trackId,
                failure = failure,
                signInRequired = true,
            )
            KelpErrorCategory.Permission -> current.copy(
                pending = null,
                failure = failure,
                likeDenied = current.likeDenied || feedback == Feedback.LIKE,
                dislikeDenied = current.dislikeDenied || feedback == Feedback.DISLIKE,
            )
            else -> current.copy(pending = null, failure = failure)
        }
        _state.value = _state.value.copy(feedback = updated)
    }

    private fun nextRequestId(): Long {
        requestCounter += 1
        return requestCounter
    }

    private companion object {
        const val PlaybackRefreshMillis = 1_000L
        const val SeekDebounceMillis = 120L
    }
}

internal fun PlayerViewModel.FeedbackUiState.likeAvailable(
    permissions: FeedbackPermissions,
): Boolean = permissions.canLike && !likeDenied && !signInRequired

internal fun PlayerViewModel.FeedbackUiState.dislikeAvailable(
    permissions: FeedbackPermissions,
): Boolean = permissions.canDislike && !dislikeDenied && !signInRequired

internal fun PlayerViewModel.FeedbackUiState.likeLabel(
    permissions: FeedbackPermissions,
): String {
    pending?.let {
        if (it.feedback == Feedback.LIKE) {
            return if (it.resolving) "Checking like…" else if (it.on) "Liking…" else "Unliking…"
        }
    }
    if (!likeAvailable(permissions)) return "Like unavailable"
    return when (liked) {
        true -> "Liked"
        false -> "Like"
        null -> "Like (unknown)"
    }
}

internal fun PlayerViewModel.FeedbackUiState.dislikeLabel(
    permissions: FeedbackPermissions,
): String {
    pending?.let {
        if (it.feedback == Feedback.DISLIKE) {
            return if (it.resolving) "Checking dislike…" else if (it.on) "Disliking…" else "Undoing dislike…"
        }
    }
    if (!dislikeAvailable(permissions)) return "Dislike unavailable"
    return when (disliked) {
        true -> "Disliked"
        false -> "Dislike"
        null -> "Dislike (unknown)"
    }
}

internal fun PlayerViewModel.FeedbackUiState.controlAlpha(
    available: Boolean,
    state: Boolean?,
): Float = when {
    pending != null -> 0.55f
    !available -> 0.35f
    // Undecided or unknown stays quieter than a decided control; a decided state gets full ink,
    // matching how LightOS draws selected and inactive icons elsewhere.
    state == true -> 1f
    state == null -> 0.6f
    else -> 0.7f
}

internal fun PlayerViewModel.FeedbackFailure.message(): String {
    val action = when (feedback) {
        Feedback.LIKE -> if (on) "Like" else "Unlike"
        Feedback.DISLIKE -> if (on) "Dislike" else "Undo dislike"
    }
    val reason = when (error.category) {
        KelpErrorCategory.Authentication -> "sign in to TIDAL again."
        KelpErrorCategory.Permission -> if (feedback == Feedback.LIKE) {
            "not permitted. Allow Kelp to save songs in TIDAL."
        } else {
            "not permitted. Allow Kelp to change TIDAL recommendations."
        }
        KelpErrorCategory.LimitReached ->
            "TIDAL's blocked-song limit is reached. Remove a block in TIDAL first."
        KelpErrorCategory.RateLimited -> "TIDAL is busy. Try again in a moment."
        KelpErrorCategory.Server -> "TIDAL had a problem. Try again."
        KelpErrorCategory.Network -> "could not reach TIDAL. Check your connection."
        KelpErrorCategory.Timeout -> "TIDAL took too long to respond."
        KelpErrorCategory.Protocol -> "Kelp could not understand TIDAL's response."
        KelpErrorCategory.Unavailable -> error.message
    }
    return "$action failed: $reason"
}

class QueueScreen(sealedActivity: SealedLightActivity) :
    LightScreen<Unit, PlayerViewModel>(sealedActivity) {
    override val viewModelClass: Class<PlayerViewModel>
        get() = PlayerViewModel::class.java

    override fun createViewModel(): PlayerViewModel = PlayerViewModel()

    @Composable
    override fun Content() {
        val colors by LightThemeController.colors.collectAsState()
        val state by viewModel.state.collectAsState()

        LightTheme(colors = colors) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(LightThemeTokens.colors.background),
            ) {
                LightTopBar(
                    leftButton = LightBarButton.LightIcon(
                        icon = LightIcons.BACK,
                        onClick = { goBack() },
                        contentDescription = "Back",
                    ),
                    center = LightTopBarCenter.Text("Now Playing"),
                    rightButton = if (state.playback?.current != null) {
                        LightBarButton.LightIcon(
                            icon = LightIcons.LIST,
                            onClick = { navigateTo(::UpNextScreen) },
                            contentDescription = "Up next",
                        )
                    } else {
                        null
                    },
                )
                when {
                    state.loading -> Message("Loading…")
                    state.error != null && state.playback == null -> Message(state.error!!.message)
                    state.playback?.current == null -> Message(
                        "Nothing is playing.\n\nChoose a song, album, or playlist to begin.",
                    )
                    else -> PlayerContent(state.playback!!, state.error, state.feedback)
                }
            }
        }
    }

    @Composable
    private fun PlayerContent(
        playback: PlaybackSnapshot,
        error: KelpError?,
        feedback: PlayerViewModel.FeedbackUiState,
    ) {
        val track = playback.current ?: return
        Column(modifier = Modifier.fillMaxSize()) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 1f.gridUnitsAsDp()),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    LightText(
                        text = track.title,
                        variant = LightTextVariant.Subheading,
                        align = TextAlign.Center,
                        maxLines = 2,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    LightText(
                        text = track.artistName,
                        variant = LightTextVariant.Fine,
                        align = TextAlign.Center,
                        maxLines = 2,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    track.albumTitle?.let {
                        LightText(
                            text = it,
                            variant = LightTextVariant.Fine,
                            lighten = true,
                            align = TextAlign.Center,
                            maxLines = 2,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    playback.sourceName?.let {
                        LightText(
                            text = "From $it",
                            variant = LightTextVariant.Superfine,
                            lighten = true,
                            align = TextAlign.Center,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 0.5f.gridUnitsAsDp()),
                        )
                    }
                    when {
                        error != null -> LightText(
                            text = error.message,
                            variant = LightTextVariant.Detail,
                            align = TextAlign.Center,
                        )
                        playback.isLoading -> LightText(
                            text = "Loading audio…",
                            variant = LightTextVariant.Detail,
                            align = TextAlign.Center,
                        )
                    }

                    val durationMs = playback.durationMs.coerceAtLeast(0L)
                    val positionMs = playback.positionMs.coerceIn(0L, durationMs)
                    val progress = if (durationMs > 0L) {
                        positionMs.toFloat() / durationMs.toFloat()
                    } else {
                        0f
                    }
                    LightTouchableProgressBar(
                        colors = LightThemeTokens.colors,
                        progress = progress,
                        onValueChange = viewModel::seekTo,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 1f.gridUnitsAsDp()),
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 1f.gridUnitsAsDp()),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        LightText(
                            text = formatDuration(positionMs),
                            variant = LightTextVariant.Superfine,
                            lighten = true,
                        )
                        LightText(
                            text = formatDuration(durationMs),
                            variant = LightTextVariant.Superfine,
                            lighten = true,
                        )
                    }

                    Spacer(modifier = Modifier.height(1f.gridUnitsAsDp()))
                    LightText(
                        text = buildString {
                            append(if (playback.shuffle) "Shuffle on" else "Shuffle off")
                            append("  ·  ")
                            append(playback.repeatMode.description)
                        },
                        variant = LightTextVariant.Superfine,
                        lighten = true,
                        align = TextAlign.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 0.5f.gridUnitsAsDp()),
                    )
                }
            }
            FeedbackActions(
                feedback = feedback,
                permissions = playback.feedbackPermissions,
                onLike = { viewModel.setFeedback(Feedback.LIKE) },
                onDislike = { viewModel.setFeedback(Feedback.DISLIKE) },
            )
            feedback.failure?.let {
                LightText(
                    text = it.message(),
                    variant = LightTextVariant.Detail,
                    align = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 1f.gridUnitsAsDp()),
                )
            }
            KelpActionBar {
                KelpActionIcon(
                    icon = LightIcons.SHUFFLE,
                    contentDescription = if (playback.shuffle) "Shuffle on" else "Shuffle off",
                    onClick = { viewModel.control(PlayerCommand.ToggleShuffle) },
                )
                KelpActionIcon(
                    icon = LightIcons.REWIND,
                    contentDescription = "Previous",
                    onClick = { viewModel.control(PlayerCommand.Previous) },
                )
                KelpActionIcon(
                    icon = if (playback.playWhenReady) LightIcons.PAUSE else LightIcons.PLAY,
                    contentDescription = if (playback.playWhenReady) "Pause" else "Play",
                    onClick = { viewModel.control(PlayerCommand.TogglePlayPause) },
                )
                KelpActionIcon(
                    icon = LightIcons.FAST_FORWARD,
                    contentDescription = "Next",
                    onClick = { viewModel.control(PlayerCommand.Next) },
                )
                KelpActionIcon(
                    icon = LightIcons.LOOP,
                    contentDescription = playback.repeatMode.description,
                    onClick = { viewModel.control(PlayerCommand.CycleRepeat) },
                )
            }
        }
    }

    @Composable
    private fun FeedbackActions(
        feedback: PlayerViewModel.FeedbackUiState,
        permissions: FeedbackPermissions,
        onLike: () -> Unit,
        onDislike: () -> Unit,
    ) {
        val likeAvailable = feedback.likeAvailable(permissions)
        val dislikeAvailable = feedback.dislikeAvailable(permissions)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 1f.gridUnitsAsDp()),
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            FeedbackAction(
                icon = if (feedback.liked == true) LightIcons.STAR else LightIcons.STAR_OUTLINE,
                label = feedback.likeLabel(permissions),
                alpha = feedback.controlAlpha(likeAvailable, feedback.liked),
                enabled = likeAvailable && feedback.pending == null,
                onClick = onLike,
            )
            FeedbackAction(
                // No heart or thumb glyph exists in the SDK set: a star reads as "kept", and a
                // circle-slash reads as "blocked". Neither invents a glyph; the label and ink
                // weight carry the state, as every other inactive/selected control does.
                icon = LightIcons.DENY,
                label = feedback.dislikeLabel(permissions),
                alpha = feedback.controlAlpha(dislikeAvailable, feedback.disliked),
                enabled = dislikeAvailable && feedback.pending == null,
                onClick = onDislike,
            )
        }
    }

    @Composable
    private fun RowScope.FeedbackAction(
        icon: LightIconConfiguration,
        label: String,
        alpha: Float,
        enabled: Boolean,
        onClick: () -> Unit,
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .lightClickable(enabled = enabled, onClickLabel = label, onClick = onClick)
                .padding(vertical = 0.5f.gridUnitsAsDp())
                .alpha(alpha),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            LightIcon(
                icon = icon,
                size = 1.75f,
                contentDescription = null,
            )
            Spacer(modifier = Modifier.width(0.4f.gridUnitsAsDp()))
            LightText(
                text = label,
                variant = LightTextVariant.Fine,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }

    @Composable
    private fun Message(message: String) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 2f.gridUnitsAsDp()),
            contentAlignment = Alignment.Center,
        ) {
            LightText(text = message, variant = LightTextVariant.Copy, align = TextAlign.Center)
        }
    }

    private val RepeatMode.description: String
        get() = when (this) {
            RepeatMode.Off -> "Repeat off"
            RepeatMode.All -> "Repeat all"
            RepeatMode.One -> "Repeat one"
        }

}

class UpNextScreen(sealedActivity: SealedLightActivity) :
    LightScreen<Unit, PlayerViewModel>(sealedActivity) {
    override val viewModelClass: Class<PlayerViewModel>
        get() = PlayerViewModel::class.java

    override fun createViewModel(): PlayerViewModel = PlayerViewModel()

    @Composable
    override fun Content() {
        val colors by LightThemeController.colors.collectAsState()
        val state by viewModel.state.collectAsState()
        val upcoming = state.playback
            ?.let { it.queue.drop(it.currentIndex + 1) }
            .orEmpty()

        LightTheme(colors = colors) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(LightThemeTokens.colors.background),
            ) {
                LightTopBar(
                    leftButton = LightBarButton.LightIcon(
                        icon = LightIcons.BACK,
                        onClick = { goBack() },
                        contentDescription = "Back",
                    ),
                    center = LightTopBarCenter.Text("Up Next"),
                )
                when {
                    state.loading -> UpNextMessage("Loading…")
                    state.error != null && state.playback == null ->
                        UpNextMessage(state.error!!.message)
                    upcoming.isEmpty() -> UpNextMessage("Nothing else is queued.")
                    else -> LightScrollView(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(start = 1f.gridUnitsAsDp()),
                    ) {
                        upcoming.forEach { TrackRow(it) }
                    }
                }
            }
        }
    }

    @Composable
    private fun UpNextMessage(message: String) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 2f.gridUnitsAsDp()),
            contentAlignment = Alignment.Center,
        ) {
            LightText(text = message, variant = LightTextVariant.Copy, align = TextAlign.Center)
        }
    }
}
