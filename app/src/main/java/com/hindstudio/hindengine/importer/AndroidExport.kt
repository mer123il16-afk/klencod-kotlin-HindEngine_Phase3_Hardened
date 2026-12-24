package com.hindstudio.hindengine.importer

import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/**
 * Exports a game as a complete Android Gradle project: the engine sources (runtime_template.zip) + the game's data under
 * app/src/main/assets/game + a manifest that launches the game directly (GameActivity) with the game's package name, title, version and icon.
 * Build it with `gradle assembleRelease` (or push it to GitHub: the bundled workflow builds an installable APK). Producing the APK itself
 * needs the Android SDK/NDK, which a phone doesn't have - so the build step happens outside the editor.
 */
object AndroidExport {
    class Result(val ok: Boolean, val files: Int, val problems: List<String>, val notes: List<String>)

    private val JAVA_KEYWORDS = setOf("abstract", "assert", "boolean", "break", "byte", "case", "catch", "char", "class", "const", "continue", "default", "do", "double", "else", "enum", "extends",
        "final", "finally", "float", "for", "goto", "if", "implements", "import", "instanceof", "int", "interface", "long", "native", "new", "package", "private", "protected", "public", "return",
        "short", "static", "strictfp", "super", "switch", "synchronized", "this", "throw", "throws", "transient", "try", "void", "volatile", "while", "true", "false", "null")

    fun validPackage(p: String): Boolean =
        Regex("^[a-z][a-z0-9_]*(\\.[a-z][a-z0-9_]*)+$").matches(p) && p.split('.').none { it in JAVA_KEYWORDS } && p.length <= 150

