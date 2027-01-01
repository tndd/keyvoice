package com.keyvoice.ime.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/**
 * KeyVoice 共通のカスタムベクターアイコン。
 * アプリアイコンの丸みのあるカプセル造形に合わせ、丸端ピル型の縦棒波形を採用する。
 */
object KeyVoiceIcons {
    val Undo by lazy { turnArrow(redo = false) }
    val Redo by lazy { turnArrow(redo = true) }

    private fun turnArrow(redo: Boolean) = ImageVector.Builder(
        name = if (redo) "KeyVoice.Redo" else "KeyVoice.Undo",
        defaultWidth = 24.dp, defaultHeight = 24.dp,
        viewportWidth = 24f, viewportHeight = 24f, autoMirror = true,
    ).apply {
        path(fill = SolidColor(Color.Black)) {
            fun x(value: Float) = if (redo) 24f - value else value
            moveTo(x(1f), 6f)
            lineTo(x(6.5f), 2f)
            lineTo(x(6.5f), 4.8f)
            lineTo(x(14f), 4.8f)
            curveTo(x(25.5f), 4.8f, x(25.5f), 22f, x(14f), 22f)
            lineTo(x(11f), 22f)
            lineTo(x(11f), 19.6f)
            lineTo(x(14f), 19.6f)
            curveTo(x(22.3f), 19.6f, x(22.3f), 7.2f, x(14f), 7.2f)
            lineTo(x(6.5f), 7.2f)
            lineTo(x(6.5f), 10f)
            close()
        }
    }.build()

    /**
     * AI 音声入力のメインアイコン（4本の丸端縦棒波形 ＋ 右上の AI スパークル）。
     * キーボード上の音声入力キー・録音オーブ・設定・ASR カテゴリ等で共通利用する。
     */
    val VoiceWave: ImageVector by lazy {
        ImageVector.Builder(
            name = "KeyVoice.VoiceWave",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(fill = SolidColor(Color.Black)) {
                verticalPill(centerX = 4.5f, topCenterY = 9.8f, bottomCenterY = 14.2f, radius = 1.15f)
                verticalPill(centerX = 8.5f, topCenterY = 5.2f, bottomCenterY = 18.8f, radius = 1.15f)
                verticalPill(centerX = 12.5f, topCenterY = 7.8f, bottomCenterY = 16.2f, radius = 1.15f)
                verticalPill(centerX = 16.5f, topCenterY = 10.7f, bottomCenterY = 13.3f, radius = 1.15f)

                // 右上の 4 芒星（AI スパークル）
                moveTo(18.6f, 2.5f)
                curveTo(18.8f, 4.6f, 19.9f, 5.7f, 22.0f, 5.9f)
                curveTo(19.9f, 6.1f, 18.8f, 7.2f, 18.6f, 9.3f)
                curveTo(18.4f, 7.2f, 17.3f, 6.1f, 15.2f, 5.9f)
                curveTo(17.3f, 5.7f, 18.4f, 4.6f, 18.6f, 2.5f)
                close()
            }
        }.build()
    }

    /**
     * 星なしの対称 5 本波形アイコン。
     * VAD などの音声補助カテゴリのように、AI 音声入力（VoiceWave）と視覚的に区別したい場面で使用する。
     */
    val VoiceWaveSimple: ImageVector by lazy {
        ImageVector.Builder(
            name = "KeyVoice.VoiceWaveSimple",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(fill = SolidColor(Color.Black)) {
                verticalPill(centerX = 4.0f, topCenterY = 10.0f, bottomCenterY = 14.0f, radius = 1.1f)
                verticalPill(centerX = 8.0f, topCenterY = 6.5f, bottomCenterY = 17.5f, radius = 1.1f)
                verticalPill(centerX = 12.0f, topCenterY = 3.8f, bottomCenterY = 20.2f, radius = 1.1f)
                verticalPill(centerX = 16.0f, topCenterY = 6.5f, bottomCenterY = 17.5f, radius = 1.1f)
                verticalPill(centerX = 20.0f, topCenterY = 10.0f, bottomCenterY = 14.0f, radius = 1.1f)
            }
        }.build()
    }

    private fun PathBuilder.verticalPill(
        centerX: Float,
        topCenterY: Float,
        bottomCenterY: Float,
        radius: Float,
    ) {
        val diameter = radius * 2f
        moveTo(centerX - radius, topCenterY)
        arcToRelative(
            a = radius,
            b = radius,
            theta = 0f,
            isMoreThanHalf = false,
            isPositiveArc = true,
            dx1 = diameter,
            dy1 = 0f,
        )
        lineTo(centerX + radius, bottomCenterY)
        arcToRelative(
            a = radius,
            b = radius,
            theta = 0f,
            isMoreThanHalf = false,
            isPositiveArc = true,
            dx1 = -diameter,
            dy1 = 0f,
        )
        close()
    }
}
