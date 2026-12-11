package ar.edu.dai.robotmonitor.data

import ar.edu.dai.robotmonitor.local.RobotEntity

object OperationRules {
    const val CRITICAL_BATTERY = 20
    const val MAX_TELEMETRY_AGE_MS = 30_000L

    fun isCritical(r: RobotEntity) = r.status == "ERROR" || r.battery < CRITICAL_BATTERY

    fun ageSeconds(r: RobotEntity, now: Long) = ((now - r.updatedAt) / 1000L).coerceAtLeast(0)

    /** Motivo por el que no se puede solicitar, o null si se cumplen las cuatro condiciones. */
    fun blockReason(r: RobotEntity, now: Long, inProgress: Boolean): String? = when {
        inProgress -> "Ya hay una solicitud en curso para este robot"
        r.status != "IDLE" -> "El robot no está en estado IDLE (${r.status})"
        r.battery < CRITICAL_BATTERY -> "Batería insuficiente (${r.battery}% < $CRITICAL_BATTERY%)"
        now - r.updatedAt > MAX_TELEMETRY_AGE_MS ->
            "Telemetría desactualizada (${ageSeconds(r, now)}s > ${MAX_TELEMETRY_AGE_MS / 1000}s)"
        else -> null
    }
}
