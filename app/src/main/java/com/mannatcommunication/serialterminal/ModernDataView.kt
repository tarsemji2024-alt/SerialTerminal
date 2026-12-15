package com.mannatcommunication.serialterminal

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.util.AttributeSet
import android.view.LayoutInflater
import android.view.View
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import java.text.NumberFormat
import java.util.Locale
import java.util.regex.Pattern

/**
 * SerialTerminal v5.3 - ModernDataView
 * MStar / LED TV Serial Print Live Parser, Colorful Glassmorphic Dashboard & Auto-Unhold Console Detector
 */
class ModernDataView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : LinearLayout(context, attrs, defStyleAttr) {

    enum class BoardState {
        WAITING,
        STANDBY_AC_ON,
        LED_START_RUNNING,
        POWER_DOWN_SLEEP,
        CONSOLE_MODE,
        EMMC_BACKUP_ACTIVE,
        EMMC_BACKUP_DONE
    }

    var onConsoleDetectedListener: (() -> Unit)? = null

    // Cached Hardware State (Retained across STR Power-Off / Console logs)
    private var boardName: String = "BDMSD091B10ASXG15281 मेसी"
    private var ramSizeText: String = "RAM size 512 + 512 MB"
    private var mbootRamText: String = "mBoot ke shuruat ke liye use RAM 172 MB"
    private var emmcSizeText: String = "eMMC: 7.28 GB (HS200 200MHz)"
    private var panelInfoText: String = "Panel: Full HD 1920x1080, 60 hertz panel hai. Isme chal sakta hai."
    private var panelResText: String = "Panel resolution: 1920x1080 Full HD at 60 hertz"
    private var backlightText: String = "Backlight status: Backlight on"
    private var soundVideoText: String = "Sound and video: Sound and video chalne ke liye taiyar hai. Start."
    private var osText: String = "Operating system: Kernel 3.10.40 ARMv7"

    private var currentState: BoardState = BoardState.WAITING
    private var backupPercent: Int = 0
    private var backupCopiedGb: Double = 0.0
    private var backupTotalGb: Double = 7.28
    private var dumpBlocks: Long = 0L
    private var usbConnected: Boolean = false

    private val rawBuffer = StringBuilder()

    // UI Views
    private lateinit var tvConsoleToastBanner: TextView
    private lateinit var cardHardware: LinearLayout
    private lateinit var cardStatus: LinearLayout
    private lateinit var cardBackup: LinearLayout

    private lateinit var tvConnectionBadge: TextView
    private lateinit var tvBoardName: TextView
    private lateinit var tvRamSize: TextView
    private lateinit var tvMbootRam: TextView
    private lateinit var tvEmmcInfo: TextView

    private lateinit var tvMainStatusTitle: TextView
    private lateinit var tvMainStatusSubtitle: TextView
    private lateinit var tvPanelInfo: TextView
    private lateinit var tvPanelResolution: TextView
    private lateinit var tvBacklightStatus: TextView
    private lateinit var tvSoundVideo: TextView
    private lateinit var tvOsVersion: TextView

    private lateinit var tvBackupHeader: TextView
    private lateinit var tvBackupBadge: TextView
    private lateinit var progressBackup: ProgressBar
    private lateinit var tvBackupPercent: TextView
    private lateinit var tvDumpBlocks: TextView
    private lateinit var tvBackupSize: TextView
    private lateinit var tvUsbTarget: TextView
    private lateinit var tvBackupWarning: TextView

    init {
        orientation = VERTICAL
        LayoutInflater.from(context).inflate(R.layout.view_modern_data, this, true)
        bindViews()
        applyColorfulCardStyles()
        renderUI()
    }

