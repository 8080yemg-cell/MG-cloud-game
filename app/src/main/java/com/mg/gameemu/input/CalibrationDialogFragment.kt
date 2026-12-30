package com.mg.gameemu.input

import android.app.AlertDialog
import android.app.Dialog
import android.os.Bundle
import android.view.InputDevice
import android.view.KeyEvent
import android.widget.TextView
import androidx.fragment.app.DialogFragment

/** معايرة خطوة بخطوة: يطلب كل زر بالترتيب ويحفظه فوراً دون الحاجة للتنقل */
class CalibrationDialogFragment : DialogFragment() {

    private var step = 0

    private val targets = listOf(
        "A (الزر السفلي)" to KeyEvent.KEYCODE_BUTTON_A,
        "B (الزر الأيمن)" to KeyEvent.KEYCODE_BUTTON_B,
        "X (الزر الأيسر)" to KeyEvent.KEYCODE_BUTTON_X,
        "Y (الزر العلوي)" to KeyEvent.KEYCODE_BUTTON_Y,
        "L1" to KeyEvent.KEYCODE_BUTTON_L1,
        "R1" to KeyEvent.KEYCODE_BUTTON_R1,
        "L2 (زر Z في N64)" to KeyEvent.KEYCODE_BUTTON_L2,
        "SELECT" to KeyEvent.KEYCODE_BUTTON_SELECT,
        "START" to KeyEvent.KEYCODE_BUTTON_START
    )

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val ctx = requireContext()
        val mapper = ScanCodeMapper(ctx)
        step = savedInstanceState?.getInt("step") ?: 0

        val info = TextView(ctx).apply {
            textSize = 16f
            setPadding(48, 36, 48, 36)
        }

        fun showStep() {
            info.text = if (step < targets.size) {
                "(${step + 1}/${targets.size}) اضغط في الذراع: ${targets[step].first}\n" +
                    "إذا لم يوجد الزر اختر «تخطي». زر الرجوع في الريموت يغلق النافذة."
            } else {
                "تم حفظ المعايرة"
            }
        }
        showStep()

        val dialog = AlertDialog.Builder(ctx)
            .setTitle("معايرة الذراع - Mg Games")
            .setView(info)
            .setNegativeButton("إغلاق", null)
            .setNeutralButton("مسح المعايرة", null)
            .setPositiveButton("تخطي", null)
            .create()

        dialog.setOnShowListener {
            // تعيين المستمع هنا يمنع إغلاق النافذة عند الضغط
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                if (step < targets.size) step++
                showStep()
            }
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                mapper.clear()
                step = 0
                showStep()
            }
        }

        dialog.setOnKeyListener { _, keyCode, event ->
            val fromGamepad =
                event.device?.supportsSource(InputDevice.SOURCE_GAMEPAD) == true ||
                    event.device?.supportsSource(InputDevice.SOURCE_JOYSTICK) == true
            val isDirection = keyCode in KeyEvent.KEYCODE_DPAD_UP..KeyEvent.KEYCODE_DPAD_CENTER

            if (!fromGamepad || isDirection || event.scanCode <= 0 || step >= targets.size) {
                false
            } else {
                if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                    mapper.saveMapping(event.scanCode, targets[step].second)
                    step++
                    showStep()
                }
                true
            }
        }
        return dialog
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt("step", step)
    }
}
