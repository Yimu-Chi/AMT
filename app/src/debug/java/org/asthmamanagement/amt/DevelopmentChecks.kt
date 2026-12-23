package org.asthmamanagement.amt

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.launch

@Composable
internal fun DevelopmentChecks() {
    var expanded by rememberSaveable { mutableStateOf(false) }
    OutlinedButton(onClick = { expanded = !expanded }) {
        Text(if (expanded) "收起开发验收" else "开发验收")
    }
    if (expanded) {
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("开发验收 · Android API ${Build.VERSION.SDK_INT}", style = MaterialTheme.typography.titleMedium)
                StorageCheckControls()
                AlarmCheckControls()
            }
        }
    }
}

@Composable
private fun StorageCheckControls() {
    val context = LocalContext.current
    val dao = remember(context) { CheckDatabase.get(context).checks() }
    val check by remember(dao) { dao.observe() }.collectAsStateWithLifecycle(initialValue = null)
    val scope = rememberCoroutineScope()
    val saved = check
    if (saved == null) {
        Text("尚未保存测试记录")
    } else {
        val savedTime = Instant.ofEpochMilli(saved.savedAt).atZone(ZoneId.systemDefault())
        val formattedTime = savedTime.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"))
        Text("测试记录已保存 · $formattedTime")
    }
    Button(onClick = { scope.launch { dao.save(StorageCheck(savedAt = System.currentTimeMillis())) } }) {
        Text("保存测试记录")
    }
}

@Composable
private fun AlarmCheckControls() {
    val context = LocalContext.current
    var notificationsEnabled by remember { mutableStateOf(false) }
    var exactAvailable by remember { mutableStateOf(false) }
    var status by rememberSaveable { mutableStateOf("") }
    val requestNotification = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        notificationsEnabled = testNotificationsEnabled(context)
    }
    LifecycleResumeEffect(context) {
        ensureTestChannel(context)
        notificationsEnabled = testNotificationsEnabled(context)
        exactAvailable = canSetExactTestAlarm(context)
        onPauseOrDispose { }
    }
    Text(if (notificationsEnabled) "通知已开启" else "通知或验收渠道已关闭")
    Text(if (exactAvailable) "可设定精确提醒" else "仅可设定非精确提醒")
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !notificationsEnabled) {
        OutlinedButton(onClick = { requestNotification.launch(Manifest.permission.POST_NOTIFICATIONS) }) {
            Text("授予通知权限")
        }
    }
    OutlinedButton(onClick = {
        context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
    }) { Text("系统通知设置") }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !exactAvailable) {
        OutlinedButton(onClick = {
            val settings = Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, "package:${context.packageName}".toUri())
            try {
                context.startActivity(settings)
            } catch (_: ActivityNotFoundException) {
                status = "请在系统设置中搜索闹钟权限。"
            }
        }) { Text("系统闹钟权限") }
    }
    Button(onClick = { status = scheduleTestAlarm(context, exact = true).message }, enabled = notificationsEnabled) {
        Text("发送测试提醒")
    }
    OutlinedButton(onClick = { status = scheduleTestAlarm(context, exact = false).message }, enabled = notificationsEnabled) {
        Text("测试非精确提醒")
    }
    if (status.isNotEmpty()) Text(status)
}
