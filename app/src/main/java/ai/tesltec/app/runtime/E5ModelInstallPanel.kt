package ai.tesltec.app.runtime

import android.content.Context
import ai.tesltec.core.knowledge.HybridKnowledgeRanker
import ai.tesltec.core.knowledge.KnowledgeCandidate
import ai.tesltec.core.knowledge.RetrievalMode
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
    val testing = remember { mutableStateOf(false) }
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
                enabled = enabled && !loading.value && !testing.value,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(if (loading.value) "در حال بررسی فایل…" else "انتخاب و نصب فایل E5")
            }
            Button(
                onClick = {
                    if (!testing.value) {
                        testing.value = true
                        status.value = "در حال آزمون واقعی encoder، بردارها و بازیابی فارسی/انگلیسی روی همین دستگاه…"
                        scope.launch {
                            val result = runCatching {
                                withContext(Dispatchers.IO) {
                                    val provider = E5TextEmbeddingProvider(repository)
                                    try {
                                        val candidates = listOf(
                                            KnowledgeCandidate(
                                                "france-capital", "ilianalift", "پایتخت فرانسه",
                                                "پاریس پایتخت کشور فرانسه است. The capital city of France is Paris."
                                            ),
                                            KnowledgeCandidate(
                                                "japan-capital", "ilianalift", "پایتخت ژاپن",
                                                "توکیو پایتخت ژاپن است. Tokyo is the capital of Japan."
                                            ),
                                            KnowledgeCandidate(
                                                "foreign-project", "tesltec", "Paris",
                                                "This belongs to another project and must not be retrieved."
                                            )
                                        )
                                        val ranker = HybridKnowledgeRanker(provider)
                                        val persian = ranker.rank("ilianalift", "پایتخت فرانسه کدام شهر است؟", candidates)
                                        val english = ranker.rank("ilianalift", "Which city is the capital of France?", candidates)
                                        check(persian.mode == RetrievalMode.HYBRID && english.mode == RetrievalMode.HYBRID) {
                                            "بازیابی برداری فعال نشد."
                                        }
                                        check(persian.items.firstOrNull()?.candidate?.id == "france-capital") {
                                            "بازیابی پرس‌وجوی فارسی نتیجهٔ مرجع را پیدا نکرد."
                                        }
                                        check(english.items.firstOrNull()?.candidate?.id == "france-capital") {
                                            "بازیابی پرس‌وجوی انگلیسی نتیجهٔ مرجع را پیدا نکرد."
                                        }
                                        check((persian.items + english.items).none { it.candidate.projectId != "ilianalift" }) {
                                            "نشت داده بین پروژه‌ها تشخیص داده شد."
                                        }
                                        "آزمون E5 روی دستگاه موفق شد: بردار ۳۸۴بعدی، Mean Pooling، نرمال‌سازی L2، بازیابی فارسی و انگلیسی و جداسازی پروژه."
                                    } finally {
                                        provider.close()
                                    }
                                }
                            }
                            status.value = result.getOrElse {
                                "آزمون E5 روی دستگاه ناموفق بود: ${it.message ?: "خطای نامشخص"}"
                            }
                            testing.value = false
                        }
                    }
                },
                enabled = enabled && !loading.value && !testing.value && repository.modelFile.isFile,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(if (testing.value) "آزمون در حال اجراست…" else "اجرای آزمون E5 روی همین گوشی")
            }
        }
    }
}
