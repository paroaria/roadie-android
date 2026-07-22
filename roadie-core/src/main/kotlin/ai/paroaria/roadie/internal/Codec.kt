package ai.paroaria.roadie.internal

import ai.paroaria.roadie.ApiDecodingException
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.SerializationStrategy
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody

/** The media type every JSON request body carries. */
internal val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

/** Encodes [value] as a JSON [RequestBody] via the shared [RoadieJson] codec. */
internal fun <T> jsonBody(serializer: SerializationStrategy<T>, value: T): RequestBody =
    RoadieJson.encodeToString(serializer, value).toByteArray(Charsets.UTF_8).toRequestBody(JSON_MEDIA_TYPE)

/** Decodes [bytes] into [T], mapping any decode failure to an [ApiDecodingException]. */
internal fun <T> decodeJson(serializer: DeserializationStrategy<T>, bytes: ByteArray): T =
    try {
        RoadieJson.decodeFromString(serializer, bytes.decodeToString())
    } catch (e: Exception) {
        throw ApiDecodingException("The response could not be read.", cause = e)
    }
