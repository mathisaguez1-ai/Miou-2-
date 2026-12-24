package com.mathisaguez.miou

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.media.AudioAttributes
import android.media.SoundPool
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import java.util.Random
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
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
    private val pixelPaint = Paint().apply {
        style = Paint.Style.FILL
    }

    private var lastFrameNanos = 0L
    private var animationSeconds = 0f
    private var paused = false
    private var previousState = engine.state
    private var gameOverShownAt = 0L
    private var touchStartX = 0f
    private var touchStartY = 0f
    private var trackingTouch = false
    private var duckGesture = false

    private var soundPool: SoundPool? = null
    private var fireworkSoundId = 0
    private var fireworkSoundLoaded = false
    private var pendingFireworkSound = false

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
        val audioAttributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_GAME)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        soundPool = SoundPool.Builder()
            .setMaxStreams(4)
            .setAudioAttributes(audioAttributes)
            .build()
        soundPool?.setOnLoadCompleteListener { _, soundId, status ->
            if (soundId == fireworkSoundId && status == 0) {
                fireworkSoundLoaded = true
                if (pendingFireworkSound) {
                    pendingFireworkSound = false
                    playFireworkSound()
                }
            }
        }
        fireworkSoundId = soundPool?.load(context, R.raw.firework_explosion, 1) ?: 0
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
        soundPool?.release()
        soundPool = null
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
                if (engine.isNewRecord) startFireworks()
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

        if (!paused && (engine.state == GameEngine.State.RUNNING || fireworksActive)) {
            postInvalidateOnAnimation()
        }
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

    private fun playFireworkSound() {
        if (fireworkSoundLoaded) {
            soundPool?.play(fireworkSoundId, 1f, 1f, 1, 0, 1f)
        } else {
            pendingFireworkSound = true
        }
    }

    private fun resetFireworks() {
        fireworksActive = false
        fireworksElapsed = 0f
        nextRocketAt = 0f
        pendingFireworkSound = false
        fireworkRockets.clear()
        fireworkParticles.clear()
    }

    private fun startFireworks() {
        resetFireworks()
        fireworksActive = true
        nextRocketAt = 0.05f
    }

    private fun updateFireworks(deltaSeconds: Float) {
        fireworksElapsed += deltaSeconds
        while (nextRocketAt <= fireworksElapsed && nextRocketAt <= FIREWORK_SPAWN_WINDOW) {
            launchFireworkRocket()
            nextRocketAt += 0.2f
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
                size = 2f + fireworkRandom.nextFloat() * 2f,
                life = 0.4f + fireworkRandom.nextFloat() * 0.25f,
            )
            particle.velocityX = cos(angle) * speed
            particle.velocityY = sin(angle) * speed
            fireworkParticles += particle
        }
        playFireworkSound()
    }

    private fun drawFireworks(canvas: Canvas) {
        for (rocket in fireworkRockets) {
            fillPaint.color = rocket.color
            canvas.drawRect(rocket.x - 2f, rocket.y - 4f, rocket.x + 2f, rocket.y + 4f, fillPaint)
            canvas.drawRect(rocket.x - 1f, rocket.previousY, rocket.x + 1f, rocket.y, fillPaint)
        }
        for (particle in fireworkParticles) {
            val alpha = (255f * (particle.life / particle.maxLife)).toInt().coerceIn(0, 255)
            fillPaint.color = particle.color
            fillPaint.alpha = alpha
            canvas.drawRect(
                particle.x - particle.size / 2f,
                particle.y - particle.size / 2f,
                particle.x + particle.size / 2f,
                particle.y + particle.size / 2f,
                fillPaint,
            )
        }
        fillPaint.alpha = 255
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
        var velocityX: Float = 0f
        var velocityY: Float = 0f
        var life: Float = life
        val maxLife: Float = life
    }

    private fun drawBackground(canvas: Canvas) {
        fillPaint.color = SUN
        canvas.drawCircle(engine.width - 54f, 104f, 30f, fillPaint)
        val cloudShift = (engine.distanceMeters * 0.8f) % (engine.width + 120f)
        drawCloud(canvas, 42f - cloudShift, 104f, 1f)
        drawCloud(canvas, 202f - cloudShift, 142f, 0.72f)
        drawCloud(canvas, 410f - cloudShift, 94f, 0.9f)
        drawCloud(canvas, 570f - cloudShift, 142f, 0.72f)
        drawGardenBackground(canvas)
    }

    private fun drawCloud(canvas: Canvas, x: Float, y: Float, scale: Float) {
        fillPaint.color = CLOUD
        canvas.drawRect(x, y, x + 54f * scale, y + 18f * scale, fillPaint)
        canvas.drawRect(x + 12f * scale, y - 12f * scale, x + 34f * scale, y + 6f * scale, fillPaint)
        canvas.drawRect(x + 28f * scale, y - 20f * scale, x + 46f * scale, y + 4f * scale, fillPaint)
        canvas.drawRect(x - 10f * scale, y + 6f * scale, x + 64f * scale, y + 18f * scale, fillPaint)
    }

    private fun drawGardenBackground(canvas: Canvas) {
        val shift = (engine.distanceMeters * 0.35f) % 180f
        var x = -shift - 180f
        while (x < engine.width + 180f) {
            fillPaint.color = HEDGE_DARK
            canvas.drawRect(x + 10f, engine.groundY - 34f, x + 150f, engine.groundY, fillPaint)
            fillPaint.color = HEDGE
            canvas.drawRect(x + 20f, engine.groundY - 44f, x + 70f, engine.groundY - 20f, fillPaint)
            canvas.drawRect(x + 80f, engine.groundY - 38f, x + 140f, engine.groundY - 20f, fillPaint)

            fillPaint.color = TREE_TRUNK
            canvas.drawRect(x + 92f, engine.groundY - 82f, x + 102f, engine.groundY - 28f, fillPaint)
            fillPaint.color = HEDGE_DARK
            canvas.drawRect(x + 68f, engine.groundY - 124f, x + 126f, engine.groundY - 78f, fillPaint)
            canvas.drawRect(x + 80f, engine.groundY - 140f, x + 114f, engine.groundY - 112f, fillPaint)
            fillPaint.color = HEDGE
            canvas.drawRect(x + 76f, engine.groundY - 116f, x + 118f, engine.groundY - 84f, fillPaint)
            canvas.drawRect(x + 88f, engine.groundY - 132f, x + 106f, engine.groundY - 112f, fillPaint)
            fillPaint.color = BUSH_LIGHT
            canvas.drawRect(x + 84f, engine.groundY - 122f, x + 96f, engine.groundY - 112f, fillPaint)
            x += 180f
        }

        fillPaint.color = HEDGE_DARK
        canvas.drawRect(0f, engine.groundY - 18f, engine.width, engine.groundY, fillPaint)
        fillPaint.color = HEDGE
        var hedgeX = -((engine.distanceMeters * 0.5f) % 60f)
        while (hedgeX < engine.width) {
            canvas.drawRect(hedgeX, engine.groundY - 28f, hedgeX + 34f, engine.groundY - 12f, fillPaint)
            hedgeX += 60f
        }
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
        drawGardenFlowers(canvas)
    }

    private fun drawGardenFlowers(canvas: Canvas) {
        val shift = (engine.distanceMeters * 1.1f) % 120f
        var x = 24f - shift
        var index = 0
        while (x < engine.width) {
            val flowerY = engine.groundY + 14f + (index % 2) * 18f
            val scale = if (index % 3 == 0) 1.15f else 0.9f
            val petalColor = when (index % 3) {
                0 -> PINK
                1 -> Color.WHITE
                else -> FLOWER_PURPLE
            }
            drawFlower(canvas, x, flowerY, scale, petalColor)
            x += 120f
            index++
        }
    }

    private fun drawFlower(
        canvas: Canvas,
        x: Float,
        y: Float,
        scale: Float,
        petalColor: Int,
        withStem: Boolean = true,
    ) {
        canvas.save()
        canvas.translate(x, y)
        canvas.scale(scale, scale)
        if (withStem) {
            pixelRect(canvas, -1f, 4f, 1f, 23f, STEM)
            pixelRect(canvas, -7f, 12f, -1f, 15f, STEM)
            pixelRect(canvas, -7f, 9f, -4f, 13f, BUSH_LIGHT)
            pixelRect(canvas, 1f, 16f, 7f, 19f, STEM)
            pixelRect(canvas, 4f, 13f, 7f, 17f, BUSH_LIGHT)
        }
        pixelRect(canvas, -3f, -7f, 3f, -3f, FLOWER_DARK)
        pixelRect(canvas, -7f, -3f, -3f, 3f, FLOWER_DARK)
        pixelRect(canvas, 3f, -3f, 7f, 3f, FLOWER_DARK)
        pixelRect(canvas, -6f, 3f, -1f, 7f, FLOWER_DARK)
        pixelRect(canvas, 1f, 3f, 6f, 7f, FLOWER_DARK)
        pixelRect(canvas, -2f, -6f, 2f, -3f, petalColor)
        pixelRect(canvas, -6f, -2f, -3f, 2f, petalColor)
        pixelRect(canvas, 3f, -2f, 6f, 2f, petalColor)
        pixelRect(canvas, -5f, 3f, -2f, 6f, petalColor)
        pixelRect(canvas, 2f, 3f, 5f, 6f, petalColor)
        pixelRect(canvas, -3f, -3f, 3f, 3f, SUN)
        pixelRect(canvas, -1f, -1f, 2f, 2f, ORANGE_DARK)
        pixelRect(canvas, -5f, -2f, -4f, -1f, FLOWER_LIGHT)
        canvas.restore()
    }

    private fun pixelRect(
        canvas: Canvas,
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        color: Int,
    ) {
        pixelPaint.color = color
        pixelPaint.alpha = 255
        canvas.drawRect(left, top, right, bottom, pixelPaint)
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
        val postWidth = 9f
        val posts = floatArrayOf(
            left + 3f,
            left + obstacle.width / 2f - postWidth / 2f,
            right - 3f - postWidth,
        )

        fillPaint.color = FENCE_DARK
        canvas.drawRect(left + 3f, top + 8f, right - 3f, top + 15f, fillPaint)
        canvas.drawRect(left + 3f, top + obstacle.height * 0.55f, right - 3f, top + obstacle.height * 0.55f + 8f, fillPaint)
        for (post in posts) {
            canvas.drawRect(post, top + 4f, post + postWidth, bottom, fillPaint)
            canvas.drawRect(post - 2f, top, post + postWidth + 2f, top + 6f, fillPaint)
        }

        fillPaint.color = FENCE
        canvas.drawRect(left + 5f, top + 10f, right - 5f, top + 13f, fillPaint)
        canvas.drawRect(left + 5f, top + obstacle.height * 0.55f + 2f, right - 5f, top + obstacle.height * 0.55f + 5f, fillPaint)
        for (post in posts) {
            canvas.drawRect(post + 2f, top + 7f, post + postWidth - 2f, bottom - 2f, fillPaint)
        }
        fillPaint.color = FENCE_LIGHT
        for (post in posts) {
            canvas.drawRect(post + 2f, top + 9f, post + 4f, bottom - 5f, fillPaint)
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
            drawFlower(
                canvas,
                left + width * 0.28f,
                top + height * 0.28f,
                0.45f,
                PINK,
                withStem = false,
            )
            drawFlower(
                canvas,
                right - width * 0.34f,
                top + height * 0.42f,
                0.4f,
                Color.WHITE,
                withStem = false,
            )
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
        val running = engine.state == GameEngine.State.RUNNING && engine.isOnGround && !ducking
        val phase = animationSeconds * 10f
        val bob = if (running) -(abs(sin(phase * 2f)) * 2f).toInt() else 0
        canvas.save()
        canvas.translate(CAT_X, engine.groundY - engine.jumpOffset + bob.toFloat())
        if (ducking) canvas.scale(1f, 0.48f) else canvas.scale(0.9f, 1f)
        drawCatShape(canvas, running, phase)
        canvas.restore()
    }

    private fun drawCatShape(canvas: Canvas, running: Boolean, phase: Float) {
        val airborne = !engine.isOnGround
        val frontOffset = if (running) {
            (cos(phase) * 3f).toInt()
        } else if (airborne) {
            -2
        } else {
            0
        }
        val backOffset = if (running) -frontOffset else if (airborne) 2 else 0
        val frontLift = if (running) {
            (max(0f, sin(phase)) * 4f).toInt()
        } else if (airborne) {
            5
        } else {
            0
        }
        val backLift = if (running) {
            (max(0f, sin(phase + PI.toFloat())) * 4f).toInt()
        } else if (airborne) {
            5
        } else {
            0
        }
        val tailShift = if (running) (sin(phase) * 2f).toInt() else 0
        val headBob = if (running) sin(phase * 2f).toInt() else 0
        val blinking = running && animationSeconds > 0.5f && (animationSeconds % 3.5f) < 0.12f
        val tailY = tailShift.toFloat()

        pixelRect(canvas, 4f, -20f + tailY, 14f, -14f + tailY, ORANGE_DARK)
        pixelRect(canvas, -2f, -32f + tailY, 8f, -18f + tailY, ORANGE_DARK)
        pixelRect(canvas, -4f, -44f + tailY, 8f, -30f + tailY, ORANGE_DARK)
        pixelRect(canvas, -4f, -54f + tailY, 10f, -42f + tailY, ORANGE_DARK)
        pixelRect(canvas, 0f, -20f + tailY, 10f, -16f + tailY, ORANGE)
        pixelRect(canvas, -2f, -32f + tailY, 6f, -20f + tailY, ORANGE)
        pixelRect(canvas, -2f, -44f + tailY, 6f, -32f + tailY, ORANGE)
        pixelRect(canvas, 0f, -52f + tailY, 8f, -44f + tailY, ORANGE)
        pixelRect(canvas, -2f, -28f + tailY, 6f, -25f + tailY, ORANGE_DARK)
        pixelRect(canvas, -2f, -40f + tailY, 6f, -37f + tailY, ORANGE_DARK)
        pixelRect(canvas, -4f, -54f + tailY, 10f, -50f + tailY, CREAM)

        drawCatLeg(canvas, 14f + backOffset.toFloat(), backLift)
        drawCatLeg(canvas, 35f + frontOffset.toFloat(), frontLift)

        pixelRect(canvas, 6f, -31f, 50f, -6f, ORANGE_DARK)
        pixelRect(canvas, 10f, -35f, 46f, -27f, ORANGE_DARK)
        pixelRect(canvas, 9f, -28f, 47f, -9f, ORANGE)
        pixelRect(canvas, 13f, -32f, 43f, -26f, ORANGE)
        pixelRect(canvas, 20f, -16f, 43f, -9f, CREAM)
        pixelRect(canvas, 15f, -28f, 19f, -19f, ORANGE_DARK)
        pixelRect(canvas, 24f, -30f, 28f, -20f, ORANGE_DARK)
        pixelRect(canvas, 33f, -28f, 37f, -20f, ORANGE_DARK)
        pixelRect(canvas, 11f, -25f, 15f, -22f, CREAM)

        canvas.save()
        canvas.translate(0f, headBob.toFloat())
        pixelRect(canvas, 31f, -42f, 47f, -36f, ORANGE_DARK)
        pixelRect(canvas, 31f, -52f, 35f, -42f, ORANGE_DARK)
        pixelRect(canvas, 39f, -48f, 47f, -42f, ORANGE_DARK)
        pixelRect(canvas, 47f, -46f, 63f, -36f, ORANGE_DARK)
        pixelRect(canvas, 53f, -52f, 63f, -42f, ORANGE_DARK)
        pixelRect(canvas, 47f, -48f, 55f, -42f, ORANGE_DARK)
        pixelRect(canvas, 34f, -49f, 38f, -44f, ORANGE)
        pixelRect(canvas, 56f, -49f, 60f, -44f, ORANGE)
        pixelRect(canvas, 35f, -48f, 37f, -45f, PINK)
        pixelRect(canvas, 57f, -48f, 59f, -45f, PINK)

        pixelRect(canvas, 32f, -46f, 60f, -22f, ORANGE_DARK)
        pixelRect(canvas, 28f, -42f, 64f, -26f, ORANGE_DARK)
        pixelRect(canvas, 35f, -43f, 57f, -25f, ORANGE)
        pixelRect(canvas, 31f, -39f, 61f, -29f, ORANGE)
        pixelRect(canvas, 38f, -43f, 42f, -35f, ORANGE_DARK)
        pixelRect(canvas, 46f, -43f, 50f, -33f, ORANGE_DARK)
        pixelRect(canvas, 54f, -43f, 58f, -35f, ORANGE_DARK)
        pixelRect(canvas, 32f, -29f, 38f, -25f, CREAM)
        pixelRect(canvas, 54f, -29f, 60f, -25f, CREAM)

        if (blinking) {
            pixelRect(canvas, 38f, -33f, 45f, -31f, EYE_DARK)
            pixelRect(canvas, 50f, -33f, 57f, -31f, EYE_DARK)
        } else {
            pixelRect(canvas, 37f, -36f, 45f, -28f, Color.WHITE)
            pixelRect(canvas, 49f, -36f, 57f, -28f, Color.WHITE)
            pixelRect(canvas, 40f, -34f, 44f, -30f, EYE_GREEN)
            pixelRect(canvas, 52f, -34f, 56f, -30f, EYE_GREEN)
            pixelRect(canvas, 42f, -34f, 44f, -30f, EYE_DARK)
            pixelRect(canvas, 54f, -34f, 56f, -30f, EYE_DARK)
            pixelRect(canvas, 40f, -34f, 41f, -32f, Color.WHITE)
            pixelRect(canvas, 52f, -34f, 53f, -32f, Color.WHITE)
        }

        pixelRect(canvas, 55f, -27f, 64f, -20f, CREAM)
        pixelRect(canvas, 59f, -28f, 63f, -24f, PINK)
        pixelRect(canvas, 58f, -23f, 61f, -21f, EYE_DARK)
        pixelRect(canvas, 54f, -21f, 58f, -19f, EYE_DARK)
        pixelRect(canvas, 61f, -29f, 73f, -27f, WHISKER)
        pixelRect(canvas, 61f, -24f, 73f, -22f, WHISKER)
        pixelRect(canvas, 27f, -29f, 33f, -27f, WHISKER)
        pixelRect(canvas, 27f, -24f, 33f, -22f, WHISKER)
        canvas.restore()
    }

    private fun drawCatLeg(canvas: Canvas, x: Float, lift: Int) {
        val liftY = lift.toFloat()
        pixelRect(canvas, x - 1f, -14f, x + 9f, -liftY - 2f, ORANGE_DARK)
        pixelRect(canvas, x + 1f, -12f, x + 7f, -liftY - 4f, ORANGE)
        pixelRect(canvas, x - 2f, -liftY - 4f, x + 10f, -liftY, ORANGE_DARK)
        pixelRect(canvas, x, -liftY - 3f, x + 8f, -liftY - 1f, CREAM)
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
        const val FIREWORK_DURATION = 2.4f
        const val FIREWORK_SPAWN_WINDOW = 0.65f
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
        val FLOWER_DARK = Color.rgb(76, 105, 72)
        val FLOWER_LIGHT = Color.rgb(255, 241, 214)
        val FLOWER_PURPLE = Color.rgb(178, 132, 210)
        val FENCE = Color.rgb(197, 139, 90)
        val FENCE_DARK = Color.rgb(107, 70, 52)
        val FENCE_LIGHT = Color.rgb(222, 170, 112)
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
        val FIREWORK_COLORS = intArrayOf(
            Color.rgb(255, 214, 112),
            Color.rgb(244, 143, 177),
            Color.rgb(255, 255, 255),
            Color.rgb(129, 199, 132),
            Color.rgb(116, 185, 255),
            Color.rgb(255, 158, 92),
        )
        val EYE_GREEN = Color.rgb(117, 183, 92)
        val EYE_DARK = Color.rgb(66, 45, 45)
        val WHISKER = Color.rgb(110, 75, 55)
        val COUNTER_BACKGROUND = Color.argb(225, 255, 255, 255)
        val OVERLAY = Color.argb(185, 255, 243, 214)
        val TEXT_DARK = Color.rgb(67, 55, 48)
        val TEXT_MUTED = Color.rgb(125, 105, 88)

    }
}
