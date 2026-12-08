package br.com.meucheckin.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import br.com.meucheckin.domain.model.LocationTreinoConfig
import br.com.meucheckin.domain.util.AlarmFormatters
import br.com.meucheckin.ui.theme.*

/**
 * Card compacto para cada treino configurado no Check-in por Localização.
 * Permite escolher dias da semana, trocar o treino da grade, ativar/desativar ou excluir.
 */
@Composable
fun LocationTreinoCard(
    config: LocationTreinoConfig,
    isExpanded: Boolean,
    onCardClick: () -> Unit,
    onOpenTreinoSelect: () -> Unit,
    onToggle: (Boolean) -> Unit,
    onSave: (LocationTreinoConfig) -> Unit,
    onDelete: () -> Unit
) {
    val diasState = remember(config) {
        mutableStateMapOf<Int, Boolean>().apply {
            (1..7).forEach { put(it, config.diasSemana.contains(it)) }
        }
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onCardClick),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (config.enabled) ClockChipBg else ClockDarkBackground.copy(alpha = 0.6f)
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp)
        ) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "${config.horarioInicio}–${config.horarioFim} • ${config.titulo}",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (config.enabled) ClockTextLight else ClockTextDim
                    )
                    Text(
                        text = AlarmFormatters.formatDiasCompacto(config.diasSemana),
                        fontSize = 12.sp,
                        color = if (config.enabled) ClockPillBlue else ClockTextDim
                    )
                }

                Switch(
                    checked = config.enabled,
                    onCheckedChange = onToggle,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = ClockPillBlue,
                        checkedTrackColor = Color(0xFF1D556F),
                        uncheckedThumbColor = ClockTextDim,
                        uncheckedTrackColor = Color(0xFF2C2F36)
                    )
                )
            }

            AnimatedVisibility(visible = isExpanded) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(top = 12.dp)
                ) {
                    val diasOrdem = listOf(
                        7 to "D", 1 to "S", 2 to "T", 3 to "Q", 4 to "Q", 5 to "S", 6 to "S"
                    )
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        diasOrdem.forEach { (diaNum, sigla) ->
                            val isSel = diasState[diaNum] == true
                            Box(
                                modifier = Modifier
                                    .size(34.dp)
                                    .clip(CircleShape)
                                    .background(if (isSel) ClockPillBlue else ClockCardOff)
                                    .clickable { diasState[diaNum] = !isSel },
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    sigla,
                                    color = if (isSel) ClockPillOnBlue else ClockTextLight,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 12.sp
                                )
                            }
                        }
                    }

                    Spacer(Modifier.height(10.dp))

                    Text(
                        "Variação humanizada (1–15 min) ativa automaticamente após a chegada.",
                        fontSize = 11.sp,
                        color = ClockTextDim
                    )

                    Spacer(Modifier.height(10.dp))

                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row {
                            TextButton(
                                onClick = onDelete,
                                colors = ButtonDefaults.textButtonColors(contentColor = ClockDeleteRed)
                            ) {
                                Text("Excluir", fontSize = 13.sp)
                            }
                            TextButton(onClick = onOpenTreinoSelect) {
                                Text("Trocar treino", fontSize = 13.sp, color = ClockPillBlue)
                            }
                        }

                        Button(
                            onClick = {
                                val selectedDays = diasState.filter { it.value }.keys.toSet()
                                onSave(
                                    config.copy(
                                        diasSemana = if (selectedDays.isEmpty()) setOf(1, 3, 5) else selectedDays,
                                        enabled = true
                                    )
                                )
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = ClockPillBlue,
                                contentColor = ClockPillOnBlue
                            ),
                            shape = RoundedCornerShape(16.dp),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
                        ) {
                            Text("Salvar", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
    }
}
