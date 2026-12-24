package com.hindstudio.hindengine.importer

import com.hindstudio.hindengine.ProjectStore
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ImportResult(val ok: Boolean, val files: Int, val bytes: Long, val problems: List<String>)

/** Writes an [ImportPlan] into a HIND project folder (scenes/, assets/, project.cfg, hind.manifest.json) and verifies what was written. */
object ProjectImporter {
    fun apply(plan: ImportPlan, target: File): ImportResult {
        val problems = ArrayList<String>()
        if (!plan.canImport) return ImportResult(false, 0, 0, plan.fatal.map { it.message }.ifEmpty { listOf("nothing to import") })
        var count = 0
        var bytes = 0L
        try {
            val assetsDir = ProjectStore.assetsDir(target)
            val scenesDir = ProjectStore.scenesDir(target)
            for (f in plan.files) {
                if (!f.dest.startsWith("assets/")) continue
                val out = File(assetsDir, f.dest.removePrefix("assets/"))
                if (out.canonicalPath != File(assetsDir, out.name).canonicalPath) { problems.add("refused to write outside assets/: ${f.dest}"); continue }
                val data = f.data()
                out.writeBytes(data)
                count++; bytes += data.size
            }
            for (s in plan.scenes) {
                val name = GameJsonConverter.safeSceneName(s.name)
                val data = s.text.toByteArray(Charsets.UTF_8)
                File(scenesDir, "$name.hscene").writeBytes(data)
                count++; bytes += data.size
            }
            val start = GameJsonConverter.safeSceneName(plan.startScene.ifEmpty { plan.scenes[0].name })
            ProjectStore.setStartScene(target, start)
            ProjectStore.setLastScene(target, start)
            val s = plan.settings
            ProjectStore.cfgSet(target, "gameName", plan.name)
            ProjectStore.cfgSet(target, "package", s["package"] ?: defaultPackage(plan.name))
            ProjectStore.cfgSet(target, "versionName", s["versionName"] ?: "1.0")
            ProjectStore.cfgSet(target, "versionCode", s["versionCode"] ?: "1")
            ProjectStore.cfgSet(target, "orientation", s["orientation"] ?: "landscape")
            s["icon"]?.let { ProjectStore.cfgSet(target, "icon", it) }
            ProjectStore.cfgSet(target, "source", plan.kind.name)
            if (plan.description.isNotBlank()) ProjectStore.cfgSet(target, "description", plan.description.replace('\n', ' '))
            if (plan.author.isNotBlank()) ProjectStore.cfgSet(target, "author", plan.author)
            File(target, PackageFormat.MANIFEST).writeText(PackageWriter.buildManifest(target, source = plan.kind.name.lowercase()).toJson())
            // verify: scenes still scan, every referenced asset exists on disk
            for (f in scenesDir.listFiles()?.filter { it.extension == "hscene" } ?: emptyList()) {
                val info = SceneScan.scan(f.readText(), f.nameWithoutExtension)
                if (info.version == 0) problems.add("scene ${f.name} was written damaged")
                for ((_, names) in info.assetRefs) for (n in names) if (!File(assetsDir, n).exists()) problems.add("scene ${f.nameWithoutExtension} references missing asset '$n'")
            }
        } catch (e: Exception) {
            problems.add("${e.javaClass.simpleName}: ${e.message}")
            return ImportResult(false, count, bytes, problems)
        }
        return ImportResult(problems.none { it.contains("damaged") }, count, bytes, problems)
    }

    fun defaultPackage(name: String): String {
        val slug = name.lowercase().filter { it in 'a'..'z' || it in '0'..'9' }.ifEmpty { "game" }.let { if (it[0].isDigit()) "g$it" else it }
        return "com.hind.game.$slug"
    }
}

object PackageWriter {
    /** Builds the manifest from what is actually in the project folder (so it always matches the files). */
    fun buildManifest(dir: File, source: String = "hind"): Manifest {
        val scenesDir = ProjectStore.scenesDir(dir)
        val assetsDir = ProjectStore.assetsDir(dir)
        val comps = LinkedHashSet<String>(); val features = LinkedHashSet<String>()
        var minVer = "0.3.0"
        val scenes = ArrayList<SceneEntry>()
        var cam2d = false
        fun addComps(m: Map<String, Int>) { for (c in m.keys) { if (!Schema.isKnownComponent(c)) continue; comps.add(c); PackageFormat.FEATURE_OF_COMPONENT[c]?.let { features.add(it) }
            val since = PackageFormat.COMPONENT_SINCE[c]; if (since != null && PackageFormat.compareVersions(since, minVer) > 0) minVer = since } }
        for (f in (scenesDir.listFiles() ?: emptyArray()).filter { it.extension == "hscene" }.sortedBy { it.name }) {
            val info = SceneScan.scan(f.readText(), f.nameWithoutExtension)
            scenes.add(SceneEntry(f.nameWithoutExtension, "scenes/${f.name}", info.objectCount)); addComps(info.componentCounts); if (info.camera2D) cam2d = true
        }
        val assets = ArrayList<AssetEntry>()
        for (f in (assetsDir.listFiles() ?: emptyArray()).filter { it.isFile }.sortedBy { it.name }) {
            val role = AssetKind.classify(f.name).first
            assets.add(AssetEntry("assets/${f.name}", role, f.length(), PackageFormat.sha256(f)))
            if (role == "prefab") addComps(SceneScan.scan(f.readText().replace("HIND_PREFAB", "HIND_SCENE"), f.name).componentCounts)
            if (role == "script") features.add("scripting")
        }
        if (cam2d) features.add("2d")
        val settings = LinkedHashMap<String, String>()
        settings["orientation"] = ProjectStore.cfgGet(dir, "orientation") ?: "landscape"
        settings["package"] = ProjectStore.cfgGet(dir, "package") ?: ProjectImporter.defaultPackage(ProjectStore.cfgGet(dir, "gameName") ?: dir.name)
        settings["appName"] = ProjectStore.cfgGet(dir, "gameName") ?: dir.name
        settings["versionName"] = ProjectStore.cfgGet(dir, "versionName") ?: "1.0"
        settings["versionCode"] = ProjectStore.cfgGet(dir, "versionCode") ?: "1"
        settings["dimension"] = if (cam2d) "2D" else "3D"
        ProjectStore.cfgGet(dir, "icon")?.let { settings["icon"] = it }
        return Manifest(
            name = ProjectStore.cfgGet(dir, "gameName") ?: dir.name, description = ProjectStore.cfgGet(dir, "description") ?: "", author = ProjectStore.cfgGet(dir, "author") ?: "",
            startScene = ProjectStore.startScene(dir), scenes = scenes, assets = assets, components = comps.toList(), features = features.toList(),
            minEngineVersion = minVer, settings = settings, source = source)
    }

