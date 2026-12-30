package com.mg.gameemu

import android.annotation.SuppressLint
import android.graphics.Color
import android.os.Bundle
import android.util.Log
import android.view.Gravity
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.TextView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import com.mg.gameemu.input.GamepadView
import com.mg.gameemu.input.ScanCodeMapper
import android.app.AlertDialog
import com.swordfish.libretrodroid.GLRetroView
import com.swordfish.libretrodroid.GLRetroViewData
import kotlinx.coroutines.launch
import java.io.File
import kotlin.math.abs

class GamePlayActivity : FragmentActivity() {

    private lateinit var container: FrameLayout
    private lateinit var pad: GamepadView
    private lateinit var mapper: ScanCodeMapper

    private var retroView: GLRetroView? = null
    private var gameRunning = false
    private var core = "fceumm"
    private lateinit var saveFile: File

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableImmersiveMode()
        mapper = ScanCodeMapper(this)

        val romFile = File(intent.getStringExtra("ROM_PATH").orEmpty())
        core = intent.getStringExtra("ROM_CORE").orEmpty().ifBlank { "fceumm" }
        val title = intent.getStringExtra("ROM_TITLE").orEmpty()
            .ifBlank { romFile.nameWithoutExtension }

        container = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        setContentView(container)

        val coreFile = resolveCoreLibrary(core)
        when {
            !romFile.isFile -> showError("ملف اللعبة غير موجود: ${romFile.path}")
            coreFile == null -> showError("ملف النواة غير موجود في jniLibs لـ: $core")
            else -> startEmulation(romFile, coreFile)
        }

        pad = GamepadView(this, core) { action, key ->
            retroView?.sendKeyEvent(action, key, 0)
            if (core == "mupen64plus_next") sendStick(key, action)
        }
        container.addView(pad)
        container.addView(Button(this).apply {
            text = "☰"
            alpha = 0.5f
            isFocusable = false
            setOnClickListener { showMenu() }
        }, FrameLayout.LayoutParams(dp(52), dp(48), Gravity.TOP or Gravity.END))

