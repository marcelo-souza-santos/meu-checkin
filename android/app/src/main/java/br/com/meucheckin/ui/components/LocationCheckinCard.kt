package br.com.meucheckin.ui.components

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import br.com.meucheckin.ui.theme.*

/**
 * Card visual para a funcionalidade de check-in automático por localização.
 * Exibe status da janela ativa, economia de bateria ou check-in humanizado agendado.
 */
@Composable
fun LocationCheckinCard(
    enabled: Boolean,
    hasPermission: Boolean,
    statusText: String,
    onToggle: (Boolean) -> Unit,
    onRequestPermission: () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = if (enabled && hasPermission) ClockCardBlue else ClockCardOff
        ),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Default.LocationOn,
                contentDescription = "Localização",
                tint = if (enabled && hasPermission) ClockPillBlue else ClockTextDim,
                modifier = Modifier.size(32.dp)
            )

            Spacer(Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    "Check-in por Localização",
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp,
                    color = ClockTextLight
                )
                Text(
                    "CT Pablo Forlan BJJ",
                    fontSize = 13.sp,
                    color = ClockPillBlue
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    when {
                        !hasPermission && enabled -> "⚠️ Permissão de localização necessária"
                        enabled -> statusText.ifBlank { "📡 Monitorando janelas de treino" }
                        else -> "Desativado"
                    },
                    fontSize = 12.sp,
                    color = when {
                        !hasPermission && enabled -> ClockDeleteRed
                        enabled -> ClockTextLight
                        else -> ClockTextDim
                    }
                )
                if (enabled && hasPermission) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        "Validação 15 min antes/depois do treino • Check-in humanizado (1–15 min) no horário da aula",
                        fontSize = 11.sp,
                        color = ClockTextDim
                    )
                }
            }

            Switch(
                checked = enabled && hasPermission,
                onCheckedChange = { newValue ->
                    if (newValue && !hasPermission) {
                        onRequestPermission()
                    } else {
                        onToggle(newValue)
                    }
                },
                colors = SwitchDefaults.colors(
                    checkedTrackColor = ClockPillBlue,
                    uncheckedTrackColor = ClockCardOff
                )
            )
        }
    }
}
