package ai.paroaria.roadie.images

import ai.paroaria.roadie.ApiDecodingException
import ai.paroaria.roadie.internal.AuthorizedSender
import ai.paroaria.roadie.internal.decodeJson
import ai.paroaria.roadie.internal.jsonBody
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.Base64

/**
 * The image surface: [edit] (source image + prompt → new image) and [generate]
 * (prompt → new image). Both return the decoded image BYTES; the caller turns them
 * into a platform image. Speaks the OpenAI-compatible wire shape the gateway
 * exposes under `/openai/v1`, authorizing through the shared [AuthorizedSender].
 *
 * The two operations intentionally default `background` differently — a generation
 * is `OPAQUE`, an edit is `TRANSPARENT` — matching the app's direct-OpenAI client.
 */
public class ImagesResource internal constructor(
    private val sender: AuthorizedSender,
    private val imageModel: String,
) {
    /**
     * Generates an image from [prompt] alone.
     *
     * @return the generated image's raw bytes (PNG unless the server's `output_format` changed).
     * @throws ai.paroaria.roadie.RoadieException on any HTTP/decoding failure.
     */
    public suspend fun generate(
        prompt: String,
        size: ImageSize = ImageSize.AUTO,
        background: ImageBackground = ImageBackground.OPAQUE,
        quality: ImageQuality = ImageQuality.HIGH,
        n: Int = 1,
    ): ByteArray {
        val request = ImageGenerationRequest(
            model = imageModel,
            prompt = prompt,
            n = n,
            size = size.wire,
            background = background.wire,
            quality = quality.wire,
        )
        val bytes = sender.post(
            path = GENERATIONS_PATH,
            body = jsonBody(ImageGenerationRequest.serializer(), request),
            idempotent = true,
        )
        return decodeImage(bytes)
    }

    /**
     * Edits [image] (PNG bytes, alpha preserved) toward [prompt], with an optional
     * [mask]. The multipart field order mirrors the app's client exactly: `model`,
     * `prompt`, `n`, `size`, `background`, `quality`, then the `image` file
     * (`selection.png`), then the optional `mask` file (`mask.png`).
     *
     * @return the edited image's raw bytes.
     * @throws ai.paroaria.roadie.RoadieException on any HTTP/decoding failure.
     */
    public suspend fun edit(
        image: ByteArray,
        mask: ByteArray? = null,
        prompt: String,
        size: ImageSize = ImageSize.AUTO,
        background: ImageBackground = ImageBackground.TRANSPARENT,
        quality: ImageQuality = ImageQuality.HIGH,
        n: Int = 1,
    ): ByteArray {
        val form = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("model", imageModel)
            .addFormDataPart("prompt", prompt)
            .addFormDataPart("n", n.toString())
            .addFormDataPart("size", size.wire)
            .addFormDataPart("background", background.wire)
            .addFormDataPart("quality", quality.wire)
            .addFormDataPart("image", "selection.png", image.toRequestBody(PNG_MEDIA_TYPE))
        if (mask != null) {
            form.addFormDataPart("mask", "mask.png", mask.toRequestBody(PNG_MEDIA_TYPE))
        }
        val bytes = sender.post(path = EDITS_PATH, body = form.build(), idempotent = true)
        return decodeImage(bytes)
    }

    /** Decodes the `{ data: [{ b64_json }] }` body's first item into raw image bytes. */
    private fun decodeImage(bytes: ByteArray): ByteArray {
        val response = decodeJson(ImageResponseWire.serializer(), bytes)
        val base64 = response.data.firstOrNull()?.b64Json
            ?: throw ApiDecodingException("The generated image response could not be read.")
        return try {
            Base64.getDecoder().decode(base64)
        } catch (e: IllegalArgumentException) {
            throw ApiDecodingException("The generated image response could not be read.", cause = e)
        }
    }

    private companion object {
        const val GENERATIONS_PATH = "openai/v1/images/generations"
        const val EDITS_PATH = "openai/v1/images/edits"
        val PNG_MEDIA_TYPE = "image/png".toMediaType()
    }
}

/** The JSON body for `POST /openai/v1/images/generations` (no source image). */
@Serializable
private data class ImageGenerationRequest(
    val model: String,
    val prompt: String,
    val n: Int,
    val size: String,
    val background: String,
    val quality: String,
)

/** The success body `{ data: [{ b64_json }] }`; only `b64_json` is read. */
@Serializable
private data class ImageResponseWire(val data: List<Item>) {
    @Serializable
    data class Item(@SerialName("b64_json") val b64Json: String? = null)
}
