package com.loosewire.kelp.server

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class CarMediaIdTest {

    @Test
    fun everyKindFormatsToItsContractIdAndParsesBack() {
        val cases = listOf(
            CarMediaId(CarMediaKind.Root) to "root",
            CarMediaId(CarMediaKind.Playlists) to "playlists",
            CarMediaId(CarMediaKind.Artists) to "artists",
            CarMediaId(CarMediaKind.Albums) to "albums",
            CarMediaId(CarMediaKind.Songs) to "songs",
            CarMediaId(CarMediaKind.Mixes) to "mixes",
            CarMediaId(CarMediaKind.Playlist, "pl-1") to "playlists:pl-1",
            CarMediaId(CarMediaKind.Album, "al_1") to "albums:al_1",
            CarMediaId(CarMediaKind.Artist, "ar1") to "artists:ar1",
            CarMediaId(CarMediaKind.Mix, "mix-9") to "mixes:mix-9",
            CarMediaId(CarMediaKind.ArtistAlbums, "ar1") to "artists:ar1:albums",
            CarMediaId(CarMediaKind.ArtistTracks, "ar1") to "artists:ar1:tracks",
            CarMediaId(CarMediaKind.Track, "tr-1") to "track:tr-1",
            CarMediaId(CarMediaKind.Search, "cXVlcnk") to "search:cXVlcnk",
        )

        for ((id, raw) in cases) {
            assertEquals(raw, id.format())
            assertEquals(id, CarMediaId.parse(raw), "parse($raw)")
        }
    }

    @Test
    fun continuationsFormatAndParseForEveryPagedFolder() {
        val cases = listOf(
            CarMediaId(CarMediaKind.Playlists, page = 1) to "playlists:page:1",
            CarMediaId(CarMediaKind.Albums, page = 12) to "albums:page:12",
            CarMediaId(CarMediaKind.Songs, page = 2) to "songs:page:2",
            CarMediaId(CarMediaKind.Mixes, page = 3) to "mixes:page:3",
            CarMediaId(CarMediaKind.Playlist, "pl-1", page = 2) to "playlists:pl-1:page:2",
            CarMediaId(CarMediaKind.Album, "al_1", page = 4) to "albums:al_1:page:4",
            CarMediaId(CarMediaKind.Mix, "mix-1", page = 5) to "mixes:mix-1:page:5",
            CarMediaId(CarMediaKind.ArtistAlbums, "ar-1", page = 6) to "artists:ar-1:albums:page:6",
            CarMediaId(CarMediaKind.ArtistTracks, "ar-1", page = 7) to "artists:ar-1:tracks:page:7",
            CarMediaId(CarMediaKind.Search, "cXVlcnk", page = 2) to "search:cXVlcnk:page:2",
            CarMediaId(CarMediaKind.Songs, page = Int.MAX_VALUE) to "songs:page:2147483647",
        )

        for ((id, raw) in cases) {
            assertEquals(raw, id.format())
            assertEquals(id, CarMediaId.parse(raw), "parse($raw)")
        }
    }

    @Test
    fun opaqueIdsAllowContractAlphabet() {
        assertEquals(
            CarMediaId(CarMediaKind.Playlist, "Az09_-"),
            CarMediaId.parse("playlists:Az09_-"),
        )
        assertEquals(
            CarMediaId(CarMediaKind.Track, "Track_01-abc"),
            CarMediaId.parse("track:Track_01-abc"),
        )
    }

    @Test
    fun malformedIdsAreRejected() {
        val malformed = listOf(
            "",
            " ",
            "root ",
            " root",
            "unknown",
            "playlists ",
            "Playlists",
            "playlists:",
            "albums:",
            "artists:",
            "mixes:",
            "track:",
            "search:",
            "playlists:pl.1",
            "playlists:pl/1",
            "playlists:pl 1",
            "playlists:pl:extra",
            "artists:ar1:other",
            "artists:ar1:albums:extra",
            "artists:ar1:albums:page",
            "artists:ar1:tracks:page:1:extra",
            "songs:extra",
            "songs:page",
            "songs:page:",
            "songs:page:0",
            "songs:page:00",
            "songs:page:01",
            "songs:page:-1",
            "songs:page:+1",
            "songs:page: 1",
            "songs:page:1 ",
            "songs:page:1:extra",
            "songs:page:2147483648",
            "songs:page:999999999999999999999",
            "root:page:1",
            "artists:ar1:page:1",
            "track:tr1:page:1",
            "track:tr1:page:0",
        )

        for (value in malformed) {
            assertNull(CarMediaId.parse(value), "expected null for <$value>")
        }
    }
}
