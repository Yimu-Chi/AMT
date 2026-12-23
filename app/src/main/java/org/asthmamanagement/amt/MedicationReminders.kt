package org.asthmamanagement.amt

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.core.content.edit
import androidx.core.net.toUri
import java.time.Instant
import java.time.ZoneId
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal const val MEDICATION_CHANNEL = "maintenance_doses"
private const val NOTICE_ID = 1
private const val DOSE_ACTION = "org.asthmamanagement.amt.OPEN_DOSE"
private const val ALARM_ACTION = "org.asthmamanagement.amt.CHECK_DOSES"

internal fun doseFromIntent(intent: Intent): DoseKey? {
    if (intent.action != DOSE_ACTION) return null
    val uri = intent.data?.takeIf { it.scheme == "amt" && it.host == "dose" } ?: return null
    val (version, day, slot) = uri.pathSegments.takeIf { it.size == 3 } ?: return null
    val epochDay = day.toLongOrNull() ?: return null
    return DoseKey(version, epochDay, slot)
}

internal data class ReminderAccess(val app: Boolean, val channel: Boolean, val exact: Boolean) {
    val canNotify get() = app && channel
}

internal class MedicationReminders(context: Context) {
    private val app = context.applicationContext
    private val alarms = app.getSystemService(AlarmManager::class.java)
    private val notifications = app.getSystemService(NotificationManager::class.java)
    private val repository = MaintenanceRepository(AmtDatabase.get(app))
    private val prefs = app.getSharedPreferences("maintenance_scheduler", Context.MODE_PRIVATE)

    fun access(): ReminderAccess {
        notifications.createNotificationChannel(
            NotificationChannel(MEDICATION_CHANNEL, "维持用药提醒", NotificationManager.IMPORTANCE_HIGH),
        )
        val appEnabled = notifications.areNotificationsEnabled() &&
            (Build.VERSION.SDK_INT < 33 || app.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED)
        val importance = notifications.getNotificationChannel(MEDICATION_CHANNEL)?.importance
        val channelEnabled = importance != null && importance != NotificationManager.IMPORTANCE_NONE
        return ReminderAccess(appEnabled, channelEnabled,
            Build.VERSION.SDK_INT < 31 || alarms.canScheduleExactAlarms())
    }

    suspend fun update(change: suspend (MaintenanceRepository) -> Unit) {
        lock.withLock {
            val before = repository.snapshot()
            change(repository)
            repairSchedule { reconcile(allowDue = true, before = before) }
        }
    }

    suspend fun resume() = lock.withLock {
        repairSchedule { reconcile(allowDue = true, rearm = true) }
    }

    suspend fun systemChanged() = lock.withLock {
        repairSchedule { reconcile(allowDue = false) }
    }

    suspend fun triggered(token: String) = lock.withLock {
        if (token == prefs.getString("token", null)) repairSchedule { reconcile(allowDue = true) }
    }

    private suspend fun repairSchedule(block: suspend () -> Unit) {
        try {
            block()
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Log.e("MedicationReminders", "Unable to reconcile maintenance reminders", error)
        }
    }

