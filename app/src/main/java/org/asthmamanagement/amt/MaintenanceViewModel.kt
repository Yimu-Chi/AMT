package org.asthmamanagement.amt

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class MaintenanceViewModel(app: Application) : AndroidViewModel(app) {
    private val reminders = MedicationReminders(app)
    val data: StateFlow<MaintenanceData?> = MaintenanceRepository(AmtDatabase.get(app)).data
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val access = MutableStateFlow(reminders.access())
    val busy = MutableStateFlow(false)
    val error = MutableStateFlow<String?>(null)

    fun resume() {
        access.value = reminders.access()
        viewModelScope.launch(Dispatchers.IO) { reminders.resume() }
    }

    fun save(input: PrescriptionChangeInput, preview: List<PrescriptionRevision>, done: () -> Unit) =
        update(done) { it.save(input, preview) }

    fun checkIn(key: DoseKey, used: Boolean?, actual: Instant?, zone: ZoneId, done: () -> Unit) =
        update(done) { it.checkIn(key, used, actual, zone) }

    fun setReminder(slot: PrescriptionSlot, enabled: Boolean) =
        update { it.setReminder(slot.versionId, slot.id, enabled) }

    fun setTime(slot: PrescriptionSlot, minute: Int?) =
        update { it.setTime(slot.versionId, slot.id, minute) }

    private fun update(done: () -> Unit = {}, change: suspend (MaintenanceRepository) -> Unit) {
        if (busy.value) return
        busy.value = true
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { reminders.update(change) }
                done()
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                error.value = if (exception is IllegalArgumentException) exception.message else "无法保存用药记录，请重试。"
            } finally {
                busy.value = false
            }
        }
    }
}
