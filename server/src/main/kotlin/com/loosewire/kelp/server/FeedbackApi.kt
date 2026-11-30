package com.loosewire.kelp.server

import com.loosewire.kelp.protocol.KelpErrorCategory
import com.tidal.sdk.tidalapi.generated.apis.UserCollectionTracks
import com.tidal.sdk.tidalapi.generated.apis.UserRecommendationBlocks
import com.tidal.sdk.tidalapi.generated.models.UserCollectionTracksItemsRelationshipAddOperationPayload
import com.tidal.sdk.tidalapi.generated.models.UserCollectionTracksItemsRelationshipAddOperationPayloadData
import com.tidal.sdk.tidalapi.generated.models.UserCollectionTracksItemsRelationshipRemoveOperationPayload
import com.tidal.sdk.tidalapi.generated.models.UserCollectionTracksItemsRelationshipRemoveOperationPayloadData
import com.tidal.sdk.tidalapi.generated.models.UserRecommendationBlocksTracksRelationshipAddOperationPayload
import com.tidal.sdk.tidalapi.generated.models.UserRecommendationBlocksTracksRelationshipAddOperationPayloadData
import com.tidal.sdk.tidalapi.generated.models.UserRecommendationBlocksTracksRelationshipRemoveOperationPayload
import com.tidal.sdk.tidalapi.generated.models.UserRecommendationBlocksTracksRelationshipRemoveOperationPayloadData
import kotlinx.coroutines.delay
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import retrofit2.Response
import retrofit2.http.GET
import retrofit2.http.Query

/** The feedback state for one track. `null` means TIDAL has not established the answer. */
internal data class TrackFeedbackState(
    val liked: Boolean?,
    val disliked: Boolean?,
)

internal sealed interface LikedLookup {
    data class Complete(val ids: Set<String>) : LikedLookup

    data object Indeterminate : LikedLookup
}

/**
 * Low-level TIDAL feedback operations. The account API is deliberately narrow:
 * there is no "page the whole collection" method, so a cold lookup cannot fall
 * back to scanning the user's library.
 */
internal interface FeedbackApi {
    suspend fun addToCollection(trackId: String)

    suspend fun removeFromCollection(trackId: String)

    suspend fun addRecommendationBlock(trackId: String)

    suspend fun removeRecommendationBlock(trackId: String)

    /** Match a track by title and artist through TIDAL's targeted filter. */
    suspend fun lookupLikedTrackIds(title: String, artist: String): LikedLookup

    /** Read the complete, bounded recommendation-block list. */
    suspend fun blockedTrackIds(): Set<String>
}

/**
 * Raw read endpoints that need query parameters the generated client does not expose.
 * Both are served by the same credential-backed Retrofit instance as the rest of the
 * catalog; this is a narrow compatibility surface, following [CurrentSearchApi].
 */
internal interface CurrentFeedbackApi {
    @GET("userCollectionTracks/me/relationships/items")
    suspend fun collectionTracksItemsGet(
        @Query("filter[self][matchesQuery]") matchesQuery: String,
        @Query("page[cursor]") pageCursor: String? = null,
    ): Response<String>

    @GET("userRecommendationBlocks/me/relationships/tracks")
    suspend fun recommendationBlockTracksGet(
        @Query("page[cursor]") pageCursor: String? = null,
    ): Response<String>
}

/** JSON:API bodies for the two relationship mutations. */
internal object FeedbackPayloads {
    internal fun collectionAdd(trackId: String) =
        UserCollectionTracksItemsRelationshipAddOperationPayload(
            data = listOf(
                UserCollectionTracksItemsRelationshipAddOperationPayloadData(
                    id = trackId,
                    type = UserCollectionTracksItemsRelationshipAddOperationPayloadData.Type.tracks,
                ),
            ),
        )

    internal fun collectionRemove(trackId: String) =
        UserCollectionTracksItemsRelationshipRemoveOperationPayload(
            data = listOf(
                UserCollectionTracksItemsRelationshipRemoveOperationPayloadData(
                    id = trackId,
                    type = UserCollectionTracksItemsRelationshipRemoveOperationPayloadData.Type.tracks,
                ),
            ),
        )

    internal fun blockAdd(trackId: String) =
        UserRecommendationBlocksTracksRelationshipAddOperationPayload(
            data = listOf(
                UserRecommendationBlocksTracksRelationshipAddOperationPayloadData(
                    id = trackId,
                    type = UserRecommendationBlocksTracksRelationshipAddOperationPayloadData.Type.tracks,
                ),
            ),
        )

    internal fun blockRemove(trackId: String) =
        UserRecommendationBlocksTracksRelationshipRemoveOperationPayload(
            data = listOf(
                UserRecommendationBlocksTracksRelationshipRemoveOperationPayloadData(
                    id = trackId,
                    type = UserRecommendationBlocksTracksRelationshipRemoveOperationPayloadData.Type.tracks,
                ),
            ),
        )
}

internal interface FeedbackTransport {
    suspend fun addCollection(trackId: String): Response<*>

