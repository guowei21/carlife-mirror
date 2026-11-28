package com.carlife.mirror.input

/**
 * `/dev/uinput` 相关常量（linux/input.h + UI_SET_* ioctl 号）。
 *
 * 原先散在 `UinputHostMain` 里；宿主改成主屏镜像宿主后，事件编码器与宿主共用这一份，
 * 避免两边常量漂移（漂移的表现是触摸完全不响应，且没有任何报错）。
 */
object Uinput {
    const val DEV_UINPUT = "/dev/uinput"
    /** 系统命令 uinput 的类（JSON 只允许 usb/bluetooth，用它的 9/10 参构造可指定 BUS_VIRTUAL）。 */
    const val UINPUT_JAR = "/system/framework/uinput.jar"

    /** pid.codes 开放 vendor id；系统里没有同名 IDC 文件。 */
    const val VID = 0x1209
    const val PID = 0x4853
    /** BUS_VIRTUAL：不是 USB/蓝牙 → Android 视为内置设备，首次触摸不会点亮手机。 */
    const val BUS_VIRTUAL = 0x06

    const val UI_SET_EVBIT = 100
    const val UI_SET_KEYBIT = 101
    const val UI_SET_ABSBIT = 103
    const val UI_SET_PROPBIT = 110
    const val INPUT_PROP_DIRECT = 1

    const val EV_SYN = 0
    const val EV_KEY = 1
    const val EV_ABS = 3

    const val BTN_TOUCH = 0x14a
    const val ABS_X = 0
    const val ABS_Y = 1
    const val ABS_MT_SLOT = 0x2f
    const val ABS_MT_POSITION_X = 0x35
    const val ABS_MT_POSITION_Y = 0x36
    const val ABS_MT_TRACKING_ID = 0x39
}
