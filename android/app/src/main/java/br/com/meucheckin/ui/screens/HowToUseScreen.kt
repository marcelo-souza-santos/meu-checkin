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
 * Guia informativo explicando os modos de check-in, configuração,
 * janelas de economia de bateria, notificações e privacidade.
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
                titulo = "1. Os dois tipos de check-in",
                corpo = "• ⏰ Por horário (alarmes): você escolhe o treino, os dias da semana e quantos minutos após o início o check-in deve ser feito. Funciona sem localização, com variação humanizada opcional.\n\n" +
                    "• 📍 Por localização: o app detecta quando você chega ao CT Pablo Forlan BJJ e faz o check-in automaticamente entre 1 e 15 minutos depois (sempre dentro do horário da aula), apenas nos treinos e dias que você deixar ativados."
            )

            InfoSectionCard(
                titulo = "2. Como configurar",
                corpo = "• Por localização: ative o card no topo da tela, conceda a permissão de localização \"Permitir o tempo todo\" e revise os treinos pré-selecionados (desative ou exclua os que você não frequenta).\n\n" +
                    "• Por horário: toque no botão + no canto inferior direito, escolha o treino da academia, marque os dias da semana e toque em Salvar."
            )

            InfoSectionCard(
                titulo = "3. Quando a localização é verificada",
                corpo = "Para economizar bateria, o monitoramento só fica ativo de 15 minutos antes até 15 minutos depois de cada treino configurado (por exemplo: treino das 20:00 às 22:00 → monitoramento das 19:45 às 22:15).\n\n" +
                    "Fora desses horários — ou assim que o check-in do treino já for concluído — o Geofence e o GPS são desligados automaticamente."
            )

            InfoSectionCard(
                titulo = "4. Notificações no celular",
                corpo = "• Chegada detectada 📍: confirma que você está na academia e informa o horário humanizado previsto.\n" +
                    "• Check-in realizado 🥋: confirma que sua presença foi registrada na API.\n" +
                    "• Tentando novamente 🔄: se a API estiver iniciando ou sem sinal momentâneo, tenta até 3 vezes.\n" +
                    "• Erro ⚠️: só é exibido se sua chegada já estava confirmada dentro do horário e todas as tentativas falharem."
            )

            InfoSectionCard(
                titulo = "5. Dicas e solução de problemas",
                corpo = "• Mantenha as notificações permitidas para acompanhar as confirmações.\n" +
                    "• Evite \"Forçar parada\" do aplicativo nas configurações do Android.\n" +
                    "• Em aparelhos Xiaomi, Samsung ou Motorola, desative a restrição agressiva de bateria para o Meu Check-in.\n" +
                    "• A opção \"Testar check-in agora\" no menu (⋮) faz uma verificação manual imediata a qualquer momento."
            )

            InfoSectionCard(
                titulo = "6. Privacidade",
                corpo = "Sua localização é processada apenas dentro do seu aparelho para verificar a distância até a academia. Nenhuma coordenada é enviada ou armazenada em servidores externos."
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