    private fun bindViews() {
        tvConsoleToastBanner = findViewById(R.id.tv_console_toast_banner)
        cardHardware = findViewById(R.id.card_hardware)
        cardStatus = findViewById(R.id.card_status)
        cardBackup = findViewById(R.id.card_backup)

        tvConnectionBadge = findViewById(R.id.tv_connection_badge)
        tvBoardName = findViewById(R.id.tv_board_name)
        tvRamSize = findViewById(R.id.tv_ram_size)
        tvMbootRam = findViewById(R.id.tv_mboot_ram)
        tvEmmcInfo = findViewById(R.id.tv_emmc_info)

        tvMainStatusTitle = findViewById(R.id.tv_main_status_title)
        tvMainStatusSubtitle = findViewById(R.id.tv_main_status_subtitle)
        tvPanelInfo = findViewById(R.id.tv_panel_info)
        tvPanelResolution = findViewById(R.id.tv_panel_resolution)
        tvBacklightStatus = findViewById(R.id.tv_backlight_status)
        tvSoundVideo = findViewById(R.id.tv_sound_video)
        tvOsVersion = findViewById(R.id.tv_os_version)

        tvBackupHeader = findViewById(R.id.tv_backup_header)
        tvBackupBadge = findViewById(R.id.tv_backup_badge)
        progressBackup = findViewById(R.id.progress_backup)
        tvBackupPercent = findViewById(R.id.tv_backup_percent)
        tvDumpBlocks = findViewById(R.id.tv_dump_blocks)
        tvBackupSize = findViewById(R.id.tv_backup_size)
        tvUsbTarget = findViewById(R.id.tv_usb_target)
        tvBackupWarning = findViewById(R.id.tv_backup_warning)
    }

