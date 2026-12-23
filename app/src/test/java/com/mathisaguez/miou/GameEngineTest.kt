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
}
