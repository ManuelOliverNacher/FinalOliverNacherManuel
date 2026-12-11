package ar.edu.dai.robotmonitor

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ar.edu.dai.robotmonitor.data.RobotRepository
import ar.edu.dai.robotmonitor.local.RobotDatabase
import ar.edu.dai.robotmonitor.mock.MockSettings
import ar.edu.dai.robotmonitor.remote.ApiClient

class MainActivity : ComponentActivity() {
    private val viewModel: RobotViewModel by viewModels {
        object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                val client = ApiClient(MockSettings(applicationContext))
                val repo = RobotRepository(client, RobotDatabase.get(applicationContext).robotDao())
                return RobotViewModel(repo) as T
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = lightColorScheme(primary = Color(0xFF174C72))) {
                // Lifecycle explícito: con compose-ui 1.6.8 + lifecycle-runtime-compose 2.8.3 (versiones fijadas),
                // el LocalLifecycleOwner implícito falla en Release (R8).
                val state by viewModel.state.collectAsStateWithLifecycle(lifecycle = lifecycle)
                RobotScreen(
                    state,
                    onRefresh = viewModel::refresh,
                    onOperator = viewModel::queryOperator,
                    onFilter = viewModel::setFilter,
                    onSearch = viewModel::setSearch,
                    onRequest = viewModel::requestOperation
                )
            }
        }
    }
}

@Composable
fun RobotScreen(
    state: UiState,
    onRefresh: () -> Unit,
    onOperator: () -> Unit,
    onFilter: (RobotFilter) -> Unit,
    onSearch: (String) -> Unit,
    onRequest: (String) -> Unit
) {
    Scaffold { innerPadding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(innerPadding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item {
                Text("Robot Operations Monitor", style = MaterialTheme.typography.headlineSmall)
                Text("DAI · Final práctico", style = MaterialTheme.typography.labelMedium)
            }
            item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Text("Operador", style = MaterialTheme.typography.titleSmall)
                        OutlinedButton(onClick = onOperator, enabled = !state.operatorLoading) {
                            Text("Consultar operador")
                        }
                        if (state.operatorLoading) LinearProgressIndicator(Modifier.fillMaxWidth())
                        Text(state.operatorMessage, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            item {
                OutlinedTextField(value = state.search, onValueChange = onSearch,
                    label = { Text("Buscar por nombre o ID") }, singleLine = true,
                    modifier = Modifier.fillMaxWidth())
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = state.filter == RobotFilter.ALL,
                        onClick = { onFilter(RobotFilter.ALL) }, label = { Text("Todos") })
                    FilterChip(selected = state.filter == RobotFilter.CRITICAL,
                        onClick = { onFilter(RobotFilter.CRITICAL) }, label = { Text("Críticos") })
                }
            }
            item {
                Button(onClick = onRefresh, enabled = !state.refreshing, modifier = Modifier.fillMaxWidth()) {
                    Text("Actualizar")
                }
                if (state.refreshing) LinearProgressIndicator(Modifier.fillMaxWidth())
                Text(fleetMessage(state), style = MaterialTheme.typography.bodyMedium,
                    color = if (state.fleet == FleetStatus.ERROR_NO_DATA || state.fleet == FleetStatus.ERROR_WITH_DATA)
                        MaterialTheme.colorScheme.error else Color.Unspecified)
                state.notice?.let {
                    Text("⚠ $it", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                }
            }
            item { Text("Robots: ${state.robots.size}", style = MaterialTheme.typography.titleMedium) }
            if (state.robots.isEmpty() && state.totalStored > 0) {
                item { Text("Ningún robot coincide con el filtro o la búsqueda.") }
            }
            items(state.robots, key = { it.id }) { robot ->
                RobotCard(robot, onOperation = { onRequest(robot.id) })
            }
        }
    }
}

private fun fleetMessage(s: UiState): String = when (s.fleet) {
    FleetStatus.LOADING -> "Cargando flota..."
    FleetStatus.EMPTY_CONFIRMED -> "Flota vacía confirmada por el servidor"
    FleetStatus.ERROR_NO_DATA -> "Error sin datos almacenados: ${s.error}"
    FleetStatus.ERROR_WITH_DATA -> "Error de actualización (${s.error}). Se muestran los últimos datos almacenados."
    FleetStatus.READY -> "Flota actualizada"
}

@Composable
private fun RobotCard(robot: RobotUi, onOperation: () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text("${robot.id} · ${robot.name}", style = MaterialTheme.typography.titleMedium)
            Text("Sector: ${robot.sector}")
            Text("Batería: ${robot.battery}% · Estado: ${robot.status}" + if (robot.critical) " · CRÍTICO" else "",
                color = if (robot.critical) MaterialTheme.colorScheme.error else Color.Unspecified)
            LinearProgressIndicator(progress = { (robot.battery / 100f).coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth())
            Text("Antigüedad de telemetría: ${robot.ageSeconds}s", style = MaterialTheme.typography.bodySmall)
            Button(onClick = onOperation, enabled = robot.blockReason == null, modifier = Modifier.fillMaxWidth()) {
                Text("Solicitar operación")
            }
            robot.blockReason?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
            robot.op?.let { Text(opText(it), style = MaterialTheme.typography.bodyMedium) }
        }
    }
}

private fun opText(op: OpState): String = when (op) {
    OpState.InProgress -> "Solicitud en curso..."
    is OpState.Accepted -> "Solicitud aceptada (no implica ejecución física): ${op.detail}"
    is OpState.Rejected -> "Solicitud rechazada: ${op.detail}"
    is OpState.Unknown -> "Resultado desconocido por falla de comunicación (${op.reason}). No se reenvía automáticamente."
}
