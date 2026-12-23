package org.asthmamanagement.amt

import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.SystemClock
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat

private const val CHANNEL_ID = "development_checks"
private const val NOTIFICATION_ID = 100

internal fun ensureTestChannel(context: Context) {
    val channel = NotificationChannelCompat.Builder(CHANNEL_ID, NotificationManagerCompat.IMPORTANCE_DEFAULT)
        .setName("开发验收")
        .build()
    NotificationManagerCompat.from(context).createNotificationChannel(channel)
}

internal fun testNotificationsEnabled(context: Context): Boolean {
    val notifications = NotificationManagerCompat.from(context)
    return notifications.areNotificationsEnabled() &&
        notifications.getNotificationChannel(CHANNEL_ID)?.importance != NotificationManagerCompat.IMPORTANCE_NONE
}

internal fun canSetExactTestAlarm(context: Context): Boolean =
    Build.VERSION.SDK_INT < Build.VERSION_CODES.S || context.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()

internal enum class TestSchedule(val message: String) {
    EXACT("已设定精确测试提醒，约 15 秒后触发。"),
    INEXACT("已设定非精确测试提醒，系统可能延迟。"),
}

internal fun scheduleTestAlarm(context: Context, exact: Boolean): TestSchedule {
    val alarm = context.getSystemService(AlarmManager::class.java)
    val elapsedTarget = SystemClock.elapsedRealtime() + 15_000L
    val action = PendingIntent.getBroadcast(
        context, 0, Intent(context, TestAlarmReceiver::class.java),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
    if (exact && canSetExactTestAlarm(context)) {
        try {
            alarm.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, elapsedTarget, action)
            return TestSchedule.EXACT
        } catch (_: SecurityException) {
            // The OS can revoke exact-alarm access between the check and scheduling.
        }
    }
    alarm.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, elapsedTarget, action)
    return TestSchedule.INEXACT
}

class TestAlarmReceiver : BroadcastReceiver() {
    @SuppressLint("MissingPermission") // testNotificationsEnabled checks the app and channel at delivery time.
    override fun onReceive(context: Context, intent: Intent) {
        if (!testNotificationsEnabled(context)) return
        val openApp = PendingIntent.getActivity(
            context, 0, Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notice = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_amt)
            .setContentTitle("A.M.T. 测试通知")
            .setContentText("本地通知已成功送达。")
            .setContentIntent(openApp)
            .setAutoCancel(true)
            .build()
        try {
            NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notice)
        } catch (_: SecurityException) {
            // Notification access changed while delivering the test alarm.
        }
    }
}
