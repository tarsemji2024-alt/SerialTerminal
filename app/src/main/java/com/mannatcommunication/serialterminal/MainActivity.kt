package com.tarsem.serialterminal
import android.hardware.usb.UsbDevice
import com.hoho.android.usbserial.util.SerialInputOutputManager
import com.hoho.android.usbserial.driver.UsbSerialProber
import com.hoho.android.usbserial.driver.UsbSerialPort

import com.tarsem.serialterminal.R
import com.tarsem.serialterminal.BuildConfig

import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Button
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity

class MainActivity : AppCompatActivity() {

    private lateinit var modernDataView: ModernDataView
    private lateinit var btnEnterHold: Button
    private lateinit var tvHoldStatus: TextView

    private val holdHandler = Handler(Looper.getMainLooper())
    private var isEnterHeld = false
    private var holdSecondsLeft = 15

    private val spamEnterRunnable = object : Runnable {
        override fun run() {
            if (isEnterHeld) {
                sendSerialCommand("\r\n")
                holdHandler.postDelayed(this, 50L)
            }
        }
    }

    private val holdTimeoutRunnable = object : Runnable {
        override fun run() {
            if (!isEnterHeld) return
            if (holdSecondsLeft > 0) {
                btnEnterHold.text = "HOLDING ENTER (${holdSecondsLeft}s)..."
                tvHoldStatus.text = "ऑटो-एंटर चालू है (${holdSecondsLeft}s) — बोर्ड ऑन करें, कंसोल आते ही अपने आप रुक जाएगा"
                holdSecondsLeft--
                holdHandler.postDelayed(this, 1000L)
            } else {
                stopEnterHold(consoleReached = false)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        modernDataView = findViewById(R.id.modern_data_view)
        btnEnterHold = findViewById(R.id.btn_enter_hold)
        tvHoldStatus = findViewById(R.id.tv_hold_status)

        // Auto-unhold immediately when << MStar >># arrives
        modernDataView.onConsoleDetectedListener = {
            if (isEnterHeld) {
                stopEnterHold(consoleReached = true)
            }
        }

        // Single click: send 1 Enter (or cancel if holding)
        btnEnterHold.setOnClickListener {
            if (isEnterHeld) {
                stopEnterHold(consoleReached = false)
            } else {
                sendSerialCommand("\r\n")
            }
        }

        // Long press: Hold Enter for 15 seconds until << MStar >># arrives
        btnEnterHold.setOnLongClickListener {
            startEnterHold()
            true
        }

        // Default initial view
        modernDataView.appendSerialData(SampleSerialLogs.STATE_1_AC_ON_STANDBY)
        modernDataView.appendSerialData(SampleSerialLogs.STATE_2_LED_START_POWER_ON)

        findViewById<Button>(R.id.btn_demo_standby).setOnClickListener {
            modernDataView.appendSerialData(SampleSerialLogs.STATE_1_AC_ON_STANDBY)
        }
        findViewById<Button>(R.id.btn_demo_led_start).setOnClickListener {
            modernDataView.appendSerialData(SampleSerialLogs.STATE_2_LED_START_POWER_ON)
        }
        findViewById<Button>(R.id.btn_demo_power_down).setOnClickListener {
            modernDataView.appendSerialData(SampleSerialLogs.STATE_3_POWER_DOWN_OFF)
        }
        findViewById<Button>(R.id.btn_demo_console).setOnClickListener {
            modernDataView.appendSerialData(SampleSerialLogs.STATE_4_CONSOLE_MODE)
            modernDataView.showCommandModeNotification()
        }
        findViewById<Button>(R.id.btn_demo_backup).setOnClickListener {
            modernDataView.appendSerialData(SampleSerialLogs.STATE_5_EMMC_TO_USB_BACKUP)
        }
    }

    private fun startEnterHold() {
        if (isEnterHeld) return
        isEnterHeld = true
        holdSecondsLeft = 15
        btnEnterHold.setBackgroundColor(Color.parseColor("#F59E0B"))
        holdHandler.post(spamEnterRunnable)
        holdHandler.post(holdTimeoutRunnable)
    }

    private fun stopEnterHold(consoleReached: Boolean) {
        if (!isEnterHeld) return
        isEnterHeld = false
        holdHandler.removeCallbacks(spamEnterRunnable)
        holdHandler.removeCallbacks(holdTimeoutRunnable)
        btnEnterHold.text = "ENTER (दबाकर रखें 15s Hold के लिए)"
        btnEnterHold.setBackgroundColor(Color.parseColor("#2563EB"))
        tvHoldStatus.text = if (consoleReached) {
            "✅ कंसोल मिल गया — Auto-Enter अनहोल्ड हो गया"
        } else {
            "टिप: कंसोल पकड़ने के लिए ENTER बटन को दबाकर रखें (Hold)"
        }

        if (consoleReached) {
            modernDataView.showCommandModeNotification()
        }
    }

    private fun sendSerialCommand(cmd: String) {
        // Connect your USB-TTL SerialPort.write(cmd.toByteArray(), 100) call here
    }
}
