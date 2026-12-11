package ar.edu.dai.robotmonitor.data

import ar.edu.dai.robotmonitor.local.RobotDao
import ar.edu.dai.robotmonitor.local.RobotEntity
import ar.edu.dai.robotmonitor.mock.OperatorSource
import ar.edu.dai.robotmonitor.remote.ApiClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow

sealed interface OperationOutcome {
    data class Accepted(val detail: String) : OperationOutcome
    data class Rejected(val detail: String) : OperationOutcome
    /** Falla de comunicación: no se sabe si el gateway recibió o procesó la solicitud. */
    data class Unknown(val reason: String) : OperationOutcome
}

data class OperatorInfo(val origin: String, val name: String, val username: String)

/** Única puerta de acceso a Retrofit y Room; la UI no conoce ninguno de los dos. */
class RobotRepository(private val client: ApiClient, private val dao: RobotDao) {

    /** Room es la fuente de verdad observable. */
    val robots: Flow<List<RobotEntity>> = dao.observarTodos()

    /** Epoch ms de la última sincronización exitosa, o null si nunca hubo una. Persistente. */
    val lastSync: Flow<Long?> = dao.observarUltimaSync()

    /** Reemplaza la flota de forma atómica sólo si la consulta fue exitosa. */
    suspend fun refresh(): Result<Unit> = runCatchingSuspend {
        val fleet = client.api.obtenerRobots().map {
            RobotEntity(it.id, it.name, it.sector, it.battery, it.status, it.updatedAt)
        }
        dao.reemplazarFlota(fleet, System.currentTimeMillis())
    }

    /** Un único intento: nunca se reintenta automáticamente. */
    suspend fun requestOperation(id: String): OperationOutcome = try {
        val reply = client.api.solicitarOperacion(id)
        if (reply.accepted) OperationOutcome.Accepted(reply.detail) else OperationOutcome.Rejected(reply.detail)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        OperationOutcome.Unknown(e.message ?: e.javaClass.simpleName)
    }

    suspend fun fetchOperator(): Result<OperatorInfo> = runCatchingSuspend {
        val public = client.operatorSource() == OperatorSource.PUBLIC
        val api = if (public) client.publicOperator else client.mockOperator
        val dto = api.consultarOperador()
        OperatorInfo(if (public) "HTTPS público" else "Mock local", dto.name, dto.username)
    }

    private inline fun <T> runCatchingSuspend(block: () -> T): Result<T> = try {
        Result.success(block())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }
}
