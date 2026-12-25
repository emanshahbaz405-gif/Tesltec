package ai.tesltec.app.runtime

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Job
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers

@Composable
fun LocalModelSettingsPanel(
    repository: LocalModelRepository,
    onModelReady: () -> Unit,
    onModelRemoved: () -> Unit = {}
) {
    val scope = rememberCoroutineScope()
    val progress = remember { mutableStateOf(0f) }
    val downloading = remember { mutableStateOf(false) }
    val downloadJob = remember { mutableStateOf<Job?>(null) }
    val installed = remember { mutableStateOf(repository.isModelInstalled()) }
    val message = remember { mutableStateOf(if (installed.value) "مدل دریافت و SHA-256 آن تأیید شده است." else "مدل محلی هنوز دریافت نشده است.") }
    Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF10283A))) {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("موتور محلی ARM64 • Qwen3-0.6B Q4_0", color = Color.White)
            Text("حدود ۴۲۹ مگابایت؛ جدا از APK و در فضای خصوصی برنامه ذخیره می‌شود.", color = Color(0xFF9FB3C2), fontSize = 11.sp)
            if (downloading.value) LinearProgressIndicator(progress = { progress.value }, modifier = Modifier.fillMaxWidth())
            Text(message.value, color = Color(0xFF9FB3C2), fontSize = 11.sp)
            Button(
                enabled = !downloading.value,
                modifier = Modifier.fillMaxWidth(),
                onClick = {
                    downloading.value = true
                    progress.value = 0f
                    message.value = "در حال دریافت و اعتبارسنجی مدل…"
                    downloadJob.value = scope.launch {
                        try {
                            runCatching { repository.download { done, total -> scope.launch(Dispatchers.Main.immediate) { progress.value = (done.toFloat() / total.coerceAtLeast(1)).coerceIn(0f, 1f) } } }
                                .onSuccess { installed.value = true; message.value = "دانلود کامل و SHA-256 تأیید شد."; onModelReady() }
                                .onFailure {
                                    message.value = if (it is CancellationException) "دانلود لغو شد و فایل ناقص پاک شد." else (it.message ?: "دانلود ناموفق بود.")
                                }
                        } finally {
                            downloading.value = false
                            downloadJob.value = null
                        }
                    }
                }
            ) { Text("دریافت / بررسی مدل") }
            if (downloading.value) {
                Button(
                    onClick = { downloadJob.value?.cancel() },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("لغو دانلود") }
            }
            if (installed.value) {
                Button(
                    enabled = !downloading.value,
                    onClick = {
                        if (repository.deleteModel()) {
                            installed.value = false
                            message.value = "مدل از فضای خصوصی برنامه حذف شد."
                            onModelRemoved()
                        } else message.value = "حذف مدل ناموفق بود."
                    },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("حذف مدل دانلودشده") }
            }
        }
    }
}
