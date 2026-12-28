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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.dp
import ai.tesltec.core.model.ModelMessage
import kotlinx.coroutines.Job
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun LocalModelSettingsPanel(
    repository: LocalModelRepository,
    enabled: Boolean = true,
    onModelReady: () -> Unit,
    onModelRemoved: () -> Unit = {}
) {
    val scope = rememberCoroutineScope()
    val progress = remember { mutableStateOf(0f) }
    val downloading = remember { mutableStateOf(false) }
    val testing = remember { mutableStateOf(false) }
    val downloadJob = remember { mutableStateOf<Job?>(null) }
    val installed = remember { mutableStateOf(false) }
    val checking = remember { mutableStateOf(true) }
    val message = remember { mutableStateOf("در حال بررسی فایل مدل…") }
    // isModelInstalled verifies the large model file and its SHA-256; keep it off the UI thread.
    LaunchedEffect(repository) {
        installed.value = withContext(Dispatchers.IO) { repository.isModelInstalled() }
        message.value = if (installed.value) "مدل دریافت و SHA-256 آن تأیید شده است." else "مدل محلی هنوز دریافت نشده است."
        checking.value = false
    }
    Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF10283A))) {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("موتور زبانی مستقل Qwen3 • ARM64", color = Color(0xFF42D6E8))
            Text("مدل Qwen3-0.6B-Q4_0 از منبع رسمی ggml-org؛ حدود ۴۲۹ مگابایت. جدا از E5 و APK در فضای خصوصی برنامه ذخیره می‌شود.", color = Color(0xFF9FB3C2), fontSize = 11.sp)
            if (downloading.value) LinearProgressIndicator(progress = { progress.value }, modifier = Modifier.fillMaxWidth())
            Text(message.value, color = Color(0xFF9FB3C2), fontSize = 11.sp)
            Button(
                enabled = enabled && !checking.value && !downloading.value && !testing.value,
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
             ) { Text("دریافت و اعتبارسنجی مدل زبانی Qwen") }
            if (installed.value) {
                Button(
                    enabled = enabled && !checking.value && !downloading.value && !testing.value,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = {
                        testing.value = true
                        message.value = "در حال بارگذاری Qwen و آزمون استنتاج فارسی با ورودی بلند…"
                        scope.launch {
                            val localProvider = LocalModelProvider(repository.modelFile)
                            try {
                                val longSystem = List(220) { "این بخش برای بررسی پردازش ورودی بلند در موتور زبانی محلی است." }.joinToString(" ")
                                val answer = localProvider.complete(
                                    listOf(
                                        ModelMessage("system", longSystem),
                                        ModelMessage("user", "فقط عدد حاصل جمع ۲ و ۲ را بنویس.")
                                    )
                                ).content
                                check(Regex("(?<![0-9])4(?![0-9])|۴").containsMatchIn(answer)) {
                                    "مدل پاسخ مورد انتظار را تولید نکرد: " + answer
                                }
                                message.value = "آزمون واقعی Qwen موفق شد؛ بارگذاری مدل، پردازش ورودی بلند و پاسخ فارسی تأیید شد."
                            } catch (failure: Throwable) {
                                message.value = "آزمون اجرای Qwen ناموفق: " + (failure.message ?: "خطای نامشخص")
                            } finally {
                                localProvider.close()
                                testing.value = false
                            }
                        }
                    }
                ) { Text(if (testing.value) "در حال آزمون Qwen…" else "آزمون بارگذاری و پاسخ Qwen روی همین گوشی") }
            }
            if (downloading.value) {
                Button(
                    onClick = { downloadJob.value?.cancel() },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("لغو دانلود") }
            }
            if (installed.value) {
                Button(
                    enabled = enabled && !checking.value && !downloading.value && !testing.value,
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
