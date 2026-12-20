package app.airhand.android.host

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import app.airhand.android.AirhandApp
import app.airhand.android.R
import app.airhand.android.ui.session.SessionActivity

/**
 * 主控端切到后台时启动的 3 分钟前台保活服务：
 * 保持网络不断连、通知栏展示目标设备与剩余时间（支持一键返回或断开），3 分钟到期自动断开。
 */
class SessionKeepAliveService : Service() {
    private val main = Handler(Looper.getMainLooper())
    private var deadlineMs = 0L
    private var peerName = ""

    private val tick = object : Runnable {
        override fun run() {
            val session = AirhandApp.instance.session.value
            if (session == null) {
                gracefulStop()
                return
            }
            val leftMs = deadlineMs - System.currentTimeMillis()
            if (leftMs <= 0L) {
                Log.i(TAG, "background keep-alive expired (3 min), ending session")
                AirhandApp.instance.endSession(session)
                gracefulStop()
                return
            }
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            runCatching { nm.notify(NOTIFICATION_ID, buildNotification(leftMs)) }
            main.postDelayed(this, TICK_MS)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        val extraPeer = intent?.getStringExtra(EXTRA_PEER).orEmpty()
        if (extraPeer.isNotBlank()) {
            peerName = extraPeer
        } else if (peerName.isBlank()) {
            peerName = getString(R.string.app_name)
        }

        // 只要存在未履约的 startForegroundService()，无论本次 action 是什么，都先完成一次 startForeground() 契约
        var enterAttempted = false
        var enterSucceeded = false
        if (state.needsForegroundFulfillment()) {
            enterAttempted = true
            enterSucceeded = enterForeground(KEEP_ALIVE_MS)
        }

        if (action == ACTION_DISCONNECT) {
            AirhandApp.instance.endSession()
            gracefulStop()
            return START_NOT_STICKY
        }
        if (action == ACTION_STOP || state.stopRequested) {
            gracefulStop()
            return START_NOT_STICKY
        }

        // 正常 ACTION_START 路径（未请求停止）
        peerName = extraPeer.ifBlank { getString(R.string.app_name) }
        deadlineMs = System.currentTimeMillis() + KEEP_ALIVE_MS
        if (!state.inForeground) {
            val ok = if (enterAttempted) enterSucceeded else enterForeground(KEEP_ALIVE_MS)
            if (!ok) {
                AirhandApp.instance.session.value?.let { AirhandApp.instance.scheduleBackgroundTimeout(it) }
                gracefulStop()
                return START_NOT_STICKY
            }
        } else {
            state.clearStartRequested()
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            runCatching { nm.notify(NOTIFICATION_ID, buildNotification(KEEP_ALIVE_MS)) }
        }
        main.removeCallbacks(tick)
        main.postDelayed(tick, TICK_MS)
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        main.removeCallbacks(tick)
        state.reset()
        super.onDestroy()
    }

    private fun enterForeground(leftMs: Long): Boolean {
        return try {
            val n = buildNotification(leftMs)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIFICATION_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            } else {
                startForeground(NOTIFICATION_ID, n)
            }
            state.onEnteredForeground()
            true
        } catch (e: Exception) {
            Log.w(TAG, "cannot start keep-alive foreground service: $e")
            false
        }
    }

