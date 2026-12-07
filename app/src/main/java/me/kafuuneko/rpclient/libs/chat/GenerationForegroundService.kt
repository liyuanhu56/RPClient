package me.kafuuneko.rpclient.libs.chat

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
import androidx.core.content.ContextCompat
import java.util.concurrent.atomic.AtomicInteger
import me.kafuuneko.rpclient.R

/**
 * 模型回复生成期间的前台服务保活外壳。
 *
 * 流式回复可能持续数分钟；切到后台后，系统会冻结或回收没有前台组件的进程，
 * 造成连接中断、回复残缺甚至整轮失败。生成开始时拉起本服务提升进程优先级，
 * 结束后撤下。服务本身不执行任何生成逻辑，被系统重建时安静退出即可。
 */
class GenerationForegroundService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startInForeground()
        return START_NOT_STICKY
    }

    /** 创建低优先级通知渠道，并以数据同步类型进入前台，兼容各系统版本要求。 */
    private fun startInForeground() {
        val manager = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.generation_keepalive_channel_name),
                NotificationManager.IMPORTANCE_LOW,
            )
            manager.createNotificationChannel(channel)
        }
        val notification: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(getString(R.string.generation_keepalive_notification_title))
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    companion object {
        /** 通知渠道标识。 */
        private const val CHANNEL_ID = "generation_keepalive"

        /** 前台通知标识。 */
        private const val NOTIFICATION_ID = 20260408

        /** 当前受保活保护的生成任务数，支持并发生成，也容忍异常路径漏配对。 */
        private val mActiveCount = AtomicInteger(0)

        /** 生成开始时调用：首个任务拉起前台服务，后续任务只累加计数。 */
        fun start(context: Context) {
            if (mActiveCount.getAndIncrement() == 0) {
                runCatching {
                    ContextCompat.startForegroundService(
                        context,
                        Intent(context, GenerationForegroundService::class.java),
                    )
                }
            }
        }

        /** 生成结束时调用：计数归零后撤下前台服务，失败静默处理避免影响收尾。 */
        fun stop(context: Context) {
            val remaining = mActiveCount.updateAndGet { value -> maxOf(value - 1, 0) }
            if (remaining == 0) {
                runCatching {
                    context.stopService(Intent(context, GenerationForegroundService::class.java))
                }
            }
        }
    }
}
