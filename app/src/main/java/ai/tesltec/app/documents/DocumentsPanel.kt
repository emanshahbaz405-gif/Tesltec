package ai.tesltec.app.documents

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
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
    val scope = rememberCoroutineScope()
    fun refresh() {
        rows.clear()
        rows.addAll(runCatching { store.listProject(projectId, 20) }.getOrDefault(emptyList()))
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            status.value = "در حال خواندن و ذخیره سند…"
            try {
                val saved = withContext(Dispatchers.IO) {
                    val imported = ProjectDocumentImporter(context).import(uri)
                    store.save(projectId, imported)
                }
                status.value = "سند «${saved.displayName}» با رمزنگاری ذخیره شد."
                refresh()
            } catch (error: Exception) {
                status.value = error.message ?: "ورود سند ناموفق بود."
            }
        }
    }
    LaunchedEffect(projectId) { search.value = ""; refresh() }
    Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF10283A)), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("اسناد پروژه", color = Color(0xFF55D8F2))
            Text("مرحلهٔ فعلی: TXT، Markdown، PDF متنی، DOCX و XLSX؛ PDF اسکن‌شده به OCR نیاز دارد. در XLSX ترتیب برگه‌ها و خانه‌ها حفظ می‌شود و فرمول‌ها از مقدار ذخیره‌شدهٔ نتیجه خوانده می‌شوند.", color = Color.LightGray, fontSize = 11.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { picker.launch(arrayOf("application/pdf", "application/vnd.openxmlformats-officedocument.wordprocessingml.document", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", "text/plain", "text/markdown", "text/x-markdown", "application/octet-stream")) }) {
                    Text("افزودن فایل")
                }
                Button(onClick = { refresh() }) { Text("به‌روزرسانی") }
            }
            OutlinedTextField(value = search.value, onValueChange = { search.value = it },
                modifier = Modifier.fillMaxWidth(), label = { Text("جست‌وجو در اسناد این پروژه") }, singleLine = true)
            val visible = if (search.value.isBlank()) rows.toList() else
                runCatching { store.searchProject(projectId, search.value, 20) }.getOrDefault(emptyList())
            Text("نمایش ${visible.size} سند از حداکثر ۲۰ سند اخیر", color = Color.LightGray, fontSize = 11.sp)
            visible.take(4).forEach { document ->
                Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF173B50)), modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(document.displayName, color = Color.White, fontSize = 12.sp)
                        Text("${document.mimeType} • ${document.byteCount} bytes • ${DateFormat.getDateTimeInstance().format(Date(document.createdAt))}",
                            color = Color.LightGray, fontSize = 9.sp)
                        Text(document.extractedText.take(100).ifBlank { "متن خالی" }, color = Color(0xFFB7C8D2), fontSize = 10.sp)
                        Button(onClick = {
                            scope.launch(Dispatchers.IO) {
                                val deleted = store.delete(document.id, projectId)
                                withContext(Dispatchers.Main) {
                                    if (deleted) { refresh(); status.value = "سند حذف شد." }
                                }
                            }
                        }) { Text("حذف سند") }
                    }
                }
            }
            Text(status.value, color = Color(0xFF9FB3C2), fontSize = 10.sp)
        }
    }
}