    private fun gracefulStop() {
        main.removeCallbacks(tick)
        if (state.consumeForegroundForStop()) {
            runCatching { ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE) }
        }
        stopSelf()
    }

    private fun buildNotification(leftMs: Long): Notification {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && nm.getNotificationChannel(CHANNEL_ID) == null) {
            nm.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    getString(R.string.keepalive_channel),
                    NotificationManager.IMPORTANCE_LOW,
                ).apply { setShowBadge(false) },
            )
        }
        val retIntent = Intent(this, SessionActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val returnPending = PendingIntent.getActivity(
            this,
            10,
            retIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val disconnectPending = PendingIntent.getService(
            this,
            11,
            Intent(this, SessionKeepAliveService::class.java).setAction(ACTION_DISCONNECT),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val secs = ((leftMs + 999) / 1000).toInt().coerceAtLeast(1)
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        val titlePeer = peerName.ifBlank { getString(R.string.app_name) }
        return builder
            .setSmallIcon(R.drawable.ic_stat_airhand)
            .setContentTitle(getString(R.string.keepalive_title, titlePeer))
            .setContentText(getString(R.string.keepalive_text, secs))
            .setContentIntent(returnPending)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(Notification.Action.Builder(null, getString(R.string.keepalive_return), returnPending).build())
            .addAction(Notification.Action.Builder(null, getString(R.string.keepalive_disconnect), disconnectPending).build())
            .build()
    }

    internal enum class StopAction {
        IGNORE,
        DEFER,
        STOP_SERVICE,
    }

    internal data class StartSnapshot(
        val startRequested: Boolean,
        val stopRequested: Boolean,
    )

    internal class KeepAliveState {
        private val lock = Any()

        @Volatile
        var startRequested: Boolean = false
            private set

        @Volatile
        var inForeground: Boolean = false
            private set

        @Volatile
        var stopRequested: Boolean = false
            private set

        fun attemptStart(startCall: () -> Boolean): Boolean {
            val snapshot = synchronized(lock) {
                val snap = StartSnapshot(startRequested = startRequested, stopRequested = stopRequested)
                stopRequested = false
                startRequested = true
                snap
            }
            val ok = startCall()
            if (!ok) {
                synchronized(lock) {
                    if (!inForeground) {
                        startRequested = snapshot.startRequested
                        stopRequested = snapshot.stopRequested
                    } else {
                        startRequested = false
                    }
                }
            }
            return ok
        }

        fun onStopRequested(): StopAction = synchronized(lock) {
            when {
                inForeground -> {
                    stopRequested = false
                    StopAction.STOP_SERVICE
                }
                startRequested -> {
                    stopRequested = true
                    StopAction.DEFER
                }
                else -> StopAction.IGNORE
            }
        }

        fun needsForegroundFulfillment(): Boolean = synchronized(lock) {
            startRequested && !inForeground
        }

        fun onEnteredForeground() = synchronized(lock) {
            inForeground = true
            startRequested = false
        }

        fun clearStartRequested() = synchronized(lock) {
            startRequested = false
        }

        fun consumeForegroundForStop(): Boolean = synchronized(lock) {
            val wasForeground = inForeground
            inForeground = false
            startRequested = false
            stopRequested = false
            wasForeground
        }

        fun reset() = synchronized(lock) {
            startRequested = false
            inForeground = false
            stopRequested = false
        }
    }

    companion object {
        private const val TAG = "airhand"
        private const val CHANNEL_ID = "session_keepalive"
        private const val NOTIFICATION_ID = 2
        private const val KEEP_ALIVE_MS = 180_000L
        private const val TICK_MS = 1_000L
        private const val ACTION_START = "app.airhand.android.KEEPALIVE_START"
        private const val ACTION_STOP = "app.airhand.android.KEEPALIVE_STOP"
        private const val ACTION_DISCONNECT = "app.airhand.android.KEEPALIVE_DISCONNECT"
        private const val EXTRA_PEER = "peer"

        internal val state = KeepAliveState()

        /** 启动前台保活服务；若缺少通知权限或启动失败返回 false，由调用方兜底启动 3 分钟后台超时。 */
        fun start(context: Context, peerName: String): Boolean {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) {
                Log.w(TAG, "POST_NOTIFICATIONS missing, skipping foreground keep-alive notification")
                return false
            }
            val i = Intent(context, SessionKeepAliveService::class.java)
                .setAction(ACTION_START)
                .putExtra(EXTRA_PEER, peerName)
            return state.attemptStart {
                runCatching {
                    ContextCompat.startForegroundService(context, i)
                    true
                }.getOrElse { e ->
                    Log.w(TAG, "startForegroundService failed: $e")
                    false
                }
            }
        }

        fun stop(context: Context) {
            if (state.onStopRequested() == StopAction.STOP_SERVICE) {
                runCatching {
                    context.stopService(Intent(context, SessionKeepAliveService::class.java))
                }
            }
        }
    }
}
