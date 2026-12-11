package ar.edu.dai.robotmonitor

import ar.edu.dai.robotmonitor.data.OperationRules
import ar.edu.dai.robotmonitor.local.RobotEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OperationRulesTest {
    private val now = 1_000_000L
    private fun robot(status: String = "IDLE", battery: Int = 50, ageMs: Long = 0) =
        RobotEntity("R1", "n", "s", battery, status, now - ageMs)

    @Test fun critico_porError() = assertTrue(OperationRules.isCritical(robot("ERROR", 90)))
    @Test fun critico_bateriaMenorA20() = assertTrue(OperationRules.isCritical(robot(battery = 19)))
    @Test fun noCritico_bateriaExactamente20() = assertFalse(OperationRules.isCritical(robot(battery = 20)))
    @Test fun noCritico_working() = assertFalse(OperationRules.isCritical(robot("WORKING", 50)))

    @Test fun permitido_cuandoSeCumplenLasCuatro() =
        assertNull(OperationRules.blockReason(robot(), now, false))
    @Test fun bloqueado_enCurso() = assertNotNull(OperationRules.blockReason(robot(), now, true))
    @Test fun bloqueado_working() = assertNotNull(OperationRules.blockReason(robot("WORKING"), now, false))
    @Test fun bloqueado_error() = assertNotNull(OperationRules.blockReason(robot("ERROR"), now, false))
    @Test fun bloqueado_bateria19() = assertNotNull(OperationRules.blockReason(robot(battery = 19), now, false))
    @Test fun permitido_bateria20() = assertNull(OperationRules.blockReason(robot(battery = 20), now, false))
    @Test fun permitido_telemetriaExactamente30s() =
        assertNull(OperationRules.blockReason(robot(ageMs = 30_000), now, false))
    @Test fun bloqueado_telemetria30s1ms() =
        assertNotNull(OperationRules.blockReason(robot(ageMs = 30_001), now, false))
    @Test fun antiguedadNuncaNegativa() = assertEquals(0L, OperationRules.ageSeconds(robot(ageMs = -5000), now))
}
