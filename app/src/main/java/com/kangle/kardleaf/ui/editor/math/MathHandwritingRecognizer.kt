package com.kangle.kardleaf.ui.editor.math

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.util.Base64
import androidx.compose.ui.geometry.Offset
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.kangle.kardleaf.data.ai.KardLeafAiConfig
import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

internal enum class MathOcrProvider(val label: String) {
    VISION_AI("视觉大模型 (OpenAI/Gemini 兼容)"),
    SIMPLETEX("SimpleTex 专精公式识别"),
    ;

    companion object {
        fun fromStored(value: String?): MathOcrProvider =
            values().firstOrNull { it.name == value } ?: VISION_AI
    }
}

internal data class MathOcrConfig(
    val provider: MathOcrProvider = MathOcrProvider.VISION_AI,
    val simpleTexToken: String = "",
    val visionBaseUrl: String = "",
    val visionModel: String = "",
    val visionApiKey: String = "",
)

internal class MathOcrPreferences(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun load(): MathOcrConfig = MathOcrConfig(
        provider = MathOcrProvider.fromStored(prefs.getString(KEY_PROVIDER, null)),
        simpleTexToken = prefs.getString(KEY_SIMPLETEX_TOKEN, "").orEmpty(),
        visionBaseUrl = prefs.getString(KEY_VISION_BASE_URL, "").orEmpty(),
        visionModel = prefs.getString(KEY_VISION_MODEL, "").orEmpty(),
        visionApiKey = prefs.getString(KEY_VISION_API_KEY, "").orEmpty(),
    )

    fun save(config: MathOcrConfig) {
        prefs.edit()
            .putString(KEY_PROVIDER, config.provider.name)
            .putString(KEY_SIMPLETEX_TOKEN, config.simpleTexToken.trim())
            .putString(KEY_VISION_BASE_URL, config.visionBaseUrl.trim().trimEnd('/'))
            .putString(KEY_VISION_MODEL, config.visionModel.trim())
            .putString(KEY_VISION_API_KEY, config.visionApiKey.trim())
            .apply()
    }

    private companion object {
        const val PREFS_NAME = "kardleaf_math_ocr"
        const val KEY_PROVIDER = "provider"
        const val KEY_SIMPLETEX_TOKEN = "simpletex_token"
        const val KEY_VISION_BASE_URL = "vision_base_url"
        const val KEY_VISION_MODEL = "vision_model"
        const val KEY_VISION_API_KEY = "vision_api_key"
    }
}

