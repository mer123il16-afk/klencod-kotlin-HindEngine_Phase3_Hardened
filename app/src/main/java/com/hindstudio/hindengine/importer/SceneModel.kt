package com.hindstudio.hindengine.importer

/** A scene described in memory; SceneWriter turns it into the engine's HIND_SCENE v2 text. Property values are already encoded. */
class CompSpec(val type: String, val props: LinkedHashMap<String, String> = LinkedHashMap())

class ObjSpec(
    var name: String,
    var parent: Int = 0,                      // 1-based index of the parent object, 0 = root
    var active: Boolean = true,
    var tag: String = "Untagged",
    var pos: DoubleArray = doubleArrayOf(0.0, 0.0, 0.0),
    var rot: DoubleArray = doubleArrayOf(0.0, 0.0, 0.0),
    var scl: DoubleArray = doubleArrayOf(1.0, 1.0, 1.0),
    val comps: MutableList<CompSpec> = ArrayList()
) {
    fun comp(type: String): CompSpec? = comps.firstOrNull { it.type == type }
    fun add(type: String, vararg kv: Pair<String, String>): CompSpec {
        comps.removeAll { it.type == type }
        val c = CompSpec(type, LinkedHashMap(kv.toMap()))
        comps.add(c)
        return c
    }
}

class SceneSpec(val name: String, val env: LinkedHashMap<String, String> = LinkedHashMap(), val objs: MutableList<ObjSpec> = ArrayList(),
                var cam: DoubleArray = doubleArrayOf(35.0, 25.0, 12.0, 0.0, 0.5, 0.0)) {
    fun add(o: ObjSpec): Int { objs.add(o); return objs.size }
}

object SceneWriter {
    private fun n(d: Double): String { val s = String.format(java.util.Locale.US, "%.7g", d); return if (s.contains('e')) s else s.trimEnd('0').trimEnd('.').ifEmpty { "0" } }
    private fun v3(a: DoubleArray) = "${n(a[0])},${n(a[1])},${n(a[2])}"

    fun write(s: SceneSpec): String {
        val sb = StringBuilder("HIND_SCENE\t2\n")
        sb.append("CAM\t").append(s.cam.joinToString("\t") { n(it) }).append('\n')
        if (s.env.isNotEmpty()) sb.append("ENV").append(s.env.entries.joinToString("") { "\t${it.key}=${it.value}" }).append('\n')
        s.objs.forEachIndexed { i, o ->
            val id = i + 1
            sb.append("G\t$id\t${o.parent}\t${if (o.active) 1 else 0}\t${v3(o.pos)}\t${v3(o.rot)}\t${v3(o.scl)}\t${Schema.esc(o.name)}\t${Schema.esc(o.tag)}\n")
            for (c in o.comps) sb.append("C\t$id\t${c.type}").append(c.props.entries.joinToString("") { "\t${it.key}=${it.value}" }).append('\n')
        }
        return sb.toString()
    }

    /** A prefab is the same data with the HIND_PREFAB header; object 1 is the root. */
    fun writePrefab(s: SceneSpec): String = write(s).replaceFirst("HIND_SCENE\t2", "HIND_PREFAB\t1").lines().filterNot { it.startsWith("CAM\t") || it.startsWith("ENV\t") }.joinToString("\n")
}

/** Read-only facts about a scene file, extracted without the native engine. */
class SceneInfo(
    val version: Int,
    val objectCount: Int,
    val componentCounts: Map<String, Int>,
    val objectNames: List<String>,
    val assetRefs: Map<String, MutableSet<String>>,    // kind (model/sprite/audio/script) -> referenced names
    val navTargets: Set<String>,
    val issues: List<Issue>,
    val hasPlayerStart: Boolean,
    val camera2D: Boolean
)

enum class Level { INFO, WARNING, ERROR }
class Issue(val level: Level, val code: String, val message: String, val where: String = "", val fatal: Boolean = false)

