package net.tjalp.nexus.server

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ServerHealthEvaluatorTest {

    @Test
    fun `requires consecutive unhealthy samples before degrading and recovering`() {
        val evaluator = ServerHealthEvaluator(tpsThreshold = 17.0, msptThreshold = 55.0, requiredConsecutiveSamples = 2)

        // Single lag spike should not degrade immediately
        val spike = evaluator.evaluate(tps1m = 15.0, mspt = 40.0)
        assertEquals(ServerHealthStatus.HEALTHY, spike.status)
        assertFalse(spike.changed)

        // Recovery before second unhealthy sample resets streak
        val backNormal = evaluator.evaluate(tps1m = 19.8, mspt = 20.0)
        assertEquals(ServerHealthStatus.HEALTHY, backNormal.status)
        assertFalse(backNormal.changed)

        // Two consecutive unhealthy samples trigger UNHEALTHY
        assertFalse(evaluator.evaluate(tps1m = 16.0, mspt = 60.0).changed)
        val degraded = evaluator.evaluate(tps1m = 15.2, mspt = 62.5)
        assertEquals(ServerHealthStatus.UNHEALTHY, degraded.status)
        assertTrue(degraded.changed)
        assertNotNull(degraded.reason)

        // Single healthy sample is not enough to recover
        val singleGood = evaluator.evaluate(tps1m = 20.0, mspt = 15.0)
        assertEquals(ServerHealthStatus.UNHEALTHY, singleGood.status)
        assertFalse(singleGood.changed)

        // Second consecutive healthy sample recovers to HEALTHY
        val recovered = evaluator.evaluate(tps1m = 20.0, mspt = 14.0)
        assertEquals(ServerHealthStatus.HEALTHY, recovered.status)
        assertTrue(recovered.changed)
        assertNull(recovered.reason)
    }

    @Test
    fun `non-finite metrics trigger unhealthy evaluation`() {
        val evaluator = ServerHealthEvaluator(requiredConsecutiveSamples = 1)
        val result = evaluator.evaluate(tps1m = Double.NaN, mspt = 10.0)
        assertEquals(ServerHealthStatus.UNHEALTHY, result.status)
        assertTrue(result.changed)
    }
}
