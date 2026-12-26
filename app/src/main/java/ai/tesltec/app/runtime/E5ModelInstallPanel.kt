package ai.tesltec.app.runtime

import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Allows importing the unzipped, CI-validated GGUF without bundling it into the APK. */
@Composable
fun E5ModelInstallPanel(
    context: Context,
    repository: E5ModelRepository,
    enabled: Boolean = true,
    onInstalled: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val status = remember { mutableStateOf("در حال بررسی فایل مدل E5…") }
    val loading = remember { mutableStateOf(false) }
    LaunchedEffect(repository) {
        val installed = withContext(Dispatchers.IO) { repository.isModelInstalled() }
        status.value = if (installed) "مدل E5 نصب و SHA-256 آن تأیید شده است."
            else "مدل E5 هنوز نصب نشده است؛ بازیابی فعلاً به حالت واژگانی برمی‌گردد."
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && !loading.value) {
            loading.value = true
            status.value = "در حال واردکردن و اعتبارسنجی فایل E5…"
            scope.launch {
                val result = runCatching {
                    withContext(Dispatchers.IO) {
                        val input = context.contentResolver.openInputStream(uri)
                            ?: error("خواندن فایل انتخاب‌شده ممکن نیست.")
                        repository.installFrom(input)
                    }
                }
                result.onSuccess {
                    onInstalled()
                    status.value = "مدل E5 نصب شد و SHA-256 آن با نسخهٔ مرجع مطابقت دارد."
                }.onFailure {
                    status.value = "نصب مدل E5 ناموفق بود: ${it.message ?: "خطای نامشخص"}"
                }
                loading.value = false
            }
        }
    }

    Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF10283A))) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            Text("موتور مستقل بازیابی معنایی E5", color = Color(0xFF42D6E8))
            Text(
                "فایل GGUF را از Artifact اعتبارسنجی‌شده دریافت و از ZIP خارج کن؛ سپس همین فایل را انتخاب کن. مدل داخل APK قرار نمی‌گیرد و با Qwen جداست.",
                color = Color(0xFFB8C9D4)
            )
            Text(status.value, color = Color(0xFF9FB3C2))
            Button(
                onClick = { picker.launch(arrayOf("*/*")) },
                enabled = enabled && !loading.value,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(if (loading.value) "در حال بررسی فایل…" else "انتخاب و نصب فایل E5")
            }
        }
    }
}
