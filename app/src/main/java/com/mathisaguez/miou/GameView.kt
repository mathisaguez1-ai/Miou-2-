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

    private var soundPool: SoundPool? = null
    private var loserSoundId = 0
    private var loserSoundLoaded = false
    private var pendingLoserSound = false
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
            .setMaxStreams(2)
            .setAudioAttributes(audioAttributes)
            .build()
        soundPool?.setOnLoadCompleteListener { _, soundId, status ->
            if (status == 0 && soundId != 0) {
                when (soundId) {
                    loserSoundId -> loserSoundLoaded = true
                    fireworkSoundId -> fireworkSoundLoaded = true
                }
                if (pendingLoserSound && loserSoundLoaded) {
                    pendingLoserSound = false
                    playLoserSound()
                }
                if (pendingFireworkSound && fireworkSoundLoaded) {
                    pendingFireworkSound = false
                    playFireworkSound()
                }
            }
        }
        loserSoundId = soundPool?.load(context, R.raw.loser_sound, 1) ?: 0
        fireworkSoundId = soundPool?.load(context, R.raw.firework_sound, 1) ?: 0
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
                    playLoserSound()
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

    private fun playLoserSound() {
        if (loserSoundLoaded) {
            soundPool?.play(loserSoundId, 1f, 1f, 1, 0, 1f)
        } else {
            pendingLoserSound = true
        }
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
        fireworkRockets.clear()
        fireworkParticles.clear()
    }

    private fun startFireworks() {
        resetFireworks()
        fireworksActive = true
        nextRocketAt = 0.05f
        playFireworkSound()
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
            val flowerY = engine.groundY + 12f
            strokePaint.color = STEM
            strokePaint.strokeWidth = 2f
            canvas.drawLine(x + 8f, engine.groundY + 30f, x + 8f, flowerY, strokePaint)
            fillPaint.color = STEM
            canvas.drawCircle(x + 12f, engine.groundY + 22f, 3f, fillPaint)
            fillPaint.color = when (index % 3) {
                0 -> PINK
                1 -> Color.WHITE
                else -> Color.rgb(186, 104, 200)
            }
            canvas.drawCircle(x + 4f, flowerY - 2f, 3.5f, fillPaint)
            canvas.drawCircle(x + 12f, flowerY - 2f, 3.5f, fillPaint)
            canvas.drawCircle(x + 8f, flowerY - 7f, 3.5f, fillPaint)
            canvas.drawCircle(x + 8f, flowerY + 2f, 3.5f, fillPaint)
            fillPaint.color = SUN
            canvas.drawCircle(x + 8f, flowerY - 2.5f, 2.5f, fillPaint)
            x += 90f
            index++
        }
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
        val bob = if (running) -abs(sin(animationSeconds * 8f)) * 2f else 0f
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
        val blinking = (animationSeconds + 1.3f) % 4.2f < 0.12f

        fillPaint.color = ORANGE_DARK
        canvas.drawRect(2f, -22f + tailShift, 14f, -14f + tailShift, fillPaint)
        canvas.drawRect(-4f, -34f + tailShift, 8f, -18f + tailShift, fillPaint)
        canvas.drawRect(-4f, -46f + tailShift, 10f, -32f + tailShift, fillPaint)
        canvas.drawRect(2f, -52f + tailShift, 14f, -44f + tailShift, fillPaint)
        fillPaint.color = ORANGE
        canvas.drawRect(0f, -20f + tailShift, 10f, -16f + tailShift, fillPaint)
        canvas.drawRect(-2f, -32f + tailShift, 6f, -20f + tailShift, fillPaint)
        canvas.drawRect(-2f, -44f + tailShift, 8f, -34f + tailShift, fillPaint)
        canvas.drawRect(4f, -50f + tailShift, 12f, -46f + tailShift, fillPaint)
        fillPaint.color = ORANGE_DARK
        canvas.drawRect(-2f, -28f + tailShift, 6f, -25f + tailShift, fillPaint)
        canvas.drawRect(-2f, -40f + tailShift, 8f, -37f + tailShift, fillPaint)
        fillPaint.color = CREAM
        canvas.drawRect(4f, -52f + tailShift, 14f, -48f + tailShift, fillPaint)

        if (engine.isOnGround) {
            fillPaint.color = ORANGE_DARK
            canvas.drawRect(14f + legShift, -13f, 21f + legShift, -2f, fillPaint)
            canvas.drawRect(35f - legShift, -13f, 42f - legShift, -2f, fillPaint)
            canvas.drawRect(12f + legShift, -4f, 23f + legShift, 0f, fillPaint)
            canvas.drawRect(33f - legShift, -4f, 44f - legShift, 0f, fillPaint)
            fillPaint.color = CREAM
            canvas.drawRect(16f + legShift, -11f, 20f + legShift, -3f, fillPaint)
            canvas.drawRect(37f - legShift, -11f, 41f - legShift, -3f, fillPaint)
        } else {
            fillPaint.color = ORANGE_DARK
            canvas.drawRect(15f, -16f, 23f, -8f, fillPaint)
            canvas.drawRect(36f, -16f, 44f, -8f, fillPaint)
            canvas.drawRect(20f, -9f, 28f, -5f, fillPaint)
            canvas.drawRect(40f, -9f, 48f, -5f, fillPaint)
            fillPaint.color = CREAM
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
        canvas.drawRect(26f, -36f, 31f, -30f, fillPaint)
        canvas.drawRect(26f, -28f, 31f, -23f, fillPaint)
        fillPaint.color = ORANGE_DARK
        canvas.drawRect(38f, -43f, 42f, -35f, fillPaint)
        canvas.drawRect(46f, -43f, 50f, -33f, fillPaint)
        canvas.drawRect(54f, -43f, 58f, -35f, fillPaint)
        fillPaint.color = CREAM
        canvas.drawRect(32f, -29f, 38f, -25f, fillPaint)
        canvas.drawRect(54f, -29f, 60f, -25f, fillPaint)

        if (blinking) {
            fillPaint.color = EYE_DARK
            canvas.drawRect(37f, -33f, 45f, -31f, fillPaint)
            canvas.drawRect(49f, -33f, 57f, -31f, fillPaint)
        } else {
            fillPaint.color = Color.WHITE
            canvas.drawRect(37f, -36f, 45f, -28f, fillPaint)
            canvas.drawRect(49f, -36f, 57f, -28f, fillPaint)
            fillPaint.color = EYE_GREEN
            canvas.drawRect(40f, -34f, 44f, -30f, fillPaint)
            canvas.drawRect(52f, -34f, 56f, -30f, fillPaint)
            fillPaint.color = EYE_DARK
            canvas.drawRect(42f, -34f, 44f, -30f, fillPaint)
            canvas.drawRect(54f, -34f, 56f, -30f, fillPaint)
            fillPaint.color = Color.WHITE
            canvas.drawRect(40f, -34f, 41.5f, -32.5f, fillPaint)
            canvas.drawRect(52f, -34f, 53.5f, -32.5f, fillPaint)
        }

        fillPaint.color = CREAM
        canvas.drawRect(55f, -27f, 64f, -20f, fillPaint)
        fillPaint.color = PINK
        canvas.drawRect(59f, -28f, 63f, -24f, fillPaint)
        fillPaint.color = EYE_DARK
        canvas.drawRect(58f, -23f, 61f, -21f, fillPaint)
        canvas.drawRect(54f, -21f, 58f, -19f, fillPaint)
        fillPaint.color = WHISKER
        canvas.drawRect(56f, -25f, 57.5f, -23.5f, fillPaint)
        canvas.drawRect(61.5f, -25f, 63f, -23.5f, fillPaint)
        canvas.drawRect(61f, -29f, 73f, -27f, fillPaint)
        canvas.drawRect(61f, -24f, 73f, -22f, fillPaint)
        canvas.drawRect(27f, -29f, 33f, -27f, fillPaint)
        canvas.drawRect(27f, -24f, 33f, -22f, fillPaint)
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
