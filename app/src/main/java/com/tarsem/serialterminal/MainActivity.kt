package com.tarsem.serialterminal

import com.tarsem.serialterminal.R
import com.tarsem.serialterminal.BuildConfig

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.hoho.android.usbserial.driver.UsbSerialPort
import com.hoho.android.usbserial.driver.UsbSerialProber
import com.hoho.android.usbserial.util.SerialInputOutputManager
import java.io.IOException
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity(), SerialInputOutputManager.Listener {

    companion object {
        private const val ACTION_USB_PERMISSION = "com.tarsem.serialterminal.USB_PERMISSION"
        private const val DEFAULT_BAUD_RATE = 115200
        private const val ENTER_HOLD_MAX_MS = 15000L
        private const val ENTER_SPAM_INTERVAL_MS = 35L
    }

    private lateinit var layoutFrontBanner: FrameLayout
    private lateinit var tvStatus: TextView
    private lateinit var tvTerminal: TextView
    private lateinit var tvHoldTimer: TextView
    private lateinit var tvAppVersion: TextView
    private lateinit var scrollTerminal: ScrollView
    private lateinit var spinnerBaud: Spinner
    private lateinit var etCommand: EditText
    private lateinit var btnConnect: Button
    private lateinit var btnEnter: Button
    private lateinit var panelMStarCommands: HorizontalScrollView

    private val baudRates = listOf(115200, 9600, 57600, 230400, 460800, 921600)
    private var selectedBaudRate = DEFAULT_BAUD_RATE

    private var usbSerialPort: UsbSerialPort? = null
    private var ioManager: SerialInputOutputManager? = null
    private var isConnected = false

    private val mainHandler = Handler(Looper.getMainLooper())
    private var isEnterHolding = false
    private var holdStartTime = 0L
    private var consolePromptDetected = false

    // डबल क्लिक वाला मैसेज: 5 सेकंड दिखे, 10 सेकंड छिपे
    private val enterHintRunnable = object : Runnable {
        override fun run() {
            val hint = findViewById<TextView>(R.id.tvEnterHint)
            val show = hint.visibility != View.VISIBLE
            hint.visibility = if (show) View.VISIBLE else View.INVISIBLE
            mainHandler.postDelayed(this, if (show) 5000L else 10000L)
        }
    }

    // कार्ड खुला हो तो USB डिवाइस मिलते ही ऐप आगे बढ़े
    private val otgCheckRunnable = object : Runnable {
        override fun run() {
            if (findViewById<View>(R.id.layoutOtgCard).visibility == View.VISIBLE && hasUsbDevice()) {
                enterApp()
            }
            mainHandler.postDelayed(this, 1000L)
        }
    }

    private fun hasUsbDevice(): Boolean =
        (getSystemService(Context.USB_SERVICE) as UsbManager).deviceList.isNotEmpty()

    private fun enterApp() {
        findViewById<View>(R.id.layoutOtgCard).visibility = View.GONE
        layoutFrontBanner.visibility = View.GONE
        mainHandler.removeCallbacks(enterHintRunnable)
        Toast.makeText(this, "Starting Tarsem ji Repair Center  v${BuildConfig.VERSION_NAME}", Toast.LENGTH_SHORT).show()
    }

    private fun showOtgCard() {
        mainHandler.removeCallbacks(enterHintRunnable)
        findViewById<View>(R.id.tvEnterHint).visibility = View.INVISIBLE
        findViewById<TextView>(R.id.tvOtgInfo).text = OtgScan.read(this)
        findViewById<View>(R.id.boxOtg).background = GradientDrawable().apply {
            setColor(0xFF0F172A.toInt())
            cornerRadius = 24 * resources.displayMetrics.density
            setStroke((2 * resources.displayMetrics.density).toInt(), 0xFFFBBF24.toInt())
        }
        findViewById<View>(R.id.layoutOtgCard).visibility = View.VISIBLE
    }

    private val enterSpamRunnable = object : Runnable {
        override fun run() {
            if (!isEnterHolding) return

            val elapsed = System.currentTimeMillis() - holdStartTime
            if (elapsed >= ENTER_HOLD_MAX_MS) {
                stopEnterHold("Auto-released after 15 seconds.")
                return
            }

            val remainingSec = ((ENTER_HOLD_MAX_MS - elapsed) / 1000) + 1
            tvHoldTimer.text = ">>> HOLDING ENTER: Sending break... (${remainingSec}s left) <<<"
            tvHoldTimer.setTextColor(0xFFFBBF24.toInt())

            sendRawBytes("\r".toByteArray())
            mainHandler.postDelayed(this, ENTER_SPAM_INTERVAL_MS)
        }
    }

    private val usbReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (ACTION_USB_PERMISSION == intent.action) {
                synchronized(this) {
                    val device: UsbDevice? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        intent.getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
                    } else {
                        @Suppress("DEPRECATION")
                        intent.getParcelableExtra(UsbManager.EXTRA_DEVICE)
                    }
                    if (intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false) && device != null) {
                        connectToDevice(device)
                    } else {
                        appendTerminal("[ERROR] USB permission denied.\n")
                    }
                }
            } else if (UsbManager.ACTION_USB_DEVICE_DETACHED == intent.action) {
                disconnectSerial()
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enforceTamperGuard()
        setContentView(R.layout.activity_main)

        layoutFrontBanner = findViewById(R.id.layoutFrontBanner)
        tvStatus = findViewById(R.id.tvStatus)
        tvTerminal = findViewById(R.id.tvTerminal)
        tvHoldTimer = findViewById(R.id.tvHoldTimer)
        tvAppVersion = findViewById(R.id.tvAppVersion)
        scrollTerminal = findViewById(R.id.scrollTerminal)
        ModernDataView(this, tvTerminal, scrollTerminal) { sendCommandString(it) }
        spinnerBaud = findViewById(R.id.spinnerBaud)
        etCommand = findViewById(R.id.etCommand)
        btnConnect = findViewById(R.id.btnConnect)
        btnEnter = findViewById(R.id.btnEnter)
        panelMStarCommands = findViewById(R.id.panelMStarCommands)

        tvAppVersion.text = "v${BuildConfig.VERSION_NAME}"
        etCommand.clearFocus()

        setupFrontBannerDoubleClick()
        setupBaudSelector()
        mainHandler.postDelayed(enterHintRunnable, 2000L)
        findViewById<Button>(R.id.btnOtgSettings).setOnClickListener {
            Toast.makeText(this, "Settings में OTG खोजकर चालू करें", Toast.LENGTH_LONG).show()
            startActivity(Intent(android.provider.Settings.ACTION_SETTINGS))
        }


        findViewById<Button>(R.id.btnUsbRead).setOnClickListener {
            startActivity(Intent(this, ToolsActivity::class.java))
        }

        findViewById<Button>(R.id.btnPartitionCutter).setOnClickListener {
            startActivity(Intent(this, PartitionCutterActivity::class.java))
        }

        findViewById<Button>(R.id.btnCheckUpdate).setOnClickListener {
            Toast.makeText(this, "Checking GitHub for updates...", Toast.LENGTH_SHORT).show()
            GitHubUpdater.checkForUpdates(this, silentIfUpToDate = false)
        }

        val filter = IntentFilter().apply {
            addAction(ACTION_USB_PERMISSION)
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(usbReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(usbReceiver, filter)
        }

        btnConnect.setOnClickListener {
            if (isConnected) disconnectSerial() else requestUsbConnection()
        }

        findViewById<Button>(R.id.btnClearTop).setOnClickListener {
            tvTerminal.text = ""
        }

        etCommand.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEND || actionId == EditorInfo.IME_ACTION_DONE) {
                sendTypedCommand()
                true
            } else {
                false
            }
        }

        btnEnter.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    consolePromptDetected = false
                    startEnterHold()
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    val holdDuration = System.currentTimeMillis() - holdStartTime
                    stopEnterHold(null)
                    if (holdDuration < 300L) {
                        sendTypedCommand()
                    }
                    true
                }
                else -> false
            }
        }

        findViewById<Button>(R.id.btnMStarMenu).setOnClickListener {
            hideKeyboard()
            panelMStarCommands.visibility =
                if (panelMStarCommands.visibility == View.VISIBLE) View.GONE else View.VISIBLE
        }

        findViewById<Button>(R.id.btnUsbStart).setOnClickListener {
            hideKeyboard()
            appendTerminal("\n[USB] Starting USB...\n")
            sendCommandString("usb start")
        }

        setupActionButton(R.id.btnCmdRead, "Read", "mmc dd mmc2usb 0")
        setupActionButton(R.id.btnCmdWrite, "Write", "mmc dd usb2mmc 0")
        setupActionButton(R.id.btnCmdRestart, "Restart", "reset")
        setupActionButton(R.id.btnCmdReset, "Reset", "reset")
        setupActionButton(R.id.btnCmdHealth, "eMMC Health", "mmc ecsd")
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupFrontBannerDoubleClick() {
        val gestureDetector = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDoubleTap(e: MotionEvent): Boolean {
                enterApp()
                if (!hasUsbDevice()) Notice.show(this@MainActivity, Notice.SERIAL)
                return true
            }
        })

        layoutFrontBanner.setOnTouchListener { _, event ->
            gestureDetector.onTouchEvent(event)
            true
        }
    }

    private fun setupBaudSelector() {
        val adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, baudRates)
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        spinnerBaud.adapter = adapter
        spinnerBaud.setSelection(0, false)

        spinnerBaud.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                selectedBaudRate = baudRates[position]
                if (isConnected) {
                    try {
                        usbSerialPort?.setParameters(
                            selectedBaudRate,
                            8,
                            UsbSerialPort.STOPBITS_1,
                            UsbSerialPort.PARITY_NONE
                        )
                        appendTerminal("\n[BAUD] Switched to $selectedBaudRate bps\n")
                    } catch (e: IOException) {
                        appendTerminal("\n[BAUD ERROR] ${e.message}\n")
                    }
                }
            }

            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
    }

    private fun setupActionButton(buttonId: Int, label: String, boardCommand: String) {
        findViewById<Button>(buttonId).setOnClickListener {
            hideKeyboard()
            appendTerminal("\n[$label]\n")
            sendCommandString(boardCommand)
        }
    }

    private fun startEnterHold() {
        if (!isConnected) {
            Toast.makeText(this, "Connect USB Serial first", Toast.LENGTH_SHORT).show()
            return
        }
        isEnterHolding = true
        holdStartTime = System.currentTimeMillis()
        btnEnter.text = "HOLDING..."
        btnEnter.setBackgroundColor(0xFFF59E0B.toInt())
        mainHandler.post(enterSpamRunnable)
    }

    private fun stopEnterHold(reason: String?) {
        if (!isEnterHolding) return
        isEnterHolding = false
        mainHandler.removeCallbacks(enterSpamRunnable)
        btnEnter.text = "ENTER ↵"
        btnEnter.setBackgroundColor(0xFF06B6D4.toInt())
        tvHoldTimer.text = "Hold ENTER to break into #M# console (Auto-release: 15s)"
        tvHoldTimer.setTextColor(0xFF94A3B8.toInt())
        if (reason != null) {
            appendTerminal("\n[SYSTEM] $reason\n")
        }
    }

    private fun sendTypedCommand() {
        val text = etCommand.text.toString().trim()
        etCommand.setText("")
        if (text.isEmpty()) {
            sendRawBytes("\r\n".toByteArray())
        } else {
            sendCommandString(text)
        }
    }

    private fun sendCommandString(cmd: String) {
        if (!isConnected) {
            Notice.show(this, Notice.SERIAL)
            return
        }
        // बोर्ड से पेन ड्राइव में बैकअप शुरू हो तो 100% पर चेतावनी दें
        backupPending = cmd.contains("mmc2usb")
        serialTail = ""
        appendTerminal("> $cmd\n")
        sendRawBytes("$cmd\r\n".toByteArray())
    }

    private fun sendRawBytes(data: ByteArray) {
        try {
            usbSerialPort?.write(data, 500)
        } catch (e: IOException) {
            appendTerminal("\n[WRITE ERROR] ${e.message}\n")
        }
    }

    private fun requestUsbConnection() {
        val manager = getSystemService(Context.USB_SERVICE) as UsbManager
        val availableDrivers = UsbSerialProber.getDefaultProber().findAllDrivers(manager)
        if (availableDrivers.isEmpty()) {
            appendTerminal("[ERROR] No USB-Serial device found.\n")
            Notice.show(this, Notice.SERIAL)
            return
        }
        val driver = availableDrivers[0]
        val device = driver.device
        if (!manager.hasPermission(device)) {
            val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
            val permissionIntent = PendingIntent.getBroadcast(
                this, 0, Intent(ACTION_USB_PERMISSION).setPackage(packageName), flags
            )
            manager.requestPermission(device, permissionIntent)
        } else {
            connectToDevice(device)
        }
    }

    private fun connectToDevice(device: UsbDevice) {
        val manager = getSystemService(Context.USB_SERVICE) as UsbManager
        val driver = UsbSerialProber.getDefaultProber().probeDevice(device) ?: return
        val connection = manager.openDevice(driver.device) ?: return

        try {
            val port = driver.ports[0]
            port.open(connection)
            port.setParameters(selectedBaudRate, 8, UsbSerialPort.STOPBITS_1, UsbSerialPort.PARITY_NONE)
            usbSerialPort = port

            ioManager = SerialInputOutputManager(port, this)
            Executors.newSingleThreadExecutor().submit(ioManager)

            isConnected = true
            tvStatus.text = "● CONNECTED ($selectedBaudRate)"
            tvStatus.setTextColor(0xFF4ADE80.toInt())
            btnConnect.text = "DISCONNECT"
            btnConnect.setBackgroundColor(0xFFDC2626.toInt())
            appendTerminal("\n--- Connected at $selectedBaudRate bps ---\n")
        } catch (e: Exception) {
            appendTerminal("\n[CONN ERROR] ${e.message}\n")
        }
    }

    private fun disconnectSerial() {
        stopEnterHold(null)
        isConnected = false
        ioManager?.stop()
        ioManager = null
        try {
            usbSerialPort?.close()
        } catch (_: IOException) {}
        usbSerialPort = null

        runOnUiThread {
            tvStatus.text = "● DISCONNECTED"
            tvStatus.setTextColor(0xFFF87171.toInt())
            btnConnect.text = "CONNECT"
            btnConnect.setBackgroundColor(0xFF0D9488.toInt())
            appendTerminal("\n--- Disconnected ---\n")
        }
    }

    override fun onNewData(data: ByteArray) {
        val text = String(data, Charsets.UTF_8)
        runOnUiThread {
            appendTerminal(text)
            checkBackupDone(text)
            if (isEnterHolding && !consolePromptDetected && text.contains("#M#")) {
                consolePromptDetected = true
                stopEnterHold("#M# Console detected! Ready for commands.")
            }
        }
    }

    override fun onRunError(e: Exception) {
        runOnUiThread {
            appendTerminal("\n[SERIAL ERROR] ${e.message}\n")
            disconnectSerial()
        }
    }

    private var backupPending = false
    private var serialTail = ""

    private fun checkBackupDone(text: String) {
        if (!backupPending) return
        val joined = serialTail + text
        serialTail = joined.takeLast(8)
        if (Regex("(?<![0-9])100(\\.0+)?\\s*%").containsMatchIn(joined)) {
            backupPending = false
            androidx.appcompat.app.AlertDialog.Builder(this)
                .setTitle("✔ बैकअप 100% पूरा हुआ")
                .setMessage(Notice.NO_FORMAT)
                .setPositiveButton("OK", null)
                .show()
        }
    }

    private fun appendTerminal(text: String) {
        tvTerminal.append(text)
        if (tvTerminal.length() > 200_000) {
            val editable = tvTerminal.editableText
            if (editable != null) editable.delete(0, 100_000)
        }
        scrollTerminal.post {
            scrollTerminal.fullScroll(View.FOCUS_DOWN)
        }
    }

    private fun hideKeyboard() {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        imm.hideSoftInputFromWindow(etCommand.windowToken, 0)
        etCommand.clearFocus()
    }

    // ऐप खुलने या वापस आने पर अपडेट देखें
    override fun onResume() {
        super.onResume()
        GitHubUpdater.checkForUpdates(this, silentIfUpToDate = true)
        mainHandler.removeCallbacks(otgCheckRunnable)
        mainHandler.post(otgCheckRunnable)
    }

    override fun onPause() {
        super.onPause()
        mainHandler.removeCallbacks(otgCheckRunnable)
    }

    override fun onDestroy() {
        super.onDestroy()
        mainHandler.removeCallbacks(enterHintRunnable)
        unregisterReceiver(usbReceiver)
        disconnectSerial()
    }

    private fun verifyAppIntegrity(): Boolean {
        val expectedPackage = "com.tarsem.serialterminal"
        if (packageName != expectedPackage) {
            return false
        }
        return try {
            val pkgInfo = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
                packageManager.getPackageInfo(
                    packageName,
                    android.content.pm.PackageManager.GET_SIGNING_CERTIFICATES
                )
            } else {
                @Suppress("DEPRECATION")
                packageManager.getPackageInfo(
                    packageName,
                    android.content.pm.PackageManager.GET_SIGNATURES
                )
            }
            val signers = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
                pkgInfo.signingInfo?.apkContentsSigners
            } else {
                @Suppress("DEPRECATION")
                pkgInfo.signatures
            }
            signers != null && signers.isNotEmpty()
        } catch (_: Exception) {
            false
        }
    }

    private fun enforceTamperGuard() {
        if (!verifyAppIntegrity()) {
            androidx.appcompat.app.AlertDialog.Builder(this)
                .setTitle("Security Alert")
                .setMessage("Invalid app signature or package tampering detected.")
                .setCancelable(false)
                .setPositiveButton("Exit") { _, _ -> finishAffinity() }
                .show()
        }
    }

}
