package montafra.beam

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Battery history and health for the statistics page. The history file belongs to StatusService
 * (another process); this only reads it, the whole file once and then just the new tail each time
 * the service says it wrote some.
 */
class StatsViewModel(app: Application) : AndroidViewModel(app) {
    private val _history = MutableStateFlow<List<HistorySample>>(emptyList())
    val history: StateFlow<List<HistorySample>> = _history.asStateFlow()

    private val _health = MutableStateFlow(BatteryHealthInfo())
    val health: StateFlow<BatteryHealthInfo> = _health.asStateFlow()

    // Only touched under [lock], from the IO dispatcher.
    private val lock = Mutex()
    private var generation = 0L
    private var offset = 0L

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            refresh()
        }
    }

    init {
        app.registerReceiver(receiver, IntentFilter(historyUpdatedInd), Context.RECEIVER_NOT_EXPORTED)
        refresh()
    }

    fun refresh() {
        viewModelScope.launch(Dispatchers.IO) {
            lock.withLock {
                val app = getApplication<Application>()
                val read = HistoryStore.read(app, generation, offset)
                generation = read.generation
                offset = read.endOffset
                val next = if (read.reset) read.samples
                else if (read.samples.isEmpty()) _history.value
                else {
                    val merged = _history.value + read.samples
                    val last = _history.value.lastOrNull()?.timeMs ?: Long.MIN_VALUE
                    if (read.samples.first().timeMs < last) merged.sortedBy { it.timeMs } else merged
                }
                _history.value = next
                _health.value = readBatteryHealth(app)
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        getApplication<Application>().unregisterReceiver(receiver)
    }
}
