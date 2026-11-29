package com.loosewire.kelp.server

import com.loosewire.kelp.protocol.AlbumDetail
import com.loosewire.kelp.protocol.ArtistDetail
import com.loosewire.kelp.protocol.ArtistReleaseSection
import com.loosewire.kelp.protocol.ArtistSummary
import com.loosewire.kelp.protocol.HomeFeed
import com.loosewire.kelp.protocol.Page
import com.loosewire.kelp.protocol.PlaylistDetail
import com.loosewire.kelp.protocol.PlaylistSummary
import com.loosewire.kelp.protocol.ReleaseSummary
import com.loosewire.kelp.protocol.ReleaseType
import com.loosewire.kelp.protocol.SearchResults
import com.loosewire.kelp.protocol.SearchSection
import com.loosewire.kelp.protocol.StartPlaybackRequest
import com.loosewire.kelp.protocol.TrackSummary
import com.thelightphone.sdk.audio.LightAudioLibraryItem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class KelpCarLibraryTest {

    // ---------------------------------------------------------------- root

    @Test
    fun rootListsFiveAreasInContractOrderWithHints() {
        val harness = Harness(FakeCatalog())

        val root = harness.library.onGetRoot()

        assertEquals(
            listOf("playlists", "artists", "albums", "songs", "mixes"),
            root.map { it.mediaId },
        )
        assertEquals(
            listOf("Playlists", "Artists", "Albums", "Songs", "Mixes"),
            root.map { it.title },
        )
        assertEquals(listOf(true, true, true, true, true), root.map { it.browsable })
        assertEquals(listOf(false, false, false, false, false), root.map { it.playable })
        assertEquals(listOf(false, false, true, false, false), root.map { it.grid })
        assertTrue(harness.requests.isEmpty())
    }

    @Test
    fun rootIdAlsoReturnsTheRootAreas() {
        val harness = Harness(FakeCatalog())

        assertEquals(
            harness.library.onGetRoot().map { it.mediaId },
            harness.library.onGetChildren("root").map { it.mediaId },
        )
    }

    @Test
    fun signedOutLibraryIsEmptyAndLogsOncePerStretch() {
        val harness = Harness(null)

        assertTrue(harness.library.onGetRoot().isEmpty())
        assertTrue(harness.library.onGetRoot().isEmpty())
        assertTrue(harness.library.onGetChildren("songs").isEmpty())
        assertFalse(harness.library.onPlayMediaId("songs"))
        assertTrue(harness.library.onSearch("anything").isEmpty())
        assertTrue(harness.requests.isEmpty())
        assertEquals(1, harness.logs.size)
        assertTrue(harness.logs.single().isNotBlank())
    }

    // ------------------------------------------------------------- folders

    @Test
    fun collectionFoldersUseCatalogOrderAndExactTitles() {
        val catalog = FakeCatalog()
        catalog.artistPages[null] = Page(
            listOf(
                ArtistSummary("ar1", "Artist One"),
                ArtistSummary("ar2", "Artist Two"),
            ),
            null,
        )
        catalog.releasePages[null] = Page(
            listOf(
                ReleaseSummary("al1", "Album One", "Artist One", ReleaseType.Album, 2),
                ReleaseSummary("al2", "Album Two", "Artist Two", ReleaseType.Ep, 1),
            ),
            null,
        )
        catalog.playlistPages[null] = Page(
            listOf(
                PlaylistSummary("pl1", "Playlist One", itemCount = 2),
                PlaylistSummary("pl2", "Playlist Two", itemCount = 1),
            ),
            null,
        )
        catalog.trackPages[null] = Page(
            listOf(
                track("t1", "Song One", "Artist One"),
                track("t2", "Song Two", "Artist Two"),
            ),
            null,
        )
        catalog.setArtwork(CatalogArtworkKind.Album, "al1", "https://img/album-al1")
        catalog.setArtwork(CatalogArtworkKind.Playlist, "pl1", "https://img/playlist-pl1")
        catalog.setArtwork(CatalogArtworkKind.Track, "t1", "https://img/track-t1")
        val harness = Harness(catalog)

        val artists = harness.library.onGetChildren("artists")
        assertEquals(listOf("artists:ar1", "artists:ar2"), artists.map { it.mediaId })
        assertEquals(listOf("Artist One", "Artist Two"), artists.map { it.title })
        assertTrue(artists.all { it.browsable })
        assertTrue(artists.none { it.playable })
        assertEquals(listOf<String?>(null, null), artists.map { it.artworkUri })

        val albums = harness.library.onGetChildren("albums")
        assertEquals(listOf("albums:al1", "albums:al2"), albums.map { it.mediaId })
        assertEquals(listOf("Album One", "Album Two"), albums.map { it.title })
        assertTrue(albums.all { it.browsable && it.playable && it.grid })
        assertEquals("https://img/album-al1", albums.first().artworkUri)

        val playlists = harness.library.onGetChildren("playlists")
        assertEquals(listOf("playlists:pl1", "playlists:pl2"), playlists.map { it.mediaId })
        assertEquals(listOf("Playlist One", "Playlist Two"), playlists.map { it.title })
        assertTrue(playlists.all { it.browsable && it.playable })
        assertEquals("https://img/playlist-pl1", playlists.first().artworkUri)

        val songs = harness.library.onGetChildren("songs")
        assertEquals(listOf("track:t1", "track:t2"), songs.map { it.mediaId })
        assertEquals(listOf("Song One", "Song Two"), songs.map { it.title })
        assertTrue(songs.none { it.browsable })
        assertTrue(songs.all { it.playable })
        assertEquals("https://img/track-t1", songs.first().artworkUri)

        assertEquals(listOf<String?>(null), catalog.artistCursors)
        assertEquals(listOf<String?>(null), catalog.releaseCursors)
        assertEquals(listOf<String?>(null), catalog.playlistCursors)
        assertEquals(listOf<String?>(null), catalog.trackCursors)
        assertTrue(harness.requests.isEmpty())
    }

    @Test
    fun artistFolderOffersAlbumsAndSongsContainers() {
        val catalog = richCatalog()
        val harness = Harness(catalog)
        harness.library.onGetChildren("artists")

        val folders = harness.library.onGetChildren("artists:ar1")
        assertEquals(
            listOf("artists:ar1:albums", "artists:ar1:tracks"),
            folders.map { it.mediaId },
        )
        assertEquals(listOf("Albums", "Songs"), folders.map { it.title })
        assertTrue(folders.all { it.browsable })
        assertTrue(folders.none { it.playable })

        val releases = harness.library.onGetChildren("artists:ar1:albums")
        assertEquals(listOf("albums:al1"), releases.map { it.mediaId })
        assertEquals(listOf("Album One"), releases.map { it.title })
        assertTrue(releases.all { it.browsable && it.playable && it.grid })
        assertEquals("https://img/album-al1", releases.single().artworkUri)

        val tracks = harness.library.onGetChildren("artists:ar1:tracks")
        assertEquals(listOf("track:at1", "track:at2"), tracks.map { it.mediaId })
        assertEquals(listOf("Artist Track One", "Artist Track Two"), tracks.map { it.title })
        assertTrue(tracks.none { it.browsable })
        assertTrue(tracks.all { it.playable })
        assertEquals("https://img/track-at1", tracks.first().artworkUri)
        assertTrue(harness.requests.isEmpty())
    }

    @Test
    fun mixesAreGroupedInDailyDiscoveryNewReleaseOrder() {
        val catalog = richCatalog()
        val harness = Harness(catalog)

        val mixes = harness.library.onGetChildren("mixes")

        assertEquals(
            listOf("mixes:mix1", "mixes:mix2"),
            mixes.map { it.mediaId },
        )
        assertEquals(listOf("Daily Mix One", "Discovery Mix One"), mixes.map { it.title })
        assertEquals(
            listOf("Daily mixes", "Discovery mixes"),
            mixes.map { it.groupTitle },
        )
        assertTrue(mixes.all { it.browsable && it.playable })
        assertEquals("https://img/playlist-mix1", mixes.first().artworkUri)
        assertEquals(
            listOf<Pair<CarMixGroup, String?>>(
                CarMixGroup.Daily to null,
                CarMixGroup.Discovery to null,
                CarMixGroup.NewRelease to null,
            ),
            catalog.mixCalls,
        )
        assertTrue(harness.requests.isEmpty())
    }

    @Test
    fun artworkLookupsAreForwardedToEveryBrowsableItemKind() {
        val catalog = richCatalog()
        val harness = Harness(catalog)
        harness.library.onGetChildren("albums")
        harness.library.onGetChildren("playlists")
        harness.library.onGetChildren("mixes")
        harness.library.onGetChildren("songs")

        val album = harness.library.onGetChildren("albums").first()
        val albumTracks = harness.library.onGetChildren("albums:al1")
        val playlist = harness.library.onGetChildren("playlists").first()
        val playlistTracks = harness.library.onGetChildren("playlists:pl1")
        val mix = harness.library.onGetChildren("mixes").first()
        val songs = harness.library.onGetChildren("songs")

        assertEquals("https://img/album-al1", album.artworkUri)
        assertEquals(
            listOf("https://img/track-a1", "https://img/track-a2", "https://img/track-a3"),
            albumTracks.map { it.artworkUri },
        )
        assertEquals("https://img/playlist-pl1", playlist.artworkUri)
        assertEquals(
            listOf("https://img/track-p1", "https://img/track-p2"),
            playlistTracks.map { it.artworkUri },
        )
        assertEquals("https://img/playlist-mix1", mix.artworkUri)
        assertEquals(
            listOf("https://img/track-s1", "https://img/track-s2", "https://img/track-s3"),
            songs.map { it.artworkUri },
        )
    }

    // ------------------------------------------------------------- paging

    @Test
    fun continuationFetchesNextCursorLazilyAndCachesRepeatedRequests() {
        val catalog = FakeCatalog()
        catalog.trackPages[null] = Page((0 until 10).map { track("t$it") }, "cursor-1")
        catalog.trackPages["cursor-1"] = Page((10 until 12).map { track("t$it") }, null)
        val harness = Harness(catalog)

        val first = harness.library.onGetChildren("songs")

        assertTrue(first.size <= 50)
        assertEquals((0 until 10).map { "track:t$it" }, first.dropLast(1).map { it.mediaId })
        val more = first.last()
        assertEquals("songs:page:1", more.mediaId)
        assertEquals(CarMediaId(CarMediaKind.Songs, page = 1), CarMediaId.parse(more.mediaId))
        assertTrue(more.browsable)
        assertFalse(more.playable)
        assertEquals(listOf<String?>(null), catalog.trackCursors)

        val repeated = harness.library.onGetChildren("songs")
        assertEquals(first.map { it.mediaId }, repeated.map { it.mediaId })
        assertEquals(listOf<String?>(null), catalog.trackCursors)

        val second = harness.library.onGetChildren("songs:page:1")
        assertEquals(listOf("track:t10", "track:t11"), second.map { it.mediaId })
        assertTrue(second.none { it.browsable })
        assertEquals(listOf<String?>(null, "cursor-1"), catalog.trackCursors)

        val repeatedSecond = harness.library.onGetChildren("songs:page:1")
        assertEquals(second.map { it.mediaId }, repeatedSecond.map { it.mediaId })
        assertEquals(listOf<String?>(null, "cursor-1"), catalog.trackCursors)
    }

    @Test
    fun largeAlbumCatalogPageSplitsAcrossContinuationsWithoutLoss() {
        val catalog = FakeCatalog()
        val albums = (0 until 120).map {
            ReleaseSummary("al$it", "Album $it", "Artist", ReleaseType.Album, 1)
        }
        catalog.releasePages[null] = Page(albums, null)
        val harness = Harness(catalog)

        val first = harness.library.onGetChildren("albums")
        assertEquals(50, first.size)
        assertEquals((0 until 49).map { "albums:al$it" }, first.dropLast(1).map { it.mediaId })
        assertEquals("albums:page:1", first.last().mediaId)
        assertTrue(first.last().browsable)
        assertFalse(first.last().playable)

        val second = harness.library.onGetChildren("albums:page:1")
        assertEquals(50, second.size)
        assertEquals((49 until 98).map { "albums:al$it" }, second.dropLast(1).map { it.mediaId })
        assertEquals("albums:page:2", second.last().mediaId)

        val third = harness.library.onGetChildren("albums:page:2")
        assertEquals((98 until 120).map { "albums:al$it" }, third.map { it.mediaId })
        assertTrue(third.none { it.mediaId.contains(":page:") })

        val delivered = buildList {
            addAll(first.dropLast(1))
            addAll(second.dropLast(1))
            addAll(third)
        }
        assertEquals((0 until 120).map { "albums:al$it" }, delivered.map { it.mediaId })
        assertEquals(120, delivered.map { it.mediaId }.toSet().size)
        assertEquals(listOf<String?>(null), catalog.releaseCursors)
    }

    @Test
    fun playlistContinuationCarriesThePlaylistIdInItsMediaId() {
        val catalog = richCatalog()
        catalog.playlistTrackPages["pl1" to null] = Page(
            (0 until 60).map { track("p$it", "Playlist Song $it", "Playlist Artist") },
            null,
        )
        val harness = Harness(catalog)
        harness.library.onGetChildren("playlists")

        val first = harness.library.onGetChildren("playlists:pl1")
        assertEquals(50, first.size)
        assertEquals(
            (0 until 49).map { "track:p$it" },
            first.dropLast(1).map { it.mediaId },
        )
        assertEquals("playlists:pl1:page:1", first.last().mediaId)
        assertEquals(
            CarMediaId(CarMediaKind.Playlist, "pl1", page = 1),
            CarMediaId.parse(first.last().mediaId),
        )

        val second = harness.library.onGetChildren("playlists:pl1:page:1")
        assertEquals((49 until 60).map { "track:p$it" }, second.map { it.mediaId })
        assertTrue(second.none { it.mediaId.contains(":page:") })
    }

    @Test
    fun repeatedCatalogCursorIsSafelyRefused() {
        val catalog = FakeCatalog()
        catalog.trackPages[null] = Page((0 until 10).map { track("t$it") }, "loop")
        catalog.trackPages["loop"] = Page((10 until 15).map { track("t$it") }, "loop")
        val harness = Harness(catalog)

        val first = harness.library.onGetChildren("songs")
        assertEquals(11, first.size)
        assertEquals("songs:page:1", first.last().mediaId)

        val second = harness.library.onGetChildren("songs:page:1")
        assertEquals((10 until 15).map { "track:t$it" }, second.dropLast(1).map { it.mediaId })
        assertEquals("songs:page:2", second.last().mediaId)

        val third = harness.library.onGetChildren("songs:page:2")

        assertTrue(third.isEmpty())
        assertEquals(1, catalog.trackCursors.count { it == "loop" })
        assertEquals(1, harness.logs.size)

        val repeated = harness.library.onGetChildren("songs:page:2")
        assertTrue(repeated.isEmpty())
        assertEquals(1, catalog.trackCursors.count { it == "loop" })
        assertEquals(2, harness.logs.size)
    }

    @Test
    fun pagesAlwaysHoldAtMostFiftyEntriesIncludingMore() {
        val catalog = FakeCatalog()
        catalog.trackPages[null] = Page((0 until 200).map { track("t$it") }, null)
        val harness = Harness(catalog)

        val pages = mutableListOf<List<LightAudioLibraryItem>>()
        var current = "songs"
        while (true) {
            val items = harness.library.onGetChildren(current)
            pages += items
            assertTrue(items.size <= 50, "page $current had ${items.size} entries")
            val more = items.lastOrNull()?.takeIf { it.browsable } ?: break
            current = more.mediaId
        }

        assertEquals(5, pages.size)
        assertEquals(200, pages.sumOf { it.count { item -> !item.browsable } })
    }

    // ------------------------------------------------------------- search

    @Test
    fun blankSearchNeverLooksUpTheCatalogOrStartsPlayback() {
        val catalog = richCatalog()
        val harness = Harness(catalog)

        assertTrue(harness.library.onSearch("").isEmpty())
        assertTrue(harness.library.onSearch("   ").isEmpty())
        assertTrue(harness.library.onSearch("\n\t").isEmpty())

        assertEquals(0, harness.lookups)
        assertTrue(catalog.searchCalls.isEmpty())
        assertTrue(catalog.searchPageCalls.isEmpty())
        assertTrue(harness.requests.isEmpty())
    }

    @Test
    fun searchMapsCatalogResultsPerTypeAndCanPlaySavedTrackFallback() {
        val catalog = richCatalog()
        catalog.searchResults = SearchResults(
            artists = listOf(ArtistSummary("ar2", "Artist Two"), ArtistSummary("ar1", "Artist One")),
            releases = listOf(
                ReleaseSummary("al2", "Album Two", "Artist Two", ReleaseType.Album, 2),
                ReleaseSummary("al1", "Album One", "Artist One", ReleaseType.Album, 3),
            ),
            tracks = listOf(track("s2", "Song Two"), track("s1", "Song One")),
            playlists = listOf(
                PlaylistSummary("pl2", "Playlist Two"),
                PlaylistSummary("pl1", "Playlist One"),
            ),
        )
        val harness = Harness(catalog)

        val results = harness.library.onSearch("night")

        assertEquals(
            listOf("artists:ar2", "artists:ar1"),
            results.filter { it.mediaId.startsWith("artists:") }.map { it.mediaId },
        )
        assertEquals(
            listOf("albums:al2", "albums:al1"),
            results.filter { it.mediaId.startsWith("albums:") }.map { it.mediaId },
        )
        assertEquals(
            listOf("playlists:pl2", "playlists:pl1"),
            results.filter { it.mediaId.startsWith("playlists:") }.map { it.mediaId },
        )
        assertEquals(
            listOf("track:s2", "track:s1"),
            results.filter { it.mediaId.startsWith("track:") }.map { it.mediaId },
        )

        val byId = results.associateBy { it.mediaId }
        assertEquals("Artist Two", byId.getValue("artists:ar2").title)
        assertEquals("Album Two", byId.getValue("albums:al2").title)
        assertEquals("Playlist Two", byId.getValue("playlists:pl2").title)
        assertEquals("Song Two", byId.getValue("track:s2").title)
        assertTrue(byId.getValue("artists:ar2").browsable)
        assertFalse(byId.getValue("artists:ar2").playable)
        assertTrue(byId.getValue("albums:al2").browsable)
        assertTrue(byId.getValue("albums:al2").playable)
        assertTrue(byId.getValue("playlists:pl2").playable)
        assertFalse(byId.getValue("track:s2").browsable)
        assertTrue(byId.getValue("track:s2").playable)
        assertTrue(harness.requests.isEmpty())

        assertTrue(harness.library.onPlayMediaId("track:s2"))
        val request = harness.requests.single()
        assertEquals(
            listOf(
                track("s1", "Song One"),
                track("s2", "Song Two"),
                track("s3", "Song Three"),
            ),
            request.tracks,
        )
        assertEquals(1, request.startIndex)
    }

    @Test
    fun searchFailureIsEmptyAndCredentialSafe() {
        val catalog = richCatalog()
        catalog.searchFailure = RuntimeException("Bearer search-super-secret")
        val harness = Harness(catalog)

        assertTrue(harness.library.onSearch("night").isEmpty())

        assertEquals(1, harness.logs.size)
        assertFalse(harness.logs.single().contains("search-super-secret"))
        assertTrue(harness.requests.isEmpty())
    }

    // ------------------------------------------------------------ failures

    @Test
    fun folderFailureIsEmptyAndCredentialSafe() {
        val catalog = richCatalog()
        catalog.failure = RuntimeException("Bearer folder-super-secret")
        val harness = Harness(catalog)

        assertTrue(harness.library.onGetChildren("songs").isEmpty())

        assertEquals(1, harness.logs.size)
        assertFalse(harness.logs.single().contains("folder-super-secret"))
        assertTrue(harness.requests.isEmpty())
    }

    @Test
    fun failedFetchCanBeRetriedOnTheSameParent() {
        val catalog = richCatalog()
        catalog.failure = RuntimeException("Bearer transient-super-secret")
        val harness = Harness(catalog)

        assertTrue(harness.library.onGetChildren("songs").isEmpty())
        assertEquals(1, harness.logs.size)

        catalog.failure = null
        val songs = harness.library.onGetChildren("songs")

        assertEquals(listOf("track:s1", "track:s2", "track:s3"), songs.map { it.mediaId })
        assertEquals(listOf<String?>(null, null), catalog.trackCursors)
        assertEquals(1, harness.logs.size)
    }

    @Test
    fun catalogSupplierFailureIsContained() {
        val logs = mutableListOf<String>()
        val library = KelpCarLibrary(
            currentCatalog = { throw IllegalStateException("Bearer catalog-super-secret") },
            startPlayback = { _, _ -> true },
            log = { logs += it },
        )

        assertTrue(library.onGetRoot().isEmpty())
        assertEquals(1, logs.size)
        assertFalse(logs.single().contains("catalog-super-secret"))

        assertFalse(library.onPlayMediaId("songs"))
        assertEquals(2, logs.size)
        assertTrue(logs.none { it.contains("catalog-super-secret") })
    }

    @Test
    fun refusedAndThrowingPlaybackReturnFalse() {
        val catalog = richCatalog()
        val harness = Harness(catalog)
        harness.library.onGetChildren("songs")
        harness.playbackResult = false

        assertFalse(harness.library.onPlayMediaId("track:s1"))
        assertEquals(1, harness.requests.size)
        assertEquals(1, harness.logs.size)

        harness.playbackFailure = RuntimeException("Bearer playback-super-secret")
        assertFalse(harness.library.onPlayMediaId("track:s2"))

        assertEquals(2, harness.logs.size)
        assertTrue(harness.logs.none { it.contains("playback-super-secret") })
        assertEquals(2, harness.requests.size)
    }

    // ----------------------------------------------------------- playback

    @Test
    fun browsingNeverStartsPlayback() {
        val catalog = richCatalog()
        val harness = Harness(catalog)

        harness.library.onGetRoot()
        harness.library.onGetChildren("root")
        harness.library.onGetChildren("playlists")
        harness.library.onGetChildren("artists")
        harness.library.onGetChildren("albums")
        harness.library.onGetChildren("songs")
        harness.library.onGetChildren("mixes")
        harness.library.onGetChildren("albums:al1")
        harness.library.onGetChildren("playlists:pl1")
        harness.library.onGetChildren("mixes:mix1")
        harness.library.onGetChildren("artists:ar1")
        harness.library.onGetChildren("artists:ar1:albums")
        harness.library.onGetChildren("artists:ar1:tracks")
        harness.library.onSearch("night")

        assertTrue(harness.requests.isEmpty())
    }

    @Test
    fun albumContainerDrainsAllPagesWhileTrackLeafUsesDeliveredPage() {
        val catalog = richCatalog()
        catalog.albumTrackPages["al1" to null] = Page(
            (0 until 3).map { track("a$it", "Album Song $it", "Artist One") },
            null,
        )
        val harness = Harness(catalog)
        harness.library.onGetChildren("albums")

        val tracks = harness.library.onGetChildren("albums:al1")
        assertEquals(listOf("track:a0", "track:a1", "track:a2"), tracks.map { it.mediaId })
        assertEquals(
            listOf("1. Artist One", "2. Artist One", "3. Artist One"),
            tracks.map { it.subtitle },
        )
        assertTrue(tracks.none { it.browsable })
        assertTrue(tracks.all { it.playable })
        assertTrue(harness.requests.isEmpty())

        assertTrue(harness.library.onPlayMediaId("track:a1"))
        val leafRequest = harness.requests.single()
        assertEquals(
            listOf(
                track("a0", "Album Song 0", "Artist One"),
                track("a1", "Album Song 1", "Artist One"),
                track("a2", "Album Song 2", "Artist One"),
            ),
            leafRequest.tracks,
        )
        assertEquals(1, leafRequest.startIndex)
        assertTrue(harness.requestCatalogs.single() === catalog)

        assertTrue(harness.library.onPlayMediaId("albums:al1"))
        val containerRequest = harness.requests.last()
        assertEquals(leafRequest.tracks, containerRequest.tracks)
        assertEquals(0, containerRequest.startIndex)
    }

    @Test
    fun multipageAlbumContainerPlaysTheWholeAlbumAtZero() {
        val catalog = FakeCatalog()
        val album = ReleaseSummary("alLong", "Long Album", "Artist", ReleaseType.Album, 50)
        catalog.releasePages[null] = Page(listOf(album), null)
        catalog.albumTrackPages["alLong" to null] = Page(
            (0 until 30).map { track("long$it", "Long $it") },
            "album-cursor-2",
        )
        catalog.albumTrackPages["alLong" to "album-cursor-2"] = Page(
            (30 until 50).map { track("long$it", "Long $it") },
            null,
        )
        val harness = Harness(catalog)

        assertTrue(harness.library.onPlayMediaId("albums:alLong"))

        val request = harness.requests.single()
        assertEquals((0 until 50).map { track("long$it", "Long $it") }, request.tracks)
        assertEquals(0, request.startIndex)
        assertEquals(
            listOf("alLong" to null, "alLong" to "album-cursor-2"),
            catalog.albumCalls,
        )
    }

    @Test
    fun playlistContainerDrainsAllPagesAndTrackLeafUsesDeliveredPage() {
        val catalog = richCatalog()
        catalog.playlistTrackPages["pl1" to null] = Page(
            listOf(track("p0", "Playlist Song 0", "Playlist Artist")),
            "playlist-cursor-2",
        )
        catalog.playlistTrackPages["pl1" to "playlist-cursor-2"] = Page(
            listOf(track("p1", "Playlist Song 1", "Playlist Artist")),
            null,
        )
        val harness = Harness(catalog)
        harness.library.onGetChildren("playlists")

        val first = harness.library.onGetChildren("playlists:pl1")
        assertEquals(listOf("track:p0", "playlists:pl1:page:1"), first.map { it.mediaId })
        assertEquals(listOf("1. Playlist Artist"), first.dropLast(1).map { it.subtitle })
        val second = harness.library.onGetChildren("playlists:pl1:page:1")
        assertEquals(listOf("track:p1"), second.map { it.mediaId })
        assertEquals(listOf("2. Playlist Artist"), second.map { it.subtitle })

        assertTrue(harness.library.onPlayMediaId("track:p1"))
        val leaf = harness.requests.single()
        assertEquals(listOf("p1"), leaf.tracks.map { it.id })
        assertEquals(0, leaf.startIndex)

        assertTrue(harness.library.onPlayMediaId("playlists:pl1"))
        val container = harness.requests.last()
        assertEquals(listOf("p0", "p1"), container.tracks.map { it.id })
        assertEquals(0, container.startIndex)
        assertEquals(
            listOf("pl1" to null, "pl1" to "playlist-cursor-2"),
            catalog.playlistTrackCalls,
        )
    }

    @Test
    fun mixContainerDrainsAllPagesAndTrackLeafUsesDeliveredPage() {
        val catalog = richCatalog()
        catalog.playlistTrackPages["mix1" to null] = Page(
            listOf(track("m0", "Mix Song 0", "Mix Artist")),
            "mix-cursor-2",
        )
        catalog.playlistTrackPages["mix1" to "mix-cursor-2"] = Page(
            listOf(track("m1", "Mix Song 1", "Mix Artist")),
            null,
        )
        val harness = Harness(catalog)
        harness.library.onGetChildren("mixes")

        val first = harness.library.onGetChildren("mixes:mix1")
        assertEquals(listOf("track:m0", "mixes:mix1:page:1"), first.map { it.mediaId })
        assertEquals(listOf("1. Mix Artist"), first.dropLast(1).map { it.subtitle })
        val second = harness.library.onGetChildren("mixes:mix1:page:1")
        assertEquals(listOf("track:m1"), second.map { it.mediaId })
        assertEquals(listOf("2. Mix Artist"), second.map { it.subtitle })

        assertTrue(harness.library.onPlayMediaId("track:m1"))
        val leaf = harness.requests.single()
        assertEquals(listOf("m1"), leaf.tracks.map { it.id })
        assertEquals(0, leaf.startIndex)

        assertTrue(harness.library.onPlayMediaId("mixes:mix1"))
        assertEquals(0, harness.requests.last().startIndex)
        assertEquals(listOf("m0", "m1"), harness.requests.last().tracks.map { it.id })
        assertEquals(
            listOf("mix1" to null, "mix1" to "mix-cursor-2"),
            catalog.playlistTrackCalls,
        )
    }

    @Test
    fun songsPageAndArtistTracksPagePlayTheirLoadedQueues() {
        val catalog = richCatalog()
        val harness = Harness(catalog)

        val songs = harness.library.onGetChildren("songs")
        assertEquals(listOf("track:s1", "track:s2", "track:s3"), songs.map { it.mediaId })

        assertTrue(harness.library.onPlayMediaId("track:s2"))
        val leaf = harness.requests.single()
        assertEquals(
            listOf(
                track("s1", "Song One"),
                track("s2", "Song Two"),
                track("s3", "Song Three"),
            ),
            leaf.tracks,
        )
        assertEquals(1, leaf.startIndex)

        assertTrue(harness.library.onPlayMediaId("songs"))
        val songsContainer = harness.requests.last()
        assertEquals(leaf.tracks, songsContainer.tracks)
        assertEquals(0, songsContainer.startIndex)
        assertEquals("Songs", songsContainer.sourceName)

        harness.library.onGetChildren("artists")
        harness.library.onGetChildren("artists:ar1")
        val artistTracks = harness.library.onGetChildren("artists:ar1:tracks")
        assertEquals(listOf("track:at1", "track:at2"), artistTracks.map { it.mediaId })

        assertTrue(harness.library.onPlayMediaId("track:at2"))
        val artistLeaf = harness.requests.last()
        assertEquals(
            listOf(
                track("at1", "Artist Track One", "Artist One"),
                track("at2", "Artist Track Two", "Artist One"),
            ),
            artistLeaf.tracks,
        )
        assertEquals(1, artistLeaf.startIndex)

        assertTrue(harness.library.onPlayMediaId("artists:ar1:tracks"))
        val artistContainer = harness.requests.last()
        assertEquals(artistLeaf.tracks, artistContainer.tracks)
        assertEquals(0, artistContainer.startIndex)
    }

    @Test
    fun trackContextSurvivesBrowsingFoldersThatDoNotContainIt() {
        val catalog = richCatalog()
        val harness = Harness(catalog)
        harness.library.onGetChildren("albums")
        harness.library.onGetChildren("albums:al1")

        harness.library.onGetChildren("songs")
        harness.library.onGetChildren("playlists")
        harness.library.onGetChildren("playlists:pl1")
        harness.library.onGetChildren("albums:al2")

        assertTrue(harness.library.onPlayMediaId("track:a2"))
        val request = harness.requests.single()
        assertEquals(
            listOf(
                track("a1", "Album Song One", "Artist One"),
                track("a2", "Album Song Two", "Artist One"),
                track("a3", "Album Song Three", "Artist One"),
            ),
            request.tracks,
        )
        assertEquals(1, request.startIndex)
    }

    @Test
    fun browsingTheSameTrackContainerAgainReplacesTheTrackContext() {
        val catalog = richCatalog()
        catalog.albumTrackPages["al1" to null] = Page(
            listOf(track("shared", "Shared First", "Artist One")),
            null,
        )
        catalog.albumTrackPages["al2" to null] = Page(
            listOf(track("shared", "Shared Second", "Artist Two")),
            null,
        )
        val harness = Harness(catalog)
        harness.library.onGetChildren("albums")

        harness.library.onGetChildren("albums:al1")
        harness.library.onGetChildren("albums:al2")

        assertTrue(harness.library.onPlayMediaId("track:shared"))
        val request = harness.requests.single()
        assertEquals(listOf(track("shared", "Shared Second", "Artist Two")), request.tracks)
        assertEquals(0, request.startIndex)
    }

    @Test
    fun unknownTrackResolvesFromTheFirstSavedSongsPage() {
        val catalog = richCatalog()
        val harness = Harness(catalog)

        assertTrue(harness.library.onPlayMediaId("track:s2"))

        val request = harness.requests.single()
        assertEquals(
            listOf(
                track("s1", "Song One"),
                track("s2", "Song Two"),
                track("s3", "Song Three"),
            ),
            request.tracks,
        )
        assertEquals(1, request.startIndex)
        assertEquals(listOf<String?>(null), catalog.trackCursors)
    }

    @Test
    fun trackOutsideTheFirstSavedSongsPageIsRefused() {
        val catalog = FakeCatalog()
        catalog.trackPages[null] = Page(
            listOf(track("s1", "Song One"), track("s2", "Song Two")),
            "songs-cursor-2",
        )
        catalog.trackPages["songs-cursor-2"] = Page(listOf(track("s3", "Song Three")), null)
        val harness = Harness(catalog)

        assertFalse(harness.library.onPlayMediaId("track:s3"))

        assertTrue(harness.requests.isEmpty())
        assertEquals(listOf<String?>(null), catalog.trackCursors)
    }

    @Test
    fun unknownTrackAbsentFromSavedSongsIsRefusedWithoutStartingPlayback() {
        val catalog = richCatalog()
        val harness = Harness(catalog)

        assertFalse(harness.library.onPlayMediaId("track:missing"))

        assertTrue(harness.requests.isEmpty())
        assertEquals(listOf<String?>(null), catalog.trackCursors)
    }

    @Test
    fun nonplayableFoldersContinuationsAndMalformedIdsAreRefused() {
        val catalog = richCatalog()
        val harness = Harness(catalog)
        harness.library.onGetChildren("songs")

        val refused = listOf(
            "root",
            "playlists",
            "artists",
            "albums",
            "mixes",
            "artists:ar1",
            "artists:ar1:albums",
            "songs:page:1",
            "playlists:pl1:page:1",
            "albums:al1:page:2",
            "mixes:mix1:page:1",
            "track:",
            "track:missing",
            "unknown",
            "",
            "songs:page:0",
            "songs:page:01",
            "songs:page:-1",
            " root",
            "track:tr1:page:1",
        )

        for (id in refused) {
            assertFalse(harness.library.onPlayMediaId(id), "expected refusal for <$id>")
        }
        assertTrue(harness.requests.isEmpty())
    }

    @Test
    fun malformedBrowseIdIsEmptyAndLoggedOnce() {
        val harness = Harness(richCatalog())

        assertTrue(harness.library.onGetChildren("not-an-id").isEmpty())

        assertEquals(1, harness.logs.size)
        assertTrue(harness.requests.isEmpty())
    }

    @Test
    fun catalogSwitchClearsCachedPagesAndTrackContext() {
        val catalogA = richCatalog()
        val catalogB = FakeCatalog()
        catalogB.trackPages[null] = Page(listOf(track("b1", "Other Song", "Other Artist")), null)
        val harness = Harness(catalogA)
        harness.library.onGetChildren("albums")
        harness.library.onGetChildren("albums:al1")
        assertEquals(
            listOf("track:s1", "track:s2", "track:s3"),
            harness.library.onGetChildren("songs").map { it.mediaId },
        )

        harness.current = catalogB

        assertEquals(
            listOf("track:b1"),
            harness.library.onGetChildren("songs").map { it.mediaId },
        )
        assertFalse(harness.library.onPlayMediaId("track:a2"))
        assertTrue(harness.requests.isEmpty())
        assertEquals(listOf<String?>(null), catalogB.trackCursors)

        harness.current = null
        assertTrue(harness.library.onGetChildren("songs").isEmpty())
        assertFalse(harness.library.onPlayMediaId("track:b1"))
        assertTrue(harness.requests.isEmpty())
    }

    @Test
    fun signedOutStretchThenReplacementCatalogDropsOldContexts() {
        val catalogA = richCatalog()
        val catalogB = FakeCatalog()
        catalogB.trackPages[null] = Page(listOf(track("b1", "Other Song", "Other Artist")), null)
        val harness = Harness(catalogA)
        harness.library.onGetChildren("albums")
        harness.library.onGetChildren("albums:al1")

        harness.current = null
        assertFalse(harness.library.onPlayMediaId("track:a2"))

        harness.current = catalogB
        assertFalse(harness.library.onPlayMediaId("track:a2"))
        assertEquals(
            listOf("track:b1"),
            harness.library.onGetChildren("songs").map { it.mediaId },
        )
        assertFalse(harness.library.onPlayMediaId("track:a2"))
        assertTrue(harness.requests.isEmpty())
        assertEquals(listOf<String?>(null), catalogB.trackCursors)
    }

    @Test
    fun queueStartsHonorTheCurrentPolicyForBothContainersAndTracks() {
        val harness = Harness(richCatalog())
        harness.library.onGetChildren("albums:al1")
        harness.continuousPlayback = false

        assertTrue(harness.library.onPlayMediaId("albums:al1"))
        assertFalse(harness.requests.last().continuousPlayback)
        assertTrue(harness.library.onPlayMediaId("track:a2"))
        assertFalse(harness.requests.last().continuousPlayback)

        harness.continuousPlayback = true
        assertTrue(harness.library.onPlayMediaId("track:a2"))
        assertTrue(harness.requests.last().continuousPlayback)
        assertEquals(listOf("a1", "a2", "a3"), harness.requests.last().tracks.map { it.id })
        assertEquals(1, harness.requests.last().startIndex)
    }

    // ------------------------------------------------------------ fixtures

    private class Harness(catalog: Catalog?) {
        var current: Catalog? = catalog
        var lookups = 0
        var playbackResult = true
        var continuousPlayback = true
        var playbackFailure: RuntimeException? = null
        val logs = mutableListOf<String>()
        val requests = mutableListOf<StartPlaybackRequest>()
        val requestCatalogs = mutableListOf<Catalog>()
        val library = KelpCarLibrary(
            currentCatalog = {
                lookups += 1
                current
            },
            startPlayback = { catalog, request ->
                requestCatalogs += catalog
                requests += request
                playbackFailure?.let { throw it }
                playbackResult
            },
            log = { logs += it },
            continuousPlayback = { continuousPlayback },
        )
    }

    class FakeCatalog : Catalog {
        val releasePages = mutableMapOf<String?, Page<ReleaseSummary>>()
        val artistPages = mutableMapOf<String?, Page<ArtistSummary>>()
        val trackPages = mutableMapOf<String?, Page<TrackSummary>>()
        val playlistPages = mutableMapOf<String?, Page<PlaylistSummary>>()
        val mixPages = mutableMapOf<Pair<CarMixGroup, String?>, Page<PlaylistSummary>>()
        val albumTrackPages = mutableMapOf<Pair<String, String?>, Page<TrackSummary>>()
        val playlistTrackPages = mutableMapOf<Pair<String, String?>, Page<TrackSummary>>()
        val artistReleasePages =
            mutableMapOf<Triple<String, ArtistReleaseSection, String?>, Page<ReleaseSummary>>()
        val artistTrackPages = mutableMapOf<Pair<String, String?>, Page<TrackSummary>>()
        val releaseCursors = mutableListOf<String?>()
        val artistCursors = mutableListOf<String?>()
        val trackCursors = mutableListOf<String?>()
        val playlistCursors = mutableListOf<String?>()
        val mixCalls = mutableListOf<Pair<CarMixGroup, String?>>()
        val albumCalls = mutableListOf<Pair<String, String?>>()
        val playlistTrackCalls = mutableListOf<Pair<String, String?>>()
        val artistReleaseCalls =
            mutableListOf<Triple<String, ArtistReleaseSection, String?>>()
        val artistTrackCalls = mutableListOf<Pair<String, String?>>()
        val searchCalls = mutableListOf<String>()
        val searchPageCalls = mutableListOf<String>()
        val artworkCalls = mutableListOf<Pair<CatalogArtworkKind, String>>()
        var failure: RuntimeException? = null
        var searchFailure: RuntimeException? = null
        var searchResults: SearchResults? = null
        private val artwork = mutableMapOf<Pair<CatalogArtworkKind, String>, String>()

        fun setArtwork(kind: CatalogArtworkKind, id: String, uri: String) {
            artwork[kind to id] = uri
        }

        override suspend fun collection(cursor: String?): Page<ReleaseSummary> =
            throwIfFailed(cursor, releaseCursors, releasePages)

        override suspend fun artists(cursor: String?): Page<ArtistSummary> =
            throwIfFailed(cursor, artistCursors, artistPages)

        override suspend fun tracks(cursor: String?): Page<TrackSummary> =
            throwIfFailed(cursor, trackCursors, trackPages)

        override suspend fun playlists(cursor: String?): Page<PlaylistSummary> =
            throwIfFailed(cursor, playlistCursors, playlistPages)

        override suspend fun mixes(
            group: CarMixGroup,
            cursor: String?,
        ): Page<PlaylistSummary> {
            mixCalls += group to cursor
            failure?.let { throw it }
            return mixPages[group to cursor] ?: Page(emptyList(), null)
        }

        override suspend fun albumTracks(
            album: ReleaseSummary,
            cursor: String?,
        ): Page<TrackSummary> {
            albumCalls += album.id to cursor
            failure?.let { throw it }
            return albumTrackPages[album.id to cursor] ?: Page(emptyList(), null)
        }

        override suspend fun playlistTracks(
            playlist: PlaylistSummary,
            cursor: String?,
        ): Page<TrackSummary> {
            playlistTrackCalls += playlist.id to cursor
            failure?.let { throw it }
            return playlistTrackPages[playlist.id to cursor] ?: Page(emptyList(), null)
        }

        override suspend fun artistReleases(
            artist: ArtistSummary,
            section: ArtistReleaseSection,
            cursor: String?,
        ): Page<ReleaseSummary> {
            artistReleaseCalls += Triple(artist.id, section, cursor)
            failure?.let { throw it }
            return artistReleasePages[Triple(artist.id, section, cursor)]
                ?: Page(emptyList(), null)
        }

        override suspend fun artistTracks(
            artist: ArtistSummary,
            cursor: String?,
        ): Page<TrackSummary> {
            artistTrackCalls += artist.id to cursor
            failure?.let { throw it }
            return artistTrackPages[artist.id to cursor] ?: Page(emptyList(), null)
        }

        override suspend fun home(): HomeFeed = HomeFeed(emptyList(), emptyList())

        override suspend fun albumDetail(album: ReleaseSummary): AlbumDetail =
            AlbumDetail(album, albumTrackPages[album.id to null]?.items ?: emptyList())

        override suspend fun playlistDetail(playlist: PlaylistSummary): PlaylistDetail =
            PlaylistDetail(playlist, playlistTrackPages[playlist.id to null]?.items ?: emptyList())

        override suspend fun artistDetail(artist: ArtistSummary): ArtistDetail = ArtistDetail(
            artist,
            artistReleasePages[Triple(artist.id, ArtistReleaseSection.Albums, null)]?.items
                ?: emptyList(),
            artistTrackPages[artist.id to null]?.items ?: emptyList(),
        )

        private val emptySearch = SearchResults(emptyList(), emptyList(), emptyList())

        override suspend fun search(query: String): SearchResults {
            searchCalls += query
            searchFailure?.let { throw it }
            failure?.let { throw it }
            return searchResults ?: emptySearch
        }

        override suspend fun searchPage(
            query: String,
            section: SearchSection,
            cursor: String?,
        ): SearchResults {
            searchPageCalls += "$query|$section|$cursor"
            searchFailure?.let { throw it }
            failure?.let { throw it }
            val all = searchResults ?: emptySearch
            return when (section) {
                SearchSection.Artists -> all.copy(
                    artists = all.artists,
                    releases = emptyList(),
                    tracks = emptyList(),
                    playlists = emptyList(),
                )
                SearchSection.Albums -> all.copy(
                    artists = emptyList(),
                    releases = all.releases,
                    tracks = emptyList(),
                    playlists = emptyList(),
                )
                SearchSection.Songs -> all.copy(
                    artists = emptyList(),
                    releases = emptyList(),
                    tracks = all.tracks,
                    playlists = emptyList(),
                )
                SearchSection.Playlists -> all.copy(
                    artists = emptyList(),
                    releases = emptyList(),
                    tracks = emptyList(),
                    playlists = all.playlists,
                )
            }
        }

        override fun artworkUri(kind: CatalogArtworkKind, id: String): String? {
            artworkCalls += kind to id
            return artwork[kind to id]
        }

        private fun <T> throwIfFailed(
            cursor: String?,
            cursors: MutableList<String?>,
            pages: Map<String?, Page<T>>,
        ): Page<T> {
            cursors += cursor
            failure?.let { throw it }
            return pages[cursor] ?: Page(emptyList(), null)
        }
    }
}

