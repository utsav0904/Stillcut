package dev.stillcut

import android.app.*
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import java.lang.ref.WeakReference

/** Keeps an explicitly requested extraction alive while the activity is backgrounded. */
class ExtractionService : Service() {
    private val handler = Handler(Looper.getMainLooper())
    private val refresh = object : Runnable {
        override fun run() {
            val vm = current.get()
            if (vm == null || vm.screen != Screen.WORKING) {
                stopSelf()
                return
            }
            val cancel = PendingIntent.getService(this@ExtractionService, 0,
                Intent(this@ExtractionService, ExtractionService::class.java).setAction(CANCEL),
                PendingIntent.FLAG_IMMUTABLE)
            val open = PendingIntent.getActivity(this@ExtractionService, 1,
                Intent(this@ExtractionService, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE)
            val notification = Notification.Builder(this@ExtractionService, CHANNEL)
                .setSmallIcon(R.drawable.ic_content_cut).setContentTitle("Extracting frames")
                .setContentText("${vm.decoded} processed").setContentIntent(open)
                .setOngoing(true).setOnlyAlertOnce(true)
                .setProgress(100, (vm.progress * 100).toInt(), vm.decoded == 0)
                .addAction(Notification.Action.Builder(android.graphics.drawable.Icon.createWithResource(this@ExtractionService, R.drawable.ic_close), getString(R.string.cancel), cancel).build()).build()
            startForeground(27, notification)
            handler.postDelayed(this, 1000)
        }
    }

    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java)?.createNotificationChannel(
            NotificationChannel(CHANNEL, "Extraction", NotificationManager.IMPORTANCE_LOW))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        handler.removeCallbacks(refresh)
        if (intent?.action == CANCEL) {
            current.get()?.takeIf { it.screen == Screen.WORKING }?.back()
            stopSelf()
        } else refresh.run()
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        current.get()?.takeIf { it.screen == Screen.WORKING }?.back()
        stopSelf()
    }

    override fun onDestroy() {
        handler.removeCallbacks(refresh)
        super.onDestroy()
    }
    override fun onBind(intent: Intent?) = null

    companion object {
        private const val CHANNEL = "extraction"
        private const val CANCEL = "dev.stillcut.CANCEL"
        private var current = WeakReference<Studio>(null)
        fun start(app: Context, vm: Studio) {
            current = WeakReference(vm)
            try { app.startForegroundService(Intent(app, ExtractionService::class.java)) }
            catch (_: RuntimeException) {
                current.clear()
                vm.notifyUser("Background processing unavailable. Keep Stillcut open.")
            }
        }
        fun finish(app: Context, vm: Studio) {
            if (current.get() !== vm) return
            current.clear()
            app.stopService(Intent(app, ExtractionService::class.java))
        }
    }
}
