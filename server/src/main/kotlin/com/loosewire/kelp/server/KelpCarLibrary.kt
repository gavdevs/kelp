package com.loosewire.kelp.server

import com.loosewire.kelp.protocol.ArtistReleaseSection
import com.loosewire.kelp.protocol.ArtistSummary
import com.loosewire.kelp.protocol.Page
import com.loosewire.kelp.protocol.PlaylistSummary
import com.loosewire.kelp.protocol.ReleaseSummary
import com.loosewire.kelp.protocol.ReleaseType
import com.loosewire.kelp.protocol.StartPlaybackRequest
import com.loosewire.kelp.protocol.TrackSummary
import com.thelightphone.sdk.audio.LightAudioLibrary
import com.thelightphone.sdk.audio.LightAudioLibraryItem
import java.util.Base64
import java.util.logging.Logger
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

/** Worker-thread adapter. Browse state is separate from the SDK queue and never mutates playback. */
internal class KelpCarLibrary(
    private val currentCatalog: () -> Catalog?,
    private val startPlayback: (Catalog, StartPlaybackRequest) -> Boolean,
    private val log: (String) -> Unit = { logger.warning(it) },
    private val continuousPlayback: suspend () -> Boolean = { true },
) : LightAudioLibrary {
    private val lock = Any()
    private var session: Catalog? = null
    private var signedOutLogged = false
    private val folders = mutableMapOf<CarMediaId, Folder>()
    private val contexts = mutableMapOf<String, PlaybackContext>()
    private val albums = mutableMapOf<String, ReleaseSummary>()
    private val playlists = mutableMapOf<String, PlaylistSummary>()
    private val artists = mutableMapOf<String, ArtistSummary>()

    override fun onGetRoot(): List<LightAudioLibraryItem> = guarded(emptyList()) {
        listOf(
            folder(CarMediaId(CarMediaKind.Playlists), "Playlists"),
            folder(CarMediaId(CarMediaKind.Artists), "Artists"),
            folder(CarMediaId(CarMediaKind.Albums), "Albums", grid = true),
            folder(CarMediaId(CarMediaKind.Songs), "Songs"),
            folder(CarMediaId(CarMediaKind.Mixes), "Mixes"),
        )
    }

    override fun onGetChildren(parentId: String): List<LightAudioLibraryItem> {
        if (parentId == "root") return onGetRoot()
        return guarded(emptyList()) { catalog ->
            val parent = requireNotNull(CarMediaId.parse(parentId)) { "Invalid media id" }
            if (parent.kind == CarMediaKind.Artist) {
                listOf(
                    folder(CarMediaId(CarMediaKind.ArtistAlbums, parent.id), "Albums", grid = true),
                    folder(CarMediaId(CarMediaKind.ArtistTracks, parent.id), "Songs"),
                )
            } else {
                val page = page(catalog, parent)
                remember(page)
                page.items.map { it.item }
            }
        }
    }

    override fun onSearch(query: String): List<LightAudioLibraryItem> {
        if (query.isBlank()) return emptyList()
        return guarded(emptyList()) { catalog ->
            val id = Base64.getUrlEncoder().withoutPadding().encodeToString(query.trim().toByteArray(Charsets.UTF_8))
            val parent = CarMediaId(CarMediaKind.Search, id)
            // A repeated query is a fresh catalog search, never another query's stale results.
            folders.remove(parent)
            page(catalog, parent).items.map { it.item }
        }
    }

    override fun onPlayMediaId(mediaId: String): Boolean = guarded(false) { catalog ->
        val id = requireNotNull(CarMediaId.parse(mediaId)) { "Invalid media id" }
        require(id.page == 0) { "Continuation is not playable" }
        val context: PlaybackContext
        val index: Int
        when (id.kind) {
            CarMediaKind.Track -> {
                context = contexts[id.id] ?: savedContext(catalog, checkNotNull(id.id))
                    ?: error("Track context is unavailable")
                index = context.tracks.indexOfFirst { it.id == id.id }
            }
            CarMediaKind.Album, CarMediaKind.Playlist, CarMediaKind.Mix -> {
                val tracks = mutableListOf<TrackSummary>()
                var number = 0
                var loaded: BrowsePage
                do {
                    loaded = page(catalog, id.copy(page = number++))
                    tracks += loaded.tracks
                } while (loaded.hasMore)
                context = PlaybackContext(tracks, sourceName(id))
                index = 0
            }
            CarMediaKind.Songs, CarMediaKind.ArtistTracks -> {
                val loaded = page(catalog, id)
                context = PlaybackContext(loaded.tracks, sourceName(id))
                index = 0
            }
            else -> error("Media id is not playable")
        }
        require(context.tracks.isNotEmpty() && index in context.tracks.indices) { "No matching song" }
        val started = startPlayback(
            catalog,
            StartPlaybackRequest(
                context.tracks,
                index,
                context.sourceName,
                continuousPlayback = continuousPlayback(),
            ),
        )
        if (!started) log("Car library playback refused")
        started
    }

    private suspend fun savedContext(catalog: Catalog, trackId: String): PlaybackContext? {
        val saved = CarMediaId(CarMediaKind.Songs)
        val loaded = folders[saved]?.pages?.values?.lastOrNull { page -> page.tracks.any { it.id == trackId } }
            ?: page(catalog, saved)
        return if (loaded.tracks.any { it.id == trackId }) PlaybackContext(loaded.tracks, "Songs") else null
    }

    private fun remember(page: BrowsePage) {
        if (page.tracks.isEmpty()) return
        val context = PlaybackContext(page.tracks, page.sourceName)
        page.tracks.forEach { contexts[it.id] = context }
    }

    private suspend fun page(catalog: Catalog, requested: CarMediaId): BrowsePage {
        val base = requested.copy(page = 0)
        val state = folders.getOrPut(base) { Folder() }
        state.pages[requested.page]?.let { return it }
        // Continuations are published only after their predecessor. Never fetch an arbitrary deep page.
        require(requested.page == state.pages.size) { "Unknown continuation" }
        if (!state.started || state.pending.size < PAGE_SIZE && !state.finished) fetch(catalog, base, state)
        // Mix headings share a page when groups fit; never prefetch a group's next catalog cursor.
        while (base.kind == CarMediaKind.Mixes && state.pending.size < PAGE_SIZE &&
            !state.finished && state.cursor == null
        ) {
            fetch(catalog, base, state)
        }
        val hasMore = state.pending.size > PAGE_SIZE || !state.finished
        val count = minOf(state.pending.size, if (hasMore) PAGE_SIZE - 1 else PAGE_SIZE)
        val entries = ArrayList<Entry>(count + if (hasMore) 1 else 0)
        repeat(count) { entries += state.pending.removeFirst() }
        if (hasMore) entries += Entry(folder(base.copy(page = requested.page + 1), "More"))
        return BrowsePage(entries, entries.mapNotNull { it.track }, sourceName(base), hasMore).also {
            state.pages[requested.page] = it
        }
    }

    private suspend fun fetch(catalog: Catalog, parent: CarMediaId, state: Folder) {
        check(!state.finished) { "Folder is exhausted" }
        val cursorKey = "${state.mixGroup}:${state.cursor}"
        check(cursorKey !in state.cursors) { "Repeated catalog cursor" }
        val result: Page<Entry> = when (parent.kind) {
            CarMediaKind.Albums -> catalog.collection(state.cursor).map { album(catalog, it) }
            CarMediaKind.Artists -> catalog.artists(state.cursor).map(::artist)
            CarMediaKind.Songs -> catalog.tracks(state.cursor).map { track(catalog, it) }
            CarMediaKind.Playlists -> catalog.playlists(state.cursor).map { playlist(catalog, it, false) }
            CarMediaKind.Mixes -> {
                val group = CarMixGroup.entries[state.mixGroup]
                catalog.mixes(group, state.cursor).map { playlist(catalog, it, true, group.title) }
            }
            CarMediaKind.Album -> catalog.albumTracks(albumSummary(parent), state.cursor)
                .numbered(catalog, state)
            CarMediaKind.Playlist, CarMediaKind.Mix -> catalog.playlistTracks(playlistSummary(parent), state.cursor)
                .numbered(catalog, state)
            CarMediaKind.ArtistAlbums -> catalog.artistReleases(
                artistSummary(parent), ArtistReleaseSection.Albums, state.cursor,
            ).map { album(catalog, it) }
            CarMediaKind.ArtistTracks -> catalog.artistTracks(artistSummary(parent), state.cursor)
                .numbered(catalog, state)
            CarMediaKind.Search -> {
                val query = String(Base64.getUrlDecoder().decode(checkNotNull(parent.id)), Charsets.UTF_8)
                require(query.isNotBlank()) { "Blank search" }
                val hits = catalog.search(query)
                Page(
                    hits.tracks.map { track(catalog, it) } + hits.releases.map { album(catalog, it) } +
                        hits.artists.map(::artist) + hits.playlists.map { playlist(catalog, it, false) },
                    null,
                )
            }
            else -> error("Media id has no children")
        }
        state.cursors.add(cursorKey)
        state.pending.addAll(result.items)
        state.started = true
        state.cursor = result.nextCursor
        state.finished = result.nextCursor == null
        if (parent.kind == CarMediaKind.Mixes && state.finished && state.mixGroup < CarMixGroup.entries.lastIndex) {
            state.mixGroup++
            state.finished = false
        }
    }

    private fun album(catalog: Catalog, summary: ReleaseSummary): Entry {
        albums[summary.id] = summary
        return Entry(LightAudioLibraryItem(
            mediaId = CarMediaId(CarMediaKind.Album, summary.id).format(),
            title = summary.title,
            subtitle = summary.artistName,
            artworkUri = catalog.artworkUri(CatalogArtworkKind.Album, summary.id),
            browsable = true, playable = true, grid = true,
        ))
    }

    private fun artist(summary: ArtistSummary): Entry {
        artists[summary.id] = summary
        return Entry(folder(CarMediaId(CarMediaKind.Artist, summary.id), summary.name))
    }

    private fun playlist(catalog: Catalog, summary: PlaylistSummary, mix: Boolean, group: String? = null): Entry {
        playlists[summary.id] = summary
        return Entry(LightAudioLibraryItem(
            mediaId = CarMediaId(if (mix) CarMediaKind.Mix else CarMediaKind.Playlist, summary.id).format(),
            title = summary.name,
            subtitle = summary.description,
            artworkUri = catalog.artworkUri(CatalogArtworkKind.Playlist, summary.id),
            browsable = true, playable = true, groupTitle = group,
        ))
    }

    private fun track(catalog: Catalog, summary: TrackSummary, number: Int? = null): Entry = Entry(
        LightAudioLibraryItem(
            mediaId = CarMediaId(CarMediaKind.Track, summary.id).format(),
            title = summary.title,
            subtitle = if (number == null) summary.artistName else "$number. ${summary.artistName}",
            artworkUri = catalog.artworkUri(CatalogArtworkKind.Track, summary.id),
            browsable = false, playable = true,
        ),
        summary,
    )

    private fun Page<TrackSummary>.numbered(catalog: Catalog, state: Folder): Page<Entry> =
        map { track(catalog, it, ++state.trackNumber) }

    private fun <T> Page<T>.map(transform: (T) -> Entry): Page<Entry> = Page(items.map(transform), nextCursor)

    private fun albumSummary(id: CarMediaId): ReleaseSummary = albums[id.id]
        ?: ReleaseSummary(checkNotNull(id.id), "Album", "", ReleaseType.Album, 0)

    private fun playlistSummary(id: CarMediaId): PlaylistSummary = playlists[id.id]
        ?: PlaylistSummary(checkNotNull(id.id), if (id.kind == CarMediaKind.Mix) "Mix" else "Playlist")

    private fun artistSummary(id: CarMediaId): ArtistSummary = artists[id.id]
        ?: ArtistSummary(checkNotNull(id.id), "Artist")

    private fun sourceName(id: CarMediaId): String = when (id.kind) {
        CarMediaKind.Album -> albumSummary(id).title
        CarMediaKind.Playlist, CarMediaKind.Mix -> playlistSummary(id).name
        CarMediaKind.ArtistTracks -> artistSummary(id).name
        else -> "Songs"
    }

    private fun <T> guarded(empty: T, call: suspend (Catalog) -> T): T = synchronized(lock) {
        try {
            val catalog = currentCatalog()
            if (catalog !== session) {
                folders.clear()
                contexts.clear()
                albums.clear()
                playlists.clear()
                artists.clear()
                session = catalog
            }
            if (catalog == null) {
                if (!signedOutLogged) log("Car library unavailable: signed out")
                signedOutLogged = true
                empty
            } else {
                signedOutLogged = false
                runBlocking { withTimeout(10_000L) { call(catalog) } }
            }
        } catch (error: Exception) {
            // Exception messages and requested ids can contain private upstream data.
            log("Car library request refused: ${error.javaClass.simpleName}")
            empty
        }
    }

    private class Folder {
        val pending = ArrayDeque<Entry>()
        val pages = mutableMapOf<Int, BrowsePage>()
        val cursors = mutableSetOf<String>()
        var started = false
        var finished = false
        var cursor: String? = null
        var mixGroup = 0
        var trackNumber = 0
    }

    private data class Entry(val item: LightAudioLibraryItem, val track: TrackSummary? = null)
    private data class BrowsePage(
        val items: List<Entry>,
        val tracks: List<TrackSummary>,
        val sourceName: String,
        val hasMore: Boolean,
    )
    private data class PlaybackContext(val tracks: List<TrackSummary>, val sourceName: String)

    private companion object {
        const val PAGE_SIZE = 50
        val logger: Logger = Logger.getLogger(KelpCarLibrary::class.java.name)

        fun folder(id: CarMediaId, title: String, grid: Boolean = false): LightAudioLibraryItem =
            LightAudioLibraryItem(id.format(), title, browsable = true, playable = false, grid = grid)
    }
}