private fun track(
    id: String,
    title: String = "Song $id",
    artist: String = "Artist",
): TrackSummary = TrackSummary(
    id = id,
    title = title,
    artistName = artist,
    durationMs = 180_000L,
    explicit = false,
)

private fun richCatalog(): KelpCarLibraryTest.FakeCatalog {
    val catalog = KelpCarLibraryTest.FakeCatalog()

    val artistOne = ArtistSummary("ar1", "Artist One")
    val albumOne = ReleaseSummary("al1", "Album One", "Artist One", ReleaseType.Album, 3)
    val albumTwo = ReleaseSummary("al2", "Album Two", "Artist Two", ReleaseType.Album, 2)
    val playlistOne = PlaylistSummary("pl1", "Playlist One", itemCount = 2)
    val playlistTwo = PlaylistSummary("pl2", "Playlist Two", itemCount = 1)
    val mixOne = PlaylistSummary("mix1", "Daily Mix One", itemCount = 2)
    val mixTwo = PlaylistSummary("mix2", "Discovery Mix One", itemCount = 1)

    catalog.artistPages[null] = Page(
        listOf(artistOne, ArtistSummary("ar2", "Artist Two")),
        null,
    )
    catalog.releasePages[null] = Page(listOf(albumOne, albumTwo), null)
    catalog.playlistPages[null] = Page(listOf(playlistOne, playlistTwo), null)
    catalog.trackPages[null] = Page(
        listOf(
            track("s1", "Song One"),
            track("s2", "Song Two"),
            track("s3", "Song Three"),
        ),
        null,
    )
    catalog.mixPages[CarMixGroup.Daily to null] = Page(listOf(mixOne), null)
    catalog.mixPages[CarMixGroup.Discovery to null] = Page(listOf(mixTwo), null)
    catalog.mixPages[CarMixGroup.NewRelease to null] = Page(emptyList(), null)

    catalog.albumTrackPages["al1" to null] = Page(
        listOf(
            track("a1", "Album Song One", "Artist One"),
            track("a2", "Album Song Two", "Artist One"),
            track("a3", "Album Song Three", "Artist One"),
        ),
        null,
    )
    catalog.albumTrackPages["al2" to null] = Page(
        listOf(
            track("b1", "Second Album One", "Artist Two"),
            track("b2", "Second Album Two", "Artist Two"),
        ),
        null,
    )
    catalog.playlistTrackPages["pl1" to null] = Page(
        listOf(
            track("p1", "Playlist Song One", "Playlist Artist"),
            track("p2", "Playlist Song Two", "Playlist Artist"),
        ),
        null,
    )
    catalog.playlistTrackPages["pl2" to null] = Page(
        listOf(track("q1", "Other Playlist Song", "Playlist Artist")),
        null,
    )
    catalog.playlistTrackPages["mix1" to null] = Page(
        listOf(
            track("m1", "Mix Song One", "Mix Artist"),
            track("m2", "Mix Song Two", "Mix Artist"),
        ),
        null,
    )
    catalog.artistTrackPages["ar1" to null] = Page(
        listOf(
            track("at1", "Artist Track One", "Artist One"),
            track("at2", "Artist Track Two", "Artist One"),
        ),
        null,
    )
    catalog.artistReleasePages[
        Triple("ar1", ArtistReleaseSection.Albums, null)
    ] = Page(listOf(albumOne), null)

    catalog.setArtwork(CatalogArtworkKind.Album, "al1", "https://img/album-al1")
    catalog.setArtwork(CatalogArtworkKind.Album, "al2", "https://img/album-al2")
    catalog.setArtwork(CatalogArtworkKind.Playlist, "pl1", "https://img/playlist-pl1")
    catalog.setArtwork(CatalogArtworkKind.Playlist, "pl2", "https://img/playlist-pl2")
    catalog.setArtwork(CatalogArtworkKind.Playlist, "mix1", "https://img/playlist-mix1")
    catalog.setArtwork(CatalogArtworkKind.Playlist, "mix2", "https://img/playlist-mix2")
    for (id in listOf("s1", "s2", "s3")) {
        catalog.setArtwork(CatalogArtworkKind.Track, id, "https://img/track-$id")
    }
    for (id in listOf("a1", "a2", "a3")) {
        catalog.setArtwork(CatalogArtworkKind.Track, id, "https://img/track-$id")
    }
    for (id in listOf("p1", "p2")) {
        catalog.setArtwork(CatalogArtworkKind.Track, id, "https://img/track-$id")
    }
    for (id in listOf("at1", "at2")) {
        catalog.setArtwork(CatalogArtworkKind.Track, id, "https://img/track-$id")
    }
    return catalog
}
