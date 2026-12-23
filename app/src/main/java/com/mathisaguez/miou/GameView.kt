package com.mathisaguez.miou

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import kotlin.math.abs
import kotlin.math.sin

class GameView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {
    private val preferences = context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
    private val engine = GameEngine(initialBestMeters = preferences.getInt(KEY_BEST_METERS, 0))
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private val regularTypeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
    private val boldTypeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.LEFT
    }

    private var logicalHeight = DEFAULT_LOGICAL_HEIGHT
    private var lastFrameNanos = 0L
    private var animationSeconds = 0f
    private var paused = false
    private var previousState = engine.state
    private var gameOverShownAt = 0L
    private var touchStartX = 0f
    private var touchStartY = 0f
    private var trackingTouch = false
    private var duckGesture = false

    init {
        isFocusable = true
        isClickable = true
        setBackgroundColor(SKY)
    }

    override fun onSizeChanged(width: Int, height: Int, oldWidth: Int, oldHeight: Int) {
        super.onSizeChanged(width, height, oldWidth, oldHeight)
        val scale = width.toFloat() / LOGICAL_WIDTH
        if (scale <= 0f) return
        logicalHeight = (height.toFloat() / scale).coerceAtLeast(MIN_LOGICAL_HEIGHT)
        engine.configure(LOGICAL_WIDTH, logicalHeight)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        paused = false
        lastFrameNanos = 0L
    }

    override fun onDetachedFromWindow() {
        lastFrameNanos = 0L
        super.onDetachedFromWindow()
    }

    fun pauseGame() {
        paused = true
        engine.setDucking(false)
        lastFrameNanos = 0L
    }

    fun resumeGame() {
        paused = false
        lastFrameNanos = 0L
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val now = System.nanoTime()
        if (lastFrameNanos == 0L) lastFrameNanos = now
        val deltaSeconds = ((now - lastFrameNanos) / 1_000_000_000f).coerceIn(0f, MAX_FRAME_DELTA)
        lastFrameNanos = now

        if (!paused) {
            if (engine.state == GameEngine.State.RUNNING) {
                engine.update(deltaSeconds)
                animationSeconds += deltaSeconds
            }
            if (engine.state == GameEngine.State.GAME_OVER && previousState != GameEngine.State.GAME_OVER) {
                gameOverShownAt = now
                preferences.edit().putInt(KEY_BEST_METERS, engine.bestMeters).apply()
            }
        }
        previousState = engine.state

        canvas.drawColor(SKY)
        val scale = width.toFloat() / LOGICAL_WIDTH
        canvas.save()
        canvas.scale(scale, scale)
        drawGame(canvas)
        canvas.restore()

        if (!paused && engine.state == GameEngine.State.RUNNING) postInvalidateOnAnimation()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                touchStartX = event.x
                touchStartY = event.y
                trackingTouch = true
                duckGesture = false
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (trackingTouch && engine.state == GameEngine.State.RUNNING) {
                    val deltaX = event.x - touchStartX
                    val deltaY = event.y - touchStartY
                    if (deltaY > touchSlop * 2 && deltaY > abs(deltaX)) {
                        duckGesture = true
                        engine.setDucking(true)
                    }
                }
            }
            MotionEvent.ACTION_UP -> {
                if (!trackingTouch) return true
                trackingTouch = false
                val deltaX = event.x - touchStartX
                val deltaY = event.y - touchStartY
                if (duckGesture) {
                    engine.setDucking(false)
                    duckGesture = false
                } else if (abs(deltaX) <= touchSlop * 3 && abs(deltaY) <= touchSlop * 3) {
                    handleTap()
                }
                performClick()
            }
            MotionEvent.ACTION_CANCEL -> {
                trackingTouch = false
                if (duckGesture) engine.setDucking(false)
                duckGesture = false
            }
        }
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    private fun handleTap() {
        when (engine.state) {
            GameEngine.State.READY -> {
                engine.start()
                animationSeconds = 0f
            }
            GameEngine.State.RUNNING -> engine.jump()
            GameEngine.State.GAME_OVER -> {
                if (System.nanoTime() - gameOverShownAt >= RESTART_DELAY_NANOS) {
                    engine.start()
                    animationSeconds = 0f
                }
            }
        }
        lastFrameNanos = 0L
        invalidate()
    }

    private fun drawGame(canvas: Canvas) {
        drawBackground(canvas)
        drawGround(canvas)
        drawObstacles(canvas)
        drawCat(canvas)
        drawCounters(canvas)
        when (engine.state) {
            GameEngine.State.READY -> drawStartScreen(canvas)
            GameEngine.State.RUNNING -> Unit
            GameEngine.State.GAME_OVER -> drawGameOverScreen(canvas)
        }
    }

    private fun drawBackground(canvas: Canvas) {
        fillPaint.color = SUN
        canvas.drawCircle(306f, 112f, 34f, fillPaint)
        val cloudShift = (engine.distanceMeters * 0.8f) % (LOGICAL_WIDTH + 120f)
        drawCloud(canvas, 42f - cloudShift, 116f, 1f)
        drawCloud(canvas, 202f - cloudShift, 154f, 0.72f)
        drawCloud(canvas, 410f - cloudShift, 102f, 0.9f)
        drawCloud(canvas, 570f - cloudShift, 154f, 0.72f)
    }

    private fun drawCloud(canvas: Canvas, x: Float, y: Float, scale: Float) {
        fillPaint.color = CLOUD
        canvas.drawCircle(x, y, 18f * scale, fillPaint)
        canvas.drawCircle(x + 22f * scale, y - 8f * scale, 24f * scale, fillPaint)
        canvas.drawCircle(x + 48f * scale, y, 17f * scale, fillPaint)
        canvas.drawRoundRect(
            x - 14f * scale,
            y,
            x + 62f * scale,
            y + 18f * scale,
            9f * scale,
            9f * scale,
            fillPaint,
        )
    }

    private fun drawGround(canvas: Canvas) {
        fillPaint.color = SAND
        canvas.drawRect(0f, engine.groundY, LOGICAL_WIDTH, logicalHeight, fillPaint)
        strokePaint.color = GROUND_LINE
        strokePaint.strokeWidth = 3f
        canvas.drawLine(0f, engine.groundY, LOGICAL_WIDTH, engine.groundY, strokePaint)
        strokePaint.color = GROUND_DASH
        strokePaint.strokeWidth = 3f
        val offset = (engine.distanceMeters * 3f) % 42f
        var x = -offset
        while (x < LOGICAL_WIDTH) {
            canvas.drawLine(x, engine.groundY + 22f, x + 15f, engine.groundY + 22f, strokePaint)
            x += 42f
        }
    }

    private fun drawObstacles(canvas: Canvas) {
        engine.obstacles.forEach { obstacle ->
            when (obstacle.type) {
                GameEngine.ObstacleType.BUSH -> drawBush(canvas, obstacle)
                GameEngine.ObstacleType.PIGEON_LOW, GameEngine.ObstacleType.PIGEON_HIGH -> drawPigeon(canvas, obstacle)
            }
        }
    }

    private fun drawBush(canvas: Canvas, obstacle: GameEngine.Obstacle) {
        val left = obstacle.x
        val right = obstacle.x + obstacle.width
        val bottom = engine.groundY
        val top = bottom - obstacle.height
        fillPaint.color = BUSH_DARK
        canvas.drawRoundRect(left, top + obstacle.height * 0.35f, right, bottom, 8f, 8f, fillPaint)
        fillPaint.color = BUSH
        canvas.drawCircle(left + obstacle.width * 0.27f, top + obstacle.height * 0.43f, obstacle.width * 0.34f, fillPaint)
        canvas.drawCircle(left + obstacle.width * 0.62f, top + obstacle.height * 0.30f, obstacle.width * 0.38f, fillPaint)
        canvas.drawCircle(left + obstacle.width * 0.82f, top + obstacle.height * 0.52f, obstacle.width * 0.28f, fillPaint)
        fillPaint.color = BUSH_LIGHT
        canvas.drawCircle(left + obstacle.width * 0.42f, top + obstacle.height * 0.25f, obstacle.width * 0.13f, fillPaint)
    }

    private fun drawPigeon(canvas: Canvas, obstacle: GameEngine.Obstacle) {
        val left = obstacle.x
        val right = left + obstacle.width
        val bottom = engine.groundY - obstacle.bottomOffset
        val top = bottom - obstacle.height
        val flap = sin(animationSeconds * 14f + obstacle.x * 0.05f) * 7f

        fillPaint.color = PIGEON_DARK
        val tail = Path().apply {
            moveTo(right - 7f, top + 15f)
            lineTo(right + 10f, top + 7f)
            lineTo(right + 7f, top + 25f)
            close()
        }
        canvas.drawPath(tail, fillPaint)

        fillPaint.color = PIGEON
        canvas.drawOval(left + 7f, top + 9f, right - 3f, bottom - 3f, fillPaint)
        canvas.drawCircle(left + 13f, top + 12f, 9f, fillPaint)

        fillPaint.color = PIGEON_WING
        val wing = Path().apply {
            moveTo(left + 21f, top + 17f)
            quadTo(left + 31f, top + 2f + flap, left + 40f, top + 8f + flap)
            lineTo(left + 34f, top + 28f)
            quadTo(left + 27f, top + 25f, left + 21f, top + 17f)
            close()
        }
        canvas.drawPath(wing, fillPaint)

        fillPaint.color = BEAK
        val beak = Path().apply {
            moveTo(left + 6f, top + 10f)
            lineTo(left - 5f, top + 14f)
            lineTo(left + 7f, top + 17f)
            close()
        }
        canvas.drawPath(beak, fillPaint)
        fillPaint.color = EYE_DARK
        canvas.drawCircle(left + 10f, top + 9f, 1.8f, fillPaint)
    }

    private fun drawCat(canvas: Canvas) {
        val ducking = engine.ducking && engine.isOnGround
        canvas.save()
        canvas.translate(CAT_X, engine.groundY - engine.jumpOffset)
        if (ducking) canvas.scale(1.12f, 0.48f)
        drawCatShape(canvas)
        canvas.restore()
    }

    private fun drawCatShape(canvas: Canvas) {
        val legSwing = if (engine.isOnGround && engine.state == GameEngine.State.RUNNING) {
            sin(animationSeconds * 18f) * 4f
        } else {
            0f
        }

        strokePaint.color = ORANGE_DARK
        strokePaint.strokeWidth = 7f
        val tail = Path().apply {
            moveTo(10f, -16f)
            quadTo(-10f, -18f, -10f, -35f)
            quadTo(-10f, -47f, 4f, -43f)
        }
        canvas.drawPath(tail, strokePaint)

        strokePaint.color = ORANGE_DARK
        strokePaint.strokeWidth = 6f
        canvas.drawLine(17f, -13f, 14f + legSwing, -2f, strokePaint)
        canvas.drawLine(42f, -13f, 46f - legSwing, -2f, strokePaint)

        fillPaint.color = ORANGE
        canvas.drawOval(7f, -33f, 53f, -6f, fillPaint)

        val leftEar = Path().apply {
            moveTo(27f, -39f)
            lineTo(25f, -51f)
            lineTo(41f, -44f)
            close()
        }
        val rightEar = Path().apply {
            moveTo(42f, -44f)
            lineTo(58f, -51f)
            lineTo(56f, -37f)
            close()
        }
        canvas.drawPath(leftEar, fillPaint)
        canvas.drawPath(rightEar, fillPaint)
        fillPaint.color = PINK
        canvas.drawCircle(30f, -44f, 3f, fillPaint)
        canvas.drawCircle(53f, -44f, 3f, fillPaint)

        fillPaint.color = ORANGE
        canvas.drawCircle(41f, -31f, 16f, fillPaint)
        fillPaint.color = CREAM
        canvas.drawOval(18f, -20f, 45f, -7f, fillPaint)

        strokePaint.color = ORANGE_DARK
        strokePaint.strokeWidth = 3f
        canvas.drawLine(17f, -28f, 21f, -20f, strokePaint)
        canvas.drawLine(26f, -30f, 29f, -21f, strokePaint)
        canvas.drawLine(35f, -45f, 37f, -39f, strokePaint)
        canvas.drawLine(44f, -46f, 44f, -39f, strokePaint)

        fillPaint.color = EYE_GREEN
        canvas.drawCircle(35f, -34f, 3.2f, fillPaint)
        canvas.drawCircle(48f, -34f, 3.2f, fillPaint)
        fillPaint.color = EYE_DARK
        canvas.drawCircle(35f, -34f, 1.4f, fillPaint)
        canvas.drawCircle(48f, -34f, 1.4f, fillPaint)

        fillPaint.color = PINK
        val nose = Path().apply {
            moveTo(39f, -27f)
            lineTo(43f, -27f)
            lineTo(41f, -24f)
            close()
        }
        canvas.drawPath(nose, fillPaint)
        strokePaint.color = WHISKER
        strokePaint.strokeWidth = 1.2f
        canvas.drawLine(38f, -25f, 25f, -28f, strokePaint)
        canvas.drawLine(38f, -23f, 25f, -21f, strokePaint)
        canvas.drawLine(44f, -25f, 57f, -28f, strokePaint)
        canvas.drawLine(44f, -23f, 57f, -21f, strokePaint)
    }

    private fun drawCounters(canvas: Canvas) {
        fillPaint.color = COUNTER_BACKGROUND
        canvas.drawRoundRect(14f, 14f, 174f, 72f, 14f, 14f, fillPaint)
        canvas.drawRoundRect(186f, 14f, 346f, 72f, 14f, 14f, fillPaint)
        drawText(
            canvas,
            context.getString(R.string.distance_label),
            27f,
            35f,
            11f,
            TEXT_MUTED,
            bold = true,
        )
        drawText(
            canvas,
            context.getString(R.string.record_label),
            199f,
            35f,
            11f,
            TEXT_MUTED,
            bold = true,
        )
        drawText(
            canvas,
            context.getString(R.string.distance_value, engine.currentMeters),
            27f,
            61f,
            23f,
            TEXT_DARK,
            bold = true,
        )
        drawText(
            canvas,
            context.getString(R.string.distance_value, engine.displayedBestMeters),
            199f,
            61f,
            23f,
            TEXT_DARK,
            bold = true,
        )
    }

    private fun drawStartScreen(canvas: Canvas) {
        val titleY = engine.height * 0.25f
        drawTextCentered(canvas, context.getString(R.string.start_title), titleY, 30f, ORANGE_DARK, bold = true)
        drawTextCentered(
            canvas,
            context.getString(R.string.start_subtitle),
            titleY + 30f,
            13f,
            TEXT_MUTED,
        )
        drawTextCentered(canvas, context.getString(R.string.jump_hint), titleY + 75f, 16f, TEXT_DARK, bold = true)
        drawTextCentered(canvas, context.getString(R.string.duck_hint), titleY + 101f, 13f, TEXT_MUTED)
        drawButton(canvas, context.getString(R.string.play_button), titleY + 137f)
    }

    private fun drawGameOverScreen(canvas: Canvas) {
        fillPaint.color = OVERLAY
        canvas.drawRect(0f, 0f, LOGICAL_WIDTH, logicalHeight, fillPaint)
        val panelTop = engine.height * 0.22f
        val panelBottom = engine.height * 0.75f
        fillPaint.color = COUNTER_BACKGROUND
        canvas.drawRoundRect(32f, panelTop, 328f, panelBottom, 22f, 22f, fillPaint)
        drawTextCentered(
            canvas,
            context.getString(R.string.game_over_title),
            panelTop + 48f,
            23f,
            ORANGE_DARK,
            bold = true,
        )
        drawTextCentered(
            canvas,
            context.getString(R.string.final_score, engine.currentMeters),
            panelTop + 91f,
            18f,
            TEXT_DARK,
            bold = true,
        )
        drawTextCentered(
            canvas,
            context.getString(R.string.final_record, engine.bestMeters),
            panelTop + 121f,
            15f,
            TEXT_MUTED,
        )
        if (engine.isNewRecord) {
            drawTextCentered(canvas, context.getString(R.string.new_record), panelTop + 151f, 16f, ORANGE_DARK, bold = true)
        }
        drawButton(canvas, context.getString(R.string.replay_button), panelTop + 177f)
    }

    private fun drawButton(canvas: Canvas, label: String, top: Float) {
        fillPaint.color = ORANGE
        canvas.drawRoundRect(105f, top, 255f, top + 48f, 24f, 24f, fillPaint)
        drawTextCentered(canvas, label, top + 31f, 16f, Color.WHITE, bold = true)
    }

    private fun drawTextCentered(
        canvas: Canvas,
        text: String,
        y: Float,
        size: Float,
        color: Int,
        bold: Boolean = false,
    ) {
        drawText(canvas, text, LOGICAL_WIDTH / 2f, y, size, color, bold, Paint.Align.CENTER)
    }

    private fun drawText(
        canvas: Canvas,
        text: String,
        x: Float,
        y: Float,
        size: Float,
        color: Int,
        bold: Boolean = false,
        align: Paint.Align = Paint.Align.LEFT,
    ) {
        textPaint.textSize = size
        textPaint.typeface = if (bold) boldTypeface else regularTypeface
        textPaint.color = color
        textPaint.textAlign = align
        canvas.drawText(text, x, y, textPaint)
    }

    private companion object {
        const val PREFERENCES_NAME = "miou_runner_preferences"
        const val KEY_BEST_METERS = "best_meters"
        const val LOGICAL_WIDTH = 360f
        const val DEFAULT_LOGICAL_HEIGHT = 640f
        const val MIN_LOGICAL_HEIGHT = 240f
        const val MAX_FRAME_DELTA = 0.032f
        const val RESTART_DELAY_NANOS = 700_000_000L
        const val CAT_X = 42f

        val SKY = Color.rgb(255, 243, 214)
        val SUN = Color.rgb(255, 214, 112)
        val CLOUD = Color.rgb(255, 252, 241)
        val SAND = Color.rgb(233, 196, 106)
        val GROUND_LINE = Color.rgb(138, 90, 68)
        val GROUND_DASH = Color.rgb(190, 145, 75)
        val BUSH = Color.rgb(76, 175, 80)
        val BUSH_DARK = Color.rgb(46, 125, 50)
        val BUSH_LIGHT = Color.rgb(129, 199, 132)
        val PIGEON = Color.rgb(176, 190, 197)
        val PIGEON_DARK = Color.rgb(96, 125, 139)
        val PIGEON_WING = Color.rgb(120, 144, 156)
        val BEAK = Color.rgb(239, 108, 64)
        val ORANGE = Color.rgb(232, 117, 42)
        val ORANGE_DARK = Color.rgb(180, 75, 35)
        val CREAM = Color.rgb(255, 216, 168)
        val PINK = Color.rgb(244, 143, 177)
        val EYE_GREEN = Color.rgb(117, 183, 92)
        val EYE_DARK = Color.rgb(66, 45, 45)
        val WHISKER = Color.rgb(110, 75, 55)
        val COUNTER_BACKGROUND = Color.argb(225, 255, 255, 255)
        val OVERLAY = Color.argb(185, 255, 243, 214)
        val TEXT_DARK = Color.rgb(67, 55, 48)
        val TEXT_MUTED = Color.rgb(125, 105, 88)

    }
}
