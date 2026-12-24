package com.mathisaguez.miou

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.media.MediaPlayer
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import java.util.Random
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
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
    private val ovalRect = RectF()
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.LEFT
    }

    private var lastFrameNanos = 0L
    private var animationSeconds = 0f
    private var decorationSeconds = 0f
    private var paused = false
    private var previousState = engine.state
    private var gameOverShownAt = 0L
    private var touchStartX = 0f
    private var touchStartY = 0f
    private var trackingTouch = false
    private var duckGesture = false

    private var soundPlayer: MediaPlayer? = null

    private val fireworkRandom = Random()
    private val fireworkRockets = mutableListOf<FireworkRocket>()
    private val fireworkParticles = mutableListOf<FireworkParticle>()
    private var fireworksActive = false
    private var fireworksElapsed = 0f
    private var nextRocketAt = 0f

    init {
        isFocusable = true
        isClickable = true
        setBackgroundColor(SKY)
    }

    override fun onSizeChanged(width: Int, height: Int, oldWidth: Int, oldHeight: Int) {
        super.onSizeChanged(width, height, oldWidth, oldHeight)
        val scale = height.toFloat() / LOGICAL_HEIGHT
        if (scale <= 0f) return
        val logicalWidth = (width.toFloat() / scale).coerceAtLeast(MIN_LOGICAL_WIDTH)
        engine.configure(logicalWidth, LOGICAL_HEIGHT)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        paused = false
        lastFrameNanos = 0L
    }

    override fun onDetachedFromWindow() {
        lastFrameNanos = 0L
        soundPlayer?.release()
        soundPlayer = null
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
            decorationSeconds += deltaSeconds
            if (engine.state == GameEngine.State.RUNNING) {
                engine.update(deltaSeconds)
                animationSeconds += deltaSeconds
            }
            if (engine.state == GameEngine.State.GAME_OVER && previousState != GameEngine.State.GAME_OVER) {
                gameOverShownAt = now
                preferences.edit().putInt(KEY_BEST_METERS, engine.bestMeters).apply()
                if (engine.isNewRecord) {
                    startFireworks()
                } else {
                    playSound(R.raw.loser_sound)
                }
            }
            if (fireworksActive) updateFireworks(deltaSeconds)
        }
        previousState = engine.state

        canvas.drawColor(SKY)
        val scale = height.toFloat() / LOGICAL_HEIGHT
        canvas.save()
        canvas.scale(scale, scale)
        drawGame(canvas)
        canvas.restore()

        if (!paused && (engine.state == GameEngine.State.RUNNING || fireworksActive)) postInvalidateOnAnimation()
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
                resetFireworks()
            }
            GameEngine.State.RUNNING -> engine.jump()
            GameEngine.State.GAME_OVER -> {
                if (System.nanoTime() - gameOverShownAt >= RESTART_DELAY_NANOS) {
                    engine.start()
                    animationSeconds = 0f
                    resetFireworks()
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
        if (fireworksActive) drawFireworks(canvas)
    }

    private fun playSound(soundRes: Int) {
        soundPlayer?.release()
        soundPlayer = null
        try {
            val player = MediaPlayer.create(context, soundRes) ?: return
            player.setOnCompletionListener {
                it.release()
                if (soundPlayer === it) soundPlayer = null
            }
            soundPlayer = player
            player.start()
        } catch (e: Exception) {
            soundPlayer = null
        }
    }

    private fun resetFireworks() {
        fireworksActive = false
        fireworksElapsed = 0f
        fireworkRockets.clear()
        fireworkParticles.clear()
    }

    private fun startFireworks() {
        resetFireworks()
        fireworksActive = true
        nextRocketAt = 0.05f
        playSound(R.raw.firework_sound)
    }

    private fun updateFireworks(deltaSeconds: Float) {
        fireworksElapsed += deltaSeconds
        while (nextRocketAt <= fireworksElapsed && nextRocketAt <= FIREWORK_SPAWN_WINDOW) {
            launchFireworkRocket()
            nextRocketAt += 0.18f
        }
        val rocketIterator = fireworkRockets.iterator()
        while (rocketIterator.hasNext()) {
            val rocket = rocketIterator.next()
            rocket.previousY = rocket.y
            rocket.y += rocket.velocityY * deltaSeconds
            rocket.velocityY += FIREWORK_GRAVITY * 0.25f * deltaSeconds
            if (rocket.y <= rocket.targetY) {
                explodeFirework(rocket)
                rocketIterator.remove()
            }
        }
        val particleIterator = fireworkParticles.iterator()
        while (particleIterator.hasNext()) {
            val particle = particleIterator.next()
            particle.previousX = particle.x
            particle.previousY = particle.y
            particle.x += particle.velocityX * deltaSeconds
            particle.y += particle.velocityY * deltaSeconds
            particle.velocityY += FIREWORK_GRAVITY * deltaSeconds
            particle.velocityX *= 0.985f
            particle.life -= deltaSeconds
            if (particle.life <= 0f) particleIterator.remove()
        }
        if (fireworksElapsed >= FIREWORK_DURATION) resetFireworks()
    }

    private fun launchFireworkRocket() {
        val x = engine.width * (0.15f + fireworkRandom.nextFloat() * 0.7f)
        val targetY = 46f + fireworkRandom.nextFloat() * 80f
        val color = FIREWORK_COLORS[fireworkRandom.nextInt(FIREWORK_COLORS.size)]
        fireworkRockets += FireworkRocket(x, engine.height - 30f, targetY, color)
    }

    private fun explodeFirework(rocket: FireworkRocket) {
        val count = 26 + fireworkRandom.nextInt(10)
        repeat(count) {
            val angle = fireworkRandom.nextFloat() * (PI * 2).toFloat()
            val speed = 70f + fireworkRandom.nextFloat() * 120f
            val particle = FireworkParticle(
                x = rocket.x,
                y = rocket.targetY,
                color = rocket.color,
                size = 1.8f + fireworkRandom.nextFloat() * 1.6f,
                life = 0.4f + fireworkRandom.nextFloat() * 0.25f,
            )
            particle.velocityX = cos(angle) * speed
            particle.velocityY = sin(angle) * speed
            fireworkParticles += particle
        }
    }

    private fun drawFireworks(canvas: Canvas) {
        for (rocket in fireworkRockets) {
            fillPaint.color = rocket.color
            canvas.drawRect(rocket.x - 2f, rocket.y - 4f, rocket.x + 2f, rocket.y + 4f, fillPaint)
            strokePaint.color = rocket.color
            strokePaint.strokeWidth = 2f
            canvas.drawLine(rocket.x, rocket.previousY, rocket.x, rocket.y, strokePaint)
        }
        for (particle in fireworkParticles) {
            val alpha = (255f * (particle.life / particle.maxLife)).toInt().coerceIn(0, 255)
            strokePaint.color = particle.color
            strokePaint.alpha = alpha
            strokePaint.strokeWidth = particle.size
            canvas.drawLine(particle.previousX, particle.previousY, particle.x, particle.y, strokePaint)
            fillPaint.color = particle.color
            fillPaint.alpha = alpha
            canvas.drawCircle(particle.x, particle.y, particle.size * 0.6f, fillPaint)
        }
        fillPaint.alpha = 255
        strokePaint.alpha = 255
    }

    private class FireworkRocket(
        val x: Float,
        y: Float,
        val targetY: Float,
        val color: Int,
    ) {
        var previousY: Float = y
        var y: Float = y
        var velocityY: Float = -(y - targetY) / ROCKET_FLIGHT_SECONDS
    }

    private class FireworkParticle(
        var x: Float,
        var y: Float,
        val color: Int,
        val size: Float,
        life: Float,
    ) {
        var previousX: Float = x
        var previousY: Float = y
        var velocityX: Float = 0f
        var velocityY: Float = 0f
        var life: Float = life
        val maxLife: Float = life
    }

    private fun drawBackground(canvas: Canvas) {
        val sunX = engine.width - 54f
        val sunY = 104f
        fillPaint.color = Color.argb(60, 255, 214, 112)
        canvas.drawCircle(sunX, sunY, 42f, fillPaint)
        fillPaint.color = SUN
        canvas.drawCircle(sunX, sunY, 30f, fillPaint)
        strokePaint.color = SUN
        strokePaint.strokeWidth = 3f
        for (ray in 0 until 8) {
            val angle = ray * (PI / 4).toFloat() + decorationSeconds * 0.15f
            val outer = 42f + sin(decorationSeconds * 2f + ray) * 2f
            canvas.drawLine(
                sunX + cos(angle) * 36f,
                sunY + sin(angle) * 36f,
                sunX + cos(angle) * outer,
                sunY + sin(angle) * outer,
                strokePaint,
            )
        }
        val cloudShift = (engine.distanceMeters * 0.8f) % (engine.width + 120f)
        drawCloud(canvas, 42f - cloudShift, 104f, 1f)
        drawCloud(canvas, 202f - cloudShift, 142f, 0.72f)
        drawCloud(canvas, 410f - cloudShift, 94f, 0.9f)
        drawCloud(canvas, 570f - cloudShift, 142f, 0.72f)
        drawGardenBackground(canvas)
    }

    private fun drawCloud(canvas: Canvas, x: Float, y: Float, scale: Float) {
        fillPaint.color = CLOUD
        canvas.drawCircle(x + 14f * scale, y + 10f * scale, 12f * scale, fillPaint)
        canvas.drawCircle(x + 32f * scale, y + 4f * scale, 16f * scale, fillPaint)
        canvas.drawCircle(x + 50f * scale, y + 12f * scale, 11f * scale, fillPaint)
        canvas.drawRect(x + 8f * scale, y + 10f * scale, x + 56f * scale, y + 22f * scale, fillPaint)
    }

    private fun drawGardenBackground(canvas: Canvas) {
        val shift = (engine.distanceMeters * 0.35f) % 180f
        var x = -shift - 180f
        while (x < engine.width + 180f) {
            fillPaint.color = HEDGE_DARK
            canvas.drawRect(x + 10f, engine.groundY - 34f, x + 150f, engine.groundY, fillPaint)
            fillPaint.color = HEDGE
            canvas.drawCircle(x + 40f, engine.groundY - 36f, 18f, fillPaint)
            canvas.drawCircle(x + 75f, engine.groundY - 40f, 22f, fillPaint)
            canvas.drawCircle(x + 115f, engine.groundY - 36f, 18f, fillPaint)
            canvas.drawRect(x + 20f, engine.groundY - 30f, x + 140f, engine.groundY - 18f, fillPaint)

            fillPaint.color = TREE_TRUNK
            canvas.drawRect(x + 92f, engine.groundY - 82f, x + 102f, engine.groundY - 28f, fillPaint)
            canvas.drawRect(x + 78f, engine.groundY - 66f, x + 94f, engine.groundY - 60f, fillPaint)
            canvas.drawRect(x + 100f, engine.groundY - 74f, x + 116f, engine.groundY - 68f, fillPaint)
            fillPaint.color = HEDGE_DARK
            canvas.drawCircle(x + 96f, engine.groundY - 112f, 34f, fillPaint)
            canvas.drawCircle(x + 70f, engine.groundY - 96f, 22f, fillPaint)
            canvas.drawCircle(x + 122f, engine.groundY - 96f, 22f, fillPaint)
            fillPaint.color = HEDGE
            canvas.drawCircle(x + 92f, engine.groundY - 118f, 26f, fillPaint)
            canvas.drawCircle(x + 72f, engine.groundY - 100f, 16f, fillPaint)
            canvas.drawCircle(x + 118f, engine.groundY - 100f, 16f, fillPaint)
            fillPaint.color = BUSH_LIGHT
            canvas.drawCircle(x + 84f, engine.groundY - 128f, 10f, fillPaint)
            canvas.drawCircle(x + 106f, engine.groundY - 110f, 7f, fillPaint)
            fillPaint.color = PINK
            canvas.drawCircle(x + 76f, engine.groundY - 108f, 3.5f, fillPaint)
            canvas.drawCircle(x + 108f, engine.groundY - 122f, 3.5f, fillPaint)
            canvas.drawCircle(x + 98f, engine.groundY - 92f, 3.5f, fillPaint)
            x += 180f
        }

        fillPaint.color = HEDGE_DARK
        canvas.drawRect(0f, engine.groundY - 18f, engine.width, engine.groundY, fillPaint)
        fillPaint.color = HEDGE
        var hedgeX = -((engine.distanceMeters * 0.5f) % 60f)
        while (hedgeX < engine.width + 60f) {
            canvas.drawCircle(hedgeX + 15f, engine.groundY - 20f, 16f, fillPaint)
            canvas.drawCircle(hedgeX + 45f, engine.groundY - 24f, 16f, fillPaint)
            hedgeX += 60f
        }
        canvas.drawRect(0f, engine.groundY - 14f, engine.width, engine.groundY, fillPaint)
    }

    private fun drawGround(canvas: Canvas) {
        fillPaint.color = GRASS
        canvas.drawRect(0f, engine.groundY, engine.width, engine.height, fillPaint)
        strokePaint.color = GROUND_LINE
        strokePaint.strokeWidth = 3f
        canvas.drawLine(0f, engine.groundY, engine.width, engine.groundY, strokePaint)
        strokePaint.color = GROUND_DASH
        strokePaint.strokeWidth = 3f
        val offset = (engine.distanceMeters * 3f) % 42f
        var x = -offset
        while (x < engine.width) {
            canvas.drawLine(x, engine.groundY + 22f, x + 15f, engine.groundY + 22f, strokePaint)
            x += 42f
        }
        strokePaint.color = GROUND_LINE
        strokePaint.strokeWidth = 2f
        val tuftOffset = (engine.distanceMeters * 2.2f) % 70f
        var tuftX = -tuftOffset
        while (tuftX < engine.width) {
            canvas.drawLine(tuftX, engine.groundY + 40f, tuftX + 3f, engine.groundY + 33f, strokePaint)
            canvas.drawLine(tuftX + 3f, engine.groundY + 40f, tuftX + 3f, engine.groundY + 31f, strokePaint)
            canvas.drawLine(tuftX + 6f, engine.groundY + 40f, tuftX + 3f, engine.groundY + 34f, strokePaint)
            tuftX += 70f
        }
        drawGardenFlowers(canvas)
    }

    private fun drawGardenFlowers(canvas: Canvas) {
        val shift = (engine.distanceMeters * 1.1f) % 90f
        var x = -shift
        var index = 0
        while (x < engine.width) {
            drawFlower(canvas, x, index % 3, 1f + 0.1f * (index % 2))
            x += 90f
            index++
        }
    }

    private fun drawFlower(canvas: Canvas, x: Float, variant: Int, scale: Float) {
        val groundY = engine.groundY
        val top = groundY + 12f * scale
        strokePaint.color = STEM
        strokePaint.strokeWidth = 2f
        canvas.drawLine(x + 8f * scale, groundY + 30f * scale, x + 8f * scale, top, strokePaint)
        fillPaint.color = STEM
        fillOval(canvas, x + 12f * scale, groundY + 22f * scale, 3f * scale, 1.8f * scale)
        fillOval(canvas, x + 4f * scale, groundY + 25f * scale, 3f * scale, 1.8f * scale)
        val backColor = when (variant) {
            0 -> Color.rgb(214, 105, 140)
            1 -> Color.rgb(214, 214, 224)
            else -> Color.rgb(150, 75, 170)
        }
        val frontColor = when (variant) {
            0 -> PINK
            1 -> Color.WHITE
            else -> Color.rgb(186, 104, 200)
        }
        val centerX = x + 8f * scale
        val centerY = top - 2f * scale
        fillPaint.color = backColor
        for (petal in 0 until 5) {
            val angle = petal * (2f * PI / 5).toFloat() + 0.3f
            canvas.drawCircle(
                centerX + cos(angle) * 5f * scale,
                centerY + sin(angle) * 5f * scale,
                3.4f * scale,
                fillPaint,
            )
        }
        fillPaint.color = frontColor
        for (petal in 0 until 5) {
            val angle = petal * (2f * PI / 5).toFloat()
            canvas.drawCircle(
                centerX + cos(angle) * 4f * scale,
                centerY + sin(angle) * 4f * scale,
                2.8f * scale,
                fillPaint,
            )
        }
        fillPaint.color = SUN
        canvas.drawCircle(centerX, centerY, 2.6f * scale, fillPaint)
        fillPaint.color = Color.rgb(214, 160, 60)
        canvas.drawCircle(centerX - 0.8f * scale, centerY - 0.8f * scale, 0.6f * scale, fillPaint)
        canvas.drawCircle(centerX + 0.9f * scale, centerY + 0.5f * scale, 0.6f * scale, fillPaint)
    }

    private fun drawObstacles(canvas: Canvas) {
        engine.obstacles.forEach { obstacle ->
            when (obstacle.type) {
                GameEngine.ObstacleType.BUSH -> drawBush(canvas, obstacle)
                GameEngine.ObstacleType.FENCE -> drawFence(canvas, obstacle)
                GameEngine.ObstacleType.PIGEON_LOW, GameEngine.ObstacleType.PIGEON_HIGH -> drawPigeon(canvas, obstacle)
            }
        }
    }

    private fun drawFence(canvas: Canvas, obstacle: GameEngine.Obstacle) {
        val left = obstacle.x
        val right = left + obstacle.width
        val bottom = engine.groundY
        val top = bottom - obstacle.height
        val width = obstacle.width
        val height = obstacle.height
        val plankCount = (width / 13f).toInt().coerceIn(2, 6)
        val plankWidth = width / plankCount
        val railTop = top + height * 0.24f
        val railBottom = top + height * 0.64f

        fillPaint.color = FENCE_DARK
        canvas.drawRect(left, railTop, right, railTop + 7f, fillPaint)
        canvas.drawRect(left, railBottom, right, railBottom + 7f, fillPaint)

        for (index in 0 until plankCount) {
            val plankLeft = left + index * plankWidth
            val plankRight = plankLeft + plankWidth - 1.5f
            fillPaint.color = if (index % 2 == 0) FENCE else FENCE_LIGHT
            canvas.drawRect(plankLeft, top + 6f, plankRight, bottom, fillPaint)
            val tip = Path().apply {
                moveTo(plankLeft, top + 6f)
                lineTo((plankLeft + plankRight) / 2f, top)
                lineTo(plankRight, top + 6f)
                close()
            }
            canvas.drawPath(tip, fillPaint)
            fillPaint.color = FENCE_GRAIN
            canvas.drawRect(
                plankLeft + plankWidth * 0.3f,
                top + 12f,
                plankLeft + plankWidth * 0.3f + 1.5f,
                bottom - 5f,
                fillPaint,
            )
            fillPaint.color = FENCE_DARK
            canvas.drawRect(
                plankLeft + plankWidth * 0.5f - 1f,
                railTop + 2f,
                plankLeft + plankWidth * 0.5f + 1f,
                railTop + 4f,
                fillPaint,
            )
            canvas.drawRect(
                plankLeft + plankWidth * 0.5f - 1f,
                railBottom + 2f,
                plankLeft + plankWidth * 0.5f + 1f,
                railBottom + 4f,
                fillPaint,
            )
        }

        fillPaint.color = FENCE_DARK
        canvas.drawRect(left, bottom - 2f, right, bottom, fillPaint)
    }

    private fun drawBush(canvas: Canvas, obstacle: GameEngine.Obstacle) {
        val left = obstacle.x
        val right = left + obstacle.width
        val bottom = engine.groundY
        val top = bottom - obstacle.height
        val width = obstacle.width
        val height = obstacle.height
        val centerX = left + width / 2f
        val mainRadius = minOf(height * 0.46f, width * 0.5f)
        val sideRadius = minOf(height * 0.34f, width * 0.26f)

        fillPaint.color = BUSH_DARK
        canvas.drawRect(left + width * 0.18f, bottom - height * 0.22f, right - width * 0.18f, bottom, fillPaint)
        canvas.drawCircle(centerX, bottom - mainRadius, mainRadius, fillPaint)
        canvas.drawCircle(left + width * 0.28f, bottom - sideRadius, sideRadius, fillPaint)
        canvas.drawCircle(right - width * 0.28f, bottom - sideRadius, sideRadius, fillPaint)

        fillPaint.color = BUSH
        canvas.drawCircle(centerX - width * 0.06f, bottom - mainRadius * 1.05f, mainRadius * 0.78f, fillPaint)
        canvas.drawCircle(left + width * 0.3f, bottom - sideRadius * 1.15f, sideRadius * 0.7f, fillPaint)
        canvas.drawCircle(right - width * 0.3f, bottom - sideRadius * 1.15f, sideRadius * 0.7f, fillPaint)

        fillPaint.color = BUSH_LIGHT
        canvas.drawCircle(centerX - width * 0.14f, bottom - mainRadius * 1.35f, mainRadius * 0.32f, fillPaint)
        canvas.drawCircle(left + width * 0.26f, bottom - sideRadius * 1.4f, sideRadius * 0.28f, fillPaint)
        canvas.drawCircle(right - width * 0.34f, bottom - sideRadius * 1.15f, sideRadius * 0.22f, fillPaint)

        if (obstacle.large) {
            val flowerRadius = (width * 0.06f).coerceIn(3f, 5f)
            fillPaint.color = PINK
            canvas.drawCircle(centerX - width * 0.2f, top + height * 0.35f, flowerRadius, fillPaint)
            canvas.drawCircle(centerX + width * 0.22f, top + height * 0.5f, flowerRadius, fillPaint)
            fillPaint.color = SUN
            canvas.drawCircle(centerX - width * 0.2f, top + height * 0.35f, flowerRadius * 0.45f, fillPaint)
            canvas.drawCircle(centerX + width * 0.22f, top + height * 0.5f, flowerRadius * 0.45f, fillPaint)
        }
    }

    private fun drawPigeon(canvas: Canvas, obstacle: GameEngine.Obstacle) {
        val left = obstacle.x
        val right = left + obstacle.width
        val bottom = engine.groundY - obstacle.bottomOffset
        val top = bottom - obstacle.height
        val flapPhase = sin(animationSeconds * 14f + obstacle.x * 0.05f)
        val bodyBob = flapPhase * 1.5f
        val wingTip = flapPhase * 5f
        val wingMid = flapPhase * 2.5f
        val headBob = -flapPhase * 0.8f

        fillPaint.color = PIGEON_DARK
        canvas.drawRect(right - 10f, top + 14f + bodyBob, right + 6f, top + 18f + bodyBob, fillPaint)
        canvas.drawRect(right - 8f, top + 18f + bodyBob - wingMid * 0.3f, right + 10f, top + 22f + bodyBob, fillPaint)
        canvas.drawRect(right - 6f, top + 22f + bodyBob, right + 6f, top + 26f + bodyBob, fillPaint)
        canvas.drawRect(right - 14f, bottom - 6f + bodyBob, right - 10f, bottom + bodyBob, fillPaint)
        canvas.drawRect(right - 5f, bottom - 6f + bodyBob, right - 1f, bottom + bodyBob, fillPaint)

        fillPaint.color = PIGEON
        canvas.drawRect(left + 10f, top + 10f + bodyBob, right - 4f, bottom - 5f + bodyBob, fillPaint)
        canvas.drawRect(left + 16f, top + 6f + bodyBob, right - 10f, top + 14f + bodyBob, fillPaint)
        fillPaint.color = PIGEON_WING
        canvas.drawRect(left + 12f, top + 18f + bodyBob, right - 8f, bottom - 8f + bodyBob, fillPaint)

        fillPaint.color = PIGEON
        canvas.drawRect(left + 6f, top + 6f + headBob, left + 20f, top + 20f + headBob, fillPaint)
        canvas.drawRect(left + 10f, top + 2f + headBob, left + 20f, top + 8f + headBob, fillPaint)
        fillPaint.color = BEAK
        canvas.drawRect(left - 4f, top + 11f + headBob, left + 8f, top + 16f + headBob, fillPaint)
        canvas.drawRect(left - 7f, top + 13f + headBob, left + 2f, top + 16f + headBob, fillPaint)
        fillPaint.color = EYE_DARK
        canvas.drawRect(left + 10f, top + 9f + headBob, left + 13f, top + 12f + headBob, fillPaint)
        fillPaint.color = Color.WHITE
        canvas.drawRect(left + 10f, top + 9f + headBob, left + 11f, top + 10f + headBob, fillPaint)

        fillPaint.color = PIGEON_WING
        val wing = Path().apply {
            moveTo(left + 18f, top + 14f + bodyBob)
            lineTo(left + 26f, top + 6f + wingMid)
            lineTo(left + 38f, top + 2f + wingTip)
            lineTo(left + 44f, top + 8f + wingTip)
            lineTo(left + 40f, top + 16f + wingMid)
            lineTo(left + 30f, top + 26f + bodyBob)
            lineTo(left + 22f, top + 24f + bodyBob)
            close()
        }
        canvas.drawPath(wing, fillPaint)
        fillPaint.color = PIGEON_DARK
        val wingTipPath = Path().apply {
            moveTo(left + 32f, top + 4f + wingTip)
            lineTo(left + 38f, top + 2f + wingTip)
            lineTo(left + 44f, top + 8f + wingTip)
            lineTo(left + 40f, top + 16f + wingMid)
            lineTo(left + 34f, top + 12f + wingMid)
            close()
        }
        canvas.drawPath(wingTipPath, fillPaint)
    }

    private fun drawCat(canvas: Canvas) {
        val ducking = engine.ducking && engine.isOnGround
        val running = engine.state == GameEngine.State.RUNNING && engine.isOnGround
        val bob = if (running) -abs(sin(animationSeconds * 10f)) * 1.5f else 0f
        val shadowScale = (1f - engine.jumpOffset / 160f).coerceIn(0.35f, 1f)
        fillPaint.color = Color.argb((70 * shadowScale).toInt(), 60, 90, 50)
        canvas.save()
        canvas.translate(CAT_X + 29f, engine.groundY + 3f)
        canvas.scale(shadowScale, 1f)
        canvas.drawCircle(0f, 0f, 26f, fillPaint)
        canvas.restore()
        canvas.save()
        canvas.translate(CAT_X, engine.groundY - engine.jumpOffset + bob)
        if (ducking) canvas.scale(1f, 0.48f) else canvas.scale(0.9f, 1f)
        drawCatShape(canvas)
        canvas.restore()
    }

    private fun drawCatShape(canvas: Canvas) {
        val running = engine.state == GameEngine.State.RUNNING && engine.isOnGround
        val jumping = !engine.isOnGround
        val phase = animationSeconds * 10f
        val tailSway = if (running) sin(phase * 0.5f) * 2f else sin(animationSeconds * 2f)
        val headBob = if (running) sin(phase * 2f) * 0.8f else 0f
        val blinking = (animationSeconds + 1.3f) % 4.2f < 0.12f

        drawCatTail(canvas, tailSway)
        drawCatLeg(canvas, 18f, phase + PI.toFloat(), far = true, running = running, jumping = jumping)
        drawCatLeg(canvas, 44f, phase, far = true, running = running, jumping = jumping)
        drawCatBody(canvas)
        drawCatLeg(canvas, 22f, phase, far = false, running = running, jumping = jumping)
        drawCatLeg(canvas, 48f, phase + PI.toFloat(), far = false, running = running, jumping = jumping)
        drawCatHead(canvas, headBob, blinking)
    }

    private fun drawCatTail(canvas: Canvas, sway: Float) {
        val points = arrayOf(
            10f to -20f,
            0f to -30f + sway,
            -6f to -42f + sway,
            0f to -50f + sway,
        )
        strokePaint.color = ORANGE_DARK
        strokePaint.strokeWidth = 7f
        for (index in 0 until points.size - 1) {
            canvas.drawLine(points[index].first, points[index].second, points[index + 1].first, points[index + 1].second, strokePaint)
        }
        strokePaint.color = ORANGE
        strokePaint.strokeWidth = 4f
        for (index in 0 until points.size - 1) {
            canvas.drawLine(points[index].first, points[index].second, points[index + 1].first, points[index + 1].second, strokePaint)
        }
        fillPaint.color = CREAM
        canvas.drawCircle(points.last().first, points.last().second, 3.2f, fillPaint)
    }

    private fun drawCatLeg(
        canvas: Canvas,
        x: Float,
        legPhase: Float,
        far: Boolean,
        running: Boolean,
        jumping: Boolean,
    ) {
        val color = if (far) ORANGE_DARK else ORANGE
        strokePaint.color = color
        strokePaint.strokeWidth = 5.5f
        if (jumping) {
            val dx = if (x < 30f) -5f else 5f
            canvas.drawLine(x, -16f, x + dx, -8f, strokePaint)
            fillPaint.color = CREAM
            fillOval(canvas, x + dx, -7f, 3.5f, 2.5f)
        } else {
            val swing = if (running) sin(legPhase) * 3.5f else 0f
            val lift = if (running) sin(legPhase).coerceAtLeast(0f) * 3f else 0f
            canvas.drawLine(x + swing * 0.4f, -16f, x + swing, -2f - lift, strokePaint)
            fillPaint.color = CREAM
            fillOval(canvas, x + swing, -1.5f - lift, 4f, 2.5f)
        }
    }

    private fun drawCatBody(canvas: Canvas) {
        fillPaint.color = ORANGE_DARK
        fillOval(canvas, 30f, -24f, 23f, 15f)
        fillPaint.color = ORANGE
        fillOval(canvas, 30f, -25f, 21f, 13f)
        fillPaint.color = CREAM
        fillOval(canvas, 34f, -17f, 13f, 6f)
        strokePaint.color = ORANGE_DARK
        strokePaint.strokeWidth = 2.5f
        for (stripeX in floatArrayOf(18f, 26f, 34f)) {
            canvas.drawLine(stripeX, -36f, stripeX + 1f, -32f, strokePaint)
        }
        fillPaint.color = CREAM
        canvas.drawCircle(45f, -24f, 6f, fillPaint)
    }

    private fun drawCatHead(canvas: Canvas, headBob: Float, blinking: Boolean) {
        val hy = -40f + headBob

        fillPaint.color = ORANGE_DARK
        canvas.drawPath(Path().apply {
            moveTo(40f, hy - 10f)
            lineTo(43f, hy - 22f)
            lineTo(53f, hy - 12f)
            close()
        }, fillPaint)
        canvas.drawPath(Path().apply {
            moveTo(54f, hy - 12f)
            lineTo(61f, hy - 21f)
            lineTo(64f, hy - 8f)
            close()
        }, fillPaint)
        fillPaint.color = PINK
        canvas.drawPath(Path().apply {
            moveTo(43.5f, hy - 12f)
            lineTo(45f, hy - 19f)
            lineTo(50f, hy - 12f)
            close()
        }, fillPaint)
        canvas.drawPath(Path().apply {
            moveTo(57f, hy - 12f)
            lineTo(60.5f, hy - 18f)
            lineTo(62f, hy - 10f)
            close()
        }, fillPaint)

        fillPaint.color = ORANGE_DARK
        canvas.drawCircle(52f, hy, 16f, fillPaint)
        fillPaint.color = ORANGE
        canvas.drawCircle(52f, hy, 14.5f, fillPaint)
        strokePaint.color = ORANGE_DARK
        strokePaint.strokeWidth = 2f
        canvas.drawLine(48f, hy - 12f, 48f, hy - 7f, strokePaint)
        canvas.drawLine(53f, hy - 14f, 53f, hy - 9f, strokePaint)
        canvas.drawLine(58f, hy - 12f, 58f, hy - 7f, strokePaint)

        if (blinking) {
            strokePaint.color = EYE_DARK
            strokePaint.strokeWidth = 2f
            canvas.drawLine(42f, hy - 1f, 50f, hy - 1f, strokePaint)
            canvas.drawLine(55f, hy - 1f, 63f, hy - 1f, strokePaint)
        } else {
            for (eyeX in floatArrayOf(46f, 59f)) {
                fillPaint.color = Color.WHITE
                fillOval(canvas, eyeX, hy - 1f, 4.5f, 5.5f)
                fillPaint.color = EYE_GREEN
                canvas.drawCircle(eyeX + 0.5f, hy - 0.5f, 3f, fillPaint)
                fillPaint.color = EYE_DARK
                fillOval(canvas, eyeX + 0.5f, hy - 0.5f, 1.6f, 3f)
                fillPaint.color = Color.WHITE
                canvas.drawCircle(eyeX - 0.5f, hy - 3f, 1.2f, fillPaint)
            }
        }

        fillPaint.color = CREAM
        fillOval(canvas, 62f, hy + 8f, 6.5f, 4.5f)
        fillPaint.color = PINK
        canvas.drawPath(Path().apply {
            moveTo(60f, hy + 5f)
            lineTo(65f, hy + 5f)
            lineTo(62.5f, hy + 8f)
            close()
        }, fillPaint)
        strokePaint.color = EYE_DARK
        strokePaint.strokeWidth = 1.2f
        canvas.drawLine(62.5f, hy + 8f, 62.5f, hy + 10f, strokePaint)
        canvas.drawLine(62.5f, hy + 10f, 59f, hy + 11.5f, strokePaint)
        canvas.drawLine(62.5f, hy + 10f, 66f, hy + 11.5f, strokePaint)
        fillPaint.color = WHISKER
        canvas.drawCircle(59f, hy + 9f, 0.7f, fillPaint)
        canvas.drawCircle(65f, hy + 9f, 0.7f, fillPaint)

        strokePaint.color = WHISKER
        strokePaint.strokeWidth = 1f
        canvas.drawLine(66f, hy + 7f, 76f, hy + 5f, strokePaint)
        canvas.drawLine(66f, hy + 9f, 77f, hy + 10f, strokePaint)
        canvas.drawLine(65f, hy + 11f, 74f, hy + 14f, strokePaint)
        canvas.drawLine(46f, hy + 8f, 37f, hy + 6f, strokePaint)
        canvas.drawLine(46f, hy + 10f, 36f, hy + 11f, strokePaint)
    }

    private fun fillOval(canvas: Canvas, cx: Float, cy: Float, rx: Float, ry: Float) {
        ovalRect.set(cx - rx, cy - ry, cx + rx, cy + ry)
        canvas.drawOval(ovalRect, fillPaint)
    }

    private fun drawCounters(canvas: Canvas) {
        val counterWidth = ((engine.width - 42f) / 2f).coerceAtMost(160f)
        val leftX = 14f
        val rightX = engine.width - 14f - counterWidth
        val leftTextX = leftX + 13f
        val rightTextX = rightX + 13f
        fillPaint.color = COUNTER_BACKGROUND
        canvas.drawRoundRect(leftX, 14f, leftX + counterWidth, 72f, 14f, 14f, fillPaint)
        canvas.drawRoundRect(rightX, 14f, rightX + counterWidth, 72f, 14f, 14f, fillPaint)
        drawText(
            canvas,
            context.getString(R.string.distance_label),
            leftTextX,
            35f,
            11f,
            TEXT_MUTED,
            bold = true,
        )
        drawText(
            canvas,
            context.getString(R.string.record_label),
            rightTextX,
            35f,
            11f,
            TEXT_MUTED,
            bold = true,
        )
        drawText(
            canvas,
            context.getString(R.string.distance_value, engine.currentMeters),
            leftTextX,
            61f,
            23f,
            TEXT_DARK,
            bold = true,
        )
        drawText(
            canvas,
            context.getString(R.string.distance_value, engine.displayedBestMeters),
            rightTextX,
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
        canvas.drawRect(0f, 0f, engine.width, engine.height, fillPaint)
        val panelTop = engine.height * 0.22f
        val panelBottom = engine.height * 0.92f
        val panelWidth = 296f
        val panelLeft = (engine.width - panelWidth) / 2f
        fillPaint.color = COUNTER_BACKGROUND
        canvas.drawRoundRect(panelLeft, panelTop, panelLeft + panelWidth, panelBottom, 22f, 22f, fillPaint)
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
        val buttonWidth = 150f
        val buttonLeft = (engine.width - buttonWidth) / 2f
        fillPaint.color = ORANGE
        canvas.drawRoundRect(buttonLeft, top, buttonLeft + buttonWidth, top + 48f, 24f, 24f, fillPaint)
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
        drawText(canvas, text, engine.width / 2f, y, size, color, bold, Paint.Align.CENTER)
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
        const val LOGICAL_HEIGHT = 360f
        const val MIN_LOGICAL_WIDTH = 320f
        const val MAX_FRAME_DELTA = 0.032f
        const val RESTART_DELAY_NANOS = 700_000_000L
        const val CAT_X = 42f
        const val FIREWORK_DURATION = 2f
        const val FIREWORK_SPAWN_WINDOW = 0.95f
        const val ROCKET_FLIGHT_SECONDS = 0.3f
        const val FIREWORK_GRAVITY = 160f

        val SKY = Color.rgb(218, 241, 235)
        val SUN = Color.rgb(255, 214, 112)
        val CLOUD = Color.rgb(255, 252, 241)
        val GRASS = Color.rgb(168, 211, 132)
        val GROUND_LINE = Color.rgb(76, 125, 82)
        val GROUND_DASH = Color.rgb(126, 91, 60)
        val HEDGE_DARK = Color.rgb(76, 125, 82)
        val HEDGE = Color.rgb(105, 158, 95)
        val TREE_TRUNK = Color.rgb(126, 91, 60)
        val STEM = Color.rgb(76, 125, 82)
        val FENCE = Color.rgb(197, 139, 90)
        val FENCE_DARK = Color.rgb(107, 70, 52)
        val FENCE_LIGHT = Color.rgb(222, 170, 112)
        val FENCE_GRAIN = Color.rgb(176, 120, 74)
        val FIREWORK_COLORS = intArrayOf(
            Color.rgb(255, 214, 112),
            Color.rgb(244, 143, 177),
            Color.rgb(255, 255, 255),
            Color.rgb(129, 199, 132),
            Color.rgb(116, 185, 255),
            Color.rgb(255, 158, 92),
        )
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