    suspend fun removeCollection(trackId: String): Response<*>

    suspend fun addBlock(trackId: String): Response<*>

    suspend fun removeBlock(trackId: String): Response<*>

    suspend fun collectionPage(matchesQuery: String, cursor: String?): Response<String>

    suspend fun blockPage(cursor: String?): Response<String>
}

internal class RetrofitFeedbackTransport(
    private val collectionTracks: UserCollectionTracks,
    private val recommendationBlocks: UserRecommendationBlocks,
    private val reads: CurrentFeedbackApi,
) : FeedbackTransport {
    override suspend fun addCollection(trackId: String): Response<*> =
        collectionTracks.userCollectionTracksIdRelationshipsItemsPost(
            id = "me",
            userCollectionTracksItemsRelationshipAddOperationPayload =
                FeedbackPayloads.collectionAdd(trackId),
        )

    override suspend fun removeCollection(trackId: String): Response<*> =
        collectionTracks.userCollectionTracksIdRelationshipsItemsDelete(
            id = "me",
            userCollectionTracksItemsRelationshipRemoveOperationPayload =
                FeedbackPayloads.collectionRemove(trackId),
        )

    override suspend fun addBlock(trackId: String): Response<*> =
        recommendationBlocks.userRecommendationBlocksIdRelationshipsTracksPost(
            id = "me",
            userRecommendationBlocksTracksRelationshipAddOperationPayload =
                FeedbackPayloads.blockAdd(trackId),
        )

    override suspend fun removeBlock(trackId: String): Response<*> =
        recommendationBlocks.userRecommendationBlocksIdRelationshipsTracksDelete(
            id = "me",
            userRecommendationBlocksTracksRelationshipRemoveOperationPayload =
                FeedbackPayloads.blockRemove(trackId),
        )

    override suspend fun collectionPage(matchesQuery: String, cursor: String?): Response<String> =
        reads.collectionTracksItemsGet(matchesQuery = matchesQuery, pageCursor = cursor)

    override suspend fun blockPage(cursor: String?): Response<String> =
        reads.recommendationBlockTracksGet(pageCursor = cursor)
}

internal enum class FeedbackOperation {
    LikeWrite,
    DislikeWrite,
    CollectionLookup,
    BlockRead,
}

internal class TidalFeedbackApi(
    private val transport: FeedbackTransport,
    private val retryDelayMillis: Long = RateLimitRetryDelayMs,
    private val delayForRetry: suspend (Long) -> Unit = { delay(it) },
) : FeedbackApi {
    override suspend fun addToCollection(trackId: String) {
        executeWrite(FeedbackOperation.LikeWrite) { transport.addCollection(trackId) }
    }

    override suspend fun removeFromCollection(trackId: String) {
        executeWrite(FeedbackOperation.LikeWrite) { transport.removeCollection(trackId) }
    }

    override suspend fun addRecommendationBlock(trackId: String) {
        executeWrite(FeedbackOperation.DislikeWrite) { transport.addBlock(trackId) }
    }

    override suspend fun removeRecommendationBlock(trackId: String) {
        executeWrite(FeedbackOperation.DislikeWrite) { transport.removeBlock(trackId) }
    }

    override suspend fun lookupLikedTrackIds(title: String, artist: String): LikedLookup {
        val query = listOf(title.trim(), artist.trim())
            .filter(String::isNotBlank)
            .joinToString(" ")
        if (query.isBlank()) return LikedLookup.Indeterminate
        return findLikedTrackIds { cursor ->
            val body = executeRead(FeedbackOperation.CollectionLookup) {
                transport.collectionPage(matchesQuery = query, cursor = cursor)
            }.body() ?: throw TidalCatalogException(
                KelpErrorCategory.Protocol,
                "TIDAL returned an incomplete saved-song lookup. Please retry.",
            )
            parseFeedbackPage(body)
        }
    }

    override suspend fun blockedTrackIds(): Set<String> {
        val ids = mutableSetOf<String>()
        val seen = mutableSetOf<String?>()
        var cursor: String? = null
        var pages = 0
        while (true) {
            if (!seen.add(cursor)) break
            val body = executeRead(FeedbackOperation.BlockRead) {
                transport.blockPage(cursor)
            }.body() ?: throw TidalCatalogException(
                KelpErrorCategory.Protocol,
                "TIDAL returned an incomplete recommendation-block list. Please retry.",
            )
            val page = parseFeedbackPage(body)
            ids += page.ids
            pages += 1
            if (!page.hasMore) return ids
            if (pages >= MaximumBlockPages) break
            cursor = page.nextCursor ?: break
        }
        throw TidalCatalogException(
            KelpErrorCategory.Unavailable,
            "TIDAL's recommendation-block list is still loading. Please retry.",
        )
    }

    private suspend fun executeWrite(
        operation: FeedbackOperation,
        call: suspend () -> Response<*>,
    ) {
        var retried = false
        while (true) {
            val response = call()
            if (response.isSuccessful) return
            if (response.code() == 429 && !retried) {
                retried = true
                delayForRetry(retryDelayMillis)
                continue
            }
            throw feedbackFailure(response.code(), operation)
        }
    }

    private suspend fun <T> executeRead(
        operation: FeedbackOperation,
        call: suspend () -> Response<T>,
    ): Response<T> {
        var retried = false
        while (true) {
            val response = call()
            if (response.isSuccessful) return response
            if (response.code() == 429 && !retried) {
                retried = true
                delayForRetry(retryDelayMillis)
                continue
            }
            throw feedbackFailure(response.code(), operation)
        }
    }
}

