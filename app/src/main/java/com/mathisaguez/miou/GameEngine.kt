package com.mathisaguez.miou

import kotlin.math.max
import kotlin.math.min
import kotlin.random.Random

class GameEngine(
    initialBestMeters: Int = 0,
    private val random: () -> Float = { Random.Default.nextFloat() },
) {
    enum class State {
        READY,
        RUNNING,
        GAME_OVER,
    }

    enum class ObstacleType {
        BUSH,
        FENCE,
        PIGEON_HIGH,
        PIGEON_LOW,
    }

    data class Obstacle(
        val type: ObstacleType,
        var x: Float,
        val width: Float,
        val height: Float,
        val bottomOffset: Float,
        val large: Boolean = false,
    )

    data class Rect(
        val left: Float,
        val top: Float,
        val right: Float,
        val bottom: Float,
    ) {
        fun overlaps(other: Rect): Boolean =
            left < other.right && right > other.left && top < other.bottom && bottom > other.top
    }

    var width: Float = DEFAULT_WIDTH
        private set
    var height: Float = DEFAULT_HEIGHT
        private set
    var groundY: Float = DEFAULT_HEIGHT - GROUND_MARGIN
        private set
    var state: State = State.READY
        private set
    var distanceMeters: Float = 0f
        private set
    var bestMeters: Int = max(0, initialBestMeters)
        private set
    var speed: Float = BASE_SPEED
        private set
    var jumpOffset: Float = 0f
        private set
    var ducking: Boolean = false
        private set
    var isNewRecord: Boolean = false
        private set

    val currentMeters: Int
        get() = distanceMeters.toInt()

    val displayedBestMeters: Int
        get() = max(bestMeters, currentMeters)

    val isOnGround: Boolean
        get() = jumpOffset <= 0.01f

    val obstacles: List<Obstacle>
        get() = obstacleList

    private val obstacleList = mutableListOf<Obstacle>()
    private var verticalSpeed = 0f
    private var nextSpawnDistance = FIRST_SPAWN_DISTANCE

    fun configure(width: Float, height: Float) {
        require(width > 0f && height > GROUND_MARGIN + 120f) { "Invalid game size" }
        this.width = width
        this.height = height
        groundY = height - GROUND_MARGIN
    }

    fun start() {
        if (state == State.RUNNING) return
        distanceMeters = 0f
        speed = BASE_SPEED
        jumpOffset = 0f
        verticalSpeed = 0f
        ducking = false
        isNewRecord = false
        nextSpawnDistance = FIRST_SPAWN_DISTANCE
        obstacleList.clear()
        state = State.RUNNING
    }

    fun jump() {
        if (state != State.RUNNING || !isOnGround) return
        verticalSpeed = JUMP_SPEED
        ducking = false
    }

    fun setDucking(value: Boolean) {
        if (state != State.RUNNING) {
            ducking = false
            return
        }
        ducking = value && isOnGround
    }

    fun update(deltaSeconds: Float) {
        if (state != State.RUNNING || deltaSeconds <= 0f) return
        var remaining = deltaSeconds
        while (remaining > 0.00001f && state == State.RUNNING) {
            val step = min(remaining, MAX_UPDATE_STEP)
            updateStep(step)
            remaining -= step
        }
    }

    fun catBounds(): Rect {
        val height = if (ducking && isOnGround) DUCK_HEIGHT else CAT_HEIGHT
        val width = if (ducking && isOnGround) DUCK_WIDTH else CAT_WIDTH
        val bottom = groundY - jumpOffset
        return Rect(
            left = CAT_X + COLLISION_INSET,
            top = bottom - height + COLLISION_INSET,
            right = CAT_X + width - COLLISION_INSET,
            bottom = bottom - COLLISION_INSET,
        )
    }

    fun obstacleBounds(obstacle: Obstacle): Rect {
        val bottom = groundY - obstacle.bottomOffset
        return Rect(
            left = obstacle.x + COLLISION_INSET,
            top = bottom - obstacle.height + COLLISION_INSET,
            right = obstacle.x + obstacle.width - COLLISION_INSET,
            bottom = bottom - COLLISION_INSET,
        )
    }

    private fun updateStep(deltaSeconds: Float) {
        distanceMeters += speed * deltaSeconds / METERS_PER_SPEED_UNIT
        speed = BASE_SPEED + min(distanceMeters * SPEED_GAIN_PER_METER, MAX_SPEED_BONUS)

        if (distanceMeters >= nextSpawnDistance) spawnObstacle()

        if (jumpOffset > 0f || verticalSpeed > 0f) {
            jumpOffset += verticalSpeed * deltaSeconds
            verticalSpeed -= GRAVITY * deltaSeconds
            if (jumpOffset <= 0f && verticalSpeed <= 0f) {
                jumpOffset = 0f
                verticalSpeed = 0f
                ducking = false
            }
        }

        val movement = speed * deltaSeconds
        val iterator = obstacleList.iterator()
        while (iterator.hasNext()) {
            val obstacle = iterator.next()
            obstacle.x -= movement
            if (obstacle.x + obstacle.width < -OBSTACLE_CLEANUP_MARGIN) iterator.remove()
        }

        if (obstacleList.any { obstacleBounds(it).overlaps(catBounds()) }) endGame()
    }

    private fun spawnObstacle() {
        val difficulty = min(distanceMeters / DIFFICULTY_DISTANCE, 1f)
        val typeRoll = if (distanceMeters < PIGEON_MIN_DISTANCE) 1f else random()
        val type = when {
            distanceMeters < PIGEON_MIN_DISTANCE -> ObstacleType.BUSH
            typeRoll < 0.12f + difficulty * 0.08f -> ObstacleType.FENCE
            typeRoll < 0.37f + difficulty * 0.35f -> {
                if (random() < 0.6f) ObstacleType.PIGEON_LOW else ObstacleType.PIGEON_HIGH
            }
            else -> ObstacleType.BUSH
        }

        when (type) {
            ObstacleType.BUSH -> {
                if (groupRequested(difficulty)) {
                    spawnGroup(type)
                } else {
                    val largeBush = random() < 0.15f + difficulty * 0.25f
                    val obstacleWidth = if (largeBush) 48f + random() * 20f else 28f + random() * 16f
                    val obstacleHeight = if (largeBush) 52f + random() * 24f else 30f + random() * 18f
                    obstacleList += Obstacle(
                        type = type,
                        x = width + 12f,
                        width = obstacleWidth,
                        height = obstacleHeight,
                        bottomOffset = 0f,
                        large = largeBush,
                    )
                }
            }
            ObstacleType.FENCE -> {
                if (groupRequested(difficulty)) {
                    spawnGroup(type)
                } else {
                    obstacleList += Obstacle(
                        type = type,
                        x = width + 12f,
                        width = 54f + random() * 18f,
                        height = 42f + random() * 14f,
                        bottomOffset = 0f,
                    )
                }
            }
            ObstacleType.PIGEON_LOW, ObstacleType.PIGEON_HIGH -> {
                obstacleList += Obstacle(
                    type = type,
                    x = width + 12f,
                    width = PIGEON_WIDTH,
                    height = PIGEON_HEIGHT,
                    bottomOffset = if (type == ObstacleType.PIGEON_LOW) LOW_PIGEON_OFFSET else HIGH_PIGEON_OFFSET,
                )
            }
        }

        val gap = 24f - difficulty * 10f + random() * 14f
        nextSpawnDistance = distanceMeters + max(MIN_SPAWN_GAP, gap)
    }

    private fun groupRequested(difficulty: Float): Boolean =
        distanceMeters >= GROUP_MIN_DISTANCE && random() < GROUP_CHANCE + difficulty * 0.35f

    private fun spawnGroup(type: ObstacleType) {
        val groupSize = 2 + (if (random() < 0.5f) 1 else 0) + (if (random() < 0.25f) 1 else 0)
        var nextX = width + 12f
        var totalWidth = 0f
        var index = 0
        while (index < groupSize) {
            val memberWidth = if (type == ObstacleType.FENCE) 36f + random() * 10f else 24f + random() * 10f
            if (totalWidth > 0f && totalWidth + memberWidth - GROUP_OVERLAP > MAX_GROUP_WIDTH) break
            val memberHeight = if (type == ObstacleType.FENCE) 42f + random() * 8f else 30f + random() * 14f
            obstacleList += Obstacle(
                type = type,
                x = nextX,
                width = memberWidth,
                height = memberHeight,
                bottomOffset = 0f,
            )
            totalWidth += memberWidth - GROUP_OVERLAP
            nextX += memberWidth - GROUP_OVERLAP
            index++
        }
    }

    private fun endGame() {
        state = State.GAME_OVER
        ducking = false
        if (currentMeters > bestMeters) {
            bestMeters = currentMeters
            isNewRecord = true
        }
    }

    private companion object {
        const val DEFAULT_WIDTH = 640f
        const val DEFAULT_HEIGHT = 360f
        const val GROUND_MARGIN = 72f
        const val BASE_SPEED = 220f
        const val MAX_SPEED_BONUS = 220f
        const val SPEED_GAIN_PER_METER = 1.4f
        const val METERS_PER_SPEED_UNIT = 24f
        const val FIRST_SPAWN_DISTANCE = 16f
        const val PIGEON_MIN_DISTANCE = 25f
        const val DIFFICULTY_DISTANCE = 250f
        const val MIN_SPAWN_GAP = 14f
        const val JUMP_SPEED = 620f
        const val GRAVITY = 1500f
        const val MAX_UPDATE_STEP = 1f / 120f
        const val CAT_X = 42f
        const val CAT_WIDTH = 58f
        const val CAT_HEIGHT = 50f
        const val DUCK_WIDTH = 66f
        const val DUCK_HEIGHT = 24f
        const val COLLISION_INSET = 5f
        const val PIGEON_WIDTH = 46f
        const val PIGEON_HEIGHT = 34f
        const val LOW_PIGEON_OFFSET = 28f
        const val HIGH_PIGEON_OFFSET = 88f
        const val OBSTACLE_CLEANUP_MARGIN = 20f
        const val GROUP_MIN_DISTANCE = 75f
        const val GROUP_CHANCE = 0.18f
        const val GROUP_OVERLAP = 2f
        const val MAX_GROUP_WIDTH = 140f
    }
}
