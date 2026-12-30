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
import androidx.documentfile.provider.DocumentFile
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
    private val requestRomFolderCode = 202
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

    private fun openRomFolderPicker() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
            addFlags(
                Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
            )
        }
        try {
            startActivityForResult(intent, requestRomFolderCode)
        } catch (_: Exception) {
            requestStorageAccess()
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == requestRomFolderCode && resultCode == RESULT_OK) {
            val uri = data?.data ?: return
            val flags = data.flags and (
                Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            try {
                contentResolver.takePersistableUriPermission(
                    uri,
                    if (flags != 0) flags else Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            } catch (_: SecurityException) {
            }
            prefs.edit().putString("roms_tree_uri", uri.toString()).apply()
            loadRoms()
        }
    }

    /** بديل لأجهزة التلفزيون التي لا تملك منتقي مجلدات: إذن القراءة المباشرة */
    private fun requestStorageAccess() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            if (Environment.isExternalStorageManager()) {
                loadRoms()
                return
            }
            val appPage = Intent(
                Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                Uri.parse("package:$packageName")
            )
            runCatching { startActivity(appPage) }
                .recoverCatching { startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)) }
                .onFailure { statusText.text = "تعذر فتح إعدادات الأذونات. ضع الألعاب في مجلد Roms وامنح إذن التخزين يدوياً" }
        } else if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_EXTERNAL_STORAGE)
            != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE), requestStorageCode)
        } else {
            loadRoms()
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == requestStorageCode) loadRoms()
    }

    private fun loadRoms() {
        loadJob?.cancel()
        statusText.text = "جاري البحث عن الألعاب..."
        loadJob = lifecycleScope.launch {
            showRoms(withContext(Dispatchers.IO) { findRoms() })
        }
    }

    private fun findRoms(): List<RomEntry> {
        val rawUri = prefs.getString("roms_tree_uri", null)
        val found = mutableListOf<RomEntry>()

        if (rawUri != null) {
            runCatching {
                val tree = DocumentFile.fromTreeUri(this, Uri.parse(rawUri))
                if (tree != null && tree.canRead()) collectRoms(tree, found)
            }
        }

        if (found.isEmpty()) {
            val legacy: List<RomItem> = try { RomScanner.scanRoms() } catch (_: Exception) { emptyList() }
            legacy.forEach { item ->
                val f = File(item.path)
                if (f.exists()) {
                    found.add(RomEntry(item.title, item.system, Uri.fromFile(f), f.name))
                }
            }
        }
        return found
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

    private fun collectRoms(dir: DocumentFile, out: MutableList<RomEntry>) {
        for (file in dir.listFiles()) {
            if (file.isDirectory) {
                collectRoms(file, out)
                continue
            }
            val name = file.name ?: continue
            val system = RomScanner.systemFor(name) ?: continue

            val title = name.substringBeforeLast('.')
            out.add(RomEntry(title, system, file.uri, name))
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