/**
 * Follows the targeted `filter[self][matchesQuery]` pages until the filter is
 * exhausted. A partial page never establishes absence: only a complete filtered
 * result can answer false.
 */
internal suspend fun findLikedTrackIds(
    loadPage: suspend (cursor: String?) -> FeedbackPage,
): LikedLookup {
    val ids = mutableSetOf<String>()
    val seen = mutableSetOf<String?>()
    var cursor: String? = null
    var pages = 0
    while (true) {
        if (!seen.add(cursor)) return LikedLookup.Indeterminate
        val page = loadPage(cursor)
        ids += page.ids
        pages += 1
        if (!page.hasMore) return LikedLookup.Complete(ids)
        if (pages >= MaximumLookupPages) return LikedLookup.Indeterminate
        cursor = page.nextCursor ?: return LikedLookup.Indeterminate
    }
}

internal data class FeedbackPage(
    val ids: Set<String>,
    val nextCursor: String?,
    val hasMore: Boolean,
)

internal fun parseFeedbackPage(body: String): FeedbackPage {
    val root = runCatching {
        Json.parseToJsonElement(body) as? JsonObject
    }.getOrNull() ?: throw TidalCatalogException(
        KelpErrorCategory.Protocol,
        "TIDAL returned an invalid feedback response. Please retry.",
    )
    val data = root["data"] as? JsonArray
        ?: throw TidalCatalogException(
            KelpErrorCategory.Protocol,
            "TIDAL returned an invalid feedback response. Please retry.",
        )
    val ids = data.mapTo(mutableSetOf()) { element ->
        val id = (element as? JsonObject)?.get("id") as? JsonPrimitive
        if (id?.isString != true || id.content.isBlank()) {
            throw TidalCatalogException(
                KelpErrorCategory.Protocol,
                "TIDAL returned an invalid feedback response. Please retry.",
            )
        }
        id.content
    }
    val nextLink = when (val links = root["links"]) {
        is JsonObject -> when (val next = links["next"]) {
            is JsonPrimitive -> next.contentOrNull
            is JsonObject -> (next["href"] as? JsonPrimitive)?.contentOrNull
            else -> null
        }
        else -> null
    }
    return FeedbackPage(
        ids = ids,
        nextCursor = nextLink?.let(TidalCatalogMapper::extractCursor),
        hasMore = nextLink != null,
    )
}

internal fun feedbackFailure(
    statusCode: Int,
    operation: FeedbackOperation,
): TidalCatalogException {
    when (statusCode) {
        401 -> {
            KelpRuntime.authenticationFailed()
            return TidalCatalogException(
                KelpErrorCategory.Authentication,
                "Your TIDAL session expired. Please sign in again.",
                statusCode,
            )
        }
        403 -> {
            when (operation) {
                FeedbackOperation.LikeWrite ->
                    FeedbackAccess.denyLike("Like is not permitted (collection.write / w_usr).")
                FeedbackOperation.DislikeWrite,
                FeedbackOperation.BlockRead ->
                    FeedbackAccess.denyDislike(
                        "Dislike is not permitted (w_usr / recommendations.read).",
                    )
                FeedbackOperation.CollectionLookup ->
                    FeedbackAccess.denyLike("Like is not permitted: saved-song read access (collection.read).")
            }
            return TidalCatalogException(
                KelpErrorCategory.Permission,
                "That feedback action is not permitted by TIDAL. Check permissions in Settings.",
                statusCode,
            )
        }
        409 -> {
            if (operation == FeedbackOperation.DislikeWrite) {
                return TidalCatalogException(
                    KelpErrorCategory.LimitReached,
                    "TIDAL's recommendation-block limit is full. Remove a blocked song first.",
                    statusCode,
                )
            }
            return TidalCatalogException(
                KelpErrorCategory.Protocol,
                "TIDAL could not add that song to My Collection.",
                statusCode,
            )
        }
        429 -> return TidalCatalogException(
            KelpErrorCategory.RateLimited,
            "TIDAL is receiving requests too quickly. Wait a moment and retry.",
            statusCode,
        )
        in 500..599 -> return TidalCatalogException(
            KelpErrorCategory.Server,
            "TIDAL had a problem saving that change. Please retry.",
            statusCode,
        )
        else -> return TidalCatalogException(
            KelpErrorCategory.Network,
            "TIDAL could not save that change. Please retry.",
            statusCode,
        )
    }
}

private const val RateLimitRetryDelayMs = 500L
private const val MaximumLookupPages = 10
private const val MaximumBlockPages = 20
