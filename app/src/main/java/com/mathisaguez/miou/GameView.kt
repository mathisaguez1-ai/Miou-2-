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
        val right = left + obstacle.width
        val bottom = engine.groundY
        val top = bottom - obstacle.height
        val width = obstacle.width
        val height = obstacle.height

        fillPaint.color = BUSH_DARK
        canvas.drawRect(left + width * 0.12f, top + height * 0.42f, right - width * 0.12f, bottom, fillPaint)
        canvas.drawRect(left + width * 0.25f, top + height * 0.22f, right - width * 0.25f, bottom - height * 0.08f, fillPaint)
        fillPaint.color = BUSH
        canvas.drawRect(left + width * 0.18f, top + height * 0.42f, right - width * 0.18f, bottom - height * 0.12f, fillPaint)
        canvas.drawRect(left + width * 0.34f, top + height * 0.12f, right - width * 0.34f, top + height * 0.48f, fillPaint)
        canvas.drawRect(left, top + height * 0.55f, left + width * 0.30f, bottom - height * 0.12f, fillPaint)
        canvas.drawRect(right - width * 0.30f, top + height * 0.50f, right, bottom - height * 0.12f, fillPaint)
        fillPaint.color = BUSH_LIGHT
        canvas.drawRect(left + width * 0.36f, top + height * 0.18f, left + width * 0.50f, top + height * 0.30f, fillPaint)
        canvas.drawRect(right - width * 0.48f, top + height * 0.34f, right - width * 0.34f, top + height * 0.44f, fillPaint)
        canvas.drawRect(left + width * 0.08f, top + height * 0.58f, left + width * 0.18f, top + height * 0.68f, fillPaint)

        if (obstacle.large) {
            val flowerSize = (width * 0.07f).coerceAtLeast(4f)
            fillPaint.color = PINK
            canvas.drawRect(left + width * 0.28f, top + height * 0.28f, left + width * 0.28f + flowerSize, top + height * 0.28f + flowerSize, fillPaint)
            canvas.drawRect(right - width * 0.34f, top + height * 0.42f, right - width * 0.34f + flowerSize, top + height * 0.42f + flowerSize, fillPaint)
            fillPaint.color = SUN
            canvas.drawRect(left + width * 0.28f + flowerSize * 0.33f, top + height * 0.28f + flowerSize * 0.33f, left + width * 0.28f + flowerSize * 0.66f, top + height * 0.28f + flowerSize * 0.66f, fillPaint)
        }
    }

    private fun drawPigeon(canvas: Canvas, obstacle: GameEngine.Obstacle) {
        val left = obstacle.x
        val right = left + obstacle.width
        val bottom = engine.groundY - obstacle.bottomOffset
        val top = bottom - obstacle.height
        val flap = -(((sin(animationSeconds * 12f + obstacle.x * 0.05f) + 1f) * 1.5f).toInt() * 3f)

        fillPaint.color = PIGEON_DARK
        canvas.drawRect(right - 8f, top + 12f, right + 8f, top + 18f, fillPaint)
        canvas.drawRect(right - 2f, top + 6f, right + 10f, top + 14f, fillPaint)
        canvas.drawRect(right - 6f, top + 18f, right + 6f, top + 24f, fillPaint)
        canvas.drawRect(right - 14f, bottom - 5f, right - 10f, bottom + 1f, fillPaint)
        canvas.drawRect(right - 5f, bottom - 5f, right - 1f, bottom + 1f, fillPaint)

        fillPaint.color = PIGEON
        canvas.drawRect(left + 10f, top + 10f, right - 4f, bottom - 5f, fillPaint)
        canvas.drawRect(left + 16f, top + 6f, right - 10f, top + 14f, fillPaint)
        canvas.drawRect(left + 6f, top + 6f, left + 20f, top + 20f, fillPaint)
        canvas.drawRect(left + 10f, top + 2f, left + 20f, top + 8f, fillPaint)

        fillPaint.color = PIGEON_WING
        val wing = Path().apply {
            moveTo(left + 20f, top + 14f)
            lineTo(left + 28f, top + 4f + flap)
            lineTo(left + 36f, top + 4f + flap)
            lineTo(left + 36f, top + 10f + flap)
            lineTo(left + 42f, top + 10f + flap)
            lineTo(left + 38f, top + 26f)
            lineTo(left + 28f, top + 26f)
            close()
        }
        canvas.drawPath(wing, fillPaint)
        fillPaint.color = PIGEON_DARK
        canvas.drawRect(left + 27f, top + 14f + flap * 0.35f, left + 33f, top + 22f + flap * 0.35f, fillPaint)
        canvas.drawRect(left + 33f, top + 18f + flap * 0.35f, left + 39f, top + 22f + flap * 0.35f, fillPaint)

        fillPaint.color = BEAK
        canvas.drawRect(left - 4f, top + 11f, left + 8f, top + 16f, fillPaint)
        canvas.drawRect(left - 7f, top + 13f, left + 2f, top + 16f, fillPaint)
        fillPaint.color = EYE_DARK
        canvas.drawRect(left + 10f, top + 9f, left + 13f, top + 12f, fillPaint)
        fillPaint.color = Color.WHITE
        canvas.drawRect(left + 10f, top + 9f, left + 11f, top + 10f, fillPaint)
    }

    private fun drawCat(canvas: Canvas) {
        val ducking = engine.ducking && engine.isOnGround
        canvas.save()
        canvas.translate(CAT_X, engine.groundY - engine.jumpOffset)
        if (ducking) canvas.scale(1f, 0.48f) else canvas.scale(0.9f, 1f)
        drawCatShape(canvas)
        canvas.restore()
    }

    private fun drawCatShape(canvas: Canvas) {
        val running = engine.state == GameEngine.State.RUNNING && engine.isOnGround
        val frame = if (running) (animationSeconds * 8f).toInt() % 4 else 0
        val legShift = when (frame) {
            0 -> 0f
            1 -> 3f
            2 -> 0f
            else -> -3f
        }
        val tailShift = when (frame) {
            0 -> 0f
            1 -> -2f
            2 -> 0f
            else -> 2f
        }

        fillPaint.color = ORANGE_DARK
        canvas.drawRect(4f, -20f + tailShift, 12f, -14f + tailShift, fillPaint)
        canvas.drawRect(-2f, -32f + tailShift, 6f, -18f + tailShift, fillPaint)
        canvas.drawRect(-2f, -42f + tailShift, 8f, -30f + tailShift, fillPaint)
        fillPaint.color = ORANGE
        canvas.drawRect(0f, -46f + tailShift, 10f, -38f + tailShift, fillPaint)
        fillPaint.color = CREAM
        canvas.drawRect(0f, -46f + tailShift, 10f, -43f + tailShift, fillPaint)

        if (engine.isOnGround) {
            fillPaint.color = ORANGE_DARK
            canvas.drawRect(14f + legShift, -13f, 21f + legShift, -2f, fillPaint)
            canvas.drawRect(35f - legShift, -13f, 42f - legShift, -2f, fillPaint)
            canvas.drawRect(12f + legShift, -4f, 23f + legShift, 0f, fillPaint)
            canvas.drawRect(33f - legShift, -4f, 44f - legShift, 0f, fillPaint)
            fillPaint.color = ORANGE
            canvas.drawRect(16f + legShift, -11f, 20f + legShift, -3f, fillPaint)
            canvas.drawRect(37f - legShift, -11f, 41f - legShift, -3f, fillPaint)
        } else {
            fillPaint.color = ORANGE_DARK
            canvas.drawRect(15f, -16f, 23f, -8f, fillPaint)
            canvas.drawRect(36f, -16f, 44f, -8f, fillPaint)
            canvas.drawRect(20f, -9f, 28f, -5f, fillPaint)
            canvas.drawRect(40f, -9f, 48f, -5f, fillPaint)
            fillPaint.color = ORANGE
            canvas.drawRect(18f, -13f, 22f, -8f, fillPaint)
            canvas.drawRect(39f, -13f, 43f, -8f, fillPaint)
        }

        fillPaint.color = ORANGE_DARK
        canvas.drawRect(6f, -31f, 50f, -6f, fillPaint)
        canvas.drawRect(10f, -35f, 46f, -27f, fillPaint)
        fillPaint.color = ORANGE
        canvas.drawRect(9f, -28f, 47f, -9f, fillPaint)
        canvas.drawRect(13f, -32f, 43f, -26f, fillPaint)
        fillPaint.color = CREAM
        canvas.drawRect(20f, -16f, 43f, -9f, fillPaint)
        fillPaint.color = ORANGE_DARK
        canvas.drawRect(15f, -28f, 19f, -19f, fillPaint)
        canvas.drawRect(24f, -30f, 28f, -20f, fillPaint)
        canvas.drawRect(33f, -28f, 37f, -20f, fillPaint)

        fillPaint.color = ORANGE_DARK
        val leftEar = Path().apply {
            moveTo(31f, -42f)
            lineTo(31f, -52f)
            lineTo(41f, -52f)
            lineTo(41f, -46f)
            lineTo(47f, -46f)
            lineTo(47f, -42f)
            close()
        }
        val rightEar = Path().apply {
            moveTo(47f, -46f)
            lineTo(53f, -46f)
            lineTo(53f, -52f)
            lineTo(63f, -52f)
            lineTo(63f, -42f)
            lineTo(55f, -42f)
            lineTo(55f, -46f)
            close()
        }
        canvas.drawPath(leftEar, fillPaint)
        canvas.drawPath(rightEar, fillPaint)
        fillPaint.color = ORANGE
        canvas.drawRect(34f, -49f, 38f, -44f, fillPaint)
        canvas.drawRect(56f, -49f, 60f, -44f, fillPaint)
        fillPaint.color = PINK
        canvas.drawRect(35f, -48f, 37f, -45f, fillPaint)
        canvas.drawRect(57f, -48f, 59f, -45f, fillPaint)

        fillPaint.color = ORANGE_DARK
        canvas.drawRect(32f, -46f, 60f, -22f, fillPaint)
        canvas.drawRect(28f, -42f, 64f, -26f, fillPaint)
        fillPaint.color = ORANGE
        canvas.drawRect(35f, -43f, 57f, -25f, fillPaint)
        canvas.drawRect(31f, -39f, 61f, -29f, fillPaint)
        fillPaint.color = ORANGE_DARK
        canvas.drawRect(38f, -43f, 42f, -35f, fillPaint)
        canvas.drawRect(46f, -43f, 50f, -33f, fillPaint)
        canvas.drawRect(54f, -43f, 58f, -35f, fillPaint)
        fillPaint.color = CREAM
        canvas.drawRect(32f, -29f, 38f, -25f, fillPaint)
        canvas.drawRect(54f, -29f, 60f, -25f, fillPaint)

        fillPaint.color = Color.WHITE
        canvas.drawRect(37f, -36f, 45f, -28f, fillPaint)
        canvas.drawRect(49f, -36f, 57f, -28f, fillPaint)
        fillPaint.color = EYE_GREEN
        canvas.drawRect(40f, -34f, 44f, -30f, fillPaint)
        canvas.drawRect(52f, -34f, 56f, -30f, fillPaint)
        fillPaint.color = EYE_DARK
        canvas.drawRect(42f, -34f, 44f, -30f, fillPaint)
        canvas.drawRect(54f, -34f, 56f, -30f, fillPaint)

        fillPaint.color = PINK
        canvas.drawRect(59f, -28f, 63f, -24f, fillPaint)
        fillPaint.color = EYE_DARK
        canvas.drawRect(58f, -23f, 61f, -21f, fillPaint)
        canvas.drawRect(54f, -21f, 58f, -19f, fillPaint)
        fillPaint.color = WHISKER
        canvas.drawRect(61f, -29f, 73f, -27f, fillPaint)
        canvas.drawRect(61f, -24f, 73f, -22f, fillPaint)
        canvas.drawRect(27f, -29f, 33f, -27f, fillPaint)
        canvas.drawRect(27f, -24f, 33f, -22f, fillPaint)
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
