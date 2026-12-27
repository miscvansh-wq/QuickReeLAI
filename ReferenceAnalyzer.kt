package com.quickreelai.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.media.MediaMetadataRetriever
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs

object ReferenceAnalyzer {

    suspend fun analyzeAndBuildBlueprint(
        context: Context,
        referenceUri: Uri,
        userClipUris: List<Uri>,
        language: CaptionLanguage
    ): EditBlueprint = withContext(Dispatchers.IO) {
        val retriever = MediaMetadataRetriever()
        val cutPoints = mutableListOf(0L)
        var totalDurationMs = 15000L

        try {
            retriever.setDataSource(context, referenceUri)
            val durationStr = retriever.extractMetadata(
                MediaMetadataRetriever.METADATA_KEY_DURATION
            )
            totalDurationMs = (durationStr?.toLongOrNull() ?: 15000L)
                .coerceIn(3000L, 60000L)

            // Sample frames every 1 second to detect basic scene changes on-device
            val stepMs = 1000L
            var prevBrightness: Double? = null
            var timeMs = 0L

            while (timeMs < totalDurationMs) {
                val frame = retriever.getFrameAtTime(
                    timeMs * 1000L,
                    MediaMetadataRetriever.OPTION_CLOSEST_SYNC
                )
                if (frame != null) {
                    val brightness = averageBrightness(frame)
                    if (prevBrightness != null && abs(brightness - prevBrightness) > 28.0) {
                        if (timeMs - cutPoints.last() >= 1500L && cutPoints.size < 10) {
                            cutPoints.add(timeMs)
                        }
                    }
                    prevBrightness = brightness
                    frame.recycle()
                }
                timeMs += stepMs
            }
        } catch (_: Exception) {
            // Fall back to even Reel cuts if metadata extraction fails
        } finally {
            try {
                retriever.release()
            } catch (_: Exception) {
            }
        }

        // Guarantee at least 3 engaging cuts for a Short/Reel
        if (cutPoints.size < 3) {
            cutPoints.clear()
            val targetSegments = userClipUris.size.coerceIn(3, 5)
            val segLen = totalDurationMs / targetSegments
            for (i in 0 until targetSegments) {
                cutPoints.add(i * segLen)
            }
        }

        val endPoints = cutPoints.drop(1) + totalDurationMs
        val defaultCaptions = starterCaptions(language, cutPoints.size)

        val segments = cutPoints.indices.map { i ->
            val start = cutPoints[i]
            val end = endPoints[i].coerceAtLeast(start + 800L)
            val clip = userClipUris.getOrNull(i % userClipUris.size)
            EditSegment(
                index = i,
                startMs = start,
                endMs = end,
                assignedClipUri = clip,
                captionText = defaultCaptions.getOrElse(i) { "" }
            )
        }

        EditBlueprint(
            totalDurationMs = totalDurationMs,
            cutCount = segments.size,
            segments = segments
        )
    }

    private fun averageBrightness(bitmap: Bitmap): Double {
        val w = bitmap.width
        val h = bitmap.height
        val stepX = (w / 16).coerceAtLeast(1)
        val stepY = (h / 16).coerceAtLeast(1)
        var sum = 0.0
        var count = 0
        var y = 0
        while (y < h) {
            var x = 0
            while (x < w) {
                val p = bitmap.getPixel(x, y)
                val lum = 0.299 * Color.red(p) + 0.587 * Color.green(p) + 0.114 * Color.blue(p)
                sum += lum
                count++
                x += stepX
            }
            y += stepY
        }
        return if (count > 0) sum / count else 0.0
    }

    private fun starterCaptions(language: CaptionLanguage, count: Int): List<String> {
        val templates = when (language) {
            CaptionLanguage.ENGLISH -> listOf(
                "Wait till the end!",
                "Look at this moment",
                "Here is the result",
                "Follow for more!"
            )
            CaptionLanguage.HINDI -> listOf(
                "आखिर तक ज़रूर देखें!",
                "यह पल देखिए",
                "यहाँ है असली रिज़ल्ट",
                "और वीडियो के लिए फॉलो करें!"
            )
            CaptionLanguage.BOTH -> listOf(
                "आखिर तक देखें | Watch till end!",
                "यह पल देखिए | Best moment",
                "असली रिज़ल्ट | Final result",
                "फॉलो करें | Follow for more!"
            )
        }
        return List(count) { i ->
            when {
                i == 0 -> templates[0]
                i == count - 1 -> templates[3]
                else -> templates[1 + (i % 2)]
            }
        }
    }
}
