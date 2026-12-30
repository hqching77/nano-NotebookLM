package com.sagent.tablet

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class VisionAskResult(
    val ok: Boolean,
    val answer: String,
    val model: String = "",
)

object SagentClient {
    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    suspend fun checkHealth(baseUrl: String): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        val url = baseUrl.trimEnd('/') + "/api/health"
        try {
            val req = Request.Builder().url(url).get().build()
            client.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    true to "Connected (${resp.code})"
                } else {
                    false to "HTTP ${resp.code}: ${resp.message}"
                }
            }
        } catch (e: Exception) {
            false to (e.message ?: "Connection failed")
        }
    }

    suspend fun askWithScreenshot(
        baseUrl: String,
        jpegBytes: ByteArray,
        question: String,
        courseId: String?,
    ): VisionAskResult = withContext(Dispatchers.IO) {
        val url = baseUrl.trimEnd('/') + "/api/vision-ask"
        try {
            val bodyBuilder = MultipartBody.Builder()
                .setType(MultipartBody.FORM)
                .addFormDataPart(
                    "image",
                    "crop.jpg",
                    jpegBytes.toRequestBody("image/jpeg".toMediaType()),
                )
                .addFormDataPart("question", question)

            if (!courseId.isNullOrBlank()) {
                bodyBuilder.addFormDataPart("course_id", courseId.trim())
            }

            val req = Request.Builder()
                .url(url)
                .post(bodyBuilder.build())
                .build()

            client.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    val detail = runCatching { JSONObject(raw).optString("detail") }.getOrNull()
                    return@withContext VisionAskResult(
                        ok = false,
                        answer = "Server error (${resp.code}): ${detail?.ifBlank { raw } ?: raw}",
                    )
                }
                val json = JSONObject(raw)
                VisionAskResult(
                    ok = true,
                    answer = json.optString("answer", raw),
                    model = json.optString("model", ""),
                )
            }
        } catch (e: Exception) {
            VisionAskResult(
                ok = false,
                answer = "Failed to reach sagent: ${e.message}",
            )
        }
    }
}
