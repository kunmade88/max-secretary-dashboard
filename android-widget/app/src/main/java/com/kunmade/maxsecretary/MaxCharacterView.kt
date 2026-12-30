package com.kunmade.maxsecretary

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import kotlin.math.min
import kotlin.math.sin

/**
 * The animated mascot for the app screen: a round sky-blue square ("ㅁ" motif) that
 * breathes (scale animation on the view), blinks via [eyeOpen] and changes its face
 * with [mood] — day / evening study / night sleepy / urgent.
 */
class MaxCharacterView @JvmOverloads constructor(
    ctx: Context,
    attrs: AttributeSet? = null
) : View(ctx, attrs) {

    var eyeOpen: Float = 1f
        set(value) {
            field = value.coerceIn(0f, 1f)
            invalidate()
        }

    var mood: Summary.Mood = Summary.Mood.DAY
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    /** 0..1 loop used to float the "z z" letters when sleepy. */
    var zzPhase: Float = 0f
        set(value) {
            field = value
            if (mood == Summary.Mood.NIGHT) invalidate()
        }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val path = Path()
    private val rect = RectF()

    private var eyeColor = Color.parseColor("#24344D")
    private var blushColor = Color.parseColor("#FFA9C4")

    private data class Palette(val top: Int, val bottom: Int, val shade: Int, val shoe: Int)

    private fun palette(m: Summary.Mood): Palette = when (m) {
        Summary.Mood.DAY -> Palette(0xFFA9D2FF.toInt(), 0xFF6FA9FF.toInt(), 0xFF5E9BF0.toInt(), 0xFF4C86DE.toInt())
        Summary.Mood.EVENING -> Palette(0xFF93BFFF.toInt(), 0xFF5E97F2.toInt(), 0xFF558DE6.toInt(), 0xFF4678CC.toInt())
        Summary.Mood.NIGHT -> Palette(0xFFA7BCE8.toInt(), 0xFF7E98D4.toInt(), 0xFF7B95C7.toInt(), 0xFF6C84B3.toInt())
        Summary.Mood.URGENT -> Palette(0xFFA9D2FF.toInt(), 0xFF6FA9FF.toInt(), 0xFF5E9BF0.toInt(), 0xFF4C86DE.toInt())
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val s = min(width, height).toFloat()
        if (s <= 0f) return
        val dx = (width - s) / 2f
        val dy = (height - s) / 2f
        fun x(f: Float) = dx + f * s
        fun y(f: Float) = dy + f * s
        val pal = palette(mood)

        // feet
        paint.style = Paint.Style.FILL
        paint.color = pal.shoe
        paint.alpha = 255
        canvas.drawRoundRect(RectF(x(0.25f), y(0.82f), x(0.43f), y(0.91f)), 0.045f * s, 0.045f * s, paint)
        canvas.drawRoundRect(RectF(x(0.57f), y(0.82f), x(0.75f), y(0.91f)), 0.045f * s, 0.045f * s, paint)

        // arms
        paint.color = pal.shade
        canvas.drawCircle(x(0.135f), y(0.58f), 0.07f * s, paint)
        canvas.drawCircle(x(0.865f), y(0.58f), 0.07f * s, paint)

        // body (rounded square)
        paint.shader = LinearGradient(x(0f), y(0.14f), x(0f), y(0.84f), pal.top, pal.bottom, Shader.TileMode.CLAMP)
        canvas.drawRoundRect(RectF(x(0.18f), y(0.14f), x(0.82f), y(0.84f)), 0.18f * s, 0.18f * s, paint)
        paint.shader = null

        // shine
        paint.color = Color.WHITE
        paint.alpha = 90
        rect.set(x(0.265f), y(0.215f), x(0.395f), y(0.285f))
        canvas.drawOval(rect, paint)
        paint.alpha = 255

        // blush
        paint.color = blushColor
        paint.alpha = if (mood == Summary.Mood.NIGHT) 110 else 165
        canvas.drawCircle(x(0.275f), y(0.605f), 0.052f * s, paint)
        canvas.drawCircle(x(0.725f), y(0.605f), 0.052f * s, paint)
        paint.alpha = 255

        // eyes
        val open = eyeOpen * when (mood) {
            Summary.Mood.NIGHT -> 0.5f
            Summary.Mood.URGENT -> 1f
            else -> 1f
        }
        val eyeScale = if (mood == Summary.Mood.URGENT) 1.12f else 1f
        val lookDown = if (mood == Summary.Mood.EVENING) 0.018f else 0f
        for (cx in floatArrayOf(0.385f, 0.615f)) {
            val cy = 0.47f + lookDown
            if (open < 0.16f) {
                stroke.color = eyeColor
                stroke.strokeWidth = 0.028f * s
                path.reset()
                path.moveTo(x(cx - 0.05f), y(cy))
                path.quadTo(x(cx), y(cy + 0.042f), x(cx + 0.05f), y(cy))
                canvas.drawPath(path, stroke)
            } else {
                val halfH = 0.066f * s * open * eyeScale
                val halfW = 0.048f * s * eyeScale
                paint.color = eyeColor
                rect.set(x(cx) - halfW, y(cy) - halfH, x(cx) + halfW, y(cy) + halfH)
                canvas.drawRoundRect(rect, 0.04f * s, 0.04f * s, paint)
                if (open > 0.5f) {
                    paint.color = Color.WHITE
                    canvas.drawCircle(x(cx) + 0.02f * s, y(cy) - 0.025f * s, 0.017f * s, paint)
                }
            }
        }

        // face extras per mood
        when (mood) {
            Summary.Mood.DAY -> {
                stroke.color = eyeColor
                stroke.strokeWidth = 0.03f * s
                path.reset()
                path.moveTo(x(0.43f), y(0.635f))
                path.quadTo(x(0.50f), y(0.70f), x(0.57f), y(0.635f))
                canvas.drawPath(path, stroke)
            }
            Summary.Mood.EVENING -> drawEvening(canvas, x = { x(it) }, y = { y(it) }, s = s)
            Summary.Mood.NIGHT -> drawNight(canvas, x = { x(it) }, y = { y(it) }, s = s)
            Summary.Mood.URGENT -> drawUrgent(canvas, x = { x(it) }, y = { y(it) }, s = s)
        }
    }

    private fun drawEvening(canvas: Canvas, x: (Float) -> Float, y: (Float) -> Float, s: Float) {
        // little "o" mouth
        paint.style = Paint.Style.FILL
        paint.color = eyeColor
        canvas.drawCircle(x(0.50f), y(0.60f), 0.028f * s, paint)
        // study book held in front
        paint.color = Color.parseColor("#FFC94D")
        canvas.drawRoundRect(RectF(x(0.34f), y(0.68f), x(0.66f), y(0.85f)), 0.04f * s, 0.04f * s, paint)
        paint.color = Color.parseColor("#E0A93A")
        canvas.drawRoundRect(RectF(x(0.485f), y(0.68f), x(0.515f), y(0.85f)), 0.012f * s, 0.012f * s, paint)
        paint.color = Color.parseColor("#FFF4D6")
        canvas.drawRoundRect(RectF(x(0.375f), y(0.71f), x(0.455f), y(0.735f)), 0.012f * s, 0.012f * s, paint)
        canvas.drawRoundRect(RectF(x(0.545f), y(0.71f), x(0.625f), y(0.735f)), 0.012f * s, 0.012f * s, paint)
        // hands
        paint.color = Color.parseColor("#558DE6")
        canvas.drawCircle(x(0.34f), y(0.765f), 0.045f * s, paint)
        canvas.drawCircle(x(0.66f), y(0.765f), 0.045f * s, paint)
    }

    private fun drawNight(canvas: Canvas, x: (Float) -> Float, y: (Float) -> Float, s: Float) {
        stroke.color = eyeColor
        stroke.strokeWidth = 0.026f * s
        path.reset()
        path.moveTo(x(0.46f), y(0.65f))
        path.lineTo(x(0.54f), y(0.65f))
        canvas.drawPath(path, stroke)

        // floating z z
        val zColor = Color.parseColor("#A9C2F2")
        val wave = sin(zzPhase * Math.PI.toFloat() * 2f)
        stroke.color = zColor
        stroke.strokeWidth = 0.03f * s
        stroke.alpha = (150 + 80 * (0.5f + 0.5f * wave)).toInt().coerceIn(0, 255)
        drawZ(canvas, x(0.70f), y(0.035f - 0.02f * wave), 0.12f * s)
        stroke.strokeWidth = 0.026f * s
        stroke.alpha = (150 - 80 * wave).toInt().coerceIn(60, 255)
        drawZ(canvas, x(0.045f), y(0.085f + 0.02f * wave), 0.085f * s)
        stroke.alpha = 255
    }

    private fun drawZ(canvas: Canvas, left: Float, top: Float, size: Float) {
        path.reset()
        path.moveTo(left, top)
        path.lineTo(left + size, top)
        path.lineTo(left, top + size)
        path.lineTo(left + size, top + size)
        canvas.drawPath(path, stroke)
    }

    private fun drawUrgent(canvas: Canvas, x: (Float) -> Float, y: (Float) -> Float, s: Float) {
        // worried brows
        stroke.color = eyeColor
        stroke.strokeWidth = 0.03f * s
        path.reset()
        path.moveTo(x(0.32f), y(0.37f))
        path.quadTo(x(0.38f), y(0.325f), x(0.45f), y(0.36f))
        canvas.drawPath(path, stroke)
        path.reset()
        path.moveTo(x(0.68f), y(0.37f))
        path.quadTo(x(0.62f), y(0.325f), x(0.55f), y(0.36f))
        canvas.drawPath(path, stroke)

        // open mouth + tongue
        paint.style = Paint.Style.FILL
        paint.color = eyeColor
        canvas.drawOval(RectF(x(0.448f), y(0.60f), x(0.552f), y(0.72f)), paint)
        paint.color = Color.parseColor("#FF8FA3")
        canvas.drawOval(RectF(x(0.47f), y(0.668f), x(0.53f), y(0.716f)), paint)

        // sweat drop
        paint.color = Color.parseColor("#A9DCFF")
        canvas.drawCircle(x(0.12f), y(0.30f), 0.042f * s, paint)
        path.reset()
        path.moveTo(x(0.12f), y(0.19f))
        path.lineTo(x(0.155f), y(0.28f))
        path.lineTo(x(0.085f), y(0.28f))
        path.close()
        canvas.drawPath(path, paint)

        // exclamation mark
        paint.color = Color.parseColor("#FF7A59")
        canvas.drawRoundRect(RectF(x(0.84f), y(0.055f), x(0.90f), y(0.20f)), 0.03f * s, 0.03f * s, paint)
        canvas.drawCircle(x(0.87f), y(0.27f), 0.033f * s, paint)
    }
}