    fun xmlEscape(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("'", "\\'")

    fun manifestXml(orientation: String, hasIcon: Boolean): String {
        val o = when (orientation) { "portrait" -> "sensorPortrait"; "auto" -> "fullSensor"; else -> "sensorLandscape" }
        return """<?xml version="1.0" encoding="utf-8"?>
<manifest xmlns:android="http://schemas.android.com/apk/res/android">
    <uses-feature android:glEsVersion="0x00030000" android:required="true" />
    <application
        android:allowBackup="false"
        android:icon="${if (hasIcon) "@drawable/game_icon" else "@mipmap/ic_launcher"}"
        android:label="@string/app_name"
        android:largeHeap="true"
        android:supportsRtl="true"
        android:theme="@style/AppTheme">
        <activity
            android:name=".GameActivity"
            android:exported="true"
            android:screenOrientation="$o"
            android:configChanges="orientation|screenSize|keyboardHidden|screenLayout|smallestScreenSize|layoutDirection|locale">
            <intent-filter>
                <action android:name="android.intent.action.MAIN" />
                <category android:name="android.intent.category.LAUNCHER" />
            </intent-filter>
        </activity>
    </application>
</manifest>
"""
    }

    fun build(template: File, projectDir: File, out: File): Result {
        val problems = ArrayList<String>(); val notes = ArrayList<String>()
        val manifest = PackageWriter.buildManifest(projectDir)
        if (manifest.scenes.isEmpty()) return Result(false, 0, listOf("the project has no scenes"), notes)
        val s = manifest.settings
        val pkg = s["package"] ?: ProjectImporter.defaultPackage(manifest.name)
        if (!validPackage(pkg)) problems.add("'$pkg' is not a valid Android package name (use lowercase letters/digits/underscores in at least two dot-separated parts, e.g. com.mystudio.mygame)")
        val versionCode = s["versionCode"]?.toIntOrNull()
        if (versionCode == null || versionCode < 1) problems.add("version code must be a whole number >= 1")
        val versionName = (s["versionName"] ?: "1.0").ifBlank { "1.0" }
        if (versionName.any { it == '"' || it == '\\' || it == '\n' }) problems.add("version name contains forbidden characters")
        if (manifest.name.isBlank()) problems.add("the game needs a name")
        if (problems.isNotEmpty()) return Result(false, 0, problems, notes)
        if (!manifest.scenes.any { it.name == manifest.startScene }) notes.add("start scene '${manifest.startScene}' does not exist; the first scene will be used")
        var count = 0
        val iconName = s["icon"]
        val iconBytes = iconName?.let { File(ProjectStore_assets(projectDir), it).takeIf { f -> f.isFile && f.length() in 8..1_000_000 }?.readBytes() }
        val iconOk = iconBytes != null && iconBytes.size > 8 && iconBytes[0] == 0x89.toByte() && iconBytes[1] == 'P'.code.toByte()
        if (iconName != null && !iconOk) notes.add("icon '$iconName' must be a PNG under 1 MB; the default icon is used")
        ZipOutputStream(out.outputStream().buffered()).use { z ->
            fun put(name: String, data: ByteArray) { z.putNextEntry(ZipEntry(name).apply { time = 0 }); z.write(data); z.closeEntry(); count++ }
            ZipFile(template).use { tz ->
                for (e in tz.entries()) {
                    if (e.isDirectory) continue
                    val name = ZipSource.normalize(e.name) ?: continue
                    if (name.startsWith("app/src/main/assets/game/") || name.endsWith("runtime_template.zip")) continue
                    var data = tz.getInputStream(e).readBytes()
                    when (name) {
                        "app/build.gradle.kts" -> {
                            var t = String(data, Charsets.UTF_8)
                            t = Regex("applicationId\\s*=\\s*\"[^\"]*\"").replace(t) { "applicationId = \"$pkg\"" }
                            t = Regex("versionCode\\s*=\\s*\\d+").replace(t) { "versionCode = $versionCode" }
                            t = Regex("versionName\\s*=\\s*\"[^\"]*\"").replace(t) { "versionName = \"$versionName\"" }
                            if (!t.contains("applicationId = \"$pkg\"")) problems.add("template build.gradle.kts has no applicationId to patch")
                            data = t.toByteArray(Charsets.UTF_8)
                        }
                        "app/src/main/AndroidManifest.xml" -> data = manifestXml(s["orientation"] ?: "landscape", iconOk).toByteArray(Charsets.UTF_8)
                        "app/src/main/res/values/strings.xml" -> {
                            val t = String(data, Charsets.UTF_8)
                            val patched = Regex("<string name=\"app_name\">[^<]*</string>").replace(t) { "<string name=\"app_name\">${xmlEscape(manifest.name)}</string>" }
                            if (patched == t && !t.contains(xmlEscape(manifest.name))) problems.add("template strings.xml has no app_name to patch")
                            data = patched.toByteArray(Charsets.UTF_8)
                        }
                    }
                    put(name, data)
                }
            }
            if (iconOk) put("app/src/main/res/drawable-nodpi/game_icon.png", iconBytes!!)
            // the game itself
            put("app/src/main/assets/game/${PackageFormat.MANIFEST}", manifest.toJson().toByteArray(Charsets.UTF_8))
            for (sc in manifest.scenes) put("app/src/main/assets/game/${sc.file}", File(projectDir, sc.file).readBytes())
            for (a in manifest.assets) put("app/src/main/assets/game/${a.path}", File(projectDir, a.path).readBytes())
            put("app/src/main/assets/game/project.cfg", File(projectDir, "project.cfg").takeIf { it.exists() }?.readBytes() ?: ByteArray(0))
            put("EXPORT_README.md", ("# ${manifest.name}\n\nExported by HIND ENGINE ${PackageFormat.ENGINE_VERSION}.\n\n" +
                "Build the APK:\n\n    gradle wrapper --gradle-version 8.7   # once\n    ./gradlew assembleRelease\n\n" +
                "(needs JDK 17, Android SDK 34, NDK and CMake 3.22.1) - or push this folder to GitHub: .github/workflows/android.yml builds an installable APK.\n\n" +
                "Package: $pkg  |  Version: $versionName ($versionCode)  |  Start scene: ${manifest.startScene}\n").toByteArray())
        }
        if (problems.isNotEmpty()) { out.delete(); return Result(false, 0, problems, notes) }
        notes.add("package $pkg, version $versionName ($versionCode), ${manifest.scenes.size} scene(s), ${manifest.assets.size} asset(s)")
        return Result(true, count, problems, notes)
    }

    private fun ProjectStore_assets(dir: File) = File(dir, "assets")
}
