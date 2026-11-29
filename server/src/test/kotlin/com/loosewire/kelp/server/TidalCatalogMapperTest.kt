package com.loosewire.kelp.server

import com.loosewire.kelp.protocol.ReleaseType
import com.loosewire.kelp.protocol.SearchSection
import com.tidal.sdk.tidalapi.generated.models.AlbumsRelationships
import com.tidal.sdk.tidalapi.generated.models.AlbumsResourceObject
import com.tidal.sdk.tidalapi.generated.models.ArtworkFile
import com.tidal.sdk.tidalapi.generated.models.ArtworkFileMeta
import com.tidal.sdk.tidalapi.generated.models.ArtworksAttributes
import com.tidal.sdk.tidalapi.generated.models.ArtworksResourceObject
import com.tidal.sdk.tidalapi.generated.models.IncludedInner
import com.tidal.sdk.tidalapi.generated.models.Links
import com.tidal.sdk.tidalapi.generated.models.MultiRelationshipDataDocument
import com.tidal.sdk.tidalapi.generated.models.PlaylistsRelationships
import com.tidal.sdk.tidalapi.generated.models.PlaylistsResourceObject
import com.tidal.sdk.tidalapi.generated.models.ResourceIdentifier
import com.tidal.sdk.tidalapi.generated.models.TracksAlbumsMultiRelationshipDataDocument
import com.tidal.sdk.tidalapi.generated.models.TracksAlbumsResourceIdentifier
import com.tidal.sdk.tidalapi.generated.models.TracksRelationships
import com.tidal.sdk.tidalapi.generated.models.TracksResourceObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class TidalCatalogMapperTest {
    @Test
    fun cursorExtractionTreatsBlankAndMissingValuesAsNoNextPage() {
        assertEquals(
            "opaque token",
            TidalCatalogMapper.extractCursor("https://openapi.tidal.com/albums?page%5Bcursor%5D=opaque%20token"),
        )
        assertNull(TidalCatalogMapper.extractCursor("https://openapi.tidal.com/albums?page%5Bcursor%5D="))
        assertNull(TidalCatalogMapper.extractCursor("https://openapi.tidal.com/albums?page%5Blimit%5D=20"))
    }

    @Test
    fun missingAlbumFieldsUseSafeFallbacks() {
        val release = TidalCatalogMapper.mapRelease(
            id = "album-id",
            title = null,
            artistName = null,
            typeName = null,
            itemCount = null,
        )

        assertEquals("Untitled", release.title)
        assertEquals("Unknown Artist", release.artistName)
        assertEquals(ReleaseType.Album, release.type)
        assertEquals(0, release.itemCount)
    }

    @Test
    fun releaseTypesMapToProtocolValues() {
        assertEquals(ReleaseType.Album, TidalCatalogMapper.mapReleaseType("ALBUM"))
        assertEquals(ReleaseType.Ep, TidalCatalogMapper.mapReleaseType("EP"))
        assertEquals(ReleaseType.Single, TidalCatalogMapper.mapReleaseType("SINGLE"))
        assertEquals(ReleaseType.Album, TidalCatalogMapper.mapReleaseType(null))
    }

    @Test
    fun trackResponsesDoNotRequireMusicalAnalysisFields() {
        val body = """
            {
              "data": [{
                "id": "track-1",
                "type": "tracks",
                "attributes": {
                  "title": "A Song",
                  "duration": "PT3M5.5S",
                  "explicit": true
                },
                "relationships": {
                  "artists": {"data": [{"id": "artist-1", "type": "artists"}]},
                  "albums": {"data": [{"id": "album-1", "type": "albums"}]}
                }
              }],
              "included": [
                {"id": "artist-1", "type": "artists", "attributes": {"name": "An Artist"}},
                {"id": "album-1", "type": "albums", "attributes": {"title": "An Album"}}
              ]
            }
        """.trimIndent()

        val track = TidalCatalogMapper.mapTrackResourcesJson(listOf("track-1"), body).single()

        assertEquals("A Song", track.title)
        assertEquals("An Artist", track.artistName)
        assertEquals("An Album", track.albumTitle)
        assertEquals(185_500L, track.durationMs)
        assertEquals(true, track.explicit)
    }

    @Test
    fun searchMapsTrackResponsesWithoutKeyOrKeyScale() {
        val body = """
            {
              "data": [{
                "id": "search-1", "type": "searchResults",
                "relationships": {"tracks": {"data": [{"id": "track-1", "type": "tracks"}]}}
              }],
              "included": [{
                "id": "track-1",
                "type": "tracks",
                "attributes": {"title": "A Song", "duration": "PT1M", "explicit": false},
                "relationships": {}
              }]
            }
        """.trimIndent()

        val track = TidalCatalogMapper.mapSearchJson(body).tracks.single()

        assertEquals("track-1", track.id)
        assertEquals("A Song", track.title)
    }

    @Test
    fun searchSectionUsesItsRelationshipCursor() {
        val body = """
            {
              "data": [{
                "id": "search-1",
                "type": "searchResults",
                "relationships": {
                  "artists": {
                    "data": [{"id": "artist-1", "type": "artists"}],
                    "links": {
                      "next": "https://openapi.tidal.com/v2/searchResults/search-1/relationships/artists?page%5Bcursor%5D=next-artists"
                    }
                  }
                }
              }],
              "included": [{
                "id": "artist-1",
                "type": "artists",
                "attributes": {"name": "An Artist"}
              }]
            }
        """.trimIndent()

        val results = TidalCatalogMapper.mapSearchJson(body, SearchSection.Artists)

        assertEquals(listOf("An Artist"), results.artists.map { it.name })
        assertEquals(
            SearchContinuation("search-1", "next-artists"),
            SearchContinuation.decode(assertNotNull(results.nextCursor)),
        )
    }

    @Test
    fun artistHitsKeepRelationshipRankingAndExcludeUnrelatedIncludedArtists() {
        val body = """
            {
              "data": [{
                "id": "opaque-search", "type": "searchResults",
                "relationships": {"artists": {"data": [
                  {"id": "exact", "type": "artists"},
                  {"id": "other", "type": "artists"}
                ]}}
              }],
              "included": [
                {"id": "other", "type": "artists", "attributes": {"name": "Alphabetically First"}},
                {"id": "unrelated", "type": "artists", "attributes": {"name": "Enrichment Only"}},
                {"id": "exact", "type": "artists", "attributes": {"name": "Trevor Hall"}}
              ]
            }
        """.trimIndent()

        assertEquals(
            listOf("exact", "other"),
            TidalCatalogMapper.mapSearchJson(body, SearchSection.Artists).artists.map { it.id },
        )
    }

    @Test
    fun songsRetainAllRankedHitsBeyondOldPreviewLimitAndUseRelatedMetadata() {
        val ids = (1..12).map { "track-$it" }
        val linkage = ids.joinToString(",") { """{"id":"$it","type":"tracks"}""" }
        val tracks = ids.reversed().joinToString(",") {
            """
                {"id":"$it","type":"tracks","attributes":{"title":"Song $it"},
                 "relationships":{"artists":{"data":[{"id":"artist","type":"artists"}]}}}
            """.trimIndent()
        }
        val body = """
            {
              "data": [{
                "id": "search-songs", "type": "searchResults",
                "relationships": {"tracks": {"data": [$linkage]}}
              }],
              "included": [
                $tracks,
                {"id":"artist","type":"artists","attributes":{"name":"Song Artist"}},
                {"id":"not-a-hit","type":"tracks","attributes":{"title":"Unrelated Song"}}
              ]
            }
        """.trimIndent()

        val results = TidalCatalogMapper.mapSearchJson(body, SearchSection.Songs)

        assertEquals(ids, results.tracks.map { it.id })
        assertEquals(List(12) { "Song Artist" }, results.tracks.map { it.artistName })
        assertEquals(emptyList(), results.artists)
    }

    @Test
    fun relationshipPageUsesPrimaryLinkageAndPreservesSearchIdentityAcrossPages() {
        val body = """
            {
              "data": [
                {"id":"second","type":"tracks"},
                {"id":"first","type":"tracks"}
              ],
              "links":{"next":{"href":"https://openapi.tidal.com/v2/searchResults/opaque/relationships/tracks?page%5Bcursor%5D=a%2Bb%2F%3D%2525"}},
              "included": [
                {"id":"first","type":"tracks","attributes":{"title":"First"}},
                {"id":"extra","type":"tracks","attributes":{"title":"Not a hit"}},
                {"id":"second","type":"tracks","attributes":{"title":"Second"}}
              ]
            }
        """.trimIndent()

        val results = TidalCatalogMapper.mapSearchJson(body, SearchSection.Songs, "opaque / search")

        assertEquals(listOf("second", "first"), results.tracks.map { it.id })
        assertEquals(
            SearchContinuation("opaque / search", "a+b/=%25"),
            SearchContinuation.decode(assertNotNull(results.nextCursor)),
        )
    }

    @Test
    fun emptyRelationshipDoesNotPromoteIncludedResourcesToHits() {
        val body = """
            {
              "data": [{
                "id":"search-empty","type":"searchResults",
                "relationships":{"artists":{"data":[]}}
              }],
              "included":[
                {"id":"artist","type":"artists","attributes":{"name":"Not a hit"}}
              ]
            }
        """.trimIndent()

        val results = TidalCatalogMapper.mapSearchJson(body, SearchSection.Artists)

        assertEquals(emptyList(), results.artists)
        assertNull(results.nextCursor)
    }

    @Test
    fun trackEnrichmentRetainsSearchOrderRatherThanResponseOrder() {
        val body = """
            {
              "data": [
                {"id":"other","type":"tracks","attributes":{"title":"Other Song"}},
                {"id":"exact","type":"tracks","attributes":{"title":"Everything is Music"},
                 "relationships":{"artists":{"data":[{"id":"artist","type":"artists"}]}}}
              ],
              "included":[
                {"id":"artist","type":"artists","attributes":{"name":"Tubby Love"}}
              ]
            }
        """.trimIndent()

        val tracks = TidalCatalogMapper.mapTrackResourcesJson(listOf("exact", "other"), body)

        assertEquals(listOf("exact", "other"), tracks.map { it.id })
        assertEquals("Everything is Music", tracks.first().title)
        assertEquals("Tubby Love", tracks.first().artistName)
    }

    @Test
    fun typedArtworkUsesLargestImageAndTrackInheritsItsAlbumCover() {
        val album = albumResource("album-1", "art-album")
        val playlist = playlistResource("playlist-1", "art-playlist")
        val track = trackResource("track-1", "album-1")
        val albumArt = imageArtwork(
            "art-album",
            "https://resources.tidal.com/images/album/320x320.jpg" to 320,
            "https://resources.tidal.com/images/album/1280x1280.jpg" to 1280,
            "https://resources.tidal.com/images/album/640x640.jpg" to 640,
        )
        val playlistArt = imageArtwork(
            "art-playlist",
            "https://resources.tidal.com/images/playlist/640x640.jpg" to 640,
        )

        val artwork = TidalCatalogMapper.mapArtwork(
            listOf<IncludedInner>(album, playlist, track, albumArt, playlistArt),
        )

        assertEquals(
            "https://resources.tidal.com/images/album/1280x1280.jpg",
            artwork[CatalogArtworkKind.Album]?.get("album-1"),
        )
        assertEquals(
            "https://resources.tidal.com/images/playlist/640x640.jpg",
            artwork[CatalogArtworkKind.Playlist]?.get("playlist-1"),
        )
        assertEquals(
            "https://resources.tidal.com/images/album/1280x1280.jpg",
            artwork[CatalogArtworkKind.Track]?.get("track-1"),
        )
    }

    @Test
    fun rawArtworkKeepsProvidedHrefsAndDoesNotInventUrlsForUnresolvedTracks() {
        val body = """
            {
              "data": [
                {"id":"track-1","type":"tracks",
                 "relationships":{"albums":{"data":[{"id":"album-1","type":"albums"}]}}},
                {"id":"track-2","type":"tracks",
                 "relationships":{"albums":{"data":[{"id":"album-missing","type":"albums"}]}}}
              ],
              "included": [
                {"id":"album-1","type":"albums",
                 "relationships":{"coverArt":{"data":[{"id":"art-1","type":"artworks"}]}}},
                {"id":"art-1","type":"artworks","attributes":{"mediaType":"IMAGE","files":[
                  {"href":"https://resources.tidal.com/images/raw/320x320.jpg","meta":{"width":320,"height":320}},
                  {"href":"https://resources.tidal.com/images/raw/1280x1280.jpg","meta":{"width":1280,"height":1280}}
                ]}}
              ]
            }
        """.trimIndent()

        val artwork = TidalCatalogMapper.mapArtworkJson(body)

        assertEquals(
            "https://resources.tidal.com/images/raw/1280x1280.jpg",
            artwork[CatalogArtworkKind.Album]?.get("album-1"),
        )
        assertEquals(
            "https://resources.tidal.com/images/raw/1280x1280.jpg",
            artwork[CatalogArtworkKind.Track]?.get("track-1"),
        )
        assertNull(artwork[CatalogArtworkKind.Track]?.get("track-2"))
    }

    @Test
    fun artworkIdsAloneAndNonImageArtworkAreNeverFabricatedIntoUrls() {
        val linkedOnly = """
            {
              "data": [{"id":"album-1","type":"albums",
                        "relationships":{"coverArt":{"data":[{"id":"art-1","type":"artworks"}]}}}],
              "included": []
            }
        """.trimIndent()
        assertEquals(emptyMap<CatalogArtworkKind, Map<String, String>>(), TidalCatalogMapper.mapArtworkJson(linkedOnly))

        val videoArt = ArtworksResourceObject(
            id = "art-video",
            attributes = ArtworksAttributes(
                files = listOf(
                    ArtworkFile(
                        href = "https://resources.tidal.com/videos/video.mp4",
                        meta = ArtworkFileMeta(width = 1280, height = 720),
                    ),
                ),
                mediaType = ArtworksAttributes.MediaType.VIDEO,
            ),
        )
        val typed = TidalCatalogMapper.mapArtwork(
            listOf<IncludedInner>(albumResource("album-1", "art-video"), videoArt),
        )
        assertEquals(emptyMap<CatalogArtworkKind, Map<String, String>>(), typed)
    }

    @Test
    fun playlistMappingPreservesNativeCatalogOrder() {
        val second = playlistResource("playlist-2", "art-2")
        val first = playlistResource("playlist-1", "art-1")

        val playlists = TidalCatalogMapper.mapPlaylists(
            ids = listOf("playlist-2", "playlist-1"),
            included = listOf(first, second),
        )

        assertEquals(listOf("playlist-2", "playlist-1"), playlists.map { it.id })
    }

    @Test
    fun artworkCacheSeparatesKindsAndIgnoresBlankUrls() {
        val cache = TidalArtworkCache()
        cache.put(CatalogArtworkKind.Album, "shared", "https://resources.tidal.com/images/album.jpg")
        cache.put(CatalogArtworkKind.Track, "shared", "https://resources.tidal.com/images/track.jpg")
        cache.put(CatalogArtworkKind.Track, "blank", "   ")

        assertEquals("https://resources.tidal.com/images/album.jpg", cache.get(CatalogArtworkKind.Album, "shared"))
        assertEquals("https://resources.tidal.com/images/track.jpg", cache.get(CatalogArtworkKind.Track, "shared"))
        assertNull(cache.get(CatalogArtworkKind.Track, "blank"))
        assertNull(cache.get(CatalogArtworkKind.Playlist, "shared"))
    }

    @Test
    fun artworkCacheAcceptsConcurrentWriters() {
        val cache = TidalArtworkCache()
        val writers = (0 until 4).map { writer ->
            Thread {
                repeat(100) { index ->
                    cache.put(
                        CatalogArtworkKind.Album,
                        "album-$writer-$index",
                        "https://resources.tidal.com/images/$writer/$index.jpg",
                    )
                }
            }
        }

        writers.forEach(Thread::start)
        writers.forEach(Thread::join)

        writers.indices.forEach { writer ->
            repeat(100) { index ->
                assertNotNull(cache.get(CatalogArtworkKind.Album, "album-$writer-$index"))
            }
        }
    }

    @Test
    fun mixGroupsExposeStableTitlesInProviderOrder() {
        assertEquals(
            listOf("Daily mixes", "Discovery mixes", "New-release mixes"),
            CarMixGroup.values().map { it.title },
        )
        assertTrue(CarMixGroup.Daily.title.isNotBlank())
    }

    private fun imageArtwork(
        id: String,
        vararg files: Pair<String, Int>,
    ): ArtworksResourceObject = ArtworksResourceObject(
        id = id,
        attributes = ArtworksAttributes(
            files = files.map { (href, size) ->
                ArtworkFile(
                    href = href,
                    meta = ArtworkFileMeta(width = size, height = size),
                )
            },
            mediaType = ArtworksAttributes.MediaType.IMAGE,
        ),
    )

    private fun albumResource(id: String, coverArtId: String): AlbumsResourceObject =
        AlbumsResourceObject(
            id = id,
            relationships = AlbumsRelationships(
                coverArt = relationship("albums/$id", coverArtId),
            ),
        )

    private fun playlistResource(id: String, coverArtId: String): PlaylistsResourceObject =
        PlaylistsResourceObject(
            id = id,
            relationships = PlaylistsRelationships(
                coverArt = relationship("playlists/$id", coverArtId),
            ),
        )

    private fun trackResource(id: String, albumId: String): TracksResourceObject =
        TracksResourceObject(
            id = id,
            relationships = TracksRelationships(
                albums = TracksAlbumsMultiRelationshipDataDocument(
                    links = Links(self = "https://openapi.tidal.com/v2/tracks/$id/relationships/albums"),
                    data = listOf(TracksAlbumsResourceIdentifier(id = albumId, type = "albums")),
                ),
            ),
        )

    private fun relationship(owner: String, artworkId: String): MultiRelationshipDataDocument =
        MultiRelationshipDataDocument(
            links = Links(self = "https://openapi.tidal.com/v2/$owner/relationships/coverArt"),
            data = listOf(ResourceIdentifier(id = artworkId, type = "artworks")),
        )
}
