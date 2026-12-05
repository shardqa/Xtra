package com.github.andreyasadchy.xtra.kick

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.ResponseBody
import retrofit2.HttpException
import retrofit2.Response
import retrofit2.Retrofit
import retrofit2.http.GET
import retrofit2.http.Path
import retrofit2.http.Query

/** UI-facing representation of a Kick broadcast. */
data class KickStream(
    val id: String,
    val channelSlug: String,
    val channelName: String,
    val title: String,
    val thumbnailUrl: String?,
    val category: String?,
    val viewerCount: Int,
    val playbackUrl: String?,
    val isLive: Boolean,
)

data class KickStreamPage(
    val streams: List<KickStream>,
    val currentPage: Int,
    val hasNext: Boolean,
)

/** Uses Kick's unauthenticated website endpoints, not its OAuth developer API. */
class KickRepository private constructor(
    private val api: KickApi,
    private val json: Json,
) {
    companion object {
        fun create(okHttpClient: OkHttpClient, json: Json): KickRepository {
            val api = Retrofit.Builder()
                .baseUrl("https://kick.com/")
                .client(okHttpClient.newBuilder().addInterceptor { chain ->
                    chain.proceed(chain.request().newBuilder()
                        .header("User-Agent", "Mozilla/5.0 (Linux; Android 12)")
                        .header("Accept", "application/json").build())
                }.build())
                .build()
                .create(KickApi::class.java)
            return KickRepository(api, Json(json) { ignoreUnknownKeys = true })
        }
    }

    suspend fun getStreams(page: Int): KickStreamPage {
        require(page >= 1) { "page must be at least 1" }
        val result = api.streams(page).use { json.decodeFromString<StreamsDto>(it.string()) }
        return KickStreamPage(
            streams = result.data.mapNotNull { stream ->
                stream.channel?.let { stream.toUi(it) }
            },
            currentPage = result.currentPage ?: page,
            hasNext = result.nextPageUrl != null,
        )
    }

    suspend fun getChannelStream(slug: String): KickStream? {
        val response = api.channel(slug)
        if (!response.isSuccessful) {
            response.errorBody()?.close()
            throw HttpException(response)
        }
        val body = response.body() ?: return null
        val channel = body.use { json.decodeFromString<ChannelDto>(it.string()) }
        return channel.livestream?.toUi(channel)
    }
}

private interface KickApi {
    @GET("stream/livestreams/en")
    suspend fun streams(@Query("page") page: Int, @Query("sort") sort: String = "desc"): ResponseBody

    @GET("api/v2/channels/{slug}")
    suspend fun channel(@Path("slug") slug: String): Response<ResponseBody>
}

@Serializable
private data class StreamsDto(
    val data: List<StreamDto> = emptyList(),
    @SerialName("current_page") val currentPage: Int? = null,
    @SerialName("next_page_url") val nextPageUrl: String? = null,
)

@Serializable
private data class StreamDto(
    val id: Long,
    @SerialName("session_title") val title: String? = null,
    @SerialName("is_live") val isLive: Boolean = true,
    @SerialName("viewer_count") val viewerCount: Int? = null,
    val viewers: Int? = null,
    val thumbnail: ThumbnailDto? = null,
    val categories: List<CategoryDto> = emptyList(),
    val channel: ChannelDto? = null,
) {
    fun toUi(channel: ChannelDto) = KickStream(
        id = id.toString(),
        channelSlug = channel.slug,
        channelName = channel.user?.username ?: channel.slug,
        title = title.orEmpty(),
        thumbnailUrl = thumbnail?.src ?: thumbnail?.url,
        category = categories.firstOrNull()?.name,
        viewerCount = viewerCount ?: viewers ?: 0,
        playbackUrl = channel.playbackUrl,
        isLive = isLive,
    )
}

@Serializable
private data class ChannelDto(
    val slug: String,
    val user: UserDto? = null,
    @SerialName("playback_url") val playbackUrl: String? = null,
    val livestream: StreamDto? = null,
)

@Serializable
private data class UserDto(val username: String? = null)

@Serializable
private data class ThumbnailDto(val src: String? = null, val url: String? = null)

@Serializable
private data class CategoryDto(val name: String? = null)