    /** Writes the HIND Project Package (a ZIP: manifest + scenes + assets + project.cfg). */
    fun export(dir: File, out: File): Manifest {
        val m = buildManifest(dir)
        ZipOutputStream(out.outputStream().buffered()).use { z ->
            fun put(name: String, data: ByteArray) { z.putNextEntry(ZipEntry(name).apply { time = 0 }); z.write(data); z.closeEntry() }
            put(PackageFormat.MANIFEST, m.toJson().toByteArray(Charsets.UTF_8))
            for (s in m.scenes) put(s.file, File(dir, s.file).readBytes())
            for (a in m.assets) put(a.path, File(dir, a.path).readBytes())
            File(dir, "project.cfg").takeIf { it.exists() }?.let { put("project.cfg", it.readBytes()) }
        }
        return m
    }
}

/** Human readable preview of an [ImportPlan] (shown before anything is written). */
object ImportReport {
    fun text(plan: ImportPlan, ar: Boolean): String {
        fun t(a: String, e: String) = if (ar) a else e
        val sb = StringBuilder()
        sb.append(t("النوع", "Type")).append(": ").append(plan.kind.label).append('\n')
        sb.append(t("الاسم", "Name")).append(": ").append(plan.name).append("  (").append(plan.settings["dimension"] ?: "3D").append(")\n")
        val objs = plan.sceneInfos.values.sumOf { it.objectCount }
        sb.append(t("المشاهد", "Scenes")).append(": ").append(plan.scenes.size).append(" • ").append(t("الكائنات", "objects")).append(": ").append(objs)
            .append(" • ").append(t("نقطة البداية", "start")).append(": ").append(plan.startScene).append('\n')
        val byRole = plan.files.filter { it.role != "scene" && it.role != "config" }.groupBy { it.role }.mapValues { it.value.size }
        if (byRole.isNotEmpty()) sb.append(t("الأصول", "Assets")).append(": ").append(byRole.entries.joinToString(", ") { "${it.value} ${it.key}" }).append('\n')
        if (plan.components.isNotEmpty()) sb.append(t("المكونات المطلوبة", "Components needed")).append(": ").append(plan.components.joinToString(", ")).append('\n')
        if (plan.features.isNotEmpty()) sb.append(t("الأنظمة", "Systems")).append(": ").append(plan.features.joinToString(", ")).append('\n')
        sb.append(t("أقل إصدار للمحرك", "Minimum engine")).append(": ").append(plan.minEngineVersion).append('\n')
        fun section(title: String, lines: List<String>) { if (lines.isNotEmpty()) { sb.append('\n').append(title).append('\n'); lines.take(40).forEach { sb.append("  ").append(it).append('\n') }; if (lines.size > 40) sb.append("  … +${lines.size - 40}\n") } }
        section(t("تحويلات وروابط تلقائية", "Converted / linked automatically"), plan.notes + plan.bindings)
        section(t("أخطاء", "Errors"), plan.issues.filter { it.level == Level.ERROR }.map { (if (it.where.isNotEmpty()) "[${it.where}] " else "") + it.message })
        section(t("تحذيرات", "Warnings"), plan.issues.filter { it.level == Level.WARNING }.map { (if (it.where.isNotEmpty()) "[${it.where}] " else "") + it.message })
        section(t("لا يمكن تحويله", "Can't be converted"), plan.unsupported.distinct())
        section(t("ملاحظات", "Info"), plan.issues.filter { it.level == Level.INFO }.map { (if (it.where.isNotEmpty()) "[${it.where}] " else "") + it.message })
        sb.append('\n').append(if (!plan.canImport) t("لا يمكن الاستيراد: ", "Can't be imported: ") + (plan.fatal.firstOrNull()?.message ?: t("لا توجد مشاهد", "no scenes"))
            else if (plan.count(Level.ERROR) > 0) t("يمكن الاستيراد، لكن بعض الأجزاء لن تعمل (${plan.count(Level.ERROR)} خطأ)", "Can be imported, but ${plan.count(Level.ERROR)} problem(s) will stop parts from working")
            else t("جاهز للاستيراد", "Ready to import"))
        return sb.toString()
    }
}