        // التلفزيون والبروجيكتور بلا لمس: القائمة تفتح بزر الرجوع
        if (!packageManager.hasSystemFeature("android.hardware.touchscreen")) {
            pad.visibility = View.GONE
        }
    }

    private var stickX = 0f
    private var stickY = 0f

    private fun sendStick(key: Int, action: Int) {
        val v = if (action == KeyEvent.ACTION_DOWN) 1f else 0f
        when (key) {
            KeyEvent.KEYCODE_DPAD_LEFT -> stickX = -v
            KeyEvent.KEYCODE_DPAD_RIGHT -> stickX = v
            KeyEvent.KEYCODE_DPAD_UP -> stickY = -v
            KeyEvent.KEYCODE_DPAD_DOWN -> stickY = v
            else -> return
        }
        retroView?.sendMotionEvent(GLRetroView.MOTION_SOURCE_ANALOG_LEFT, stickX, stickY, 0)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (pad.editing) pad.editing = false else showMenu()
    }

    private fun showMenu() {
        pad.release()
        val items = arrayOf(
            "متابعة اللعب",
            "إظهار / إخفاء كل الأزرار",
            "اختيار الأزرار (إضافي، دمج، تيربو)",
            "حجم الأزرار: ${(pad.scale * 100).toInt()}%",
            "شفافية الأزرار: ${pad.opacity * 100 / 255}%",
            if (pad.vibrate) "الاهتزاز: مفعل" else "الاهتزاز: متوقف",
            "تحريك مواقع الأزرار",
            "استعادة الوضع الافتراضي",
            "خروج من اللعبة"
        )
        AlertDialog.Builder(this).setTitle("القائمة").setItems(items) { _, i ->
            when (i) {
                1 -> toggleTouchControls()
                2 -> chooseButtons()
                3 -> pad.scale = if (pad.scale >= 1.35f) 0.7f else pad.scale + 0.15f
                4 -> pad.opacity = if (pad.opacity >= 250) 90 else pad.opacity + 40
                5 -> pad.vibrate = !pad.vibrate
                6 -> { pad.visibility = View.VISIBLE; pad.editing = true }
                7 -> pad.resetLayout()
                8 -> finish()
            }
            if (i in 3..5) showMenu()
        }.show()
    }

    private fun chooseButtons() {
        val list = pad.buttons
        AlertDialog.Builder(this)
            .setTitle("الأزرار الظاهرة")
            .setMultiChoiceItems(
                list.map { it.id }.toTypedArray(),
                list.map { pad.isShown(it) }.toBooleanArray()
            ) { _, i, checked -> pad.setShown(list[i], checked) }
            .setPositiveButton("تم", null)
            .show()
    }

    private fun startEmulation(romFile: File, coreFile: File) {
        val savesDir = File(filesDir, "saves").apply { mkdirs() }
        val systemDir = File(filesDir, "system").apply { mkdirs() }
        saveFile = File(savesDir, "${romFile.name}.srm")

        val data = GLRetroViewData(this).apply {
            coreFilePath = coreFile.absolutePath
            gameFilePath = romFile.absolutePath
            systemDirectory = systemDir.absolutePath
            savesDirectory = savesDir.absolutePath
            saveRAMState = if (saveFile.isFile) saveFile.readBytes() else null
        }

        val view = GLRetroView(this, data)
        retroView = view
        // المكتبة تدير الإنشاء والإيقاف والاستئناف عبر دورة حياة النشاط
        lifecycle.addObserver(view)
        container.addView(
            view,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
                Gravity.CENTER
            )
        )

        lifecycleScope.launch {
            view.getGLRetroEvents().collect { event ->
                if (event is GLRetroView.GLRetroEvents.FrameRendered) gameRunning = true
            }
        }
        lifecycleScope.launch {
            view.getGLRetroErrors().collect { code ->
                val reason = when (code) {
                    GLRetroView.ERROR_LOAD_LIBRARY -> "تعذر تحميل النواة"
                    GLRetroView.ERROR_LOAD_GAME -> "ملف اللعبة تالف أو غير مدعوم"
                    GLRetroView.ERROR_GL_NOT_COMPATIBLE -> "الجهاز لا يدعم إصدار OpenGL المطلوب"
                    else -> "حدث خطأ أثناء التشغيل ($code)"
                }
                showError(reason)
            }
        }
    }

    private fun persistSaveRam() {
        val view = retroView ?: return
        if (!gameRunning) return
        try {
            val bytes = view.serializeSRAM()
            if (bytes.isNotEmpty()) saveFile.writeBytes(bytes)
        } catch (e: Exception) {
            Log.e("MgGames", "Failed to save SRAM", e)
        }
    }

    override fun onPause() {
        persistSaveRam()
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        enableImmersiveMode()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) enableImmersiveMode()
    }

    private fun resolveCoreLibrary(coreName: String): File? {
        val names = if (coreName == "mupen64plus_next") {
            listOf("mupen64plus_next_gles3", "mupen64plus_next_gles2")
        } else {
            listOf(coreName)
        }
        return names
            .map { File(applicationInfo.nativeLibraryDir, "lib${it}_libretro_android.so") }
            .firstOrNull { it.isFile }
    }

    // ---------- الذراع ----------

    private fun portFor(device: InputDevice?): Int =
        ((device?.controllerNumber ?: 0) - 1).coerceIn(0, 3)

    /** ترتيب أزرار أندرويد يعاكس RetroPad في A/B و X/Y */
    private fun toRetroPad(keyCode: Int): Int = when (keyCode) {
        KeyEvent.KEYCODE_BUTTON_A -> KeyEvent.KEYCODE_BUTTON_B
        KeyEvent.KEYCODE_BUTTON_B -> KeyEvent.KEYCODE_BUTTON_A
        KeyEvent.KEYCODE_BUTTON_X -> KeyEvent.KEYCODE_BUTTON_Y
        KeyEvent.KEYCODE_BUTTON_Y -> KeyEvent.KEYCODE_BUTTON_X
        else -> keyCode
    }

    // نعترض الأحداث هنا حتى لا تستهلكها أزرار الواجهة
    @SuppressLint("RestrictedApi")
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val view = retroView
        if (event.keyCode == KeyEvent.KEYCODE_MENU || event.keyCode == KeyEvent.KEYCODE_BUTTON_MODE) {
            if (event.action == KeyEvent.ACTION_UP) showMenu()
            return true
        }
        val mapped = mapper.resolve(event)
        if (view != null && mapped != null) {
            view.sendKeyEvent(event.action, toRetroPad(mapped), portFor(event.device))
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
        val view = retroView
        if (view == null || !event.isFromSource(InputDevice.SOURCE_JOYSTICK) ||
            event.actionMasked != MotionEvent.ACTION_MOVE
        ) {
            return super.dispatchGenericMotionEvent(event)
        }
        val port = portFor(event.device)
        var x = event.getAxisValue(MotionEvent.AXIS_HAT_X)
        var y = event.getAxisValue(MotionEvent.AXIS_HAT_Y)
        val stickX = event.getAxisValue(MotionEvent.AXIS_X)
        val stickY = event.getAxisValue(MotionEvent.AXIS_Y)

        // في الأنظمة القديمة تعمل عصا التحكم كأزرار الاتجاهات
        if (core != "mupen64plus_next") {
            if (x == 0f && abs(stickX) > 0.5f) x = if (stickX > 0) 1f else -1f
            if (y == 0f && abs(stickY) > 0.5f) y = if (stickY > 0) 1f else -1f
        }

        view.sendMotionEvent(GLRetroView.MOTION_SOURCE_DPAD, x, y, port)
        view.sendMotionEvent(GLRetroView.MOTION_SOURCE_ANALOG_LEFT, stickX, stickY, port)
        view.sendMotionEvent(
            GLRetroView.MOTION_SOURCE_ANALOG_RIGHT,
            event.getAxisValue(MotionEvent.AXIS_Z),
            event.getAxisValue(MotionEvent.AXIS_RZ),
            port
        )
        return true
    }

    // ---------- الواجهة ----------

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun toggleTouchControls() {
        pad.release()
        pad.visibility = if (pad.visibility == View.VISIBLE) View.GONE else View.VISIBLE
    }

    private fun showError(message: String) {
        container.addView(
            TextView(this).apply {
                text = message
                setTextColor(Color.WHITE)
                setBackgroundColor(Color.parseColor("#E6111827"))
                textSize = 16f
                gravity = Gravity.CENTER
                setPadding(dp(24), dp(16), dp(24), dp(16))
            },
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            )
        )
    }

    private fun enableImmersiveMode() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }
}