object SceneScan {
    fun scan(text: String, sceneName: String): SceneInfo {
        val issues = ArrayList<Issue>()
        val first = text.lineSequence().firstOrNull() ?: ""
        if (!first.startsWith("HIND_SCENE")) return SceneInfo(0, 0, emptyMap(), emptyList(), emptyMap(), emptySet(),
            listOf(Issue(Level.ERROR, "scene.header", "not a HIND scene file (missing HIND_SCENE header)", sceneName)), false, false)
        val version = first.split('\t').getOrNull(1)?.toIntOrNull() ?: 1
        if (version > 2) issues.add(Issue(Level.ERROR, "scene.version", "scene format version $version is newer than this engine understands (2)", sceneName))
        val counts = LinkedHashMap<String, Int>()
        val refs = linkedMapOf<String, MutableSet<String>>("model" to LinkedHashSet(), "sprite" to LinkedHashSet(), "audio" to LinkedHashSet(), "script" to LinkedHashSet())
        val nav = LinkedHashSet<String>()
        val names = ArrayList<String>()
        val ids = HashSet<Int>()
        val parent = HashMap<Int, Int>()
        var player = false
        var cam2d = false
        var objs = 0
        for (line in text.lineSequence().drop(1)) {
            val f = line.split('\t')
            when (f[0]) {
                "G" -> if (f.size >= 8) {
                    objs++
                    val id = f[1].toIntOrNull() ?: -1
                    if (!ids.add(id)) issues.add(Issue(Level.WARNING, "scene.dupId", "duplicate object id $id (will be renumbered)", sceneName))
                    parent[id] = f[2].toIntOrNull() ?: 0
                    names.add(Schema.unesc(f[7]))
                }
                "O" -> { objs++; if (f.size > 17) names.add(f[17]); if (f.size > 18 && f[18].isNotEmpty()) refs["model"]!!.add(f[18]) }
                "ENV" -> for (kv in f.drop(1)) if (kv.startsWith("camera2D=")) cam2d = kv.endsWith("=1")
                "C" -> if (f.size >= 3) {
                    val type = f[2]
                    counts[type] = (counts[type] ?: 0) + 1
                    if (!Schema.isKnownComponent(type)) issues.add(Issue(Level.ERROR, "scene.component", "component '$type' is not known to this engine (needs a newer HIND ENGINE?)", sceneName))
                    if (type == "PlayerController") player = true
                    val props = f.drop(3).mapNotNull { val e = it.indexOf('='); if (e > 0) it.substring(0, e) to it.substring(e + 1) else null }.toMap()
                    for (k in props.keys) if (Schema.isKnownComponent(type) && k !in Schema.hidden && Schema.prop(type, k) == null)
                        issues.add(Issue(Level.WARNING, "scene.property", "$type has no property '$k' (ignored)", sceneName))
                    fun ref(kind: String, key: String) { props[key]?.let { v -> Schema.unesc(v).takeIf { it.isNotBlank() }?.let { refs[kind]!!.add(it) } } }
                    when (type) {
                        "ModelRenderer" -> ref("model", "asset"); "SpriteRenderer" -> ref("sprite", "image")
                        "AudioSource" -> ref("audio", "clip"); "Script" -> ref("script", "file")
                        "NavAgent" -> props["target"]?.let { nav.add(Schema.unesc(it)) }
                    }
                }
            }
        }
        for ((id, p) in parent) {
            if (p != 0 && p !in ids) issues.add(Issue(Level.WARNING, "scene.parent", "object $id has an unknown parent $p (moved to the root)", sceneName))
            var cur = p; var steps = 0
            while (cur != 0 && steps++ <= parent.size) { if (cur == id) { issues.add(Issue(Level.WARNING, "scene.cycle", "object $id is part of a parent cycle (cycle is broken on load)", sceneName)); break }; cur = parent[cur] ?: 0 }
        }
        return SceneInfo(version, objs, counts, names, refs, nav, issues, player, cam2d)
    }
}
