package com.mg.gameemu

import android.annotation.SuppressLint
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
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
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import com.mg.gameemu.input.ScanCodeMapper
import com.swordfish.libretrodroid.GLRetroView
import com.swordfish.libretrodroid.GLRetroViewData
import kotlinx.coroutines.launch
import java.io.File
import kotlin.math.abs

class GamePlayActivity : FragmentActivity() {

    private lateinit var container: FrameLayout
    private lateinit var touchOverlay: FrameLayout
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

        touchOverlay = buildTouchOverlay()
        container.addView(touchOverlay)
        container.addView(buildHudBar(title))

        // على التلفزيون (بدون شاشة لمس) لا حاجة لأزرار اللمس
        if (!packageManager.hasSystemFeature("android.hardware.touchscreen")) {
            touchOverlay.visibility = View.GONE
        }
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
            if (event.action == KeyEvent.ACTION_UP) toggleTouchControls()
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
        touchOverlay.visibility =
            if (touchOverlay.visibility == View.VISIBLE) View.GONE else View.VISIBLE
    }

    private fun buildHudBar(title: String) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(16), dp(8), dp(16), dp(8))
        layoutParams = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.TOP
        )
        addView(makeHudButton("خروج") { finish() })
        addView(TextView(this@GamePlayActivity).apply {
            text = title
            setTextColor(Color.WHITE)
            textSize = 14f
            gravity = Gravity.CENTER
            maxLines = 1
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        addView(makeHudButton("أزرار اللمس") { toggleTouchControls() })
    }

    private fun makeHudButton(label: String, onClick: () -> Unit) = Button(this).apply {
        text = label
        textSize = 13f
        setTextColor(Color.WHITE)
        alpha = 0.7f
        background = GradientDrawable().apply {
            cornerRadius = 14f
            setColor(Color.parseColor("#1F2937"))
        }
        setOnClickListener { onClick() }
    }

    private fun buildTouchOverlay() = FrameLayout(this).apply {
        layoutDirection = View.LAYOUT_DIRECTION_LTR
        setPadding(dp(24), dp(16), dp(24), dp(16))

        val pad = FrameLayout(this@GamePlayActivity)
        fun arrow(label: String, keyCode: Int, gravity: Int) {
            pad.addView(
                makePadButton(label, keyCode),
                FrameLayout.LayoutParams(dp(56), dp(56), gravity)
            )
        }
        arrow("▲", KeyEvent.KEYCODE_DPAD_UP, Gravity.TOP or Gravity.CENTER_HORIZONTAL)
        arrow("▼", KeyEvent.KEYCODE_DPAD_DOWN, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
        arrow("◀", KeyEvent.KEYCODE_DPAD_LEFT, Gravity.LEFT or Gravity.CENTER_VERTICAL)
        arrow("▶", KeyEvent.KEYCODE_DPAD_RIGHT, Gravity.RIGHT or Gravity.CENTER_VERTICAL)
        addView(pad, FrameLayout.LayoutParams(dp(168), dp(168), Gravity.BOTTOM or Gravity.LEFT))

        fun row(vararg buttons: Pair<String, Int>) = LinearLayout(this@GamePlayActivity).apply {
            gravity = Gravity.RIGHT
            for ((label, keyCode) in buttons) {
                addView(
                    makePadButton(label, keyCode),
                    LinearLayout.LayoutParams(dp(62), dp(62)).apply { setMargins(dp(4), dp(4), dp(4), dp(4)) }
                )
            }
        }

        // القيم هنا هي أزرار RetroPad مباشرة
        val face = when (core) {
            "genesis_plus_gx" -> row(
                "A" to KeyEvent.KEYCODE_BUTTON_Y,
                "B" to KeyEvent.KEYCODE_BUTTON_B,
                "C" to KeyEvent.KEYCODE_BUTTON_A
            )
            "snes9x" -> row(
                "Y" to KeyEvent.KEYCODE_BUTTON_Y,
                "X" to KeyEvent.KEYCODE_BUTTON_X,
                "B" to KeyEvent.KEYCODE_BUTTON_B,
                "A" to KeyEvent.KEYCODE_BUTTON_A
            )
            "mupen64plus_next" -> row(
                "Z" to KeyEvent.KEYCODE_BUTTON_L2,
                "B" to KeyEvent.KEYCODE_BUTTON_Y,
                "A" to KeyEvent.KEYCODE_BUTTON_B
            )
            else -> row(
                "B" to KeyEvent.KEYCODE_BUTTON_B,
                "A" to KeyEvent.KEYCODE_BUTTON_A
            )
        }

        val actions = LinearLayout(this@GamePlayActivity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.RIGHT
            addView(row("SEL" to KeyEvent.KEYCODE_BUTTON_SELECT, "START" to KeyEvent.KEYCODE_BUTTON_START))
            addView(face)
        }
        addView(
            actions,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.RIGHT
            )
        )
    }

    @SuppressLint("ClickableViewAccessibility", "RtlHardcoded")
    private fun makePadButton(label: String, keyCode: Int) = Button(this).apply {
        text = label
        textSize = 13f
        setTextColor(Color.WHITE)
        isFocusable = false
        setPadding(0, 0, 0, 0)
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.parseColor("#1F2937"))
            setStroke(2, Color.parseColor("#94A3B8"))
        }
        alpha = 0.75f
        setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    alpha = 1f
                    retroView?.sendKeyEvent(KeyEvent.ACTION_DOWN, keyCode, 0)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    alpha = 0.75f
                    retroView?.sendKeyEvent(KeyEvent.ACTION_UP, keyCode, 0)
                }
            }
            true
        }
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
