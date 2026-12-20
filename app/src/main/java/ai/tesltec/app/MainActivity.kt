package ai.tesltec.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val Navy = Color(0xFF071827)
private val Cyan = Color(0xFF42D6E8)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { TesltecTheme { TesltecHome() } }
    }
}

@Composable
private fun TesltecTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = darkColorScheme(
        primary = Cyan,
        background = Navy,
        surface = Color(0xFF10283A),
        onPrimary = Navy,
        onBackground = Color(0xFFF2F7FA),
        onSurface = Color(0xFFF2F7FA)
    ), content = content)
}

@Composable
private fun TesltecHome() {
    val prompt = remember { mutableStateOf("") }
    Surface(modifier = Modifier.fillMaxSize(), color = Navy) {
        Column(
            modifier = Modifier.fillMaxSize().padding(horizontal = 22.dp, vertical = 28.dp),
            verticalArrangement = Arrangement.SpaceBetween,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("TESLTEC", color = Cyan, fontSize = 30.sp, fontWeight = FontWeight.Bold, letterSpacing = 4.sp)
                Text("The Eye of Sorrow Intelligence", color = Color.LightGray, fontSize = 12.sp)
                Text("دستیار هوشمند شخصی", modifier = Modifier.padding(top = 34.dp), fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
                Text(
                    "یک هسته هوشمند، چندین دستیار تخصصی؛ برای توسعه، مهندسی، مدیریت و کارهای روزمره.",
                    modifier = Modifier.padding(top = 12.dp),
                    color = Color(0xFFB7C7D3), textAlign = TextAlign.Center, lineHeight = 25.sp
                )
                Row(modifier = Modifier.fillMaxWidth().padding(top = 30.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    listOf("گفتگو", "پروژه‌ها", "ابزارها").forEach { label ->
                        Surface(modifier = Modifier.weight(1f), color = Color(0xFF10283A), shape = RoundedCornerShape(14.dp)) {
                            Text(label, modifier = Modifier.padding(vertical = 14.dp), textAlign = TextAlign.Center, color = Cyan)
                        }
                    }
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = prompt.value,
                    onValueChange = { prompt.value = it },
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text("درخواستت را برای Tesltec بنویس…") },
                    minLines = 2,
                    shape = RoundedCornerShape(18.dp)
                )
                Button(onClick = { /* Chat engine is connected in the next implementation phase. */ }, modifier = Modifier.fillMaxWidth(), enabled = prompt.value.isNotBlank()) {
                    Text("شروع گفتگو")
                }
                Text("نسخه آزمایشی اولیه · موتور هوش مصنوعی هنوز متصل نشده است", modifier = Modifier.fillMaxWidth(), color = Color.Gray, fontSize = 11.sp, textAlign = TextAlign.Center)
            }
        }
    }
}