internal object MathHandwritingRecognizer {
    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .build()
    }

    fun renderStrokesToPngBytes(
        strokes: List<List<Offset>>,
        strokeWidthPx: Float = 8f,
    ): ByteArray? {
        val nonEmpty = strokes.filter { it.isNotEmpty() }
        if (nonEmpty.isEmpty()) return null

        var minX = Float.POSITIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY

        for (stroke in nonEmpty) {
            for (pt in stroke) {
                if (pt.x < minX) minX = pt.x
                if (pt.y < minY) minY = pt.y
                if (pt.x > maxX) maxX = pt.x
                if (pt.y > maxY) maxY = pt.y
            }
        }

        val padding = max(36f, strokeWidthPx * 4f)
        val rawW = max(120f, (maxX - minX) + padding * 2f)
        val rawH = max(80f, (maxY - minY) + padding * 2f)
        val maxDim = 1024f
        val scale = min(1.5f, min(maxDim / rawW, maxDim / rawH))

        val bmpW = max(128, ceil(rawW * scale).toInt())
        val bmpH = max(96, ceil(rawH * scale).toInt())
        val bitmap = Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.WHITE)

        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            style = Paint.Style.STROKE
            strokeWidth = max(4f, strokeWidthPx * scale)
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }

        val offsetX = padding - minX
        val offsetY = padding - minY

        for (stroke in nonEmpty) {
            if (stroke.size == 1) {
                val x = (stroke[0].x + offsetX) * scale
                val y = (stroke[0].y + offsetY) * scale
                canvas.drawPoint(x, y, paint)
            } else {
                val path = Path()
                val firstX = (stroke[0].x + offsetX) * scale
                val firstY = (stroke[0].y + offsetY) * scale
                path.moveTo(firstX, firstY)
                for (i in 1 until stroke.size) {
                    val prevX = (stroke[i - 1].x + offsetX) * scale
                    val prevY = (stroke[i - 1].y + offsetY) * scale
                    val currX = (stroke[i].x + offsetX) * scale
                    val currY = (stroke[i].y + offsetY) * scale
                    val midX = (prevX + currX) * 0.5f
                    val midY = (prevY + currY) * 0.5f
                    path.quadTo(prevX, prevY, midX, midY)
                }
                val lastX = (stroke.last().x + offsetX) * scale
                val lastY = (stroke.last().y + offsetY) * scale
                path.lineTo(lastX, lastY)
                canvas.drawPath(path, paint)
            }
        }

        val out = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.PNG, 95, out)
        bitmap.recycle()
        return out.toByteArray()
    }

    suspend fun recognize(
        pngBytes: ByteArray,
        config: MathOcrConfig,
        fallbackAiConfig: KardLeafAiConfig?,
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            when (config.provider) {
                MathOcrProvider.SIMPLETEX -> recognizeWithSimpleTex(pngBytes, config.simpleTexToken)
                MathOcrProvider.VISION_AI -> {
                    val baseUrl = config.visionBaseUrl.ifBlank { fallbackAiConfig?.baseUrl.orEmpty() }.trim().trimEnd('/')
                    val model = config.visionModel.ifBlank { fallbackAiConfig?.model.orEmpty() }.trim()
                    val apiKey = config.visionApiKey.ifBlank { fallbackAiConfig?.apiKey.orEmpty() }.trim()
                    if (baseUrl.isBlank() || model.isBlank()) {
                        error("请先点击右上角齿轮配置视觉大模型地址与模型名，或切换到 SimpleTex 识别")
                    }
                    recognizeWithVisionAi(pngBytes, baseUrl, model, apiKey)
                }
            }
        }
    }

    private fun recognizeWithSimpleTex(pngBytes: ByteArray, token: String): String {
        val cleanToken = token.trim()
        if (cleanToken.isBlank()) {
            error("请先点击右上角齿轮填入 SimpleTex UAT Token")
        }
        val body = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart(
                "file",
                "formula.png",
                pngBytes.toRequestBody("image/png".toMediaType()),
            )
            .build()

        val request = Request.Builder()
            .url("https://server.simpletex.cn/api/latex_ocr")
            .header("token", cleanToken)
            .post(body)
            .build()

        httpClient.newCall(request).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                error("SimpleTex 请求失败 (HTTP ${resp.code})")
            }
            val root = JsonParser.parseString(raw).asJsonObject
            if (root.has("status") && !root.get("status").asBoolean) {
                val msg = root.get("err_info")?.asJsonObject?.get("err_msg")?.asString ?: "识别失败"
                error("SimpleTex: $msg")
            }
            val latex = root.getAsJsonObject("res")?.get("latex")?.asString.orEmpty()
            val cleaned = sanitizeLatexOutput(latex)
            if (cleaned.isBlank()) error("未识别出有效数学公式")
            return cleaned
        }
    }

    private fun recognizeWithVisionAi(
        pngBytes: ByteArray,
        baseUrl: String,
        model: String,
        apiKey: String,
    ): String {
        val endpoint = when {
            baseUrl.endsWith("/chat/completions") -> baseUrl
            baseUrl.endsWith("/v1") -> "$baseUrl/chat/completions"
            else -> "$baseUrl/v1/chat/completions"
        }

        val b64 = Base64.encodeToString(pngBytes, Base64.NO_WRAP)
        val imageUrlObj = JsonObject().apply {
            addProperty("url", "data:image/png;base64,$b64")
        }
        val contentArr = JsonArray().apply {
            add(JsonObject().apply {
                addProperty("type", "text")
                addProperty(
                    "text",
                    "请把图片里的手写数学公式准确识别为标准 LaTeX 源码。只输出纯 LaTeX 公式本身，不要包含任何解释、不要包含 $ 或 $$ 定界符、不要包含 markdown 代码块。",
                )
            })
            add(JsonObject().apply {
                addProperty("type", "image_url")
                add("image_url", imageUrlObj)
            })
        }
        val messages = JsonArray().apply {
            add(JsonObject().apply {
                addProperty("role", "user")
                add("content", contentArr)
            })
        }
        val payload = JsonObject().apply {
            addProperty("model", model)
            add("messages", messages)
            addProperty("temperature", 0.0)
        }

        val reqBuilder = Request.Builder()
            .url(endpoint)
            .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
        if (apiKey.isNotBlank()) {
            reqBuilder.header("Authorization", "Bearer $apiKey")
        }

        httpClient.newCall(reqBuilder.build()).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                error("视觉识别请求失败 (HTTP ${resp.code})")
            }
            val root = JsonParser.parseString(raw).asJsonObject
            val choices = root.getAsJsonArray("choices")
            val text = choices?.firstOrNull()?.asJsonObject
                ?.getAsJsonObject("message")
                ?.get("content")?.asString.orEmpty()
            val cleaned = sanitizeLatexOutput(text)
            if (cleaned.isBlank()) error("模型未返回有效 LaTeX 公式")
            return cleaned
        }
    }

    internal fun sanitizeLatexOutput(raw: String): String {
        var s = raw.trim()
        // Strip markdown fenced code blocks if present
        if (s.startsWith("```")) {
            s = s.removePrefix("```latex").removePrefix("```tex").removePrefix("```math").removePrefix("```").trim()
            if (s.endsWith("```")) {
                s = s.removeSuffix("```").trim()
            }
        }
        // Strip surrounding $$...$$ or $...$ or \[...\] or \(...\)
        while (s.startsWith("$$") && s.endsWith("$$") && s.length > 4) {
            s = s.substring(2, s.length - 2).trim()
        }
        while (s.startsWith("$") && s.endsWith("$") && s.length > 2) {
            s = s.substring(1, s.length - 1).trim()
        }
        if (s.startsWith("\\[") && s.endsWith("\\]") && s.length > 4) {
            s = s.substring(2, s.length - 2).trim()
        }
        if (s.startsWith("\\(") && s.endsWith("\\)") && s.length > 4) {
            s = s.substring(2, s.length - 2).trim()
        }
        return s.trim()
    }
}
