package com.loosewire.kelp.server

import com.loosewire.kelp.protocol.AuthState
import com.loosewire.kelp.protocol.KelpErrorCategory
import com.tidal.sdk.tidalapi.generated.apis.UserCollectionTracks
import com.tidal.sdk.tidalapi.generated.apis.UserRecommendationBlocks
import com.tidal.sdk.tidalapi.generated.models.UserCollectionTracksItemsRelationshipAddOperationPayload
import com.tidal.sdk.tidalapi.generated.models.UserCollectionTracksItemsRelationshipRemoveOperationPayload
import com.tidal.sdk.tidalapi.generated.models.UserRecommendationBlocksTracksRelationshipAddOperationPayload
import com.tidal.sdk.tidalapi.generated.models.UserRecommendationBlocksTracksRelationshipRemoveOperationPayload
import java.lang.reflect.Type
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response as OkHttpResponse
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import retrofit2.Converter
import retrofit2.Response
import retrofit2.Retrofit
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FeedbackApiTest {
    @AfterTest
    fun reset() = runBlocking {
        FeedbackAccess.resetForTests()
        TrackFeedback.resetForTests()
        KelpRuntime.resetAuthStateForTests()
        KelpServiceMethods.initializeCatalog(null)
    }

    @Test
    fun collectionAndBlockPayloadsAreExactJsonApiResourceIdentifiers() = runBlocking {
        assertEquals(
            """{"data":[{"id":"42","type":"tracks"}]}""",
            Json.encodeToString(FeedbackPayloads.collectionAdd("42")),
        )
        assertEquals(
            """{"data":[{"id":"42","type":"tracks"}]}""",
            Json.encodeToString(FeedbackPayloads.collectionRemove("42")),
        )
        assertEquals(
            """{"data":[{"id":"42","type":"tracks"}]}""",
            Json.encodeToString(FeedbackPayloads.blockAdd("42")),
        )
        assertEquals(
            """{"data":[{"id":"42","type":"tracks"}]}""",
            Json.encodeToString(FeedbackPayloads.blockRemove("42")),
        )
    }

    @Test
    fun feedbackMutationsUseExactHttpMethodPathAndBody() = runBlocking {
        val requests = mutableListOf<Request>()
        val api = recordingFeedbackApi(requests)

        api.addToCollection("42")
        api.removeFromCollection("42")
        api.addRecommendationBlock("42")
        api.removeRecommendationBlock("42")

        assertEquals(4, requests.size)
        assertWrite(requests[0], "POST", "/userCollectionTracks/me/relationships/items")
        assertWrite(requests[1], "DELETE", "/userCollectionTracks/me/relationships/items")
        assertWrite(requests[2], "POST", "/userRecommendationBlocks/me/relationships/tracks")
        assertWrite(requests[3], "DELETE", "/userRecommendationBlocks/me/relationships/tracks")
    }

    @Test
    fun malformedDataEntryWithoutIdIsAProtocolError() = runBlocking {
        val error = assertFailsWith<TidalCatalogException> {
            parseFeedbackPage("""{"data":[{"type":"tracks"}],"links":{"self":"items"}}""")
        }

        assertEquals(KelpErrorCategory.Protocol, error.category)
    }

    @Test
    fun rateLimitedWriteRetriesExactlyOnce() = runBlocking {
        val transport = FakeTransport()
        transport.addResponses += httpError(429)
        val delays = mutableListOf<Long>()
        val api = TidalFeedbackApi(transport, delayForRetry = { delays += it })

        api.addToCollection("42")

        assertEquals(2, transport.addCalls)
        assertEquals(1, delays.size)
    }

    @Test
    fun secondRateLimitIsReportedAndNotRetriedAgain() = runBlocking {
        val transport = FakeTransport()
        transport.addResponses += httpError(429)
        transport.addResponses += httpError(429)
        val delays = mutableListOf<Long>()
        val api = TidalFeedbackApi(transport, delayForRetry = { delays += it })

        val error = assertFailsWith<TidalCatalogException> { api.addToCollection("42") }

        assertEquals(KelpErrorCategory.RateLimited, error.category)
        assertEquals(2, transport.addCalls)
        assertEquals(1, delays.size)
    }

    @Test
    fun forbiddenWriteIsNotRetriedAndPersistsTheDenial() = runBlocking {
        val transport = FakeTransport()
        transport.addResponses += httpError(403)
        val api = TidalFeedbackApi(transport)
        FeedbackAccess.forTests(FeedbackAccess.likeScopes + FeedbackAccess.dislikeScopes)

        val error = assertFailsWith<TidalCatalogException> { api.addToCollection("42") }

        assertEquals(KelpErrorCategory.Permission, error.category)
        assertEquals(1, transport.addCalls)
        assertFalse(FeedbackAccess.permissions().canLike)
        assertTrue(FeedbackAccess.permissions().likeReason?.isNotBlank() == true)
    }

    @Test
    fun statusCategoriesCoverEveryFeedbackOutcome() = runBlocking {
        FeedbackAccess.forTests(FeedbackAccess.likeScopes + FeedbackAccess.dislikeScopes)
        assertEquals(
            KelpErrorCategory.Permission,
            feedbackFailure(403, FeedbackOperation.DislikeWrite).category,
        )
        assertFalse(FeedbackAccess.permissions().canDislike)
        assertTrue(FeedbackAccess.permissions().dislikeReason?.isNotBlank() == true)
        assertEquals(
            KelpErrorCategory.Authentication,
            feedbackFailure(401, FeedbackOperation.LikeWrite).category,
        )
        assertEquals(AuthState.Unauthenticated, KelpRuntime.currentAuthSnapshot().state)
        assertEquals(
            KelpErrorCategory.LimitReached,
            feedbackFailure(409, FeedbackOperation.DislikeWrite).category,
        )
        assertEquals(
            KelpErrorCategory.Protocol,
            feedbackFailure(409, FeedbackOperation.LikeWrite).category,
        )
        assertEquals(
            KelpErrorCategory.RateLimited,
            feedbackFailure(429, FeedbackOperation.LikeWrite).category,
        )
        assertEquals(
            KelpErrorCategory.Server,
            feedbackFailure(503, FeedbackOperation.LikeWrite).category,
        )
    }

    @Test
    fun coldLookupUsesOnlyTheTargetedFilterAndFollowsItsPages() = runBlocking {
        val transport = FakeTransport()
        transport.collectionPages += Response.success(
            """{"data":[],"links":{"next":"https://api.tidal.com/v2/items?page%5Bcursor%5D=c2"}}""",
        )
        transport.collectionPages += Response.success(
            """{"data":[{"id":"42","type":"tracks"}],"links":{"self":"items"}}""",
        )
        val api = TidalFeedbackApi(transport)

        val result = api.lookupLikedTrackIds(title = "Song", artist = "Artist")

        assertEquals(LikedLookup.Complete(setOf("42")), result)
        assertEquals(
            listOf("Song Artist" to null, "Song Artist" to "c2"),
            transport.collectionQueries,
        )
        assertTrue(transport.collectionQueries.all { it.first.isNotBlank() })
    }

    @Test
    fun targetedLookupWithoutACursorIsIndeterminateNotFalse() = runBlocking {
        val transport = FakeTransport()
        transport.collectionPages += Response.success(
            """{"data":[],"links":{"next":"https://api.tidal.com/v2/items"}}""",
        )
        val api = TidalFeedbackApi(transport)

        assertEquals(
            LikedLookup.Indeterminate,
            api.lookupLikedTrackIds(title = "Song", artist = "Artist"),
        )
    }

    @Test
    fun exhaustedTargetedFilterIsTheOnlyWayToLearnAbsence() = runBlocking {
        val transport = FakeTransport()
        transport.collectionPages += Response.success(
            """{"data":[],"links":{"self":"items"}}""",
        )
        val api = TidalFeedbackApi(transport)

        assertEquals(LikedLookup.Complete(emptySet()), api.lookupLikedTrackIds("Song", "Artist"))
    }

    @Test
    fun filteredPaginationCapIsIndeterminateRatherThanFalse() = runBlocking {
        var pages = 0
        val result = findLikedTrackIds { cursor ->
            pages += 1
            FeedbackPage(
                ids = emptySet(),
                nextCursor = "cursor-$pages",
                hasMore = true,
            )
        }

        assertEquals(LikedLookup.Indeterminate, result)
        assertEquals(10, pages)
    }

    @Test
    fun blockListIsReadCompletelyAcrossBoundedPages() = runBlocking {
        val transport = FakeTransport()
        transport.blockPages += Response.success(
            """{"data":[{"id":"a","type":"tracks"}],"links":{"next":"https://api.tidal.com/v2/blocks?page%5Bcursor%5D=b2"}}""",
        )
        transport.blockPages += Response.success(
            """{"data":[{"id":"b","type":"tracks"}],"links":{"self":"blocks"}}""",
        )
        val api = TidalFeedbackApi(transport)

        assertEquals(setOf("a", "b"), api.blockedTrackIds())
        assertEquals(listOf(null, "b2"), transport.blockCursors)
    }

    @Test
    fun blockListWithAnUnparseableNextLinkIsNotTreatedAsComplete() = runBlocking {
        val transport = FakeTransport()
        transport.blockPages += Response.success(
            """{"data":[],"links":{"next":"https://api.tidal.com/v2/blocks"}}""",
        )
        val api = TidalFeedbackApi(transport)

        val error = assertFailsWith<TidalCatalogException> { api.blockedTrackIds() }

        assertEquals(KelpErrorCategory.Unavailable, error.category)
    }

    @Test
    fun malformedFeedbackJsonIsAProtocolError() = runBlocking {
        val error = assertFailsWith<TidalCatalogException> { parseFeedbackPage("not-json") }
        assertEquals(KelpErrorCategory.Protocol, error.category)
    }

    private fun recordingFeedbackApi(requests: MutableList<Request>): TidalFeedbackApi {
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                requests += chain.request()
                OkHttpResponse.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body("".toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()
        val retrofit = Retrofit.Builder()
            .baseUrl("https://feedback.test/")
            .client(client)
            .addConverterFactory(RecordingFeedbackConverters)
            .build()
        return TidalFeedbackApi(
            RetrofitFeedbackTransport(
                collectionTracks = retrofit.create(UserCollectionTracks::class.java),
                recommendationBlocks = retrofit.create(UserRecommendationBlocks::class.java),
                reads = NoReadFeedbackApi,
            ),
        )
    }

    private fun assertWrite(request: Request, method: String, path: String) {
        assertEquals(method, request.method)
        assertEquals(path, request.url.encodedPath)
        val buffer = okio.Buffer()
        request.body?.writeTo(buffer)
        assertEquals("""{"data":[{"id":"42","type":"tracks"}]}""", buffer.readUtf8())
    }

    private fun httpError(code: Int): Response<*> =
        Response.error<Any>(
            code,
            """{"detail":"sensitive"}""".toResponseBody("application/json".toMediaType()),
        )
}

private class FakeTransport : FeedbackTransport {
    var addCalls = 0
    val addResponses = mutableListOf<Response<*>>()
    val collectionQueries = mutableListOf<Pair<String, String?>>()
    val collectionPages = mutableListOf<Response<String>>()
    val blockCursors = mutableListOf<String?>()
    val blockPages = mutableListOf<Response<String>>()

    override suspend fun addCollection(trackId: String): Response<*> {
        addCalls += 1
        return addResponses.removeFirstOrNull() ?: Response.success(Unit)
    }

    override suspend fun removeCollection(trackId: String): Response<*> = Response.success(Unit)

    override suspend fun addBlock(trackId: String): Response<*> = Response.success(Unit)

    override suspend fun removeBlock(trackId: String): Response<*> = Response.success(Unit)

    override suspend fun collectionPage(matchesQuery: String, cursor: String?): Response<String> {
        collectionQueries += matchesQuery to cursor
        return collectionPages.removeFirstOrNull()
            ?: Response.success("""{"data":[],"links":{"self":"items"}}""")
    }

    override suspend fun blockPage(cursor: String?): Response<String> {
        blockCursors += cursor
        return blockPages.removeFirstOrNull()
            ?: Response.success("""{"data":[],"links":{"self":"blocks"}}""")
    }
}


private object NoReadFeedbackApi : CurrentFeedbackApi {
    override suspend fun collectionTracksItemsGet(
        matchesQuery: String,
        pageCursor: String?,
    ): Response<String> = error("Feedback read API was not expected in this test")

    override suspend fun recommendationBlockTracksGet(pageCursor: String?): Response<String> =
        error("Feedback read API was not expected in this test")
}

private object RecordingFeedbackConverters : Converter.Factory() {
    override fun requestBodyConverter(
        type: Type,
        parameterAnnotations: Array<Annotation>,
        methodAnnotations: Array<Annotation>,
        retrofit: Retrofit,
    ): Converter<*, RequestBody> = Converter<Any, RequestBody> { value ->
        val body = when (value) {
            is UserCollectionTracksItemsRelationshipAddOperationPayload ->
                Json.encodeToString(
                    UserCollectionTracksItemsRelationshipAddOperationPayload.serializer(),
                    value,
                )
            is UserCollectionTracksItemsRelationshipRemoveOperationPayload ->
                Json.encodeToString(
                    UserCollectionTracksItemsRelationshipRemoveOperationPayload.serializer(),
                    value,
                )
            is UserRecommendationBlocksTracksRelationshipAddOperationPayload ->
                Json.encodeToString(
                    UserRecommendationBlocksTracksRelationshipAddOperationPayload.serializer(),
                    value,
                )
            is UserRecommendationBlocksTracksRelationshipRemoveOperationPayload ->
                Json.encodeToString(
                    UserRecommendationBlocksTracksRelationshipRemoveOperationPayload.serializer(),
                    value,
                )
            else -> error("Unexpected feedback request body ${value::class.java.name}")
        }
        body.toRequestBody("application/json".toMediaType())
    }

    override fun responseBodyConverter(
        type: Type,
        annotations: Array<Annotation>,
        retrofit: Retrofit,
    ): Converter<ResponseBody, *> = Converter<ResponseBody, Any?> { _ -> null }
}
