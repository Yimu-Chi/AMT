package org.asthmamanagement.amt

import android.app.Application
import android.database.sqlite.SQLiteException
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

internal class ControlViewModel(application: Application) : AndroidViewModel(application) {
    private val repository = ControlRepository(AmtDatabase.get(application))
    val data = repository.data.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val mutableBusy = MutableStateFlow(false)
    val busy = mutableBusy.asStateFlow()
    private val mutableAlerts = MutableStateFlow<List<AlertReason>>(emptyList())
    val alerts = mutableAlerts.asStateFlow()
    private val mutableError = MutableStateFlow<String?>(null)
    val error = mutableError.asStateFlow()

    fun save(profile: Profile, done: () -> Unit) = write(done) { repository.save(profile) }
    fun save(measurement: BodyMeasurement, done: () -> Unit) = write(done) { repository.save(measurement) }
    fun save(plan: ActionPlan, rules: List<VariationRule>, done: () -> Unit) = write(done) {
        repository.save(plan, rules)
    }

    fun save(input: ReadingInput, done: () -> Unit) = write(done) {
        mutableAlerts.value = repository.save(input).sortedByDescending { it.level.ordinal }
    }

    fun delete(day: Long, slot: Slot, done: () -> Unit) = write(done) { repository.delete(day, slot) }
    fun dismissAlerts() { mutableAlerts.value = emptyList() }
    fun dismissError() { mutableError.value = null }

    private fun write(done: () -> Unit, operation: suspend () -> Unit) {
        if (!mutableBusy.compareAndSet(expect = false, update = true)) return
        viewModelScope.launch {
            try {
                operation()
                done()
            } catch (_: SQLiteException) {
                mutableError.value = "保存失败。请检查是否已有相同生效日的版本，然后重试。"
            } catch (_: IllegalArgumentException) {
                mutableError.value = "保存失败。请检查测量日期和录入内容。"
            } finally {
                mutableBusy.value = false
            }
        }
    }
}
