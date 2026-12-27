package com.quickreelai.app

import android.net.Uri

enum class CaptionLanguage(val label: String) {
    ENGLISH("English"),
    HINDI("हिंदी"),
    BOTH("Hindi + EN")
}

data class EditSegment(
    val index: Int,
    val startMs: Long,
    val endMs: Long,
    val assignedClipUri: Uri? = null,
    val captionText: String = ""
) {
    val durationMs: Long get() = (endMs - startMs).coerceAtLeast(800L)
}

data class EditBlueprint(
    val totalDurationMs: Long,
    val cutCount: Int,
    val segments: List<EditSegment>
)

data class EditorUiState(
    val referenceVideoUri: Uri? = null,
    val userClipUris: List<Uri> = emptyList(),
    val captionLanguage: CaptionLanguage = CaptionLanguage.BOTH,
    val blueprint: EditBlueprint? = null,
    val isAnalyzing: Boolean = false,
    val isExporting: Boolean = false,
    val exportProgress: String = "",
    val exportedMessage: String? = null,
    val errorMessage: String? = null
)
