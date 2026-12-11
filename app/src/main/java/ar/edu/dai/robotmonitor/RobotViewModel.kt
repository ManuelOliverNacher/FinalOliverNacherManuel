package ar.edu.dai.robotmonitor

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import ar.edu.dai.robotmonitor.data.OperationOutcome
import ar.edu.dai.robotmonitor.data.OperationRules
import ar.edu.dai.robotmonitor.data.RobotRepository
import ar.edu.dai.robotmonitor.local.RobotEntity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

enum class RobotFilter { ALL, CRITICAL }

enum class FleetStatus { LOADING, EMPTY_CONFIRMED, ERROR_NO_DATA, ERROR_WITH_DATA, READY }

sealed interface OpState {
    data object InProgress : OpState
    data class Accepted(val detail: String) : OpState
    data class Rejected(val detail: String) : OpState
    data class Unknown(val reason: String) : OpState
}

data class RobotUi(
    val id: String, val name: String, val sector: String,
    val battery: Int, val status: String, val ageSeconds: Long,
    val critical: Boolean, val op: OpState?, val blockReason: String?
)

data class UiState(
    val fleet: FleetStatus = FleetStatus.LOADING,
    val refreshing: Boolean = true,
    val error: String? = null,
    val totalStored: Int = 0,
    /** Segundos desde la última sincronización exitosa (persistente), o null si nunca hubo una. */
    val lastSyncAgeSeconds: Long? = null,
    val robots: List<RobotUi> = emptyList(),
    val filter: RobotFilter = RobotFilter.ALL,
    val search: String = "",
    val notice: String? = null,
    val operatorLoading: Boolean = false,
    val operatorMessage: String = "Sin consulta"
)

private data class Refresh(val running: Boolean = false, val ok: Boolean? = null, val error: String? = null)
private data class OperatorState(val loading: Boolean = false, val message: String = "Sin consulta")

class RobotViewModel(
    private val repo: RobotRepository,
    private val handle: SavedStateHandle,
    private val now: () -> Long = System::currentTimeMillis
) : ViewModel() {

    // Filtro y búsqueda en SavedStateHandle: sobreviven a la rotación Y a la muerte del proceso.
    private val filter = handle.getStateFlow(KEY_FILTER, RobotFilter.ALL.name)
        .map { name -> RobotFilter.entries.firstOrNull { it.name == name } ?: RobotFilter.ALL }
    private val search = handle.getStateFlow(KEY_SEARCH, "")
    private val refresh = MutableStateFlow(Refresh(running = true))
    private val ops = MutableStateFlow<Map<String, OpState>>(emptyMap())
    private val notice = MutableStateFlow<String?>(null)
    private val operator = MutableStateFlow(OperatorState())

    /** null = Room todavía no emitió. Se mantiene siempre suscrito: es la base de la validación. */
    private val stored: StateFlow<List<RobotEntity>?> =
        repo.robots.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    // Se emite mientras haya un colector activo (5 s de gracia para rotación); luego se detiene.
    private val clock = flow { while (true) { emit(now()); delay(1000) } }

    private val lastSync: StateFlow<Long?> = repo.lastSync.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private val data = combine(stored, refresh, ops, clock, lastSync) { list, r, o, t, ls -> Data(list, r, o, t, ls) }
    private val controls = combine(filter, search, notice, operator) { f, s, n, op -> Controls(f, s, n, op) }

    val state: StateFlow<UiState> = combine(data, controls) { d, c -> build(d, c) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), UiState())

    init { refresh() } // Carga inicial única: el ViewModel sobrevive a rotaciones y recomposiciones.

    private class Data(val list: List<RobotEntity>?, val r: Refresh, val ops: Map<String, OpState>, val t: Long, val lastSync: Long?)
    private class Controls(val f: RobotFilter, val s: String, val n: String?, val op: OperatorState)

    private fun build(d: Data, c: Controls): UiState {
        val list = d.list
        val fleet = when {
            list == null -> FleetStatus.LOADING
            list.isEmpty() -> when {
                d.r.ok == true -> FleetStatus.EMPTY_CONFIRMED
                d.r.ok == false -> FleetStatus.ERROR_NO_DATA
                else -> FleetStatus.LOADING
            }
            d.r.ok == false -> FleetStatus.ERROR_WITH_DATA
            else -> FleetStatus.READY
        }
        val query = c.s.trim()
        val visible = (list ?: emptyList()).asSequence()
            .filter { c.f == RobotFilter.ALL || OperationRules.isCritical(it) }
            .filter { query.isEmpty() || it.name.contains(query, true) || it.id.contains(query, true) }
            .map {
                val op = d.ops[it.id]
                RobotUi(it.id, it.name, it.sector, it.battery, it.status, OperationRules.ageSeconds(it, d.t),
                    OperationRules.isCritical(it), op,
                    OperationRules.blockReason(it, d.t, op is OpState.InProgress))
            }.toList()
        return UiState(fleet, d.r.running, d.r.error, list?.size ?: 0,
            d.lastSync?.let { ((d.t - it) / 1000L).coerceAtLeast(0) }, visible, c.f, c.s, c.n,
            c.op.loading, c.op.message)
    }

    fun setFilter(value: RobotFilter) { handle[KEY_FILTER] = value.name }
    fun setSearch(value: String) { handle[KEY_SEARCH] = value }
    fun dismissNotice() { notice.value = null }

    fun refresh() {
        if (refreshing) return // una sola consulta de flota a la vez
        refreshing = true
        refresh.update { it.copy(running = true) }
        viewModelScope.launch {
            try {
                repo.refresh().fold(
                    onSuccess = { refresh.value = Refresh(false, true, null) },
                    onFailure = { refresh.value = Refresh(false, false, it.message ?: "Error de comunicación") }
                )
            } finally {
                refreshing = false
            }
        }
    }
    private var refreshing = false

    private companion object {
        const val KEY_FILTER = "filter"
        const val KEY_SEARCH = "search"
    }

    /** Valida de nuevo al procesar la acción: el botón deshabilitado no es la única barrera. */
    fun requestOperation(id: String) {
        val robot = stored.value?.firstOrNull { it.id == id }
        if (robot == null) { notice.value = "El robot $id ya no está en la flota"; return }
        val reason = OperationRules.blockReason(robot, now(), ops.value[id] is OpState.InProgress)
        if (reason != null) { notice.value = "$id: $reason"; return }
        notice.value = null
        ops.update { it + (id to OpState.InProgress) }
        viewModelScope.launch {
            val result = when (val o = repo.requestOperation(id)) {
                is OperationOutcome.Accepted -> OpState.Accepted(o.detail)
                is OperationOutcome.Rejected -> OpState.Rejected(o.detail)
                is OperationOutcome.Unknown -> OpState.Unknown(o.reason)
            }
            ops.update { it + (id to result) }
        }
    }

    fun queryOperator() {
        if (operator.value.loading) return
        operator.value = OperatorState(true, "Consultando operador...")
        viewModelScope.launch {
            operator.value = OperatorState(false, repo.fetchOperator().fold(
                onSuccess = { "${it.origin}: ${it.name} (${it.username})" },
                onFailure = { "No se pudo consultar el operador." }))
        }
    }
}