    private suspend fun reconcile(allowDue: Boolean, before: MaintenanceData? = null, rearm: Boolean = false) {
        val status = access()
        val zone = ZoneId.systemDefault()
        val now = Instant.now()
        val today = now.atZone(zone).toLocalDate().toEpochDay()
        val scheduled = prefs.getLong("at", 0L).takeIf { it != 0L }?.let(Instant::ofEpochMilli)
        val sameConditions = prefs.getString("zone", null) == zone.id &&
            prefs.getBoolean("exact", false) == status.exact
        val data = repository.snapshot()

        notifications.activeNotifications.filter { it.id == NOTICE_ID && it.tag != null }.forEach { notice ->
            val key = keyFromTag(notice.tag)
            if (!status.canNotify || key == null || !data.noticeIsCurrent(key, today)) {
                notifications.cancel(notice.tag, NOTICE_ID)
            }
        }

        if (status.canNotify && allowDue && sameConditions && scheduled != null && scheduled <= now) {
            for (dose in data.dueBetween(scheduled, now, zone)) {
                if (before != null && before.dose(dose.key)?.let { before.eligible(it) && it.minute == dose.minute } != true) {
                    continue
                }
                if (post(dose)) repository.markNotified(dose)
            }
        }

        // Use the same clock sample so a dose crossing its minute during this pass is still scheduled.
        val next = if (status.canNotify) data.nextAfter(now, zone) else null
        if (next != null && next == scheduled && sameConditions && allowDue && !rearm) return

        val previous = prefs.getString("token", null)
        if (next == null) {
            previous?.let(::cancelAlarm)
            prefs.edit { clear() }
            return
        }
        val token = UUID.randomUUID().toString()
        val pending = alarmIntent(token, PendingIntent.FLAG_UPDATE_CURRENT) ?: return
        val exact = schedule(next.toEpochMilli(), pending, status.exact)
        val saved = prefs.edit().putString("token", token).putLong("at", next.toEpochMilli())
            .putString("zone", zone.id).putBoolean("exact", exact).commit()
        check(saved) { "Unable to persist the next dose alarm" }
        previous?.let(::cancelAlarm)
    }

    private fun alarmIntent(token: String, flag: Int) = PendingIntent.getBroadcast(
        app, 0, Intent(app, DoseAlarmReceiver::class.java).setAction(ALARM_ACTION)
            .setData(Uri.Builder().scheme("amt").authority("alarm").appendPath(token).build()),
        flag or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun cancelAlarm(token: String) {
        val pending = alarmIntent(token, PendingIntent.FLAG_NO_CREATE) ?: return
        alarms.cancel(pending)
        pending.cancel()
    }

    @SuppressLint("ScheduleExactAlarm")
    private fun schedule(at: Long, pending: PendingIntent, exact: Boolean): Boolean {
        if (exact) {
            try {
                alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending)
                return true
            } catch (_: SecurityException) {
                // Exact alarm access can change between the capability check and scheduling.
            }
        }
        alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending)
        return false
    }

    private fun post(dose: PlannedDose): Boolean {
        if (!access().canNotify) return false
        val key = dose.key
        val intent = Intent(app, MainActivity::class.java).setAction(DOSE_ACTION)
            .setData("amt://dose/${key.tag}".toUri())
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val pending = PendingIntent.getActivity(app, 0, intent, PendingIntent.FLAG_IMMUTABLE)
        val message = "计划用药时间已到，请确认本次用药记录"
        val notification = Notification.Builder(app, MEDICATION_CHANNEL)
            .setSmallIcon(R.drawable.ic_medication_notice)
            .setContentTitle("维持用药提醒")
            .setContentText(message)
            .setStyle(Notification.BigTextStyle().bigText(message))
            .setContentIntent(pending)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setOnlyAlertOnce(true)
            .setAutoCancel(true)
            .build()
        return try {
            notifications.notify(key.tag, NOTICE_ID, notification)
            true
        } catch (_: SecurityException) {
            false
        }
    }

    private fun keyFromTag(tag: String): DoseKey? {
        val (version, epochDay, slot) = tag.split('/').takeIf { it.size == 3 } ?: return null
        val day = epochDay.toLongOrNull() ?: return null
        return DoseKey(version, day, slot)
    }

    companion object {
        private val lock = Mutex()
    }
}

class DoseAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        val app = context.applicationContext
        receiverScope.launch {
            try {
                val reminders = MedicationReminders(app)
                if (intent.action == ALARM_ACTION) {
                    intent.data?.lastPathSegment?.let { reminders.triggered(it) }
                } else {
                    reminders.systemChanged()
                }
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        private val receiverScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }
}
