package com.vivox300.camerastudio

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build

class CameraStudioApp : Application() {

    override fun onCreate() {
        super.onCreate()
        createProcessingNotificationChannel()
    }

    private fun createProcessingNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_PROCESSING_ID,
                getString(R.string.notif_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.notif_channel_desc)
                setShowBadge(false)
            }
            val manager = getSystemService(NotificationManager::class.java)
            manager?.createNotificationChannel(channel)
        }
    }

    companion object {
        const val CHANNEL_PROCESSING_ID = "vivo_x300_camera_processing_channel"
        const val NOTIFICATION_ID = 3001
    }
}
