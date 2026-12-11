package br.com.meucheckin.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import br.com.meucheckin.ui.theme.*

/**
 * Guia informativo da versão unificada (v3.0).
 * Explica o agendamento único, a opção opcional de localização, economia de bateria e privacidade.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HowToUseScreen(
    onClose: () -> Unit
) {
    Scaffold(
        containerColor = ClockDarkBackground,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        "Como usar o app",
                        fontWeight = FontWeight.Bold,
                        fontSize = 20.sp,
                        color = ClockTextLight
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onClose) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Voltar",
                            tint = ClockTextLight
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = ClockDarkBackground)
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            InfoSectionCard(
                titulo = "1. Como funciona o Check-in Automático",
                corpo = "Agora tudo funciona em um único lugar através dos seus agendamentos de treino.\n\n" +
                    "Para cada treino que você frequenta, você define o horário, os dias da semana, o tempo após o início e se deseja ativar a variação humana (jitter) e/ou a verificação de localização."
            )

            InfoSectionCard(
                titulo = "2. Localização opcional (📍)",
                corpo = "• Desativada (padrão): no horário agendado, o check-in é feito automaticamente de qualquer lugar.\n\n" +
                    "• Ativada (\"Exigir localização na academia\"): no momento exato em que o alarme disparar, o app verifica se você está no CT Pablo Forlan BJJ (raio de 200 m).\n" +
                    "  – Se estiver na academia: o check-in é confirmado! 🥋\n" +
                    "  – Se não estiver lá (ex.: faltou no dia): o check-in não é feito e nenhuma notificação é exibida."
            )

            InfoSectionCard(
                titulo = "3. Como criar um agendamento",
                corpo = "1. Toque no botão + no canto inferior direito.\n" +
                    "2. Escolha o treino da grade da academia.\n" +
                    "3. Selecione os dias da semana, o atraso após o início e ative \"Exigir localização na academia\" se desejar.\n" +
                    "4. Toque em Salvar."
            )

            InfoSectionCard(
                titulo = "4. Economia de bateria",
                corpo = "Não há monitoramento contínuo de GPS nem chamadas à API fora do horário dos seus treinos.\n\n" +
                    "A localização só é consultada pontualmente quando um agendamento com o ícone 📍 dispara."
            )

            InfoSectionCard(
                titulo = "5. Dicas e privacidade",
                corpo = "• Mantenha as notificações permitidas para acompanhar confirmações e falhas.\n" +
                    "• Se ativar a localização em algum treino, conceda a permissão \"Permitir o tempo todo\".\n" +
                    "• \"Testar check-in agora\" no menu (⋮) executa um check-in imediato ignorando horário e localização.\n" +
                    "• Sua posição é processada apenas no aparelho para conferir a distância da academia; nada é enviado ao servidor além do check-in."
            )

            Spacer(Modifier.height(4.dp))

            Button(
                onClick = onClose,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp),
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = ClockPillBlue,
                    contentColor = ClockPillOnBlue
                )
            ) {
                Text("Entendi", fontWeight = FontWeight.Bold, fontSize = 16.sp)
            }

            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun InfoSectionCard(
    titulo: String,
    corpo: String
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = ClockCardOff),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = titulo,
                fontWeight = FontWeight.Bold,
                fontSize = 15.sp,
                color = ClockPillBlue
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = corpo,
                fontSize = 13.sp,
                lineHeight = 19.sp,
                color = ClockTextLight
            )
        }
    }
}
