package com.hindstudio.hindengine.importer

enum class ProjectKind(val label: String) {
    HIND_PACKAGE("HIND Project Package"), HIND_PROJECT("HIND ENGINE project"), GAME_JSON("HIND game description (hind-game.json)"),
    UNITY("Unity project (converted)"), GODOT("Godot project (converted)"), UNREAL("Unreal Engine project (not convertible)"),
    WEB_GAME("HTML5 / JavaScript game (not runnable)"), GENERIC("Loose game files (auto-assembled)"), UNKNOWN("Unknown")
}

/** One file of the project that will be written. [data] is evaluated at import time (conversions are lazy). */
class PlanFile(val dest: String, val role: String, val origin: String, val action: String, val size: Long, val data: () -> ByteArray)

class PlannedScene(val name: String, var text: String)

class ImportPlan(var kind: ProjectKind, var name: String) {
    val files = ArrayList<PlanFile>()
    val scenes = ArrayList<PlannedScene>()
    var startScene = ""
    var description = ""
    var author = ""
    val settings = LinkedHashMap<String, String>()
    val issues = ArrayList<Issue>()
    val notes = ArrayList<String>()            // what was converted / generated
    val bindings = ArrayList<String>()         // automatic links (script -> object, asset renames, ...)
    val unsupported = ArrayList<String>()      // things that exist in the source but can't be converted
    var minEngineVersion = PackageFormat.COMPONENT_SINCE["MeshRenderer"]!!
    val components = LinkedHashSet<String>()
    val features = LinkedHashSet<String>()
    val sceneInfos = LinkedHashMap<String, SceneInfo>()
    val assetNames get() = files.filter { it.role != "scene" && it.role != "config" }.map { it.dest.substringAfterLast('/') }

    fun issue(level: Level, code: String, msg: String, where: String = "", fatal: Boolean = false) { issues.add(Issue(level, code, msg, where, fatal)) }
    val fatal: List<Issue> get() = issues.filter { it.fatal }
    val canImport: Boolean get() = fatal.isEmpty() && scenes.isNotEmpty()
    fun count(level: Level) = issues.count { it.level == level }
}

object AssetKind {
    val MODEL = setOf("glb", "gltf", "obj")
    val IMAGE = setOf("png", "jpg", "jpeg", "bmp", "tga", "gif")
    val AUDIO = setOf("wav", "ogg", "mp3", "flac", "m4a", "aac")
    private val BAD_MODEL = mapOf("fbx" to "FBX", "dae" to "Collada (DAE)", "blend" to "Blender", "3ds" to "3DS", "stl" to "STL", "ply" to "PLY", "max" to "3ds Max", "ma" to "Maya", "mb" to "Maya", "c4d" to "Cinema 4D", "usd" to "USD", "usdz" to "USDZ", "x" to "DirectX .x", "dxf" to "DXF")
    private val BAD_IMAGE = mapOf("webp" to "WebP", "psd" to "Photoshop PSD", "tif" to "TIFF", "tiff" to "TIFF", "svg" to "SVG", "dds" to "DDS", "exr" to "EXR", "hdr" to "HDR", "ktx" to "KTX", "ico" to "ICO", "ase" to "Aseprite", "aseprite" to "Aseprite", "kra" to "Krita", "xcf" to "GIMP XCF")
    private val BAD_SCRIPT = mapOf("cs" to "C# (Unity)", "gd" to "GDScript (Godot)", "js" to "JavaScript", "ts" to "TypeScript", "py" to "Python", "cpp" to "C++", "h" to "C/C++ header", "c" to "C", "java" to "Java", "kt" to "Kotlin", "swift" to "Swift", "rb" to "Ruby", "cs.meta" to "C#", "shader" to "Unity shader", "hlsl" to "HLSL", "glsl" to "GLSL", "gdshader" to "Godot shader", "uasset" to "Unreal asset", "umap" to "Unreal map", "uplugin" to "Unreal plugin")
    private val BAD_AUDIO = mapOf("mid" to "MIDI", "midi" to "MIDI", "wma" to "WMA", "aif" to "AIFF", "aiff" to "AIFF", "mod" to "tracker module", "xm" to "tracker module", "it" to "tracker module", "s3m" to "tracker module", "opus" to "Opus", "webm" to "WebM")