    private fun makeGradientCard(startHex: String, endHex: String, strokeHex: String): GradientDrawable {
        return GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(Color.parseColor(startHex), Color.parseColor(endHex))
        ).apply {
            cornerRadius = 42f
            setStroke(3, Color.parseColor(strokeHex))
        }
    }

    private fun applyColorfulCardStyles() {
        cardHardware.background = makeGradientCard("#1E2952", "#311B5B", "#6366F1")
        cardBackup.background = makeGradientCard("#132E53", "#2A1E5C", "#38BDF8")
        tvConsoleToastBanner.background = makeGradientCard("#065F46", "#1D4ED8", "#34D399")
    }

    fun appendSerialData(chunk: String) {
        rawBuffer.append(chunk)
        if (rawBuffer.length > 32000) {
            rawBuffer.delete(0, rawBuffer.length - 16000)
        }
        parseSerialStream(chunk, rawBuffer.toString())
        renderUI()
    }

    fun showCommandModeNotification() {
        tvConsoleToastBanner.text = "✅ आपका बोर्ड कमांड मोड पे आ गया है, यह कमांड लेने के लिए तैयार है।"
        tvConsoleToastBanner.visibility = View.VISIBLE
        tvConsoleToastBanner.alpha = 0f
        tvConsoleToastBanner.translationY = -60f

        tvConsoleToastBanner.animate()
            .alpha(1f)
            .translationY(0f)
            .setDuration(280L)
            .start()

        tvConsoleToastBanner.removeCallbacks(hideBannerRunnable)
        tvConsoleToastBanner.postDelayed(hideBannerRunnable, 5000L)
    }

    private val hideBannerRunnable = Runnable {
        tvConsoleToastBanner.animate()
            .alpha(0f)
            .translationY(-60f)
            .setDuration(280L)
            .withEndAction { tvConsoleToastBanner.visibility = View.GONE }
            .start()
    }

    private fun parseSerialStream(latestChunk: String, fullLog: String) {
        // 1. Motherboard Name Detection
        if (fullLog.contains("BD_MST091B_10ASXG_15281_MESSI")) {
            boardName = "BDMSD091B10ASXG15281 मेसी"
        } else {
            val boardMatcher = Pattern.compile("Board:\s*([^\r\n]+)").matcher(latestChunk)
            if (boardMatcher.find()) {
                val clean = boardMatcher.group(1)?.replace("_", "")?.trim() ?: ""
                if (clean.isNotEmpty()) boardName = clean
            }
        }

        // 2. RAM Size & mBoot Start RAM Detection
        val dramMatcher = Pattern.compile("DRAM_SIZE1=(\d+)\s*MB\s+DRAM_SIZE2=(\d+)\s*MB").matcher(latestChunk)
        if (dramMatcher.find()) {
            ramSizeText = "RAM size ${dramMatcher.group(1)} + ${dramMatcher.group(2)} MB"
        }
        val ubootDramMatcher = Pattern.compile("DRAM:\s*(\d+)\s*MiB").matcher(latestChunk)
        if (ubootDramMatcher.find()) {
            mbootRamText = "mBoot ke shuruat ke liye use RAM ${ubootDramMatcher.group(1)} MB"
        }

        // 3. eMMC Size Detection
        val emmcMatcher = Pattern.compile("eMMC\s+([\d.]+)\s*GB").matcher(latestChunk)
        if (emmcMatcher.find()) {
            val gb = emmcMatcher.group(1)?.toDoubleOrNull() ?: 7.28
            backupTotalGb = gb
            emmcSizeText = "eMMC: $gb GB (HS200 200MHz)"
        }

        // 4. Panel Resolution & Frequency Detection
        val panelMatcher = Pattern.compile("u16Width=(\d+),\s*pstPanelInitData->u16Height=(\d+)").matcher(latestChunk)
        if (panelMatcher.find()) {
            val w = panelMatcher.group(1) ?: "1920"
            val h = panelMatcher.group(2) ?: "1080"
            val label = if (w == "1920" && h == "1080") "Full HD" else "HD"
            panelInfoText = "Panel: $label ${w}x${h}, 60 hertz panel hai. Isme chal sakta hai."
            panelResText = "Panel resolution: ${w}x${h} $label at 60 hertz"
        }

        // 5. State #1: AC_ON Standby
        if (latestChunk.contains("AC_ON") && latestChunk.contains("PM51 run ok") && !latestChunk.contains("jump to kernel")) {
            currentState = BoardState.STANDBY_AC_ON
            backlightText = "Backlight status: Standby (Off)"
        }

        // 6. State #2: Power-On / LED Start
        if (latestChunk.contains("MsDrv_PNL_BackLigth_On") ||
            latestChunk.contains("MStar STR Resuming") ||
            latestChunk.contains("jump to kernel")
        ) {
            currentState = BoardState.LED_START_RUNNING
            backlightText = "Backlight status: Backlight on"
            soundVideoText = "Sound and video: Sound and video chalne ke liye taiyar hai. Start."
            osText = "Operating system: Kernel 3.10.40 ARMv7"
        }

        // 7. State #3: Power-Off / STR Suspend
        if (latestChunk.contains("str_reserve_mboot_cma_buffer") ||
            latestChunk.contains("Enter Refresh Mode") ||
            latestChunk.contains("Power Down")
        ) {
            currentState = BoardState.POWER_DOWN_SLEEP
            backlightText = "Backlight status: Backlight off (Power Down)"
        }

        // 8. State #4: Console Mode (Triggers Auto-Unhold & 5s Notification)
        if (latestChunk.contains("<< MStar >>#") || latestChunk.contains("MStar >>#")) {
            if (currentState != BoardState.EMMC_BACKUP_ACTIVE && currentState != BoardState.EMMC_BACKUP_DONE) {
                currentState = BoardState.CONSOLE_MODE
            }
            onConsoleDetectedListener?.invoke()
        }

        // 9. State #5: eMMC to USB Backup
        if (latestChunk.contains("mmc dd mmc2usb")) {
            currentState = BoardState.EMMC_BACKUP_ACTIVE
            backupPercent = 0
            dumpBlocks = 0L
        }
        if (latestChunk.contains("1 Storage Device(s) found")) {
            usbConnected = true
        }

        val progressMatcher = Pattern.compile("Writing data at 0x([0-9a-fA-F]+)x --\\s*(\\d+)% complete").matcher(latestChunk)
        while (progressMatcher.find()) {
            currentState = BoardState.EMMC_BACKUP_ACTIVE
            val hexStr = progressMatcher.group(1) ?: "0"
            val pct = progressMatcher.group(2)?.toIntOrNull() ?: 0
            backupPercent = pct.coerceIn(0, 100)
            val bytesVal = hexStr.toLongOrNull(16) ?: 0L
            backupCopiedGb = bytesVal / (1024.0 * 1024.0 * 1024.0)
        }

        val blockMatcher = Pattern.compile("Dump Block:\s*(\d+)").matcher(latestChunk)
        if (blockMatcher.find()) {
            dumpBlocks = blockMatcher.group(1)?.toLongOrNull() ?: 0L
            backupPercent = 100
            backupCopiedGb = (dumpBlocks * 512.0) / (1024.0 * 1024.0 * 1024.0)
            backupTotalGb = backupCopiedGb
            currentState = BoardState.EMMC_BACKUP_DONE
        }
    }

    private fun renderUI() {
        tvConnectionBadge.text = "UART 115200 CONNECTED"
        tvBoardName.text = boardName
        tvRamSize.text = ramSizeText
        tvMbootRam.text = mbootRamText
        tvEmmcInfo.text = emmcSizeText

        tvPanelInfo.text = panelInfoText
        tvPanelResolution.text = panelResText
        tvBacklightStatus.text = backlightText
        tvSoundVideo.text = soundVideoText
        tvOsVersion.text = osText

        when (currentState) {
            BoardState.WAITING -> {
                cardStatus.background = makeGradientCard("#1B2845", "#274060", "#38BDF8")
                tvMainStatusTitle.text = "Board Ready — Waiting for Serial"
                tvMainStatusSubtitle.text = "TV पावर ऑन करें या ENTER दबाकर रखें (15s Hold)"
                cardBackup.visibility = View.GONE
            }
            BoardState.STANDBY_AC_ON -> {
                cardStatus.background = makeGradientCard("#45270A", "#78350F", "#F59E0B")
                tvMainStatusTitle.text = "Standby Mode (AC_ON • PM51 OK)"
                tvMainStatusSubtitle.text = "बोर्ड को पावर मिल रही है — रिमोट या बटन से ऑन करें"
                cardBackup.visibility = View.GONE
            }
            BoardState.LED_START_RUNNING -> {
                cardStatus.background = makeGradientCard("#064E3B", "#047857", "#10B981")
                tvMainStatusTitle.text = "LED start"
                tvMainStatusSubtitle.text = "LED START • SYSTEM RUNNING"
                cardBackup.visibility = View.GONE
            }
            BoardState.POWER_DOWN_SLEEP -> {
                cardStatus.background = makeGradientCard("#4C1D1B", "#7F1D1D", "#F97316")
                tvMainStatusTitle.text = "Power Down (STR Standby)"
                tvMainStatusSubtitle.text = "RAM Self-Refresh Mode सक्रिय — बंद हो गया"
                cardBackup.visibility = View.GONE
            }
            BoardState.CONSOLE_MODE -> {
                cardStatus.background = makeGradientCard("#1E3A8A", "#1D4ED8", "#60A5FA")
                tvMainStatusTitle.text = "Console Mode (<< MStar >>#)"
                tvMainStatusSubtitle.text = "कमांड मोड पे आ गया है — कमांड लेने के लिए तैयार है"
                cardBackup.visibility = View.GONE
            }
            BoardState.EMMC_BACKUP_ACTIVE -> {
                cardStatus.background = makeGradientCard("#1E3A8A", "#1D4ED8", "#60A5FA")
                tvMainStatusTitle.text = "eMMC Backup Running..."
                tvMainStatusSubtitle.text = "USB Port 0 पर डेटा कॉपी हो रहा है"
                cardBackup.visibility = View.VISIBLE
                tvBackupHeader.text = "eMMC to USB Backup"
                tvBackupBadge.text = "COPYING..."
                progressBackup.progress = backupPercent
                tvBackupPercent.text = "$backupPercent% Copying"
                tvDumpBlocks.text = if (dumpBlocks > 0) NumberFormat.getNumberInstance(Locale.US).format(dumpBlocks) else "Reading..."
                tvBackupSize.text = String.format(Locale.US, "%.2f GB / %.2f GB", backupCopiedGb, backupTotalGb)
                tvUsbTarget.text = if (usbConnected) "USB Port 0 (Active)" else "USB Port 0"
                tvBackupWarning.visibility = View.VISIBLE
                tvBackupWarning.text = "⚠️ कृपया USB पेनड्राइव या टीवी की बिजली न निकालें"
            }
            BoardState.EMMC_BACKUP_DONE -> {
                cardStatus.background = makeGradientCard("#064E3B", "#047857", "#10B981")
                tvMainStatusTitle.text = "eMMC Backup Completed"
                tvMainStatusSubtitle.text = "पूरा डेटा USB में सुरक्षित सेव हो गया है"
                cardBackup.visibility = View.VISIBLE
                tvBackupHeader.text = "eMMC to USB Backup"
                tvBackupBadge.text = "COMPLETED"
                progressBackup.progress = 100
                tvBackupPercent.text = "100% Complete"
                val formattedBlocks = NumberFormat.getNumberInstance(Locale.US).format(
                    if (dumpBlocks > 0) dumpBlocks else 15269880L
                )
                tvDumpBlocks.text = "$formattedBlocks Blocks"
                tvBackupSize.text = String.format(Locale.US, "%.2f GB / %.2f GB", backupCopiedGb, backupTotalGb)
                tvUsbTarget.text = "USB Port 0 (Safe to unplug)"
                tvBackupWarning.visibility = View.GONE
            }
        }
    }
}
