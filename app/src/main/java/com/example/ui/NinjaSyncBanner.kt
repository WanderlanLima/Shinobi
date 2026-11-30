package com.example.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.platform.testTag
import com.example.ui.theme.ShinobiAmber
import com.example.ui.theme.ShinobiAmberLight

/**
 * Faixa discreta no topo: mostra o andamento da sincronização de ninjas
 * e, depois de concluída, o resultado (toque para fechar).
 */
@Composable
fun NinjaSyncBanner(
    busy: Boolean,
    message: String?,
    onDismiss: () -> Unit,
) {
    val text = if (busy) message ?: "Verificando ninjas..." else message
    if (text.isNullOrBlank()) return

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp, start = 12.dp, end = 12.dp),
        contentAlignment = Alignment.TopCenter,
    ) {
        Row(
            modifier = Modifier
                .widthIn(max = 560.dp)
                .testTag("ninja_sync_banner")
                .clip(RoundedCornerShape(10.dp))
                .background(Color(0xF21A1A28))
                .border(1.dp, ShinobiAmber.copy(alpha = 0.5f), RoundedCornerShape(10.dp))
                .clickable(enabled = !busy) { onDismiss() }
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (busy) {
                CircularProgressIndicator(
                    modifier = Modifier.size(14.dp),
                    strokeWidth = 2.dp,
                    color = ShinobiAmberLight,
                )
                Spacer(Modifier.size(10.dp))
            }
            Text(
                text = text,
                style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.sp),
                fontWeight = FontWeight.SemiBold,
                color = Color(0xFFFEF3C7),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
