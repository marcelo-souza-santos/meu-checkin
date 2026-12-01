package br.com.meucheckin.automation

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import androidx.core.app.NotificationCompat

object Notifier {
    private const val CHANNEL_ID = "checkin_automation_channel"
    private const val LOCATION_PROGRESS_NOTIFICATION_ID = 9001

    private fun getManager(context: Context): NotificationManager? {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            ?: return null

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Check-in Automático",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Notificações de chegada, agendamento e status de check-in"
            }
            manager.createNotificationChannel(channel)
        }
        return manager
    }

    fun notify(
        context: Context,
        titulo: String,
        mensagem: String,
        @Suppress("UNUSED_PARAMETER") sucesso: Boolean,
        notificationId: Int = (System.currentTimeMillis() % 100000).toInt()
    ) {
        val manager = getManager(context) ?: return

        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(titulo)
            .setContentText(mensagem)
            .setStyle(NotificationCompat.BigTextStyle().bigText(mensagem))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)

        manager.notify(notificationId, builder.build())
    }

    fun notificarChegadaAcademia(context: Context, horarioPrevisto: String, treinoDesc: String) {
        notify(
            context = context,
            titulo = "Chegada na academia detectada 📍",
            mensagem = "Você chegou ao CT Pablo Forlan BJJ. Check-in humanizado para $treinoDesc previsto por volta das $horarioPrevisto.",
            sucesso = true,
            notificationId = LOCATION_PROGRESS_NOTIFICATION_ID
        )
    }

    fun notificarTentandoNovamente(context: Context, motivo: String, tentativa: Int, maxTentativas: Int) {
        notify(
            context = context,
            titulo = "Tentando check-in novamente 🔄",
            mensagem = "$motivo Tentativa $tentativa de $maxTentativas agendada em ~2 minutos.",
            sucesso = false,
            notificationId = LOCATION_PROGRESS_NOTIFICATION_ID
        )
    }

    fun notificarCheckinRealizado(context: Context, treinoDesc: String) {
        val manager = getManager(context) ?: return
        manager.cancel(LOCATION_PROGRESS_NOTIFICATION_ID)
        notify(
            context = context,
            titulo = "Check-in realizado! 🥋",
            mensagem = "Presença confirmada automaticamente para $treinoDesc.",
            sucesso = true
        )
    }

    fun notificarErroCheckin(context: Context, erro: String) {
        val manager = getManager(context) ?: return
        manager.cancel(LOCATION_PROGRESS_NOTIFICATION_ID)
        notify(
            context = context,
            titulo = "Erro ao fazer check-in ⚠️",
            mensagem = erro,
            sucesso = false
        )
    }

    fun limparNotificacaoProgresso(context: Context) {
        getManager(context)?.cancel(LOCATION_PROGRESS_NOTIFICATION_ID)
    }
}
