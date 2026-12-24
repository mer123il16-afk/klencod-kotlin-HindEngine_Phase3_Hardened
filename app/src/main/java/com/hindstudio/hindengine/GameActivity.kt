package com.hindstudio.hindengine

import android.app.Activity
import android.content.pm.ActivityInfo
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.Toast
import com.hindstudio.hindengine.importer.Manifest
import com.hindstudio.hindengine.importer.PackageFormat
import java.io.File

/**
 * Runs a game full screen without the editor: either a project of the editor (intent extra "project") or the game embedded in an exported
 * app (assets/game). Handles scene switching requested by scripts (loadScene), audio, and automatic quality / dynamic resolution.
 */
class GameActivity : Activity() {
    private lateinit var gl: EngineView
    private lateinit var joy: JoystickView
    private var audio: AudioEngine? = null
    private var dir: File? = null
    private var manifest: Manifest? = null
    private var dyn: DynamicResolution? = null
    private val h = Handler(Looper.getMainLooper())
    private val tick = object : Runnable {
        override fun run() {
            audio?.update()
            for (ln in Native.str(Native.takeScriptLog()).split('\n')) if (ln.length > 2) Log.println(if (ln.startsWith("E:")) Log.ERROR else Log.INFO, "HIND", ln.substring(2))
            val next = Native.str(Native.takeSceneRequest())
            if (next.isNotEmpty()) loadScene(next)
            h.postDelayed(this, 50)
        }
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val extra = intent.getStringExtra("project")
        val d = if (extra != null) File(extra) else installEmbedded()
        if (d == null || !File(d, "scenes").isDirectory) { Toast.makeText(this, "No game found", Toast.LENGTH_LONG).show(); finish(); return }
        dir = d
        manifest = try { File(d, PackageFormat.MANIFEST).takeIf { it.exists() }?.let { Manifest.parse(it.readText()) } } catch (e: Exception) { null }
        requestedOrientation = when (manifest?.settings?.get("orientation") ?: ProjectStore.cfgGet(d, "orientation")) {
            "portrait" -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT; "auto" -> ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR; else -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        goImmersive()
        Native.create()
        installUiFont()
        Native.setAssetRoot(Native.bytes(ProjectStore.assetsDir(d).absolutePath))
        gl = EngineView(this)
        joy = JoystickView(this)
        gl.overlay = joy
        gl.playing = true
        val root = FrameLayout(this)
        root.addView(gl, FrameLayout.LayoutParams(-1, -1))
        root.addView(joy, FrameLayout.LayoutParams(-1, -1))
        root.addView(btn(L.t(this, "jump"), true, 15f) { Native.jump() }, FrameLayout.LayoutParams(dp(84), dp(84), Gravity.BOTTOM or Gravity.END).apply { marginEnd = dp(24); bottomMargin = dp(24) })
        setContentView(root)
        applyQuality()
        val start = manifest?.startScene?.takeIf { ProjectStore.scenes(d).contains(it) } ?: ProjectStore.startScene(d)
        loadScene(start)
    }

    private fun installEmbedded(): File? {
        val am = assets
        if (am.list("game")?.isNotEmpty() != true) return null
        val stamp = try { packageManager.getPackageInfo(packageName, 0).lastUpdateTime.toString() } catch (e: Exception) { "0" }
        val dst = File(filesDir, "game")
        val marker = File(dst, ".installed")
        if (marker.exists() && marker.readText() == stamp) return dst
        dst.deleteRecursively(); dst.mkdirs()
        fun copy(path: String, to: File) {
            val kids = am.list(path)
            if (kids != null && kids.isNotEmpty()) { to.mkdirs(); for (k in kids) copy("$path/$k", File(to, k)) }
            else am.open(path).use { i -> to.outputStream().use { o -> i.copyTo(o) } }
        }
        copy("game", dst)
        marker.writeText(stamp)
        return dst
    }

    private fun loadScene(name: String) {
        val d = dir ?: return
        val data = ProjectStore.readScene(d, name)
        if (data == null) { Log.e("HIND", "scene not found: $name"); return }
        Native.setPlay(false)
        Native.clear()
        if (!Native.deserialize(data, true)) { Log.e("HIND", "scene could not be loaded: $name"); return }
        Thread {
            val bad = Native.preloadModels()
            if (bad > 0) Log.e("HIND", "model error: " + Native.str(Native.getModelError()))
        }.start()
        Native.setPlay(true)
        h.removeCallbacks(tick)
        audio?.release()
        audio = AudioEngine(ProjectStore.assetsDir(d))
        h.post(tick)
    }

    /** Same automatic profile as the editor: device tier -> render scale, shadows, bloom, FPS; dynamic resolution keeps the FPS up. */
    private fun applyQuality() {
        val info = DeviceProfile.detect(this)
        val st = DeviceProfile.auto(info)
        gl.setRenderScale(st.renderScale)
        gl.fpsCap = st.fpsCap
        gl.refreshHz = info.refreshHz.toFloat()
        Native.setQuality(st.shadowRes, st.maxTex)
        Native.setPostFx(st.bloom)
        Native.setParticleCap(st.particleCap)
        dyn = DynamicResolution(st.fpsCap, maxOf(0.4f, st.renderScale * 0.55f), st.renderScale)
        gl.onStats = { fps -> dyn?.update(fps)?.let { gl.setRenderScale(it) } }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) { super.onWindowFocusChanged(hasFocus); if (hasFocus) goImmersive() }
    override fun onResume() { super.onResume(); if (::gl.isInitialized) { gl.onResume(); h.postDelayed({ applyQuality() }, 1500) } }
    override fun onPause() { super.onPause(); audio?.stop(); if (::gl.isInitialized) gl.onPause() }
    override fun onDestroy() { h.removeCallbacks(tick); audio?.release(); super.onDestroy() }
}
