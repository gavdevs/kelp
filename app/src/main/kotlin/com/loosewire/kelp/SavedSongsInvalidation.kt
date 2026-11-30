package com.loosewire.kelp

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * In-memory hint that the saved-song and Home favorite lists are stale after a
 * like or unlike. Screens check it when their lifecycle asks them to show, so
 * the next load refreshes those two lists without discarding the rest of the
 * catalog cache.
 */
internal object SavedSongsInvalidation {
    private val _version = MutableStateFlow(0L)
    val version: StateFlow<Long> = _version.asStateFlow()

    fun notifyChanged() {
        _version.value += 1
    }
}
