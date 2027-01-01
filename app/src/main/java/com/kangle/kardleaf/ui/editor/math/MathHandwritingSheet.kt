package com.kangle.kardleaf.ui.editor.math

import android.annotation.SuppressLint
import android.webkit.WebView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Redo
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Undo
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.kangle.kardleaf.data.ai.KardLeafAiPreferences
import kotlinx.coroutines.launch
import org.json.JSONObject

private data class QuickMathSymbol(
    val label: String,
    val snippet: String,
)

private val QUICK_MATH_SYMBOLS = listOf(
    QuickMathSymbol("a/b", "\\frac{}{}"),
    QuickMathSymbol("√", "\\sqrt{}"),
    QuickMathSymbol("x²", "^2"),
    QuickMathSymbol("xₙ", "_{}"),
    QuickMathSymbol("≤", "\\le "),
    QuickMathSymbol("≥", "\\ge "),
    QuickMathSymbol("≠", "\\neq "),
    QuickMathSymbol("∈", "\\in "),
    QuickMathSymbol("ℝ", "\\mathbb{R}"),
    QuickMathSymbol("|x|", "| |"),
    QuickMathSymbol("±", "\\pm "),
    QuickMathSymbol("×", "\\times "),
    QuickMathSymbol("·", "\\cdot "),
    QuickMathSymbol("α", "\\alpha"),
    QuickMathSymbol("β", "\\beta"),
    QuickMathSymbol("π", "\\pi"),
    QuickMathSymbol("∑", "\\sum_{i=1}^{n} "),
    QuickMathSymbol("∫", "\\int_{a}^{b} "),
    QuickMathSymbol("∞", "\\infty"),
    QuickMathSymbol("→", "\\to "),
    QuickMathSymbol("方程组", "\\begin{cases}\n  \\\\\n  \n\\end{cases}"),
)

