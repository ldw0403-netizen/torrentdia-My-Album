package com.myalbum.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat

/**
 * 가져오기(변환/복사) 동안 프로세스가 죽지 않게 유지하는 포그라운드 서비스.
 * 실제 작업은 ImportEngine의 단일 스레드에서 돈다.
 */
class ImportService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "사진 가져오기", NotificationManager.IMPORTANCE_LOW)
            )
        }
        val notification: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("My Album")
            .setContentText("사진을 가져오는 중입니다")
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setOngoing(true)
            .build()
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            } else {
                startForeground(NOTIF_ID, notification)
            }
        } catch (e: Exception) {
            // 포그라운드 승격 실패 시에도 작업 자체는 계속한다
            android.util.Log.w("ImportService", "startForeground failed: ${e.message}")
        }
        return START_STICKY
    }

    companion object {
        private const val CHANNEL_ID = "ma_import"
        private const val NOTIF_ID = 2001

        fun start(ctx: Context) {
            try {
                val intent = Intent(ctx, ImportService::class.java)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    ctx.startForegroundService(intent)
                } else {
                    ctx.startService(intent)
                }
            } catch (e: Exception) {
                android.util.Log.w("ImportService", "start failed: ${e.message}")
            }
        }

        fun stop(ctx: Context) {
            try {
                ctx.stopService(Intent(ctx, ImportService::class.java))
            } catch (e: Exception) {
                android.util.Log.w("ImportService", "stop failed: ${e.message}")
            }
        }
    }
}
