package net.tjalp.nexus.server

import java.util.Locale

/**
 * Evaluates server TPS and MSPT samples with hysteresis to avoid transient lag spike flapping.
 */
class ServerHealthEvaluator(
    private val tpsThreshold: Double = 17.0,
    private val msptThreshold: Double = 55.0,
    private val requiredConsecutiveSamples: Int = 2
) {
    init {
        require(requiredConsecutiveSamples >= 1) { "requiredConsecutiveSamples must be >= 1" }
    }

    data class Evaluation(
        val status: ServerHealthStatus,
        val changed: Boolean,
        val reason: String?
    )

    var currentStatus: ServerHealthStatus = ServerHealthStatus.HEALTHY
        private set

    private var consecutiveUnhealthy = 0
    private var consecutiveHealthy = 0

    fun evaluate(tps1m: Double, mspt: Double): Evaluation {
        val unhealthyReason = computeUnhealthyReason(tps1m, mspt)

        if (unhealthyReason != null) {
            consecutiveHealthy = 0
            consecutiveUnhealthy++

            if (currentStatus == ServerHealthStatus.HEALTHY && consecutiveUnhealthy >= requiredConsecutiveSamples) {
                currentStatus = ServerHealthStatus.UNHEALTHY
                return Evaluation(ServerHealthStatus.UNHEALTHY, changed = true, reason = unhealthyReason)
            }

            return Evaluation(currentStatus, changed = false, reason = if (currentStatus == ServerHealthStatus.UNHEALTHY) unhealthyReason else null)
        } else {
            consecutiveUnhealthy = 0
            consecutiveHealthy++

            if (currentStatus == ServerHealthStatus.UNHEALTHY && consecutiveHealthy >= requiredConsecutiveSamples) {
                currentStatus = ServerHealthStatus.HEALTHY
                return Evaluation(ServerHealthStatus.HEALTHY, changed = true, reason = null)
            }

            return Evaluation(currentStatus, changed = false, reason = null)
        }
    }

    private fun computeUnhealthyReason(tps1m: Double, mspt: Double): String? {
        if (!tps1m.isFinite() || !mspt.isFinite()) {
            return "Invalid tick metrics"
        }

        val issues = mutableListOf<String>()
        if (tps1m < tpsThreshold) {
            issues += "Low TPS (${String.format(Locale.ROOT, "%.1f", tps1m)})"
        }
        if (mspt > msptThreshold) {
            issues += "High MSPT (${String.format(Locale.ROOT, "%.1f", mspt)}ms)"
        }

        return if (issues.isEmpty()) null else issues.joinToString(", ")
    }
}
