package se.andynet.skyapp.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import se.andynet.skyapp.BuildConfig
import java.io.IOException
import java.util.concurrent.TimeUnit

object Http {
    val json = Json { ignoreUnknownKeys = true; isLenient = true }

    /**
     * Project name and a contact URL: planespotters.net requires a contact, and the
     * community route API asks clients to identify themselves.
     */
    val USER_AGENT = "SkyApp/${BuildConfig.VERSION_NAME} (+https://github.com/ap-andersson/sky-app)"

    val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .addInterceptor { chain ->
            chain.proceed(
                chain.request().newBuilder()
                    .header("User-Agent", USER_AGENT)
                    .build()
            )
        }
        .build()

    /** POST a JSON body and return the response as text. Throws IOException on failure or non-2xx. */
    suspend fun postJson(url: String, body: String): String = withContext(Dispatchers.IO) {
        val req = Request.Builder().url(url).post(body.toRequestBody("application/json".toMediaType())).build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IOException("HTTP ${resp.code} for $url")
            resp.body.string()
        }
    }

    /**
     * Sends [method] with an optional JSON [body]. On a non-2xx answer, throws [HttpError] with
     * the server's `{"error": "..."}` message when there is one.
     */
    suspend fun send(method: String, url: String, body: String? = null): String = withContext(Dispatchers.IO) {
        val rb = body?.toRequestBody("application/json".toMediaType())
            ?: if (method == "POST" || method == "PUT") "{}".toRequestBody("application/json".toMediaType()) else null
        val req = Request.Builder().url(url).method(method, rb).build()
        client.newCall(req).execute().use { resp ->
            val text = resp.body.string()
            if (!resp.isSuccessful) {
                val msg = runCatching {
                    (json.parseToJsonElement(text) as? kotlinx.serialization.json.JsonObject)
                        ?.get("error")?.let { (it as kotlinx.serialization.json.JsonPrimitive).content }
                }.getOrNull()
                throw HttpError(resp.code, msg ?: "HTTP ${resp.code}")
            }
            text
        }
    }

    /** Like [getText], but returns null on 404 instead of throwing. */
    suspend fun getTextOrNull(url: String): String? = withContext(Dispatchers.IO) {
        client.newCall(Request.Builder().url(url).build()).execute().use { resp ->
            if (resp.code == 404) return@use null
            if (!resp.isSuccessful) throw IOException("HTTP ${resp.code} for $url")
            resp.body.string()
        }
    }

    /** GET a URL and return the body as text. Throws IOException on failure or non-2xx. */
    suspend fun getText(url: String): String = withContext(Dispatchers.IO) {
        client.newCall(Request.Builder().url(url).build()).execute().use { resp ->
            if (!resp.isSuccessful) throw IOException("HTTP ${resp.code} for $url")
            resp.body.string()
        }
    }
}

/** A non-2xx answer; [message] is the server's own explanation when it gave one. */
class HttpError(val code: Int, message: String) : IOException(message)
