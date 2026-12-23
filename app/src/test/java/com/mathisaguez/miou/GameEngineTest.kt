package com.mathisaguez.miou

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GameEngineTest {
    @Test
    fun startsInReadyState() {
        val engine = GameEngine()

        assertEquals(GameEngine.State.READY, engine.state)
        assertEquals(0, engine.currentMeters)
        assertTrue(engine.obstacles.isEmpty())
    }

    @Test
    fun jumpLeavesTheGroundAndLands() {
        val engine = GameEngine(random = { 0.5f })
        engine.configure(360f, 640f)
        engine.start()

        engine.jump()
        engine.update(0.1f)
        assertTrue(engine.jumpOffset > 0f)
        assertFalse(engine.isOnGround)

        engine.update(1f)
        assertTrue(engine.isOnGround)
    }

    @Test
    fun distanceAndSpeedIncreaseWhileRunning() {
        val engine = GameEngine(random = { 0.5f })
        engine.configure(360f, 640f)
        engine.start()
        val initialSpeed = engine.speed

        repeat(60) { engine.update(1f / 60f) }

        assertTrue(engine.distanceMeters > 0f)
        assertTrue(engine.speed >= initialSpeed)
        assertEquals(GameEngine.State.RUNNING, engine.state)
    }

    @Test
    fun duckingMakesTheCatSmaller() {
        val engine = GameEngine(random = { 0.5f })
        engine.configure(360f, 640f)
        engine.start()
        val standingHeight = engine.catBounds().bottom - engine.catBounds().top

        engine.setDucking(true)
        val duckingHeight = engine.catBounds().bottom - engine.catBounds().top

        assertTrue(engine.ducking)
        assertTrue(duckingHeight < standingHeight)
        engine.jump()
        assertFalse(engine.ducking)
    }

    @Test
    fun collisionEndsTheGameAndUpdatesTheRecord() {
        val engine = GameEngine(initialBestMeters = 0, random = { 0.5f })
        engine.configure(360f, 640f)
        engine.start()
        var frames = 0

        while (engine.state == GameEngine.State.RUNNING && frames < 600) {
            engine.update(1f / 60f)
            frames++
        }

        assertEquals(GameEngine.State.GAME_OVER, engine.state)
        assertTrue(engine.currentMeters > 0)
        assertEquals(engine.currentMeters, engine.bestMeters)
        assertTrue(engine.isNewRecord)
    }

    @Test
    fun previousRecordIsPreservedWhenItIsNotBeaten() {
        val engine = GameEngine(initialBestMeters = 1_000, random = { 0.5f })
        engine.configure(360f, 640f)
        engine.start()
        var frames = 0

        while (engine.state == GameEngine.State.RUNNING && frames < 600) {
            engine.update(1f / 60f)
            frames++
        }

        assertEquals(GameEngine.State.GAME_OVER, engine.state)
        assertEquals(1_000, engine.bestMeters)
        assertFalse(engine.isNewRecord)
    }

    @Test
    fun largeBushesAreGenerated() {
        val randomValues = ArrayDeque(listOf(0f, 0.99f, 0.99f, 0.5f))
        val engine = GameEngine(random = { randomValues.removeFirst() })
        engine.configure(360f, 640f)
        engine.start()

        engine.update(2.2f)

        val bush = engine.obstacles.single()
        assertTrue(bush.large)
        assertTrue(bush.height >= 52f)
        assertTrue(bush.width >= 48f)
    }

    @Test
    fun fencesAreGeneratedInLandscape() {
        val engine = GameEngine(random = { 0f })
        engine.configure(640f, 360f)
        assertEquals(640f, engine.width, 0.001f)
        assertEquals(288f, engine.groundY, 0.001f)
        engine.start()
        var fenceSeen = false
        var frames = 0

        while (!fenceSeen && engine.state == GameEngine.State.RUNNING && frames < 900) {
            val nextObstacle = engine.obstacles
                .filter { it.x + it.width > 60f }
                .minByOrNull { it.x }
            if (nextObstacle != null) {
                when (nextObstacle.type) {
                    GameEngine.ObstacleType.BUSH, GameEngine.ObstacleType.FENCE -> {
                        if (nextObstacle.x in 80f..150f && engine.isOnGround) engine.jump()
                    }
                    GameEngine.ObstacleType.PIGEON_LOW -> engine.setDucking(nextObstacle.x < 150f)
                    GameEngine.ObstacleType.PIGEON_HIGH -> engine.setDucking(false)
                }
            } else {
                engine.setDucking(false)
            }
            if (engine.obstacles.any { it.type == GameEngine.ObstacleType.FENCE }) fenceSeen = true
            engine.update(1f / 60f)
            frames++
        }

        assertTrue(fenceSeen)
    }

    @Test
    fun groupedFencesAreSpawnedTogether() {
        val engine = GameEngine(random = { 0f })
        engine.configure(640f, 360f)
        engine.start()
        var groupSeen = false
        var frames = 0

        while (engine.currentMeters < 130 && engine.state == GameEngine.State.RUNNING && frames < 3600) {
            val nextObstacle = engine.obstacles
                .filter { it.x + it.width > 60f }
                .minByOrNull { it.x }
            if (nextObstacle != null && nextObstacle.x in 80f..150f && engine.isOnGround) {
                engine.jump()
            }
            val sorted = engine.obstacles.sortedBy { it.x }
            for (index in 0 until sorted.size - 1) {
                val first = sorted[index]
                val second = sorted[index + 1]
                if (first.type == GameEngine.ObstacleType.FENCE &&
                    second.type == GameEngine.ObstacleType.FENCE &&
                    second.x > first.x &&
                    second.x - (first.x + first.width) <= 3f
                ) {
                    groupSeen = true
                }
            }
            engine.update(1f / 60f)
            frames++
        }

        assertEquals(GameEngine.State.RUNNING, engine.state)
        assertTrue(groupSeen)
        assertTrue(engine.currentMeters >= 130)
    }
}
