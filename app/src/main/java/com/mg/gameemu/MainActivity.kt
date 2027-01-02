package com.mg.gameemu

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import android.provider.Settings
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import android.app.AlertDialog
import androidx.fragment.app.FragmentActivity
import com.mg.gameemu.core.RomItem
import com.mg.gameemu.core.RomScanner
import com.mg.gameemu.input.CalibrationDialogFragment
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipInputStream

class MainActivity : FragmentActivity() {

    private lateinit var listView: ListView
    private lateinit var statusText: TextView
    private var roms: List<RomEntry> = emptyList()

    private val prefs by lazy { getSharedPreferences("mg_games_prefs", MODE_PRIVATE) }
    private val requestStorageCode = 203
    private var loadJob: Job? = null
    private var launching = false

    data class RomEntry(
        val title: String,
        val system: String,
        val uri: Uri,
        val displayName: String
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        applyImmersiveBars()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setBackgroundColor(Color.parseColor("#0E1117"))
            setPadding(48, 36, 48, 36)
        }

        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val sysBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.setPadding(
                maxOf(48, sysBars.left + 24),
                maxOf(36, sysBars.top + 20),
                maxOf(48, sysBars.right + 24),
                maxOf(36, sysBars.bottom + 20)
            )
            insets
        }

        val titleView = TextView(this).apply {
            text = "MG GAMES"
            textSize = 24f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, 12)
        }

        val controlsBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, 16)
        }

        fun makeBtn(label: String, accent: Boolean = false): Button = Button(this).apply {
            text = label
            setTextColor(Color.WHITE)
            isFocusable = true
            val bg = GradientDrawable().apply {
                cornerRadius = 18f
                setColor(Color.parseColor(if (accent) "#2563EB" else "#1F2937"))
                setStroke(2, Color.parseColor("#374151"))
            }
            background = android.graphics.drawable.StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_focused), GradientDrawable().apply {
                    cornerRadius = 18f
                    setColor(Color.parseColor("#2563EB"))
                    setStroke(6, Color.WHITE)
                })
                addState(intArrayOf(), bg)
            }
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                setMargins(10, 0, 10, 0)
            }
            setPadding(28, 16, 28, 16)
        }

        val pickBtn = makeBtn("اختيار مجلد ROMs", accent = true).apply {
            setOnClickListener { openRomFolderPicker() }
        }
        val calibrateBtn = makeBtn("معايرة الذراع").apply {
            setOnClickListener {
                CalibrationDialogFragment()
                    .show(supportFragmentManager, "calibrate")
            }
        }
        val rescanBtn = makeBtn("إعادة فحص").apply {
            setOnClickListener { loadRoms() }
        }

        controlsBar.addView(pickBtn)
        controlsBar.addView(calibrateBtn)
        controlsBar.addView(rescanBtn)

        statusText = TextView(this).apply {
            text = "اختر مجلد الألعاب (NES / MD / Atari / ZIP)"
            textSize = 15f
            setTextColor(Color.parseColor("#CBD5E1"))
            gravity = Gravity.CENTER
            maxLines = 2
            setPadding(16, 8, 16, 16)
        }

        val cardBg = GradientDrawable().apply {
            cornerRadius = 20f
            setColor(Color.parseColor("#161B22"))
            setStroke(2, Color.parseColor("#262C36"))
        }

        listView = ListView(this).apply {
            isFocusable = true
            background = cardBg
            dividerHeight = 1
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
            setOnItemClickListener { _, _, position, _ ->
                launchRom(roms[position])
            }
        }

        root.addView(titleView)
        root.addView(controlsBar)
        root.addView(statusText)
        root.addView(listView)
        setContentView(root)

        loadRoms()
    }

    override fun onResume() {
        super.onResume()
        applyImmersiveBars()
        continueAfterAccess()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            applyImmersiveBars()
        }
    }

    private fun applyImmersiveBars() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.hide(WindowInsetsCompat.Type.systemBars())
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE

        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = (
            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_FULLSCREEN
            )
    }

    // منتقي النظام غائب أو معطل في كثير من أجهزة التلفزيون، لذا نتصفح المجلدات بأنفسنا
    private var waitingForAccess = false

    private fun hasStorageAccess(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            ContextCompat.checkSelfPermission(this, Manifest.permission.READ_EXTERNAL_STORAGE) ==
                PackageManager.PERMISSION_GRANTED
        }

    private fun openRomFolderPicker() {
        if (hasStorageAccess()) {
            browse(null)
            return
        }
        waitingForAccess = true
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val appPage = Intent(
                Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                Uri.parse("package:$packageName")
            )
            runCatching { startActivity(appPage) }
                .recoverCatching { startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)) }
                .onFailure {
                    waitingForAccess = false
                    statusText.text = "امنح الإذن عبر: adb shell appops set $packageName MANAGE_EXTERNAL_STORAGE allow"
                }
        } else {
            requestPermissions(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE), requestStorageCode)
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == requestStorageCode) continueAfterAccess()
    }

    private fun continueAfterAccess() {
        if (!waitingForAccess) return
        waitingForAccess = false
        if (hasStorageAccess()) browse(null)
    }

    /** الذاكرة الداخلية وكل فلاشة أو بطاقة موصولة */
    private fun storageRoots(): List<File> {
        val roots = mutableListOf(Environment.getExternalStorageDirectory())
        getExternalFilesDirs(null).filterNotNull().forEach {
            roots.add(File(it.absolutePath.substringBefore("/Android/")))
        }
        File("/storage").listFiles()
            ?.filter { it.name != "emulated" && it.name != "self" && it.canRead() }
            ?.let { roots.addAll(it) }
        return roots.distinctBy { it.absolutePath }
    }

    /** dir = null يعرض أماكن التخزين */
    private fun browse(dir: File?) {
        val choices = mutableListOf<Pair<String, () -> Unit>>()
        if (dir == null) {
            storageRoots().forEach { root ->
                val name = if (root == Environment.getExternalStorageDirectory()) "الذاكرة الداخلية" else "USB: ${root.name}"
                choices.add(name to { browse(root) })
            }
        } else {
            val files = dir.listFiles()?.sortedBy { it.name.lowercase() }.orEmpty()
            val games = files.filter { it.isFile && RomScanner.systemFor(it.name) != null }
            val useFolder = {
                prefs.edit().putString("roms_dir", dir.absolutePath).apply()
                loadRoms()
            }
            choices.add("✔ استخدم هذا المجلد (ألعاب فيه مباشرة: ${games.size})" to useFolder)
            val isRoot = storageRoots().any { it.absolutePath == dir.absolutePath }
            choices.add("⬆ رجوع" to { browse(if (isRoot) null else dir.parentFile) })
            files.filter { it.isDirectory }.forEach { sub ->
                choices.add("📁 ${sub.name}" to { browse(sub) })
            }
            games.forEach { choices.add("🎮 ${it.name}" to useFolder) }
        }
        AlertDialog.Builder(this)
            .setTitle(dir?.absolutePath ?: "اختر مكان الألعاب")
            .setItems(choices.map { it.first }.toTypedArray()) { _, i -> choices[i].second() }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun loadRoms() {
        loadJob?.cancel()
        statusText.text = "جاري البحث عن الألعاب..."
        loadJob = lifecycleScope.launch {
            showRoms(withContext(Dispatchers.IO) { findRoms() })
        }
    }

    private fun findRoms(): List<RomEntry> {
        val chosen = prefs.getString("roms_dir", null)?.let { File(it) }
        val items: List<RomItem> = try {
            if (chosen != null) RomScanner.scanFolder(chosen) else RomScanner.scanRoms()
        } catch (_: Exception) {
            emptyList()
        }
        return items.map { item ->
            val f = File(item.path)
            RomEntry(item.title, item.system, Uri.fromFile(f), f.name)
        }
    }

    private fun showRoms(found: List<RomEntry>) {
        // إزالة التكرار: إعطاء الأولوية للملف المباشر على ZIP عند تطابق الاسم
        val deduped = linkedMapOf<String, RomEntry>()
        val directTitles = found.filter { it.system != "ZIP" }.map { it.title.trim().lowercase() }.toSet()
        for (entry in found) {
            val title = entry.title.trim().lowercase()
            if (entry.system == "ZIP" && title in directTitles) continue
            // اللعبة نفسها على نظامين مختلفين تبقى مرتين
            val key = "${entry.system}:$title"
            if (!deduped.containsKey(key)) deduped[key] = entry
        }

        roms = deduped.values.sortedBy { it.title.lowercase() }
        if (roms.isEmpty()) {
            statusText.text = "لم يتم العثور على ألعاب. اختر مجلداً يحتوي ملفات NES / MD / ZIP"
            listView.adapter = null
            return
        }

        statusText.text = "الألعاب الجاهزة: ${roms.size} — اختر لعبة للتشغيل"
        val labels = roms.map { "[${it.system}]${it.title}" }
        listView.adapter = object : ArrayAdapter<String>(this, android.R.layout.simple_list_item_1, labels) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val v = super.getView(position, convertView, parent) as TextView
                v.setTextColor(Color.WHITE)
                v.textSize = 16f
                v.gravity = Gravity.CENTER
                v.setPadding(24, 24, 24, 24)
                return v
            }
        }
    }

    private fun launchRom(entry: RomEntry) {
        if (launching) return
        launching = true
        statusText.text = "جاري تجهيز اللعبة..."
        lifecycleScope.launch {
            val targetFile = withContext(Dispatchers.IO) {
                val outDir = File(cacheDir, "active_roms").apply {
                    deleteRecursively()
                    mkdirs()
                }
                if (entry.displayName.lowercase().endsWith(".zip")) {
                    extractRomFromZip(entry.uri, outDir)
                } else {
                    copyUriToFile(entry.uri, File(outDir, entry.displayName))
                }
            }
            launching = false

            if (targetFile == null || !targetFile.exists()) {
                statusText.text = "تعذر تجهيز ملف اللعبة: ${entry.displayName}"
                return@launch
            }

            statusText.text = "الألعاب الجاهزة: ${roms.size} — اختر لعبة للتشغيل"
            startActivity(
                Intent(this@MainActivity, GamePlayActivity::class.java).apply {
                    putExtra("ROM_PATH", targetFile.absolutePath)
                    putExtra("ROM_CORE", detectCore(targetFile.name))
                    putExtra("ROM_TITLE", entry.title)
                }
            )
        }
    }

    private fun copyUriToFile(uri: Uri, dest: File): File? = try {
        contentResolver.openInputStream(uri)?.use { input ->
            FileOutputStream(dest).use { output -> input.copyTo(output) }
        }
        dest
    } catch (_: Exception) {
        null
    }

    private fun extractRomFromZip(zipUri: Uri, outDir: File): File? = try {
        contentResolver.openInputStream(zipUri)?.use { raw ->
            ZipInputStream(raw).use { zip ->
                var entry = zip.nextEntry
                while (entry != null) {
                    val system = RomScanner.systemFor(entry.name)
                    if (!entry.isDirectory && system != null && system != "ZIP") {
                        val outFile = File(outDir, File(entry.name).name)
                        FileOutputStream(outFile).use { out -> zip.copyTo(out) }
                        return outFile
                    }
                    entry = zip.nextEntry
                }
            }
        }
        null
    } catch (_: Exception) {
        null
    }

    private fun detectCore(fileName: String): String = when (RomScanner.systemFor(fileName)) {
        "ATARI" -> "stella2014"
        "SNES" -> "snes9x"
        "MD" -> "genesis_plus_gx"
        "N64" -> "mupen64plus_next"
        else -> "fceumm"
    }
}
