package com.mannatcommunication.serialterminal

object SampleSerialLogs {

    const val STATE_1_AC_ON_STANDBY = """
UART_115200
AC_ON
BIST0-OK
BIST1-OK
U-Boot 2011.06-00041-g068975f-dirty (Aug 23 2017 - 21:10:07) MBOT-1106.0.10.1340012
DRAM_SIZE1=512 MB    DRAM_SIZE2=512 MB
CPU  : Messi
Board: BD_MST091B_10ASXG_15281_MESSI
DRAM:  172 MiB
eMMC: HS200 200MHz
eMMC 7.28 GB [E8FFF8h]
emmc project_id is [0x00000001]
[PM][Utopia]: PM51 run ok...........
"""

    const val STATE_2_LED_START_POWER_ON = """
UART_115200
CPU  : Messi
Board: BD_MST091B_10ASXG_15281_MESSI
DRAM:  172 MiB
[_MDrv_PNL_Init_LPLL][340]pstPanelInitData->u16Width=1920, pstPanelInitData->u16Height=1080
---MsDrv_PNL_BackLigth_On:1229 Set MsDrv_PNL_BackLigth_On DelayTask 162
[AT][MB][jump to kernel][1403]
MStar STR Resuming...
[AT][KR][Restarting tasks][1771]Restarting tasks ... done.
"""

    const val STATE_3_POWER_DOWN_OFF = """
[  173.550827] Function = str_reserve_mboot_cma_buffer, Line = 3435, asking mboot_str_cma...
[  173.659523] Function = str_reserve_mboot_cma_buffer, Line = 3605, [Tail Alloc] done
MStar STR waiting power off...
CRC Check OPEN: 2
[STR] Enter Refresh Mode
Power Down
"""

    const val STATE_4_CONSOLE_MODE = """
UART_115200
AC_ON
BIST0-OK
BIST1-OK
DRAM_SIZE1=512 MB    DRAM_SIZE2=512 MB
CPU  : Messi
Board: BD_MST091B_10ASXG_15281_MESSI
DRAM:  172 MiB
eMMC: HS200 200MHz
eMMC 7.28 GB [E8FFF8h]
Hit any key to stop autoboot:  0
<< MStar >>#
"""

    const val STATE_5_EMMC_TO_USB_BACKUP = """
> mmc dd mmc2usb 0
(Re)start USB 0...
1 USB Device(s) found
1 Storage Device(s) found
Writing data at 0x3902976000x --  50% complete.
Writing data at 0x7816089600x -- 100% complete.
Dump Block: 15269880
<< MStar >>#
"""
}
