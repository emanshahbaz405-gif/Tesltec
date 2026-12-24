package ai.tesltec.app.memory

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.weight
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun MemoryProposalPanel(
    proposals: List<MemoryProposal>,
    onEdit: (String, String) -> Unit,
    onApprove: (MemoryProposal) -> Unit,
    onReject: (String) -> Unit
) {
    if (proposals.isEmpty()) return
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = Color(0xFF173B50))
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text("پیشنهادهای استخراج‌شده از گفتگو", color = Color(0xFF55D8F2))
            Text(
                "این موارد فقط پیشنهاد هستند. متن را بررسی یا ویرایش کن؛ ذخیره فقط با تأیید انجام می‌شود.",
                color = Color.LightGray,
                fontSize = 10.sp
            )
            proposals.forEach { proposal ->
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(
                        value = proposal.content,
                        onValueChange = { onEdit(proposal.id, it) },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("پیشنهاد حافظه") },
                        minLines = 2,
                        maxLines = 4
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = { onApprove(proposal) },
                            enabled = proposal.content.isNotBlank(),
                            modifier = Modifier.weight(1f)
                        ) { Text("تأیید و ذخیره") }
                        TextButton(
                            onClick = { onReject(proposal.id) },
                            modifier = Modifier.weight(1f)
                        ) { Text("رد پیشنهاد") }
                    }
                }
            }
        }
    }
}
