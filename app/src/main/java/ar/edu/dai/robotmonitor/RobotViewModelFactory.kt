package ar.edu.dai.robotmonitor

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.CreationExtras
import ar.edu.dai.robotmonitor.data.RobotRepository
import ar.edu.dai.robotmonitor.local.RobotDatabase
import ar.edu.dai.robotmonitor.mock.MockSettings
import ar.edu.dai.robotmonitor.remote.ApiClient

/** Raíz de composición: único lugar que arma Retrofit + Room + Repository. La UI no los conoce. */
class RobotViewModelFactory(context: Context) : ViewModelProvider.Factory {
    private val app = context.applicationContext

    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>, extras: CreationExtras): T {
        val repo = RobotRepository(ApiClient(MockSettings(app)), RobotDatabase.get(app).robotDao())
        return RobotViewModel(repo, extras.createSavedStateHandle()) as T
    }
}