@Composable
internal fun MathHandwritingDialog(
    onDismiss: () -> Unit,
    onInsertInline: (String) -> Unit,
    onInsertBlock: (String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val ocrPrefs = remember { MathOcrPreferences(context) }
    val aiPrefs = remember { KardLeafAiPreferences(context) }

    var ocrConfig by remember { mutableStateOf(ocrPrefs.load()) }
    var showSettings by remember { mutableStateOf(false) }

    val strokes = remember { mutableStateListOf<List<Offset>>() }
    val redoStack = remember { mutableStateListOf<List<Offset>>() }
    var activeStroke by remember { mutableStateOf<List<Offset>>(emptyList()) }

    var latexText by remember { mutableStateOf("") }
    var recognizing by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf<String?>(null) }

    // Inline settings fields
    var editProvider by remember { mutableStateOf(ocrConfig.provider) }
    var editSimpleTexToken by remember { mutableStateOf(ocrConfig.simpleTexToken) }
    var editVisionUrl by remember { mutableStateOf(ocrConfig.visionBaseUrl) }
    var editVisionModel by remember { mutableStateOf(ocrConfig.visionModel) }
    var editVisionKey by remember { mutableStateOf(ocrConfig.visionApiKey) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = true,
            dismissOnClickOutside = true,
        ),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 10.dp, vertical = 12.dp),
            contentAlignment = Alignment.BottomCenter,
        ) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding(),
                shape = RoundedCornerShape(20.dp),
                tonalElevation = 6.dp,
                shadowElevation = 12.dp,
                color = MaterialTheme.colorScheme.surface,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    // Header
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "手写数学公式板",
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(
                            onClick = {
                                if (strokes.isNotEmpty()) {
                                    redoStack.add(strokes.removeAt(strokes.lastIndex))
                                }
                            },
                            enabled = strokes.isNotEmpty(),
                            modifier = Modifier.size(36.dp),
                        ) {
                            Icon(Icons.Outlined.Undo, contentDescription = "撤销笔画", modifier = Modifier.size(20.dp))
                        }
                        IconButton(
                            onClick = {
                                if (redoStack.isNotEmpty()) {
                                    strokes.add(redoStack.removeAt(redoStack.lastIndex))
                                }
                            },
                            enabled = redoStack.isNotEmpty(),
                            modifier = Modifier.size(36.dp),
                        ) {
                            Icon(Icons.Outlined.Redo, contentDescription = "重做笔画", modifier = Modifier.size(20.dp))
                        }
                        IconButton(
                            onClick = {
                                strokes.clear()
                                redoStack.clear()
                                activeStroke = emptyList()
                                statusMessage = null
                            },
                            enabled = strokes.isNotEmpty() || activeStroke.isNotEmpty(),
                            modifier = Modifier.size(36.dp),
                        ) {
                            Icon(Icons.Outlined.DeleteOutline, contentDescription = "清空画布", modifier = Modifier.size(20.dp))
                        }
                        IconButton(
                            onClick = { showSettings = !showSettings },
                            modifier = Modifier.size(36.dp),
                        ) {
                            Icon(Icons.Outlined.Settings, contentDescription = "识别引擎设置", modifier = Modifier.size(20.dp))
                        }
                        IconButton(
                            onClick = onDismiss,
                            modifier = Modifier.size(36.dp),
                        ) {
                            Icon(Icons.Default.Close, contentDescription = "关闭", modifier = Modifier.size(20.dp))
                        }
                    }

                    // Collapsible OCR engine settings
                    AnimatedVisibility(visible = showSettings) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
                                .padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                FilterChip(
                                    selected = editProvider == MathOcrProvider.VISION_AI,
                                    onClick = { editProvider = MathOcrProvider.VISION_AI },
                                    label = { Text("视觉大模型", fontSize = 12.sp) },
                                )
                                FilterChip(
                                    selected = editProvider == MathOcrProvider.SIMPLETEX,
                                    onClick = { editProvider = MathOcrProvider.SIMPLETEX },
                                    label = { Text("SimpleTex", fontSize = 12.sp) },
                                )
                            }
                            if (editProvider == MathOcrProvider.SIMPLETEX) {
                                OutlinedTextField(
                                    value = editSimpleTexToken,
                                    onValueChange = { editSimpleTexToken = it },
                                    label = { Text("SimpleTex UAT Token") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            } else {
                                Text(
                                    text = "留空则自动复用卡叶笔记 AI 设置中的接口与密钥",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                OutlinedTextField(
                                    value = editVisionUrl,
                                    onValueChange = { editVisionUrl = it },
                                    label = { Text("API Base URL (OpenAI 兼容)") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    OutlinedTextField(
                                        value = editVisionModel,
                                        onValueChange = { editVisionModel = it },
                                        label = { Text("视觉模型名") },
                                        singleLine = true,
                                        modifier = Modifier.weight(1f),
                                    )
                                    OutlinedTextField(
                                        value = editVisionKey,
                                        onValueChange = { editVisionKey = it },
                                        label = { Text("API Key") },
                                        singleLine = true,
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.End,
                            ) {
                                TextButton(onClick = { showSettings = false }) { Text("取消") }
                                Spacer(modifier = Modifier.width(6.dp))
                                Button(
                                    onClick = {
                                        val updated = MathOcrConfig(
                                            provider = editProvider,
                                            simpleTexToken = editSimpleTexToken.trim(),
                                            visionBaseUrl = editVisionUrl.trim(),
                                            visionModel = editVisionModel.trim(),
                                            visionApiKey = editVisionKey.trim(),
                                        )
                                        ocrPrefs.save(updated)
                                        ocrConfig = updated
                                        showSettings = false
                                        statusMessage = "识别引擎配置已保存"
                                    },
                                ) {
                                    Text("保存")
                                }
                            }
                        }
                    }

                    // Live KaTeX Preview
                    KaTeXFormulaPreviewStrip(
                        latex = latexText,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(58.dp),
                    )

                    // Editable LaTeX field
                    OutlinedTextField(
                        value = latexText,
                        onValueChange = { latexText = it },
                        placeholder = { Text("识别结果或手动微调 LaTeX，例如 a^2+b^2\\le 2ab", fontSize = 13.sp) },
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                        modifier = Modifier.fillMaxWidth(),
                    )

                    // Quick math symbol bar
                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        contentPadding = PaddingValues(horizontal = 2.dp),
                    ) {
                        items(QUICK_MATH_SYMBOLS) { sym ->
                            AssistChip(
                                onClick = { latexText += sym.snippet },
                                label = { Text(sym.label, fontSize = 13.sp) },
                            )
                        }
                    }

                    // Handwriting Canvas
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(230.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color.White)
                            .border(
                                width = 1.dp,
                                color = MaterialTheme.colorScheme.outlineVariant,
                                shape = RoundedCornerShape(14.dp),
                            ),
                    ) {
                        Canvas(
                            modifier = Modifier
                                .fillMaxSize()
                                .pointerInput(Unit) {
                                    detectDragGestures(
                                        onDragStart = { startOffset ->
                                            redoStack.clear()
                                            activeStroke = listOf(startOffset)
                                        },
                                        onDrag = { change, _ ->
                                            change.consume()
                                            activeStroke = activeStroke + change.position
                                        },
                                        onDragEnd = {
                                            if (activeStroke.isNotEmpty()) {
                                                strokes.add(activeStroke)
                                                activeStroke = emptyList()
                                            }
                                        },
                                        onDragCancel = {
                                            if (activeStroke.isNotEmpty()) {
                                                strokes.add(activeStroke)
                                                activeStroke = emptyList()
                                            }
                                        },
                                    )
                                },
                        ) {
                            // Subtle guide grid
                            val step = 36.dp.toPx()
                            val gridColor = Color(0xFFE5E7EB)
                            var x = step
                            while (x < size.width) {
                                drawLine(gridColor, Offset(x, 0f), Offset(x, size.height), strokeWidth = 1f)
                                x += step
                            }
                            var y = step
                            while (y < size.height) {
                                drawLine(gridColor, Offset(0f, y), Offset(size.width, y), strokeWidth = 1f)
                                y += step
                            }

                            val strokeStyle = Stroke(
                                width = 3.2.dp.toPx(),
                                cap = StrokeCap.Round,
                                join = StrokeJoin.Round,
                            )

                            fun drawSmoothStroke(points: List<Offset>) {
                                if (points.isEmpty()) return
                                if (points.size == 1) {
                                    drawCircle(Color(0xFF111827), radius = 2.dp.toPx(), center = points[0])
                                    return
                                }
                                val path = Path().apply {
                                    moveTo(points[0].x, points[0].y)
                                    for (i in 1 until points.size) {
                                        val prev = points[i - 1]
                                        val curr = points[i]
                                        quadraticBezierTo(
                                            prev.x,
                                            prev.y,
                                            (prev.x + curr.x) * 0.5f,
                                            (prev.y + curr.y) * 0.5f,
                                        )
                                    }
                                    lineTo(points.last().x, points.last().y)
                                }
                                drawPath(path = path, color = Color(0xFF111827), style = strokeStyle)
                            }

                            strokes.forEach { drawSmoothStroke(it) }
                            if (activeStroke.isNotEmpty()) drawSmoothStroke(activeStroke)
                        }

                        if (strokes.isEmpty() && activeStroke.isEmpty()) {
                            Text(
                                text = "在此手写数学公式，写完点击下方「识别公式」",
                                color = Color(0xFF9CA3AF),
                                fontSize = 13.sp,
                                modifier = Modifier.align(Alignment.Center),
                            )
                        }
                    }

                    if (!statusMessage.isNullOrBlank()) {
                        Text(
                            text = statusMessage.orEmpty(),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

                    // Bottom Actions
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Button(
                            onClick = {
                                val allStrokes = strokes.toList()
                                val pngBytes = MathHandwritingRecognizer.renderStrokesToPngBytes(allStrokes)
                                if (pngBytes == null) {
                                    statusMessage = "请先在画布上手写公式"
                                    return@Button
                                }
                                recognizing = true
                                statusMessage = "正在识别手写公式..."
                                scope.launch {
                                    val fallbackAi = runCatching { aiPrefs.load() }.getOrNull()
                                    val result = MathHandwritingRecognizer.recognize(pngBytes, ocrConfig, fallbackAi)
                                    recognizing = false
                                    result.onSuccess { recognized ->
                                        latexText = recognized
                                        statusMessage = "识别完成，可直接插入或微调"
                                    }.onFailure { err ->
                                        statusMessage = err.message ?: "识别失败，请检查网络或引擎配置"
                                    }
                                }
                            },
                            enabled = !recognizing && strokes.isNotEmpty(),
                            modifier = Modifier.weight(1.1f),
                        ) {
                            if (recognizing) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.onPrimary,
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("识别中")
                            } else {
                                Icon(Icons.Outlined.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("识别公式")
                            }
                        }

                        OutlinedButton(
                            onClick = {
                                val clean = MathHandwritingRecognizer.sanitizeLatexOutput(latexText)
                                if (clean.isNotBlank()) {
                                    onInsertInline(clean)
                                }
                            },
                            enabled = latexText.isNotBlank(),
                            modifier = Modifier.weight(1f),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                        ) {
                            Text("行内 \$...\$", fontSize = 13.sp, maxLines = 1)
                        }

                        OutlinedButton(
                            onClick = {
                                val clean = MathHandwritingRecognizer.sanitizeLatexOutput(latexText)
                                if (clean.isNotBlank()) {
                                    onInsertBlock(clean)
                                }
                            },
                            enabled = latexText.isNotBlank(),
                            modifier = Modifier.weight(1f),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                        ) {
                            Text("块级 \$\$...\$\$", fontSize = 13.sp, maxLines = 1)
                        }
                    }
                }
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun KaTeXFormulaPreviewStrip(
    latex: String,
    modifier: Modifier = Modifier,
) {
    val webViewRef = remember { mutableStateOf<WebView?>(null) }
    val bgColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
    val fgColor = MaterialTheme.colorScheme.onSurface
    val fgHex = remember(fgColor) {
        String.format("#%06X", fgColor.toArgb() and 0xFFFFFF)
    }

    val htmlShell = remember(fgHex) {
        """
        <!doctype html>
        <html>
        <head>
          <meta charset="utf-8">
          <meta name="viewport" content="width=device-width,initial-scale=1,maximum-scale=1,user-scalable=no">
          <link rel="stylesheet" href="katex.min.css">
          <script src="katex.min.js"></script>
          <style>
            html, body {
              margin: 0; padding: 0; width: 100%; height: 100%;
              background: transparent; color: $fgHex;
              display: flex; align-items: center; justify-content: center;
              overflow-x: auto; overflow-y: hidden;
              font-family: sans-serif;
            }
            #out { padding: 4px 12px; font-size: 18px; white-space: nowrap; }
            .hint { font-size: 12px; opacity: 0.55; }
          </style>
        </head>
        <body>
          <div id="out"><span class="hint">公式实时预览区</span></div>
          <script>
            window.renderFormula = function(tex) {
              var out = document.getElementById('out');
              if (!out) return;
              if (!tex || !tex.trim()) {
                out.innerHTML = '<span class="hint">公式实时预览区</span>';
                return;
              }
              try {
                katex.render(tex, out, { displayMode: false, throwOnError: false, strict: 'ignore' });
              } catch (e) {
                out.textContent = tex;
              }
            };
          </script>
        </body>
        </html>
        """.trimIndent()
    }

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(bgColor),
    ) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                WebView(ctx).apply {
                    setBackgroundColor(android.graphics.Color.TRANSPARENT)
                    settings.javaScriptEnabled = true
                    settings.allowFileAccess = true
                    loadDataWithBaseURL(
                        "file:///android_asset/www/",
                        htmlShell,
                        "text/html",
                        "utf-8",
                        null,
                    )
                    webViewRef.value = this
                }
            },
        )
    }

    LaunchedEffect(latex, webViewRef.value) {
        val wv = webViewRef.value ?: return@LaunchedEffect
        val escaped = JSONObject.quote(latex)
        wv.evaluateJavascript("window.renderFormula && window.renderFormula($escaped);", null)
    }

    DisposableEffect(Unit) {
        onDispose {
            webViewRef.value?.destroy()
            webViewRef.value = null
        }
    }
}
