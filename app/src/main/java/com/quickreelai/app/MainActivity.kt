package com.quickreelai.app

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BitmapOverlay
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.Presentation
import androidx.media3.effect.TextureOverlay
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.launch
import java.io.File

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                Surface(modifier = Modifier.fillMaxSize()) {
                    QuickReelApp()
                }
            }
        }
    }
}

private enum class Screen { HOME, SELECT, ANALYZING, PREVIEW }

@Composable
fun QuickReelApp() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var screen by remember { mutableStateOf(Screen.HOME) }
    var state by remember { mutableStateOf(EditorUiState()) }

    when (screen) {
        Screen.HOME -> HomeScreen(
            onCreateNew = {
                state = EditorUiState()
                screen = Screen.SELECT
            }
        )

        Screen.SELECT -> SelectMediaScreen(
            state = state,
            onReferencePicked = { uri -> state = state.copy(referenceVideoUri = uri, errorMessage = null) },
            onClipsPicked = { uris -> state = state.copy(userClipUris = uris, errorMessage = null) },
            onLanguageChanged = { lang -> state = state.copy(captionLanguage = lang) },
            onBack = { screen = Screen.HOME },
            onStartAutoEdit = {
                val ref = state.referenceVideoUri
                if (ref == null || state.userClipUris.isEmpty()) {
                    state = state.copy(errorMessage = "Pick 1 reference video and at least 1 clip.")
                    return@SelectMediaScreen
                }
                screen = Screen.ANALYZING
                state = state.copy(isAnalyzing = true, errorMessage = null)
                scope.launch {
                    val bp = ReferenceAnalyzer.analyzeAndBuildBlueprint(
                        context = context,
                        referenceUri = ref,
                        userClipUris = state.userClipUris,
                        language = state.captionLanguage
                    )
                    state = state.copy(blueprint = bp, isAnalyzing = false)
                    screen = Screen.PREVIEW
                }
            }
        )

        Screen.ANALYZING -> AnalyzingScreen()

        Screen.PREVIEW -> PreviewExportScreen(
            state = state,
            onUpdateCaption = { idx, newText ->
                val bp = state.blueprint ?: return@PreviewExportScreen
                val updated = bp.segments.map {
                    if (it.index == idx) it.copy(captionText = newText) else it
                }
                state = state.copy(blueprint = bp.copy(segments = updated))
            },
            onSwapClip = { idx ->
                val bp = state.blueprint ?: return@PreviewExportScreen
                if (state.userClipUris.size < 2) return@PreviewExportScreen
                val updated = bp.segments.map { seg ->
                    if (seg.index == idx) {
                        val currentPos = state.userClipUris.indexOf(seg.assignedClipUri)
                        val nextClip = state.userClipUris[(currentPos + 1) % state.userClipUris.size]
                        seg.copy(assignedClipUri = nextClip)
                    } else seg
                }
                state = state.copy(blueprint = bp.copy(segments = updated))
            },
            onExport = {
                val bp = state.blueprint ?: return@PreviewExportScreen
                state = state.copy(
                    isExporting = true,
                    exportProgress = "Rendering 9:16 Short...",
                    exportedMessage = null,
                    errorMessage = null
                )
                exportShortVideo(
                    context = context,
                    blueprint = bp,
                    onSuccess = { msg ->
                        state = state.copy(isExporting = false, exportedMessage = msg)
                    },
                    onError = { err ->
                        state = state.copy(isExporting = false, errorMessage = err)
                    }
                )
            },
            onBackHome = { screen = Screen.HOME }
        )
    }
}

