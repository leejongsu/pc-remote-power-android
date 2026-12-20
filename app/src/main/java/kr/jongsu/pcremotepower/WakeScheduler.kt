package kr.jongsu.pcremotepower

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import java.util.Calendar
import java.util.concurrent.TimeUnit

/**
 * 요일·시각 예약 알람을 AlarmManager에 등록/취소합니다.
 * Android 12+에서 정확한 알람 권한이 있으면 setExactAndAllowWhileIdle,
 * 없으면 setAndAllowWhileIdle로 예약합니다. (권한이 없어도 예약은 동작하며 몇 분 늦을 수 있음)
 */
object WakeScheduler {
    const val ACTION_SCHEDULED_WAKE = "kr.jongsu.pcremotepower.action.SCHEDULED_WAKE"
    const val EXTRA_DEVICE_ID = "extra_device_id"
    private const val SYNC_WORK_NAME = "wake_alarm_sync"

    /** PC 한 대의 예약을 취소한 뒤, 예약이 켜져 있고 주소가 준비된 경우에만 다시 등록합니다. */
    fun rescheduleDevice(context: Context, device: PcDevice) {
        cancelDevice(context, device.id)
        if (!device.scheduleEnabled || !device.isReady) return
        scheduleDevice(context, device)
    }

    fun scheduleDevice(context: Context, device: PcDevice) {
        val triggerAt = nextTriggerMillis(
            System.currentTimeMillis(),
            device.scheduleHour,
            device.scheduleMinute,
            device.scheduleDays
        ) ?: return
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val pendingIntent = buildPendingIntent(context, device.id)
        val canExact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarmManager.canScheduleExactAlarms()
        try {
            if (canExact) {
                alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pendingIntent)
            } else {
                alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pendingIntent)
            }
        } catch (e: SecurityException) {
            alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pendingIntent)
        }
    }

    fun cancelDevice(context: Context, deviceId: String) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val existing = PendingIntent.getBroadcast(
            context,
            requestCode(deviceId),
            alarmIntent(context, deviceId),
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
        )
        if (existing != null) {
            alarmManager.cancel(existing)
            existing.cancel()
        }
    }

    /** 저장된 모든 PC의 예약을 다시 등록합니다. (부팅 후·앱 실행 시·시각 변경 시) */
    fun rescheduleAll(context: Context) {
        val store = DeviceStore(context)
        store.loadDevices().forEach { rescheduleDevice(context, it) }
    }

    /** WorkManager로 12시간마다 예약 알람을 다시 맞추는 보조 작업을 등록합니다. */
    fun ensurePeriodicSync(context: Context) {
        val request = PeriodicWorkRequestBuilder<AlarmSyncWorker>(12, TimeUnit.HOURS).build()
        WorkManager.getInstance(context.applicationContext)
            .enqueueUniquePeriodicWork(SYNC_WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, request)
    }

    /**
     * days는 Calendar.SUNDAY(1) ~ Calendar.SATURDAY(7) 집합.
     * now 이후에 조건(요일·시각)에 맞는 가장 가까운 시각을 epoch millis로 돌려줍니다. 요일이 없으면 null.
     */
    fun nextTriggerMillis(now: Long, hour: Int, minute: Int, days: Set<Int>): Long? {
        if (days.isEmpty()) return null
        val calendar = Calendar.getInstance()
        calendar.timeInMillis = now
        calendar.set(Calendar.HOUR_OF_DAY, hour)
        calendar.set(Calendar.MINUTE, minute)
        calendar.set(Calendar.SECOND, 0)
        calendar.set(Calendar.MILLISECOND, 0)
        if (calendar.timeInMillis <= now) {
            calendar.add(Calendar.DAY_OF_YEAR, 1)
        }
        for (i in 0 until 8) {
            if (days.contains(calendar.get(Calendar.DAY_OF_WEEK))) {
                return calendar.timeInMillis
            }
            calendar.add(Calendar.DAY_OF_YEAR, 1)
        }
        return null
    }

    private fun requestCode(deviceId: String): Int = deviceId.hashCode()

    private fun alarmIntent(context: Context, deviceId: String): Intent =
        Intent(context, WakeAlarmReceiver::class.java).apply {
            action = ACTION_SCHEDULED_WAKE
            data = Uri.parse("pcremotepower://wake/$deviceId")
            putExtra(EXTRA_DEVICE_ID, deviceId)
        }

    private fun buildPendingIntent(context: Context, deviceId: String): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            requestCode(deviceId),
            alarmIntent(context, deviceId),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
}
