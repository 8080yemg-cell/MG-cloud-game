package com.mg.gameemu.input

import android.content.Context
import android.view.KeyEvent

/**
 * يحوّل زر الذراع الفعلي إلى زر أندرويد القياسي.
 * الأولوية: المعايرة المحفوظة، ثم رمز الزر القياسي، ثم جدول scanCode للأذرع العامة.
 */
class ScanCodeMapper(context: Context) {

    private val prefs = context.getSharedPreferences("gamepad_scancodes", Context.MODE_PRIVATE)

    private val fallbackScanCodes = mapOf(
        304 to KeyEvent.KEYCODE_BUTTON_A,
        305 to KeyEvent.KEYCODE_BUTTON_B,
        307 to KeyEvent.KEYCODE_BUTTON_X,
        308 to KeyEvent.KEYCODE_BUTTON_Y,
        310 to KeyEvent.KEYCODE_BUTTON_L1,
        311 to KeyEvent.KEYCODE_BUTTON_R1,
        312 to KeyEvent.KEYCODE_BUTTON_L2,
        313 to KeyEvent.KEYCODE_BUTTON_R2,
        314 to KeyEvent.KEYCODE_BUTTON_SELECT,
        315 to KeyEvent.KEYCODE_BUTTON_START,
        288 to KeyEvent.KEYCODE_BUTTON_Y,
        289 to KeyEvent.KEYCODE_BUTTON_B,
        290 to KeyEvent.KEYCODE_BUTTON_A,
        291 to KeyEvent.KEYCODE_BUTTON_X,
        292 to KeyEvent.KEYCODE_BUTTON_L1,
        293 to KeyEvent.KEYCODE_BUTTON_R1,
        296 to KeyEvent.KEYCODE_BUTTON_SELECT,
        297 to KeyEvent.KEYCODE_BUTTON_START
    )

    private val standardKeys = setOf(
        KeyEvent.KEYCODE_DPAD_UP,
        KeyEvent.KEYCODE_DPAD_DOWN,
        KeyEvent.KEYCODE_DPAD_LEFT,
        KeyEvent.KEYCODE_DPAD_RIGHT,
        KeyEvent.KEYCODE_BUTTON_A,
        KeyEvent.KEYCODE_BUTTON_B,
        KeyEvent.KEYCODE_BUTTON_X,
        KeyEvent.KEYCODE_BUTTON_Y,
        KeyEvent.KEYCODE_BUTTON_L1,
        KeyEvent.KEYCODE_BUTTON_R1,
        KeyEvent.KEYCODE_BUTTON_L2,
        KeyEvent.KEYCODE_BUTTON_R2,
        KeyEvent.KEYCODE_BUTTON_THUMBL,
        KeyEvent.KEYCODE_BUTTON_THUMBR,
        KeyEvent.KEYCODE_BUTTON_START,
        KeyEvent.KEYCODE_BUTTON_SELECT
    )

    /** يرجع null إذا لم يكن الزر من أزرار اللعب */
    fun resolve(event: KeyEvent): Int? {
        val scanCode = event.scanCode
        if (scanCode > 0) {
            val saved = prefs.getInt("scan_$scanCode", -1)
            if (saved != -1) return saved
        }
        if (event.keyCode in standardKeys) return event.keyCode
        fallbackScanCodes[scanCode]?.let { return it }
        return when (event.keyCode) {
            KeyEvent.KEYCODE_ENTER,
            KeyEvent.KEYCODE_DPAD_CENTER -> KeyEvent.KEYCODE_BUTTON_A
            else -> null
        }
    }

    fun saveMapping(scanCode: Int, targetKeyCode: Int) {
        prefs.edit().putInt("scan_$scanCode", targetKeyCode).apply()
    }

    fun clear() {
        prefs.edit().clear().apply()
    }
}
