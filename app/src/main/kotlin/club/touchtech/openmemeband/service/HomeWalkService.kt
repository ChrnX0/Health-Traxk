package club.touchtech.openmemeband.service

import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder

class HomeWalkService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    internal companion object {
        fun start(context: Context) {
            context.startService(Intent(context, HomeWalkService::class.java))
        }
    }
}
