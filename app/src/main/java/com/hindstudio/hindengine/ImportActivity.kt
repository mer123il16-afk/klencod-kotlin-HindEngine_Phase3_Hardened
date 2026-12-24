package com.hindstudio.hindengine

import android.app.Activity
import android.content.Intent
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.hindstudio.hindengine.importer.ImportReport
import com.hindstudio.hindengine.importer.ImportSession
import java.io.File

/** Universal game importer: pick a ZIP / HPP, read the analysis (preview), then import it as a new project. */
class ImportActivity : Activity() {
    private lateinit var status: TextView
    private lateinit var report: TextView
    private lateinit var importBtn: Button
    private var session: ImportSession? = null
    private var tmp: File? = null

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        goImmersive()
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(C.BG); layoutDirection = L.dir(this@ImportActivity); padForCutout(dp(14)) }
        root.addView(tv(L.t(this, "import_title"), 18f, C.ORANGE, true))
        status = tv(L.t(this, "import_pick_hint"), 12f, C.MUTED).apply { setPadding(0, dp(4), 0, dp(6)) }
        root.addView(status)
        report = tv("", 11f, C.TEXT).apply { typeface = Typeface.MONOSPACE; setTextIsSelectable(true); setPadding(dp(10), dp(8), dp(10), dp(8)); background = rounded(C.PANEL, 10) }
        root.addView(ScrollView(this).apply { addView(report) }, LinearLayout.LayoutParams(-1, 0, 1f))
        val bar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.END; setPadding(0, dp(8), 0, 0) }
        bar.addView(btn(L.t(this, "copy_prompt")) {
            val text = assets.open("ai_project_prompt.md").bufferedReader().use { it.readText() }
            (getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager).setPrimaryClip(android.content.ClipData.newPlainText("HIND AI prompt", text))
            android.widget.Toast.makeText(this, L.t(this, "prompt_copied"), android.widget.Toast.LENGTH_LONG).show()
        })
        bar.addView(btn(L.t(this, "import_pick")) { pick() }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) })
        importBtn = btn(L.t(this, "import_btn"), true) { doImport() }.apply { isEnabled = false; alpha = 0.4f }
        bar.addView(importBtn, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) })
        bar.addView(btn(L.t(this, "back")) { finish() }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) })
        root.addView(bar)
        setContentView(root)
        val given = intent.data
        if (given != null) load(given) else pick()
    }

    private fun pick() {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).apply { addCategory(Intent.CATEGORY_OPENABLE); type = "*/*"
            putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream", "application/x-hind-package")) }
        startActivityForResult(i, 31)
    }

    @Suppress("OVERRIDE_DEPRECATION")
    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        super.onActivityResult(req, res, data)
        val uri = data?.data
        if (req == 31 && res == RESULT_OK && uri != null) load(uri)
    }

    private fun load(uri: Uri) {
        status.text = L.t(this, "analyzing"); report.text = ""
        importBtn.isEnabled = false; importBtn.alpha = 0.4f
        Thread {
            try {
                var name = "game.zip"
                contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) name = it.getString(0) ?: name }
                val f = File(cacheDir, "import_${System.currentTimeMillis()}.zip")
                contentResolver.openInputStream(uri)?.use { i -> f.outputStream().use { o -> i.copyTo(o) } } ?: throw IllegalStateException("cannot open the file")
                session?.close(); tmp?.delete()
                tmp = f
                val s = ImportSession.open(f, name) { src, n -> Native.str(Native.checkLua(Native.bytes(src), Native.bytes(n))) }
                session = s
                val text = ImportReport.text(s.plan, L.ar(this))
                runOnUiThread {
                    status.text = name
                    report.text = text
                    importBtn.isEnabled = s.plan.canImport; importBtn.alpha = if (s.plan.canImport) 1f else 0.4f
                    ConsoleLog.info("Import preview: $name (${s.plan.kind.label})")
                }
            } catch (e: Exception) {
                runOnUiThread { status.text = L.t(this, "import_failed"); report.text = "${e.javaClass.simpleName}: ${e.message}" }
            }
        }.start()
    }

    private fun doImport() {
        val s = session ?: return
        importBtn.isEnabled = false
        status.text = L.t(this, "importing")
        Thread {
            val base = ProjectStore.sanitize(s.plan.name).ifEmpty { "Game" }
            var target = File(ProjectStore.root(this), base)
            var k = 2
            while (target.exists()) { target = File(ProjectStore.root(this), "$base $k"); k++ }
            target.mkdirs()
            val r = s.import(target)
            if (!r.ok) target.deleteRecursively()
            runOnUiThread {
                if (!r.ok) { status.text = L.t(this, "import_failed"); report.text = r.problems.joinToString("\n"); importBtn.isEnabled = true; return@runOnUiThread }
                ConsoleLog.info("Imported ${s.plan.name}: ${r.files} files")
                showDialog(dialogBuilder().setTitle(L.t(this, "imported_ok")).setMessage("${s.plan.name}\n${r.files} files • ${r.bytes / 1024} KB" + (if (r.problems.isNotEmpty()) "\n\n" + r.problems.joinToString("\n") else ""))
                    .setPositiveButton(L.t(this, "open_editor")) { _, _ -> startActivity(Intent(this, EditorActivity::class.java).putExtra("project", target.absolutePath)); finish() }
                    .setNeutralButton(L.t(this, "run_game")) { _, _ -> startActivity(Intent(this, GameActivity::class.java).putExtra("project", target.absolutePath)); finish() }
                    .setNegativeButton(L.t(this, "back")) { _, _ -> finish() })
            }
        }.start()
    }

    override fun onDestroy() { session?.close(); tmp?.delete(); super.onDestroy() }
}
