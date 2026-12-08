package br.com.meucheckin.ui.components

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import br.com.meucheckin.domain.model.LocationTreinoConfig
import br.com.meucheckin.ui.theme.*

/**
 * Card visual para o Check-in Automático por Localização.
 * Exibe status, botão de ajuda (ⓘ), toggle principal e a lista de treinos configurados.
 */
@Composable
fun LocationCheckinCard(
    enabled: Boolean,
    hasPermission: Boolean,
    statusText: String,
    treinos: List<LocationTreinoConfig>,
    onToggle: (Boolean) -> Unit,
    onRequestPermission: () -> Unit,
    onOpenHowToUse: () -> Unit,
    onAddTreino: () -> Unit,
    onSelectTreinoForConfig: (String) -> Unit,
    onToggleTreino: (String, Boolean) -> Unit,
    onSaveTreino: (LocationTreinoConfig) -> Unit,
    onDeleteTreino: (String) -> Unit
) {
    var expandedTreinoId by remember { mutableStateOf<String?>(null) }

    Card(
        colors = CardDefaults.cardColors(
            containerColor = if (enabled && hasPermission) ClockCardBlue else ClockCardOff
        ),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Default.LocationOn,
                    contentDescription = "Localização",
                    tint = if (enabled && hasPermission) ClockPillBlue else ClockTextDim,
                    modifier = Modifier.size(30.dp)
                )

                Spacer(Modifier.width(12.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "Check-in por Localização",
                            fontWeight = FontWeight.Bold,
                            fontSize = 16.sp,
                            color = ClockTextLight
                        )
                        IconButton(
                            onClick = onOpenHowToUse,
                            modifier = Modifier.size(28.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Info,
                                contentDescription = "Como usar",
                                tint = ClockPillBlue,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                    Text(
                        "CT Pablo Forlan BJJ",
                        fontSize = 13.sp,
                        color = ClockPillBlue
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        when {
                            !hasPermission && enabled -> "⚠️ Permissão de localização necessária"
                            enabled -> statusText.ifBlank { "📡 Monitorando janelas configuradas" }
                            else -> "Desativado"
                        },
                        fontSize = 12.sp,
                        color = when {
                            !hasPermission && enabled -> ClockDeleteRed
                            enabled -> ClockTextLight
                            else -> ClockTextDim
                        }
                    )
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

            if (enabled && hasPermission) {
                Spacer(Modifier.height(12.dp))
                HorizontalDivider(color = ClockTextDim.copy(alpha = 0.2f))
                Spacer(Modifier.height(10.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "Treinos monitorados",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = ClockTextLight
                    )
                    TextButton(
                        onClick = onAddTreino,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Add,
                            contentDescription = null,
                            tint = ClockPillBlue,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text("Adicionar treino", fontSize = 12.sp, color = ClockPillBlue)
                    }
                }

                if (treinos.isEmpty()) {
                    Text(
                        "Adicione pelo menos um treino para ativar o monitoramento.",
                        fontSize = 12.sp,
                        color = ClockDeleteRed,
                        modifier = Modifier.padding(vertical = 6.dp)
                    )
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        treinos.forEach { cfg ->
                            val isExpanded = expandedTreinoId == cfg.id
                            LocationTreinoCard(
                                config = cfg,
                                isExpanded = isExpanded,
                                onCardClick = {
                                    expandedTreinoId = if (isExpanded) null else cfg.id
                                },
                                onOpenTreinoSelect = { onSelectTreinoForConfig(cfg.id) },
                                onToggle = { en -> onToggleTreino(cfg.id, en) },
                                onSave = { updated ->
                                    onSaveTreino(updated)
                                    expandedTreinoId = null
                                },
                                onDelete = {
                                    onDeleteTreino(cfg.id)
                                    if (expandedTreinoId == cfg.id) expandedTreinoId = null
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}
