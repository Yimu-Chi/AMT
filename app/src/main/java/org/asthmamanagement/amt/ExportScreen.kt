package org.asthmamanagement.amt

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import java.io.IOException
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.temporal.ChronoUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class ExportViewModel(
    private val app: Application,
    private val savedState: SavedStateHandle,
) : AndroidViewModel(app) {
    private val pendingKey = "pendingExport"
    val pending = savedState.getStateFlow<ArrayList<String>?>(pendingKey, null)
    private val _writing = MutableStateFlow(false)
    val writing = _writing.asStateFlow()
    private val _message = MutableStateFlow<String?>(null)
    val message = _message.asStateFlow()

    fun destination(categories: Set<ExportCategory>, format: ExportFormat): Intent? {
        if (categories.isEmpty() || pending.value != null || writing.value) return null
        _message.value = null
        savedState[pendingKey] = arrayListOf(format.name).apply { addAll(categories.map { it.name }) }
        val tag = categories.singleOrNull()?.fileTag ?: "records"
        return Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = format.mimeType
            putExtra(Intent.EXTRA_TITLE, "AMT-$tag-${LocalDate.now()}.${format.extension}")
        }
    }

    fun pickerUnavailable() {
        savedState[pendingKey] = null
        _message.value = "无法打开系统文件选择器。"
    }

    fun saveTo(uri: Uri?) {
        val request = pending.value ?: return
        if (uri != null) _writing.value = true
        savedState[pendingKey] = null
        if (uri == null) return

        val format = ExportFormat.valueOf(request.first())
        val categories = request.drop(1).map(ExportCategory::valueOf).toSet()
        val resolver = app.contentResolver
        viewModelScope.launch {
            var completed = false
            try {
                withContext(Dispatchers.IO) {
                    val sections = AmtDatabase.get(app).exportTables(categories)
                    val exportedAt = OffsetDateTime.now().truncatedTo(ChronoUnit.SECONDS).toString()
                    val stream = resolver.openOutputStream(uri, "w") ?: throw IOException("Document unavailable")
                    stream.bufferedWriter(Charsets.UTF_8).use { it.writeExport(format, exportedAt, sections) }
                    completed = true
                }
                _message.value = "导出成功。可在文件管理中找到保存的文件。"
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                _message.value = "导出失败。请选择可写入的文件夹后重试。"
            } finally {
                if (!completed) {
                    withContext(NonCancellable + Dispatchers.IO) {
                        runCatching { DocumentsContract.deleteDocument(resolver, uri) }
                    }
                }
                _writing.value = false
            }
        }
    }
}

@Composable
internal fun ExportScreen(model: ExportViewModel, chooseDestination: (Intent) -> Unit) {
    var selected by rememberSaveable { mutableStateOf(ExportCategory.entries.toList()) }
    var format by rememberSaveable { mutableStateOf(ExportFormat.TEXT) }
    val pending by model.pending.collectAsStateWithLifecycle()
    val writing by model.writing.collectAsStateWithLifecycle()
    val message by model.message.collectAsStateWithLifecycle()

    SectionCard("数据分类") {
        ExportCategory.entries.forEach { category ->
            CheckOption(category.label, category in selected) { checked ->
                selected = if (checked) selected + category else selected - category
            }
        }
        Text("导出所选分类的全部历史记录。")
    }
    SectionCard("文件格式") {
        ChoiceChips("选择格式", ExportFormat.entries, format, { it.label }) { format = it }
        Button(
            onClick = { model.destination(selected.toSet(), format)?.let(chooseDestination) },
            enabled = selected.isNotEmpty() && pending == null && !writing,
        ) { Text("选择保存位置") }
        if (writing) {
            LinearProgressIndicator()
            Text("正在写入文件…")
        }
        message?.let { Text(it) }
    }
}