    fun ext(name: String) = name.substringAfterLast('.', "").lowercase()

    /** (role, unsupportedReason) - role is one of model/image/audio/script/scene/prefab/font/data/other. */
    fun classify(name: String): Pair<String, String?> {
        val e = ext(name)
        return when {
            e in MODEL -> "model" to null
            e in BAD_MODEL -> "model" to "${BAD_MODEL[e]} models can't be loaded (export the model as GLB/glTF/OBJ)"
            e in IMAGE -> "image" to null
            e in BAD_IMAGE -> "image" to "${BAD_IMAGE[e]} images can't be loaded (convert to PNG/JPG)"
            e in AUDIO -> "audio" to null
            e in BAD_AUDIO -> "audio" to "${BAD_AUDIO[e]} audio can't be played (convert to WAV/OGG/MP3)"
            e == "lua" -> "script" to null
            e in BAD_SCRIPT -> "script" to "${BAD_SCRIPT[e]} code can't run in HIND ENGINE (scripts must be Lua)"
            e == "hscene" -> "scene" to null
            e == "hprefab" -> "prefab" to null
            e == "ttf" || e == "otf" -> "font" to "fonts are kept but the engine has no text/UI rendering yet"
            e in setOf("json", "txt", "csv", "xml", "ini", "cfg", "yaml", "yml", "md") -> "data" to null
            else -> "other" to null
        }
    }

    fun safeName(raw: String): String {
        var n = raw.substringAfterLast('/').map { if (it.isLetterOrDigit() || it in " ._-()" ) it else '_' }.joinToString("").trim().trimStart('.')
        if (n.length > 80) { val e = n.substringAfterLast('.', ""); n = n.substringBeforeLast('.').take(70) + if (e.isNotEmpty()) ".$e" else "" }
        return n.ifEmpty { "file" }
    }
}

/** Flattens zip paths into the project's flat assets folder, resolving references written as paths / names. */
class AssetIndex {
    private val destByOrigin = LinkedHashMap<String, String>()     // original zip path -> asset name
    private val used = HashSet<String>()

    fun register(origin: String, preferred: String = AssetKind.safeName(origin)): String {
        destByOrigin[origin]?.let { return it }
        var name = preferred
        var k = 2
        while (!used.add(name.lowercase())) { name = preferred.substringBeforeLast('.') + "_$k" + (preferred.substringAfterLast('.', "").let { if (it.isEmpty()) "" else ".$it" }); k++ }
        destByOrigin[origin] = name
        return name
    }

    fun origins(): Set<String> = destByOrigin.keys
    fun nameOf(origin: String): String? = destByOrigin[origin]

    /** Finds the asset a reference points to: exact path, relative to [fromDir], res://-style, or by file name. */
    fun resolve(ref: String, fromDir: String = ""): String? {
        var r = ref.replace('\\', '/').removePrefix("res://").removePrefix("./").trim()
        if (r.isEmpty()) return null
        val cands = ArrayList<String>()
        cands.add(r)
        if (fromDir.isNotEmpty()) cands.add(normalizeJoin(fromDir, r))
        cands.add("assets/$r"); cands.add("Assets/$r")
        for (c in cands) destByOrigin[c]?.let { return it }
        val lc = r.lowercase()
        destByOrigin.entries.firstOrNull { it.key.lowercase() == lc || it.key.lowercase().endsWith("/$lc") }?.let { return it.value }
        val base = r.substringAfterLast('/').lowercase()
        val byBase = destByOrigin.entries.filter { it.key.substringAfterLast('/').lowercase() == base }
        return if (byBase.size == 1) byBase[0].value else null       // ambiguous names are not guessed
    }

    private fun normalizeJoin(dir: String, rel: String): String {
        val out = ArrayList<String>()
        for (p in (dir + "/" + rel).split('/')) { if (p == "." || p.isEmpty()) continue; if (p == "..") { if (out.isNotEmpty()) out.removeAt(out.size - 1) } else out.add(p) }
        return out.joinToString("/")
    }
}
