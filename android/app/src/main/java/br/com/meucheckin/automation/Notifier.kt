package br.com.meucheckin.automation

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import androidx.core.app.NotificationCompat

object Notifier {
    private const val CHANNEL_ID = "checkin_automation_channel"

    private fun getManager(context: Context): NotificationManager? {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            ?: return null

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Check-in Automático",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Notificações de confirmação e falha de check-in"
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

    fun notificarCheckinRealizado(context: Context, treinoDesc: String) {
        notify(
            context = context,
            titulo = "Check-in realizado! 🥋",
            mensagem = "Presença confirmada automaticamente para $treinoDesc.",
            sucesso = true
        )
    }

    fun notificarErroCheckin(context: Context, erro: String) {
        notify(
            context = context,
            titulo = "Erro ao fazer check-in ⚠️",
            mensagem = erro,
            sucesso = false
        )
    }
}
