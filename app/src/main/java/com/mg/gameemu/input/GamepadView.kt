package com.mg.gameemu.input

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs
import kotlin.math.hypot

/** أزرار اللمس: لمس متعدد، انزلاق بين الأزرار، أقطار، تيربو، دمج، وتحريك المواقع */
class GamepadView(
    context: Context,
    private val core: String,
    private val onKey: (action: Int, keyCode: Int) -> Unit
) : View(context) {

    // x,y نسبة من الشاشة، r بوحدة dp، القيم هي أزرار RetroPad
    class Btn(
        val id: String, val x: Float, val y: Float, val r: Float, val keys: List<Int>,
        val optional: Boolean = false, val turbo: Boolean = false
    )

    private val prefs = context.getSharedPreferences("touch_$core", Context.MODE_PRIVATE)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val density = resources.displayMetrics.density

    private val a = KeyEvent.KEYCODE_BUTTON_A
    private val b = KeyEvent.KEYCODE_BUTTON_B
    private val x = KeyEvent.KEYCODE_BUTTON_X
    private val y = KeyEvent.KEYCODE_BUTTON_Y
    private val l = KeyEvent.KEYCODE_BUTTON_L1
    private val r = KeyEvent.KEYCODE_BUTTON_R1

    private val system = listOf(
        Btn("SELECT", .44f, .93f, 17f, listOf(KeyEvent.KEYCODE_BUTTON_SELECT)),
        Btn("START", .56f, .93f, 17f, listOf(KeyEvent.KEYCODE_BUTTON_START))
    )

    val buttons: List<Btn> = system + when (core) {
        "genesis_plus_gx" -> listOf(
            Btn("A", .73f, .82f, 36f, listOf(y)), Btn("B", .83f, .76f, 36f, listOf(b)),
            Btn("C", .93f, .70f, 36f, listOf(a)),
            Btn("X", .73f, .60f, 28f, listOf(l), true), Btn("Y", .83f, .54f, 28f, listOf(x), true),
            Btn("Z", .93f, .48f, 28f, listOf(r), true)
        )
        "stella2014" -> listOf(
            Btn("FIRE", .88f, .74f, 48f, listOf(b)),
            Btn("2", .76f, .82f, 34f, listOf(a), true),
            Btn("TURBO", .88f, .48f, 28f, listOf(b), true, true)
        )
        "snes9x" -> listOf(
            Btn("Y", .76f, .72f, 32f, listOf(y)), Btn("X", .84f, .58f, 32f, listOf(x)),
            Btn("B", .84f, .86f, 32f, listOf(b)), Btn("A", .92f, .72f, 32f, listOf(a)),
            Btn("L", .08f, .30f, 28f, listOf(l)), Btn("R", .92f, .30f, 28f, listOf(r))
        )
        "mupen64plus_next" -> listOf(
            Btn("A", .90f, .76f, 38f, listOf(b)), Btn("B", .78f, .68f, 34f, listOf(y)),
            Btn("Z", .78f, .88f, 30f, listOf(KeyEvent.KEYCODE_BUTTON_L2)),
            Btn("L", .08f, .30f, 28f, listOf(l)), Btn("R", .92f, .30f, 28f, listOf(r))
        )
        else -> listOf(
            Btn("B", .78f, .80f, 40f, listOf(b)), Btn("A", .91f, .72f, 40f, listOf(a)),
            Btn("A+B", .85f, .57f, 28f, listOf(a, b), true),
            Btn("TB", .74f, .60f, 26f, listOf(b), true, true),
            Btn("TA", .94f, .50f, 26f, listOf(a), true, true)
        )
    }

    var scale = prefs.getFloat("scale", 1f)
        set(v) { field = v; prefs.edit().putFloat("scale", v).apply(); invalidate() }
    var opacity = prefs.getInt("opacity", 190)
        set(v) { field = v; prefs.edit().putInt("opacity", v).apply(); invalidate() }
    var vibrate = prefs.getBoolean("vibrate", true)
        set(v) { field = v; prefs.edit().putBoolean("vibrate", v).apply() }
    var editing = false
        set(v) { field = v; release(); invalidate() }

    fun isShown(btn: Btn) = prefs.getBoolean("show_${btn.id}", !btn.optional)
    fun setShown(btn: Btn, shown: Boolean) {
        release()
        prefs.edit().putBoolean("show_${btn.id}", shown).apply()
        invalidate()
    }

    fun resetLayout() {
        release()
        prefs.edit().clear().apply()
        scale = 1f; opacity = 190; vibrate = true
    }

    private fun cx(id: String, def: Float) = prefs.getFloat("x_$id", def) * width
    private fun cy(id: String, def: Float) = prefs.getFloat("y_$id", def) * height
    private fun radius(dp: Float) = dp * density * scale
    private val padR = 82f

    private var held = emptySet<Int>()
    private var pressed = emptySet<String>()
    private var turboKeys = emptySet<Int>()
    private var turboOn = false
    private var dragging: String? = null

    private val turboTick = object : Runnable {
        override fun run() {
            turboOn = !turboOn
            turboKeys.forEach { onKey(if (turboOn) KeyEvent.ACTION_DOWN else KeyEvent.ACTION_UP, it) }
            postDelayed(this, 50)
        }
    }

    private fun update(keys: Set<Int>, turbo: Set<Int>, ids: Set<String>) {
        (held - keys).forEach { onKey(KeyEvent.ACTION_UP, it) }
        (keys - held).forEach { onKey(KeyEvent.ACTION_DOWN, it) }
        held = keys
        if (turbo != turboKeys) {
            removeCallbacks(turboTick)
            (turboKeys - keys).forEach { onKey(KeyEvent.ACTION_UP, it) }
            turboKeys = turbo
            turboOn = false
            if (turbo.isNotEmpty()) post(turboTick)
        }
        if (vibrate && (ids - pressed).isNotEmpty()) {
            performHapticFeedback(
                HapticFeedbackConstants.VIRTUAL_KEY,
                HapticFeedbackConstants.FLAG_IGNORE_VIEW_SETTING
            )
        }
        pressed = ids
        invalidate()
    }

    fun release() = update(emptySet(), emptySet(), emptySet())

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (editing) return drag(e)
        val keys = mutableSetOf<Int>()
        val turbo = mutableSetOf<Int>()
        val ids = mutableSetOf<String>()
        val lifted = when (e.actionMasked) {
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> e.actionIndex
            else -> -1
        }
        if (e.actionMasked != MotionEvent.ACTION_CANCEL) for (i in 0 until e.pointerCount) {
            if (i == lifted) continue
            val px = e.getX(i)
            val py = e.getY(i)
            val dx = px - cx("PAD", .14f)
            val dy = py - cy("PAD", .70f)
            val dist = hypot(dx, dy)
            if (dist < radius(padR) * 1.35f && dist > radius(padR) * .18f) {
                // نسبة .41 تقسم الدائرة إلى 8 اتجاهات متساوية
                if (abs(dx) > abs(dy) * .41f) {
                    val k = if (dx > 0) KeyEvent.KEYCODE_DPAD_RIGHT else KeyEvent.KEYCODE_DPAD_LEFT
                    keys += k; ids += "d$k"
                }
                if (abs(dy) > abs(dx) * .41f) {
                    val k = if (dy > 0) KeyEvent.KEYCODE_DPAD_DOWN else KeyEvent.KEYCODE_DPAD_UP
                    keys += k; ids += "d$k"
                }
                continue
            }
            buttons.filter { isShown(it) }.forEach { btn ->
                if (hypot(px - cx(btn.id, btn.x), py - cy(btn.id, btn.y)) < radius(btn.r) * 1.15f) {
                    if (btn.turbo) turbo += btn.keys else keys += btn.keys
                    ids += btn.id
                }
            }
        }
        update(keys, turbo - keys, ids)
        return true
    }

    private fun drag(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val all = buttons.filter { isShown(it) }.map { Triple(it.id, cx(it.id, it.x), cy(it.id, it.y)) } +
                    Triple("PAD", cx("PAD", .14f), cy("PAD", .70f))
                dragging = all.minByOrNull { hypot(e.x - it.second, e.y - it.third) }
                    ?.takeIf { hypot(e.x - it.second, e.y - it.third) < radius(padR) }?.first
            }
            MotionEvent.ACTION_MOVE -> dragging?.let {
                prefs.edit()
                    .putFloat("x_$it", (e.x / width).coerceIn(.03f, .97f))
                    .putFloat("y_$it", (e.y / height).coerceIn(.05f, .95f))
                    .apply()
                invalidate()
            }
            else -> dragging = null
        }
        return true
    }

    /** زر مجسّم: ظل، حافة، ثم وجه ينخفض عند الضغط */
    private fun drawKey(c: Canvas, px: Float, py: Float, rad: Float, color: Int, down: Boolean) {
        fun circle(col: Int, dy: Float, rr: Float) {
            paint.color = col
            paint.alpha = opacity
            c.drawCircle(px, py + dy, rr, paint)
        }
        val depth = rad * .16f
        circle(Color.BLACK, depth, rad)
        val sink = if (down) depth * .8f else 0f
        circle(Color.rgb(90, 98, 112), sink, rad)
        circle(if (down) Color.rgb(20, 20, 24) else color, sink, rad * .84f)
    }

    private fun label(c: Canvas, text: String, px: Float, py: Float, size: Float) {
        paint.color = Color.WHITE
        paint.alpha = opacity
        paint.textSize = size
        paint.textAlign = Paint.Align.CENTER
        c.drawText(text, px, py + size * .35f, paint)
    }

    override fun onDraw(c: Canvas) {
        val pr = radius(padR)
        val px = cx("PAD", .14f)
        val py = cy("PAD", .70f)
        drawKey(c, px, py, pr, Color.rgb(31, 41, 55), false)
        listOf(
            Triple(KeyEvent.KEYCODE_DPAD_UP, 0f to -1f, "▲"),
            Triple(KeyEvent.KEYCODE_DPAD_DOWN, 0f to 1f, "▼"),
            Triple(KeyEvent.KEYCODE_DPAD_LEFT, -1f to 0f, "◀"),
            Triple(KeyEvent.KEYCODE_DPAD_RIGHT, 1f to 0f, "▶")
        ).forEach { (key, dir, text) ->
            val down = "d$key" in pressed
            val ax = px + dir.first * pr * .54f
            val ay = py + dir.second * pr * .54f
            drawKey(c, ax, ay, pr * .27f, Color.rgb(55, 65, 81), down)
            label(c, text, ax, ay, pr * .24f)
        }
        buttons.filter { isShown(it) }.forEach { btn ->
            val bx = cx(btn.id, btn.x)
            val by = cy(btn.id, btn.y)
            val rad = radius(btn.r)
            val down = btn.id in pressed
            if (btn.id == "START" || btn.id == "SELECT") {
                paint.color = if (down) Color.BLACK else Color.rgb(75, 85, 99)
                paint.alpha = opacity
                c.drawRoundRect(RectF(bx - rad * 1.6f, by - rad * .65f, bx + rad * 1.6f, by + rad * .65f), rad, rad, paint)
                label(c, btn.id, bx, by, rad * .65f)
            } else {
                drawKey(c, bx, by, rad, Color.rgb(185, 28, 28), down)
                label(c, btn.id, bx, by + if (down) rad * .13f else 0f, rad * if (btn.id.length > 2) .48f else .7f)
            }
        }
        if (editing) label(c, "اسحب الأزرار ثم اضغط رجوع للحفظ", width / 2f, height * .12f, 18f * density)
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(turboTick)
        super.onDetachedFromWindow()
    }
}
