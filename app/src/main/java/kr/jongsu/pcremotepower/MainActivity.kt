package kr.jongsu.pcremotepower

import android.app.AlarmManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.LayoutInflater
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {

    private lateinit var store: DeviceStore
    private val executor = Executors.newSingleThreadExecutor()
    private val timeFormat = SimpleDateFormat("MM-dd HH:mm:ss", Locale.KOREA)
    private val wakeButtons = mutableMapOf<String, MaterialButton>()

    private lateinit var resultCard: MaterialCardView
    private lateinit var tvResult: TextView
    private lateinit var deviceContainer: LinearLayout
    private lateinit var logContainer: LinearLayout
    private lateinit var logCard: MaterialCardView
    private lateinit var tvDeviceCount: TextView
    private lateinit var tvLogCount: TextView
    private lateinit var tvExactStatus: TextView
    private lateinit var tvBatteryStatus: TextView
    private lateinit var btnExactAlarm: MaterialButton
    private lateinit var btnBattery: MaterialButton

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        setContentView(R.layout.activity_main)

        store = DeviceStore(this)
        applyWindowInsets(findViewById(R.id.rootScroll))

        resultCard = findViewById(R.id.resultCard)
        tvResult = findViewById(R.id.tvResult)
        deviceContainer = findViewById(R.id.deviceContainer)
        logContainer = findViewById(R.id.logContainer)
        logCard = findViewById(R.id.logCard)
        tvDeviceCount = findViewById(R.id.tvDeviceCount)
        tvLogCount = findViewById(R.id.tvLogCount)
        tvExactStatus = findViewById(R.id.tvExactStatus)
        tvBatteryStatus = findViewById(R.id.tvBatteryStatus)
        btnExactAlarm = findViewById(R.id.btnExactAlarm)
        btnBattery = findViewById(R.id.btnBattery)

        findViewById<MaterialButton>(R.id.btnAddDevice).setOnClickListener {
            DeviceEditDialog.show(this, null) { refreshAll() }
        }
        findViewById<MaterialButton>(R.id.btnHeroGuide).setOnClickListener {
            startActivity(Intent(this, GuideActivity::class.java))
        }
        findViewById<MaterialButton>(R.id.btnOpenGuide).setOnClickListener {
            startActivity(Intent(this, GuideActivity::class.java))
        }
        btnExactAlarm.setOnClickListener { openExactAlarmSettings() }
        btnBattery.setOnClickListener { requestIgnoreBatteryOptimization() }

        WakeScheduler.ensurePeriodicSync(this)
    }

    override fun onResume() {
        super.onResume()
        // 화면에 돌아오면 권한 상태와 예약 알람을 최신 상태로 맞춥니다.
        WakeScheduler.rescheduleAll(this)
        refreshAll()
    }

    override fun onDestroy() {
        super.onDestroy()
        executor.shutdownNow()
    }

    private fun applyWindowInsets(root: View) {
        val baseLeft = root.paddingLeft
        val baseTop = root.paddingTop
        val baseRight = root.paddingRight
        val baseBottom = root.paddingBottom
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            view.setPadding(
                baseLeft + bars.left,
                baseTop + bars.top,
                baseRight + bars.right,
                baseBottom + bars.bottom
            )
            insets
        }
    }

    private fun refreshAll() {
        updateSystemStatus()
        renderDevices()
        renderLogs()
    }

    private fun updateSystemStatus() {
        val alarmManager = getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val exactOk = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarmManager.canScheduleExactAlarms()
        if (exactOk) {
            tvExactStatus.text = "정확한 알람: 사용 가능"
            tvExactStatus.setTextColor(ContextCompat.getColor(this, R.color.status_ok))
            btnExactAlarm.visibility = View.GONE
        } else {
            tvExactStatus.text = "정확한 알람: 권한 필요 (예약이 몇 분 늦어질 수 있어요)"
            tvExactStatus.setTextColor(ContextCompat.getColor(this, R.color.status_warn))
            btnExactAlarm.visibility = View.VISIBLE
        }

        val powerManager = getSystemService(Context.POWER_SERVICE) as PowerManager
        val batteryOk = powerManager.isIgnoringBatteryOptimizations(packageName)
        if (batteryOk) {
            tvBatteryStatus.text = "배터리 최적화 예외: 적용됨"
            tvBatteryStatus.setTextColor(ContextCompat.getColor(this, R.color.status_ok))
            btnBattery.visibility = View.GONE
        } else {
            tvBatteryStatus.text = "배터리 최적화 예외: 설정 권장 (예약이 지연될 수 있어요)"
            tvBatteryStatus.setTextColor(ContextCompat.getColor(this, R.color.status_warn))
            btnBattery.visibility = View.VISIBLE
        }
    }

    private fun renderDevices() {
        val devices = store.loadDevices()
        deviceContainer.removeAllViews()
        wakeButtons.clear()
        tvDeviceCount.text = "${devices.size}대"

        val inflater = LayoutInflater.from(this)
        devices.forEach { device ->
            val item = inflater.inflate(R.layout.item_device, deviceContainer, false)
            val tvName = item.findViewById<TextView>(R.id.tvDeviceName)
            val tvMeta = item.findViewById<TextView>(R.id.tvDeviceMeta)
            val tvDot = item.findViewById<TextView>(R.id.tvDeviceDot)
            val tvSchedTime = item.findViewById<TextView>(R.id.tvSchedTime)
            val tvSchedDays = item.findViewById<TextView>(R.id.tvSchedDays)
            val btnEdit = item.findViewById<MaterialButton>(R.id.btnEditDevice)
            val btnWake = item.findViewById<MaterialButton>(R.id.btnWakeDevice)

            tvName.text = device.name.ifBlank { "이름 없는 PC" }
            if (device.isReady) {
                tvDot.setTextColor(ContextCompat.getColor(this, R.color.status_ok))
                tvMeta.text = "${device.host}:${device.port} · ${device.mac}"
            } else {
                tvDot.setTextColor(ContextCompat.getColor(this, R.color.status_warn))
                tvMeta.text = "호스트와 MAC 주소를 입력하면 원격 켜기가 활성화됩니다"
            }

            if (device.scheduleEnabled) {
                tvSchedTime.text = formatTime(device.scheduleHour, device.scheduleMinute)
                val days = daysLabel(device.scheduleDays)
                tvSchedDays.text = if (device.isReady) days else "$days · 주소 입력 후 작동"
            } else {
                tvSchedTime.text = "예약 꺼짐"
                tvSchedDays.text = "수동 실행만 사용"
            }

            btnEdit.setOnClickListener {
                DeviceEditDialog.show(this, device) { refreshAll() }
            }
            btnWake.setOnClickListener { wakeNow(device) }
            wakeButtons[device.id] = btnWake

            deviceContainer.addView(item)
        }
    }

    private fun wakeNow(device: PcDevice) {
        if (!device.isReady) {
            showResult(false, "MAC 주소와 호스트를 먼저 입력해 주세요. '설정'에서 입력할 수 있습니다.")
            return
        }
        val button = wakeButtons[device.id]
        button?.isEnabled = false
        button?.text = "신호 전송 중…"
        executor.execute {
            val result = if (!WolSender.hasNetwork(this)) {
                WakeResult(false, "네트워크에 연결되어 있지 않습니다.")
            } else {
                WolSender.send(device.host, device.port, device.mac)
            }
            val log = WakeLog.forDevice(device, result.ok, result.detail, WakeLog.SOURCE_MANUAL)
            store.addLog(log)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                renderDevices()
                renderLogs()
                showResult(result.ok, result.detail)
            }
        }
    }

    private fun showResult(ok: Boolean, message: String) {
        resultCard.visibility = View.VISIBLE
        val prefix = if (ok) "성공" else "실패"
        tvResult.text = "$prefix · $message\n${timeFormat.format(Date())}"
        tvResult.setTextColor(ContextCompat.getColor(this, if (ok) R.color.status_ok else R.color.status_err))
    }

    private fun renderLogs() {
        val logs = store.loadLogs()
        logContainer.removeAllViews()
        tvLogCount.text = "${logs.size}건 / 최대 ${DeviceStore.MAX_LOGS}건"
        if (logs.isEmpty()) {
            logCard.visibility = View.GONE
            return
        }
        logCard.visibility = View.VISIBLE
        val inflater = LayoutInflater.from(this)
        logs.forEach { log ->
            val item = inflater.inflate(R.layout.item_log, logContainer, false)
            val tvStatus = item.findViewById<TextView>(R.id.tvLogStatus)
            val tvName = item.findViewById<TextView>(R.id.tvLogName)
            val tvSource = item.findViewById<TextView>(R.id.tvLogSource)
            val tvTime = item.findViewById<TextView>(R.id.tvLogTime)
            val tvDetail = item.findViewById<TextView>(R.id.tvLogDetail)

            tvStatus.text = if (log.ok) "성공" else "실패"
            tvStatus.setTextColor(
                ContextCompat.getColor(this, if (log.ok) R.color.status_ok else R.color.status_err)
            )
            tvName.text = log.deviceName
            tvSource.text = log.sourceLabel
            tvTime.text = if (log.createdAt > 0L) timeFormat.format(Date(log.createdAt)) else ""
            tvDetail.text = log.detail
            logContainer.addView(item)
        }
    }

    private fun openExactAlarmSettings() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            try {
                startActivity(
                    Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:$packageName"))
                )
            } catch (e: Exception) {
                openAppDetailsSettings()
            }
        } else {
            openAppDetailsSettings()
        }
    }

    private fun requestIgnoreBatteryOptimization() {
        try {
            startActivity(
                Intent(
                    Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.parse("package:$packageName")
                )
            )
        } catch (e: Exception) {
            try {
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            } catch (e2: Exception) {
                openAppDetailsSettings()
            }
        }
    }

    private fun openAppDetailsSettings() {
        try {
            startActivity(
                Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:$packageName")
                )
            )
        } catch (e: Exception) {
            // 열 수 있는 설정 화면이 없으면 무시합니다.
        }
    }
}
