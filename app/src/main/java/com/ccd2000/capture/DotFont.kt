package com.ccd2000.capture

import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import com.ccd2000.data.TimeStampConfig
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 5x7 点阵字体,模拟早期 CCD 相机液晶屏时间戳 */
object DotFont {

    private val GLYPHS: Map<Char, List<String>> = mapOf(
        '0' to g("01110", "10001", "10011", "10101", "11001", "10001", "01110"),
        '1' to g("00100", "01100", "00100", "00100", "00100", "00100", "01110"),
        '2' to g("01110", "10001", "00001", "00110", "01000", "10000", "11111"),
        '3' to g("01110", "10001", "00001", "00110", "00001", "10001", "01110"),
        '4' to g("00010", "00110", "01010", "10010", "11111", "00010", "00010"),
        '5' to g("11111", "10000", "11110", "00001", "00001", "10001", "01110"),
        '6' to g("00110", "01000", "10000", "11110", "10001", "10001", "01110"),
        '7' to g("11111", "00001", "00010", "00100", "01000", "01000", "01000"),
        '8' to g("01110", "10001", "10001", "01110", "10001", "10001", "01110"),
        '9' to g("01110", "10001", "10001", "01111", "00001", "00010", "01100"),
        '.' to g("00000", "00000", "00000", "00000", "00000", "00110", "00110"),
        ':' to g("00000", "00110", "00110", "00000", "00110", "00110", "00000"),
        '/' to g("00001", "00010", "00010", "00100", "01000", "01000", "10000"),
        '-' to g("00000", "00000", "00000", "01110", "00000", "00000", "00000"),
        ' ' to g("00000", "00000", "00000", "00000", "00000", "00000", "00000"),
    )

    private fun g(vararg rows: String) = rows.toList()

    fun formatText(config: TimeStampConfig, date: Date = Date()): String =
        SimpleDateFormat(config.format, Locale.US).format(date)

    /**
     * 在右下角绘制点阵文字。pitch = 点间距(px), right/bottom = 文字区域右下角锚点。
     */
    fun draw(canvas: Canvas, text: String, colorHex: String, right: Float, bottom: Float, pitch: Float) {
        val color = Color.parseColor(colorHex)
        val charAdvance = pitch * 6
        val totalWidth = charAdvance * text.length - pitch
        val startX = right - totalWidth
        val top = bottom - pitch * 7
        val radius = pitch * 0.32f

        val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            alpha = 160
            maskFilter = BlurMaskFilter(pitch * 0.8f, BlurMaskFilter.Blur.NORMAL)
        }
        val solid = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }

        for (pass in listOf(glow, solid)) {
            text.forEachIndexed { i, ch ->
                val glyph = GLYPHS[ch] ?: return@forEachIndexed
                for (row in 0 until 7) {
                    for (col in 0 until 5) {
                        if (glyph[row][col] == '1') {
                            canvas.drawCircle(
                                startX + i * charAdvance + col * pitch,
                                top + row * pitch,
                                radius,
                                pass,
                            )
                        }
                    }
                }
            }
        }
    }

    /** 在照片上合成时间戳(就地绘制,返回可变副本) */
    fun stampOn(src: Bitmap, config: TimeStampConfig): Bitmap {
        if (!config.enabled) return src
        val out = if (src.isMutable) src else src.copy(Bitmap.Config.ARGB_8888, true)
        val canvas = Canvas(out)
        val pitch = out.width * 0.0085f
        draw(
            canvas = canvas,
            text = formatText(config),
            colorHex = config.colorHex,
            right = out.width * 0.955f,
            bottom = out.height * 0.955f,
            pitch = pitch,
        )
        return out
    }
}
