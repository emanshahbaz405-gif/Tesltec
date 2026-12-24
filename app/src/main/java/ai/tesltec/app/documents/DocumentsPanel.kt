package ai.tesltec.app.documents

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date

@Composable
fun DocumentsPanel(projectId: String) {
    val context = LocalContext.current
    val store = remember { ProjectDocumentStore(context) }
    val rows = remember { mutableStateListOf<StoredProjectDocument>() }
    val status = remember { mutableStateOf("اسناد فقط در پروژهٔ فعال ذخیره و بازیابی می‌شوند.") }
    val search = remember { mutableStateOf("") }
    val selected = remember { mutableStateOf<StoredProjectDocument?>(null) }
    fun refresh() {
        rows.clear()
        rows.addAll(runCatching { store.listProject(projectId) }.getOrDefault(emptyList()))
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            status.value = "در حال خواندن و ذخیره سند…"
            try {
                val imported = DocumentTextImporter(context.contentResolver).import(uri)
                val saved = store.save(projectId, imported)
                status.value = "سند «${saved.displayName}» با رمزنگاری ذخیره شد."
                selected.value = saved
                refresh()
            } catch (error: Exception) {
                status.value = error.message ?: "ورود سند ناموفق بود."
            }
        }
    }
    LaunchedEffect(projectId) { selected.value = null; search.value = ""; refresh() }
    Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF10283A)), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("اسناد پروژه", color = Color(0xFF55D8F2))
            Text("مرحلهٔ فعلی: TXT و Markdown؛ سقف هر فایل ۲ مگابایت.", color = Color.LightGray, fontSize = 11.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { picker.launch(arrayOf("text/plain", "text/markdown", "text/x-markdown", "application/octet-stream")) }) {
                    Text("افزودن فایل")
                }
                Button(onClick = { refresh() }) { Text("به‌روزرسانی") }
            }
            OutlinedTextField(value = search.value, onValueChange = { search.value = it },
                modifier = Modifier.fillMaxWidth(), label = { Text("جست‌وجو در اسناد این پروژه") }, singleLine = true)
            val visible = if (search.value.isBlank()) rows.toList() else
                runCatching { store.searchProject(projectId, search.value) }.getOrDefault(emptyList())
            Text("تعداد اسناد: ${rows.size}", color = Color.LightGray, fontSize = 11.sp)
            LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(visible, key = { it.id }) { document ->
                    Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF173B50)),
                        modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(document.displayName, color = Color.White)
                            Text("${document.mimeType} • ${document.byteCount} bytes • ${DateFormat.getDateTimeInstance().format(Date(document.createdAt))}",
                                color = Color.LightGray, fontSize = 10.sp)
                            Text(document.extractedText.take(180).ifBlank { "متن خالی" },
                                color = Color(0xFFB7C8D2), fontSize = 11.sp)
                            Button(onClick = {
                                if (store.delete(document.id, projectId)) {
                                    if (selected.value?.id == document.id) selected.value = null
                                    refresh()
                                    status.value = "سند حذف شد."
                                }
                            }) { Text("حذف سند") }
                        }
                    }
                }
            }
            Text(status.value, color = Color(0xFF9FB3C2), fontSize = 11.sp)
        }
    }
}
