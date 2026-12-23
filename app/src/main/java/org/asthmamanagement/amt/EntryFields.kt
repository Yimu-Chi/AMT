package org.asthmamanagement.amt

import android.app.DatePickerDialog
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import java.time.ZoneId

@Composable
internal fun DateField(
    label: String,
    value: Long?,
    maxDay: Long? = null,
    onChanged: (Long) -> Unit,
) {
    val context = LocalContext.current
    TextButton(onClick = {
        val initial = LocalDate.ofEpochDay(value ?: maxDay ?: LocalDate.now().toEpochDay())
        DatePickerDialog(context, { _, year, month, day ->
            onChanged(LocalDate.of(year, month + 1, day).toEpochDay())
        }, initial.year, initial.monthValue - 1, initial.dayOfMonth).apply {
            if (maxDay != null) {
                datePicker.maxDate = LocalDate.ofEpochDay(maxDay).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
            }
        }.show()
    }) { Text("$label · ${value?.let(LocalDate::ofEpochDay) ?: "选择日期"}") }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun <T> ChoiceChips(label: String, options: List<T>, selected: T, text: (T) -> String, onSelect: (T) -> Unit) {
    Column {
        Text(label, style = MaterialTheme.typography.labelLarge)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            options.forEach { option ->
                FilterChip(selected = selected == option, onClick = { onSelect(option) }, label = { Text(text(option)) })
            }
        }
    }
}

@Composable
internal fun CheckOption(label: String, checked: Boolean, onChanged: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked, onChanged)
        Text(label)
    }
}

@Composable
internal fun EntryField(
    label: String,
    value: String,
    onChanged: (String) -> Unit,
    keyboard: KeyboardType = KeyboardType.Text,
    multiline: Boolean = false,
) {
    OutlinedTextField(
        value, onChanged, modifier = Modifier.fillMaxWidth(),
        label = { Text(label) }, keyboardOptions = KeyboardOptions(keyboardType = keyboard),
        singleLine = !multiline, minLines = if (multiline) 2 else 1,
    )
}

internal fun String.decimalInput() = trim().takeIf { it.length <= 16 && it.matches(Regex("[0-9]+(\\.[0-9]+)?")) }?.toBigDecimalOrNull()
