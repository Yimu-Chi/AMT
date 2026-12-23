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

internal class DailyViewModel(application: Application) : AndroidViewModel(application) {
    private val repository = DailyRepository(AmtDatabase.get(application))
    val data = repository.data.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val saving = MutableStateFlow(false)
    val busy = saving.asStateFlow()
    private val problems = MutableStateFlow<String?>(null)
    val error = problems.asStateFlow()
    private val alertReasons = MutableStateFlow<List<AlertReason>>(emptyList())
    val alerts = alertReasons.asStateFlow()

    fun save(canister: Canister, done: () -> Unit) = write(done) { repository.save(canister) }

    fun save(use: SprayUse, editing: Boolean, done: () -> Unit) = write(done) {
        repository.save(use, editing)
    }

    fun save(record: Discomfort, newRelief: SprayUse?, editing: Boolean, pending: List<AlertReason>, done: () -> Unit) =
        write(done) {
            repository.save(record, newRelief, editing)
            showAlerts(pending)
        }

    fun showAlerts(reasons: List<AlertReason>) {
        alertReasons.value = reasons.sortedByDescending { it.level.ordinal }
    }

    fun dismissAlerts() { alertReasons.value = emptyList() }
    fun dismissError() { problems.value = null }

    private fun write(done: () -> Unit, operation: suspend () -> Unit) {
        if (!saving.compareAndSet(expect = false, update = true)) return
        viewModelScope.launch {
            try {
                operation()
                done()
            } catch (_: SQLiteException) {
                problems.value = "保存失败，请检查所选药罐和用药记录后重试。"
            } catch (error: IllegalArgumentException) {
                problems.value = error.message?.takeUnless { it == "Failed requirement." } ?: "请检查日期和录入内容。"
            } finally {
                saving.value = false
            }
        }
    }
}
