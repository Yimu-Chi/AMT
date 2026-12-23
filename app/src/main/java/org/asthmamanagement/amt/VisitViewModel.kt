package org.asthmamanagement.amt

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

internal class VisitViewModel(app: Application) : AndroidViewModel(app) {
    private val repository = VisitRepository(AmtDatabase.get(app))
    val data: StateFlow<VisitData?> = repository.data.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val busy = MutableStateFlow(false)
    val error = MutableStateFlow<String?>(null)

    fun save(visit: Visit, eventIds: List<String>, done: () -> Unit) =
        update(done) { repository.save(visit, eventIds) }

    fun save(check: VisitCheck, results: List<VisitCheckResult>, done: () -> Unit) =
        update(done) { repository.save(check, results) }

    fun linkDiscomfort(id: String, visitId: String?, done: () -> Unit) =
        update(done) { repository.linkDiscomfort(id, visitId) }

    fun dismissError() {
        error.value = null
    }

    private fun update(done: () -> Unit, change: suspend () -> Unit) {
        if (busy.value) return
        busy.value = true
        viewModelScope.launch {
            try {
                change()
                done()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (exception: Exception) {
                error.value = (exception as? IllegalArgumentException)?.message ?: "无法保存就诊或关联记录，请重试。"
            } finally {
                busy.value = false
            }
        }
    }
}