@Composable
private fun HomeScreen(onCreateNew: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text("QuickReel AI", fontSize = 32.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(10.dp))
        Text(
            "Upload a reference Reel + your clips.\nAuto-cut to 9:16 with Hindi & English captions.",
            textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(36.dp))
        Button(
            onClick = onCreateNew,
            modifier = Modifier
                .fillMaxWidth()
                .height(56.dp),
            shape = RoundedCornerShape(16.dp)
        ) {
            Text("Create New Short (9:16)", fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun SelectMediaScreen(
    state: EditorUiState,
    onReferencePicked: (Uri) -> Unit,
    onClipsPicked: (List<Uri>) -> Unit,
    onLanguageChanged: (CaptionLanguage) -> Unit,
    onBack: () -> Unit,
    onStartAutoEdit: () -> Unit
) {
    val refPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri -> uri?.let(onReferencePicked) }

    val clipsPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(maxItems = 10)
    ) { uris -> if (uris.isNotEmpty()) onClipsPicked(uris) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(20.dp)
    ) {
        TextButton(onClick = onBack) { Text("← Back") }
        Text("Step 1: Add Videos", fontSize = 24.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(16.dp))

        Card(
            modifier = Modifier
                .fillMaxWidth()
                .clickable {
                    refPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly))
                }
        ) {
            Column(Modifier.padding(18.dp)) {
                Text("Reference Video", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                Text(
                    if (state.referenceVideoUri != null) "Selected ✓ (Tap to change)"
                    else "Tap to pick the Reel/Short style to copy",
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        Spacer(Modifier.height(12.dp))

        Card(
            modifier = Modifier
                .fillMaxWidth()
                .clickable {
                    clipsPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly))
                }
        ) {
            Column(Modifier.padding(18.dp)) {
                Text("Your Clips", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                Text(
                    if (state.userClipUris.isNotEmpty()) "${state.userClipUris.size} clips selected ✓ (Tap to change)"
                    else "Tap to pick 1–10 raw video clips",
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        Spacer(Modifier.height(20.dp))
        Text("Caption Language", fontWeight = FontWeight.Bold, fontSize = 16.sp)
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CaptionLanguage.entries.forEach { lang ->
                FilterChip(
                    selected = state.captionLanguage == lang,
                    onClick = { onLanguageChanged(lang) },
                    label = { Text(lang.label) }
                )
            }
        }

        state.errorMessage?.let {
            Spacer(Modifier.height(12.dp))
            Text(it, color = MaterialTheme.colorScheme.error)
        }

        Spacer(Modifier.weight(1f))
        Button(
            onClick = onStartAutoEdit,
            modifier = Modifier
                .fillMaxWidth()
                .height(54.dp),
            shape = RoundedCornerShape(16.dp)
        ) {
            Text("Analyze & Auto-Edit", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun AnalyzingScreen() {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        CircularProgressIndicator()
        Spacer(Modifier.height(20.dp))
        Text("Analyzing reference video...", fontSize = 20.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(6.dp))
        Text(
            "Detecting scene cuts & matching your clips to 9:16.",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
    }
}

@Composable
private fun PreviewExportScreen(
    state: EditorUiState,
    onUpdateCaption: (Int, String) -> Unit,
    onSwapClip: (Int) -> Unit,
    onExport: () -> Unit,
    onBackHome: () -> Unit
) {
    val context = LocalContext.current
    val blueprint = state.blueprint ?: return
    var activeSegmentIndex by remember { mutableIntStateOf(0) }

    val exoPlayer = remember {
        ExoPlayer.Builder(context).build().apply {
            repeatMode = ExoPlayer.REPEAT_MODE_ALL
            playWhenReady = true
        }
    }

    LaunchedEffect(blueprint.segments) {
        val items = blueprint.segments.mapNotNull { seg ->
            seg.assignedClipUri?.let { uri ->
                MediaItem.Builder()
                    .setUri(uri)
                    .setClippingConfiguration(
                        MediaItem.ClippingConfiguration.Builder()
                            .setStartPositionMs(0L)
                            .setEndPositionMs(seg.durationMs)
                            .build()
                    )
                    .build()
            }
        }
        exoPlayer.setMediaItems(items)
        exoPlayer.prepare()
    }

    DisposableEffect(Unit) {
        onDispose { exoPlayer.release() }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            TextButton(onClick = onBackHome) { Text("← Home") }
            Text(
                "${blueprint.cutCount} cuts • ${blueprint.totalDurationMs / 1000}s (9:16)",
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        Box(
            modifier = Modifier
                .align(Alignment.CenterHorizontally)
                .height(300.dp)
                .aspectRatio(9f / 16f)
                .clip(RoundedCornerShape(14.dp))
                .background(Color.Black)
        ) {
            AndroidView(
                factory = { ctx ->
                    PlayerView(ctx).apply {
                        player = exoPlayer
                        useController = true
                    }
                },
                modifier = Modifier.fillMaxSize()
            )
            val previewCaption = blueprint.segments.getOrNull(activeSegmentIndex)?.captionText.orEmpty()
            if (previewCaption.isNotBlank()) {
                Text(
                    text = previewCaption,
                    color = Color.White,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 26.dp, start = 8.dp, end = 8.dp)
                        .background(Color(0xAA000000), RoundedCornerShape(8.dp))
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                )
            }
        }

        Spacer(Modifier.height(10.dp))
        Text("Edit Captions (Hindi / English)", fontWeight = FontWeight.Bold, fontSize = 15.sp)
        Spacer(Modifier.height(6.dp))

        LazyColumn(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(blueprint.segments, key = { it.index }) { seg ->
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { activeSegmentIndex = seg.index }
                ) {
                    Column(Modifier.padding(10.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                "Cut ${seg.index + 1} (${seg.durationMs / 1000.0}s)",
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 13.sp
                            )
                            TextButton(onClick = { onSwapClip(seg.index) }) {
                                Text("Swap Clip")
                            }
                        }
                        OutlinedTextField(
                            value = seg.captionText,
                            onValueChange = {
                                activeSegmentIndex = seg.index
                                onUpdateCaption(seg.index, it)
                            },
                            label = { Text("Caption") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }
        }

        state.exportedMessage?.let {
            Text(it, color = Color(0xFF4CAF50), fontSize = 13.sp, modifier = Modifier.padding(vertical = 4.dp))
        }
        state.errorMessage?.let {
            Text(it, color = MaterialTheme.colorScheme.error, fontSize = 13.sp, modifier = Modifier.padding(vertical = 4.dp))
        }

        Spacer(Modifier.height(6.dp))
        Button(
            onClick = onExport,
            enabled = !state.isExporting,
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp),
            shape = RoundedCornerShape(14.dp)
        ) {
            Text(
                if (state.isExporting) state.exportProgress.ifBlank { "Exporting..." }
                else "Export 9:16 Short (MP4)",
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}

@OptIn(UnstableApi::class)
private fun exportShortVideo(
    context: Context,
    blueprint: EditBlueprint,
    onSuccess: (String) -> Unit,
    onError: (String) -> Unit
) {
    val outputFile = File(context.cacheDir, "quickreel_${System.currentTimeMillis()}.mp4")
    val editedItems = blueprint.segments.mapNotNull { seg ->
        val uri = seg.assignedClipUri ?: return@mapNotNull null
        val mediaItem = MediaItem.Builder()
            .setUri(uri)
            .setClippingConfiguration(
                MediaItem.ClippingConfiguration.Builder()
                    .setStartPositionMs(0L)
                    .setEndPositionMs(seg.durationMs)
                    .build()
            )
            .build()

        val videoEffects = mutableListOf<Effect>(
            Presentation.createForWidthAndHeight(
                1080,
                1920,
                Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP
            )
        )

        if (seg.captionText.isNotBlank()) {
            val captionBitmap = createCaptionBitmap(seg.captionText, 1080, 1920)
            val overlay: TextureOverlay = BitmapOverlay.createStaticBitmapOverlay(captionBitmap)
            videoEffects.add(OverlayEffect(listOf(overlay)))
        }

        EditedMediaItem.Builder(mediaItem)
            .setEffects(Effects(emptyList(), videoEffects))
            .build()
    }

    if (editedItems.isEmpty()) {
        onError("No clips to export.")
        return
    }

    val sequence = EditedMediaItemSequence(editedItems)
    val composition = Composition.Builder(listOf(sequence)).build()

    val transformer = Transformer.Builder(context)
        .addListener(object : Transformer.Listener {
            override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                val savedMsg = saveVideoToGallery(context, outputFile)
                onSuccess(savedMsg)
            }

            override fun onError(
                composition: Composition,
                exportResult: ExportResult,
                exportException: ExportException
            ) {
                onError("Export failed: ${exportException.message ?: "unknown error"}")
            }
        })
        .build()

    transformer.start(composition, outputFile.absolutePath)
}

private fun createCaptionBitmap(text: String, width: Int, height: Int): Bitmap {
    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)

    val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = AndroidColor.WHITE
        textSize = 58f
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }

    val maxTextWidth = (width * 0.82f).toInt()
    val layout = StaticLayout.Builder.obtain(text, 0, text.length, textPaint, maxTextWidth)
        .setAlignment(Layout.Alignment.ALIGN_CENTER)
        .build()

    val left = (width - maxTextWidth) / 2f
    val top = height * 0.72f
    val padX = 28f
    val padY = 20f

    val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = AndroidColor.argb(175, 0, 0, 0)
    }
    val rect = RectF(left - padX, top - padY, left + maxTextWidth + padX, top + layout.height + padY)
    canvas.drawRoundRect(rect, 28f, 28f, bgPaint)

    canvas.save()
    canvas.translate(left, top)
    layout.draw(canvas)
    canvas.restore()
    return bitmap
}

private fun saveVideoToGallery(context: Context, file: File): String {
    return try {
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, file.name)
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/QuickReelAI")
            }
        }
        val resolver = context.contentResolver
        val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
        if (uri != null) {
            resolver.openOutputStream(uri)?.use { out ->
                file.inputStream().use { input -> input.copyTo(out) }
            }
            "Saved to Gallery (Movies/QuickReelAI) ✓"
        } else {
            "Saved to: ${file.absolutePath}"
        }
    } catch (e: Exception) {
        "Exported to cache (${e.message})"
    }
}
