package id.opensuite.mobile

import android.app.*
import android.content.Intent
import android.os.IBinder

class ProxyService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel("proxy", "Proxy", NotificationManager.IMPORTANCE_LOW))
        startForeground(1, Notification.Builder(this, "proxy")
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setContentTitle("Proxy aktif di 127.0.0.1:${Proxy.PORT}").build())
        Proxy.start()
        return START_NOT_STICKY
    }
    override fun onDestroy() { Proxy.stop() }
}
