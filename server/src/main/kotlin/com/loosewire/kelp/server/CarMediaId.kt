package com.loosewire.kelp.server

internal enum class CarMediaKind {
    Root, Playlists, Artists, Albums, Songs, Mixes,
    Playlist, Album, Artist, Mix, ArtistAlbums, ArtistTracks, Track, Search,
}

/** Continuations belong to a folder, never to a playable leaf. No catalog cursor is exposed. */
internal data class CarMediaId(
    val kind: CarMediaKind,
    val id: String? = null,
    val page: Int = 0,
) {
    fun format(): String {
        val base = when (kind) {
            CarMediaKind.Root -> "root"
            CarMediaKind.Playlists -> "playlists"
            CarMediaKind.Artists -> "artists"
            CarMediaKind.Albums -> "albums"
            CarMediaKind.Songs -> "songs"
            CarMediaKind.Mixes -> "mixes"
            CarMediaKind.Playlist -> "playlists:$id"
            CarMediaKind.Album -> "albums:$id"
            CarMediaKind.Artist -> "artists:$id"
            CarMediaKind.Mix -> "mixes:$id"
            CarMediaKind.ArtistAlbums -> "artists:$id:albums"
            CarMediaKind.ArtistTracks -> "artists:$id:tracks"
            CarMediaKind.Track -> "track:$id"
            CarMediaKind.Search -> "search:$id"
        }
        return if (page == 0) base else "$base:page:$page"
    }

    companion object {
        private val opaqueId = Regex("[A-Za-z0-9_-]+")
        private val pageNumber = Regex("[1-9][0-9]*")

        fun parse(value: String): CarMediaId? {
            var parts = value.split(':')
            var page = 0
            if (parts.size >= 3 && parts[parts.lastIndex - 1] == "page") {
                val number = parts.last()
                if (!pageNumber.matches(number)) return null
                page = number.toIntOrNull() ?: return null
                parts = parts.dropLast(2)
            }
            val kind = when (parts.size) {
                1 -> when (parts[0]) {
                    "root" -> CarMediaKind.Root
                    "playlists" -> CarMediaKind.Playlists
                    "artists" -> CarMediaKind.Artists
                    "albums" -> CarMediaKind.Albums
                    "songs" -> CarMediaKind.Songs
                    "mixes" -> CarMediaKind.Mixes
                    else -> return null
                }
                2 -> when (parts[0]) {
                    "playlists" -> CarMediaKind.Playlist
                    "albums" -> CarMediaKind.Album
                    "artists" -> CarMediaKind.Artist
                    "mixes" -> CarMediaKind.Mix
                    "track" -> CarMediaKind.Track
                    "search" -> CarMediaKind.Search
                    else -> return null
                }
                3 -> if (parts[0] == "artists") when (parts[2]) {
                    "albums" -> CarMediaKind.ArtistAlbums
                    "tracks" -> CarMediaKind.ArtistTracks
                    else -> return null
                } else return null
                else -> return null
            }
            val id = parts.getOrNull(1)
            if (id != null && !opaqueId.matches(id)) return null
            if (page != 0 && (kind == CarMediaKind.Root || kind == CarMediaKind.Artist || kind == CarMediaKind.Track)) {
                return null
            }
            return CarMediaId(kind, id, page)
        }
    }
}
