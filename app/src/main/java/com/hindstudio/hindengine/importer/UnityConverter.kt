package com.hindstudio.hindengine.importer

/**
 * Unity text scenes (.unity, YAML) -> HIND scenes. Converts: GameObject hierarchy, transforms (left- to right-handed), built-in primitives,
 * GLB/glTF/OBJ meshes (by GUID), colour/metallic/smoothness of materials, lights, Rigidbody/Rigidbody2D, box colliders (other colliders become
 * fitted boxes), AudioSource, 2D SpriteRenderer + orthographic camera. NOT converted: C# scripts (MonoBehaviour), Animator/Animation, UI (Canvas),
 * particle systems, terrains, shaders, nested prefab instances, FBX models, binary-serialised scenes.
 */
object UnityConverter {
    private class Doc(val cls: Int, val id: String, val body: String)
    private val HEADER = Regex("""^--- !u!(\d+) &(-?\d+)""")
    private val CLASS_NAMES = mapOf(95 to "Animator", 111 to "Animation", 198 to "ParticleSystem", 218 to "Terrain", 223 to "Canvas", 225 to "CanvasGroup", 222 to "CanvasRenderer",
        120 to "LineRenderer", 96 to "TrailRenderer", 137 to "SkinnedMeshRenderer", 114 to "MonoBehaviour", 205 to "LODGroup", 120 to "LineRenderer", 1001 to "PrefabInstance")
    private val PRIMITIVES = mapOf("10202" to "Cube", "10206" to "Cylinder", "10207" to "Sphere", "10208" to "Cylinder", "10209" to "Plane", "10210" to "Plane")

    private fun field(b: String, k: String): String? = Regex("""(?m)^\s*(?:- )?$k:\s*(.*)$""").find(b)?.groupValues?.get(1)?.trim()
    private fun num(b: String, k: String): Double? = field(b, k)?.toDoubleOrNull()
    private fun vec(b: String, k: String): DoubleArray? {
        val s = field(b, k) ?: return null
        val m = Regex("""(-?\d+(?:\.\d+)?(?:[eE][-+]?\d+)?)""")
        val parts = Regex("""[xyzwrgba]:\s*(-?[\d.eE+-]+)""").findAll(s).map { it.groupValues[1].toDoubleOrNull() ?: 0.0 }.toList()
        return if (parts.isNotEmpty()) parts.toDoubleArray() else m.findAll(s).map { it.value.toDouble() }.toList().toDoubleArray().takeIf { it.isNotEmpty() }
    }
    private fun guid(b: String, k: String): String? = field(b, k)?.let { Regex("""guid:\s*([0-9a-f]{32})""").find(it)?.groupValues?.get(1) }
    private fun fileId(b: String, k: String): String? = field(b, k)?.let { Regex("""fileID:\s*(-?\d+)""").find(it)?.groupValues?.get(1) }
    private fun fmt(d: Double) = String.format(java.util.Locale.US, "%.6g", d).let { if (it.contains('e')) it else it.trimEnd('0').trimEnd('.').ifEmpty { "0" } }

    fun convert(zip: ZipSource, assets: AssetIndex, plan: ImportPlan) {
        val guidPath = HashMap<String, String>()
        for (e in zip.entries) if (e.name.endsWith(".meta") && e.size < 20000) Regex("""guid:\s*([0-9a-f]{32})""").find(zip.readText(e.name))?.let { guidPath[it.groupValues[1]] = e.name.removeSuffix(".meta") }
        if (guidPath.isEmpty()) plan.issue(Level.WARNING, "unity.noMeta", "no .meta files found: assets referenced by GUID can't be linked (export the project with its .meta files)")
        val scenePaths = zip.entries.map { it.name }.filter { it.endsWith(".unity") && it.startsWith("Assets/") }.sorted()
        if (scenePaths.isEmpty()) { plan.issue(Level.ERROR, "unity.noScenes", "no .unity scenes found under Assets/ (binary-serialised scenes can't be read; set Asset Serialization to Force Text)", fatal = true); return }
        // build settings decide the start scene
        var ordered = scenePaths
        if (zip.has("ProjectSettings/EditorBuildSettings.asset")) {
            val bs = zip.readText("ProjectSettings/EditorBuildSettings.asset")
            val inBuild = Regex("""enabled:\s*1\s*\n\s*path:\s*(.+)""").findAll(bs).map { it.groupValues[1].trim() }.filter { it in scenePaths }.toList()
            if (inBuild.isNotEmpty()) ordered = inBuild + scenePaths.filter { it !in inBuild }
        }
        Regex("""productName:\s*(.+)""").find(if (zip.has("ProjectSettings/ProjectSettings.asset")) zip.readText("ProjectSettings/ProjectSettings.asset") else "")?.let { plan.name = it.groupValues[1].trim() }
        val matCache = HashMap<String, Triple<DoubleArray?, Double?, Double?>>()
        fun material(guid: String?): Triple<DoubleArray?, Double?, Double?> {
            if (guid == null) return Triple(null, null, null)
            return matCache.getOrPut(guid) {
                val p = guidPath[guid]
                if (p == null || !p.endsWith(".mat") || !zip.has(p)) Triple(null, null, null)
                else { val t = zip.readText(p)
                    val col = Regex("""- _(?:Base)?Color:\s*\{r:\s*([-\d.eE]+),\s*g:\s*([-\d.eE]+),\s*b:\s*([-\d.eE]+)""").find(t)?.let { doubleArrayOf(it.groupValues[1].toDouble(), it.groupValues[2].toDouble(), it.groupValues[3].toDouble()) }
                    val met = Regex("""- _Metallic:\s*([-\d.eE]+)""").find(t)?.groupValues?.get(1)?.toDoubleOrNull()
                    val sm = Regex("""- _(?:Glossiness|Smoothness):\s*([-\d.eE]+)""").find(t)?.groupValues?.get(1)?.toDoubleOrNull()
                    Triple(col, met, sm?.let { 1.0 - it }) }
            }
        }
        for (path in ordered) {
            val name = GameJsonConverter.safeSceneName(path.removePrefix("Assets/").removeSuffix(".unity").replace('/', '_'))
            var unique = name; var k = 2
            while (plan.scenes.any { it.name == unique }) unique = name + "_" + k++
            plan.scenes.add(PlannedScene(unique, SceneWriter.write(convertScene(zip, zip.readText(path), path, unique, assets, plan, guidPath, ::material))))
            if (plan.startScene.isEmpty()) plan.startScene = unique
        }
    }

    private fun convertScene(zip: ZipSource, text: String, path: String, sceneName: String, assets: AssetIndex, plan: ImportPlan, guidPath: Map<String, String>,
                             material: (String?) -> Triple<DoubleArray?, Double?, Double?>): SceneSpec {
        val docs = LinkedHashMap<String, Doc>()
        var cur: StringBuilder? = null; var hdr: MatchResult? = null
        fun flush() { val h = hdr ?: return; docs[h.groupValues[2]] = Doc(h.groupValues[1].toInt(), h.groupValues[2], cur.toString()) }
        for (line in text.lineSequence()) { val m = HEADER.find(line); if (m != null) { flush(); hdr = m; cur = StringBuilder() } else cur?.append(line)?.append('\n') }
        flush()
        val spec = SceneSpec(sceneName)
        val transformOfGo = HashMap<String, Doc>()
        val goOfTransform = HashMap<String, String>()
        for (d in docs.values) if (d.cls == 4 || d.cls == 224) { val go = fileId(d.body, "m_GameObject"); if (go != null) { transformOfGo[go] = d; goOfTransform[d.id] = go } }
        val gos = docs.values.filter { it.cls == 1 }
        val prefabInstances = docs.values.count { it.cls == 1001 }
        if (prefabInstances > 0) plan.unsupported.add("$path: $prefabInstances prefab instance(s) are skipped (nested prefabs are not converted)")
        val indexOfGo = HashMap<String, Int>()
        val order = ArrayList<Doc>()
        // parents must exist before children: process roots first, then by father chain
        val pending = ArrayList(gos)
        var guard = 0
        while (pending.isNotEmpty() && guard++ < gos.size + 5) {
            val it = pending.iterator()
            while (it.hasNext()) {
                val g = it.next()
                val tr = transformOfGo[g.id]
                val father = tr?.let { fileId(it.body, "m_Father") } ?: "0"
                val fatherGo = if (father == "0") null else goOfTransform[father]
                if (fatherGo == null || indexOfGo.containsKey(fatherGo) || docs[fatherGo] == null) { indexOfGo[g.id] = order.size + 1; order.add(g); it.remove() }
            }
        }
        for (g in pending) { indexOfGo[g.id] = order.size + 1; order.add(g) }
        var camera2d = false
        for (g in order) {
            val os = ObjSpec(field(g.body, "m_Name") ?: "GameObject")
            os.active = field(g.body, "m_IsActive") != "0"
            field(g.body, "m_TagString")?.let { if (it != "Untagged") os.tag = it }
            val tr = transformOfGo[g.id]
            var rotM: M3 = RotMath.ident()
            if (tr != null) {
                val fatherT = fileId(tr.body, "m_Father") ?: "0"
                goOfTransform[fatherT]?.let { os.parent = indexOfGo[it] ?: 0 }
                vec(tr.body, "m_LocalPosition")?.takeIf { it.size >= 3 }?.let { os.pos = doubleArrayOf(it[0], it[1], -it[2]) }
                vec(tr.body, "m_LocalScale")?.takeIf { it.size >= 3 }?.let { os.scl = doubleArrayOf(it[0], it[1], it[2]) }
                vec(tr.body, "m_LocalRotation")?.takeIf { it.size >= 4 }?.let { q -> rotM = RotMath.unityRotation(q[0], q[1], q[2], q[3]); os.rot = RotMath.toEuler(rotM) }
            }
            val compIds = Regex("""component:\s*\{fileID:\s*(-?\d+)\}""").findAll(g.body).map { it.groupValues[1] }.toList()
            var meshGuid: String? = null; var meshFile: String? = null; var matGuid: String? = null; var hasMeshFilter = false
            for (cid in compIds) {
                val c = docs[cid] ?: continue
                val b = c.body
                when (c.cls) {
                    33 -> { hasMeshFilter = true; meshFile = fileId(b, "m_Mesh"); meshGuid = guid(b, "m_Mesh") }
                    23 -> matGuid = Regex("""m_Materials:\s*\n\s*- \{[^}]*guid:\s*([0-9a-f]{32})""").find(b)?.groupValues?.get(1)
                    108 -> {
                        val type = num(b, "m_Type")?.toInt() ?: 2
                        if (type == 3) plan.issue(Level.WARNING, "unity.light", "$path: area light on '${os.name}' skipped", path)
                        else {
                            val kind = when (type) { 0 -> 1; 1 -> 2; else -> 0 }
                            val comp = os.add("Light", "kind" to kind.toString())
                            vec(b, "m_Color")?.takeIf { it.size >= 3 }?.let { comp.props["color"] = it.take(3).joinToString(",") { v -> fmt(v.coerceIn(0.0, 1.0)) } }
                            val inten = num(b, "m_Intensity") ?: 1.0
                            comp.props["intensity"] = fmt((if (kind == 2) inten else inten * 3).coerceIn(0.0, 100.0))
                            num(b, "m_Range")?.let { comp.props["range"] = fmt(it.coerceIn(0.1, 500.0)) }
                            num(b, "m_SpotAngle")?.let { comp.props["angle"] = fmt((it / 2).coerceIn(1.0, 89.0)) }
                            val (eu, _) = RotMath.decompose(RotMath.mul(rotM, RotMath.LIGHT_FIX)); os.rot = eu
                            plan.features.add("lighting")
                        }
                    }
                    20 -> { if (num(b, "orthographic") == 1.0) { camera2d = true; spec.env["camera2D"] = "1"; spec.env["orthoSize"] = fmt((num(b, "orthographic size") ?: 5.0).coerceIn(0.5, 200.0)) }
                        else plan.notes.add("$path: camera '${os.name}' ignored (the play camera is first-person / PlayerController)") }
                    54 -> { val r = os.add("Rigidbody"); num(b, "m_Mass")?.let { r.props["mass"] = fmt(it.coerceIn(0.01, 1000.0)) }; num(b, "m_Drag")?.let { r.props["drag"] = fmt(it.coerceIn(0.0, 10.0)) }
                        if (num(b, "m_UseGravity") == 0.0) r.props["useGravity"] = "0"; if (num(b, "m_IsKinematic") == 1.0) r.props["isKinematic"] = "1"; plan.features.add("physics") }
                    50 -> { val r = os.add("Rigidbody"); num(b, "m_Mass")?.let { r.props["mass"] = fmt(it.coerceIn(0.01, 1000.0)) }
                        val bt = num(b, "m_BodyType")?.toInt() ?: 0; if (bt != 0) r.props["isKinematic"] = "1"; val gs = num(b, "m_GravityScale") ?: 1.0; if (gs == 0.0) r.props["useGravity"] = "0"; plan.features.add("physics") }
                    65 -> { val bc = os.add("BoxCollider"); val sz = vec(b, "m_Size"); val ce = vec(b, "m_Center")
                        if (sz != null && sz.size >= 3) { bc.props["autoFit"] = "0"; bc.props["size"] = sz.take(3).joinToString(",") { fmt(it) }; bc.props["center"] = (ce ?: doubleArrayOf(0.0, 0.0, 0.0)).let { "${fmt(it[0])},${fmt(it[1])},${fmt(-it[2])}" } } }
                    61 -> { val bc = os.add("BoxCollider"); val sz = vec(b, "m_Size"); val of = vec(b, "m_Offset")
                        if (sz != null && sz.size >= 2) { bc.props["autoFit"] = "0"; bc.props["size"] = "${fmt(sz[0])},${fmt(sz[1])},0.2"; bc.props["center"] = "${fmt(of?.getOrNull(0) ?: 0.0)},${fmt(of?.getOrNull(1) ?: 0.0)},0" } }
                    135, 136, 64, 70, 68 -> { os.add("BoxCollider"); plan.issue(Level.INFO, "unity.collider", "$path: ${CLASS_NAMES[c.cls] ?: "collider"} on '${os.name}' approximated by a box fitted to the mesh", path) }
                    82 -> { val dest = guid(b, "m_audioClip")?.let { guidPath[it] }?.let { assets.resolve(it) }
                        if (dest != null) { val a = os.add("AudioSource", "clip" to Schema.esc(dest), "playOnStart" to (if (num(b, "m_PlayOnAwake") == 0.0) "0" else "1"))
                            if (num(b, "Loop") == 1.0) a.props["loop"] = "1"; num(b, "m_Volume")?.let { a.props["volume"] = fmt(it.coerceIn(0.0, 1.0)) }
                            if ((num(b, "panStereo") != null) && (num(b, "spatialBlend") ?: 0.0) < 0.5) a.props["spatial"] = "0"; plan.features.add("audio") }
                        else plan.issue(Level.WARNING, "asset.missing", "$path: AudioSource on '${os.name}' has a clip that is missing or in an unsupported format", path) }
                    212 -> { val img = guid(b, "m_Sprite")?.let { guidPath[it] }; val dest = img?.let { assets.resolve(it) }
                        if (dest != null) { val sp = os.add("SpriteRenderer", "image" to Schema.esc(dest))
                            val ppu = guid(b, "m_Sprite")?.let { guidPath[it] }?.let { p -> if (zip.has("$p.meta")) Regex("""spritePixelsToUnits:\s*([\d.]+)""").find(zip.readText("$p.meta"))?.groupValues?.get(1)?.toDoubleOrNull() else null }
                            sp.props["pixelsPerUnit"] = fmt((ppu ?: 100.0).coerceIn(1.0, 2000.0))
                            vec(b, "m_Color")?.takeIf { it.size >= 3 }?.let { sp.props["color"] = it.take(3).joinToString(",") { v -> fmt(v.coerceIn(0.0, 1.0)) } }
                            if (num(b, "m_FlipX") == 1.0) sp.props["flipX"] = "1"; if (num(b, "m_FlipY") == 1.0) sp.props["flipY"] = "1"
                            num(b, "m_SortingOrder")?.let { sp.props["sortOrder"] = fmt(it.coerceIn(-100.0, 100.0)) }; plan.features.add("2d"); os.pos = doubleArrayOf(os.pos[0], os.pos[1], 0.0) }
                        else plan.issue(Level.WARNING, "asset.missing", "$path: SpriteRenderer on '${os.name}' has a sprite that is missing or in an unsupported format", path) }
                    114 -> { val sg = guid(b, "m_Script"); val sp = sg?.let { guidPath[it] }
                        if (sp != null && sp.endsWith(".lua")) assets.resolve(sp)?.let { os.add("Script", "file" to Schema.esc(it)) }
                        else if (sp != null && sp.endsWith(".cs")) plan.unsupported.add("$path: C# script ${sp.substringAfterLast('/')} on '${os.name}' (C# can't run in HIND ENGINE; re-write it in Lua)")
                        else plan.unsupported.add("$path: MonoBehaviour on '${os.name}' (script not found: only built-in/third-party components)") }
                    4, 224, 1, 21, 28 -> {}
                    else -> CLASS_NAMES[c.cls]?.let { plan.unsupported.add("$path: ${it} on '${os.name}' is not converted") }
                }
            }
            if (hasMeshFilter) {
                val prim = if (meshGuid == "0000000000000000e000000000000000") PRIMITIVES[meshFile] else null
                val (col, met, rough) = material(matGuid)
                if (prim != null) {
                    val mr = os.add("MeshRenderer", "mesh" to listOf("Cube", "Sphere", "Plane", "Cylinder", "Cone").indexOf(prim).toString())
                    if (col != null) mr.props["color"] = col.joinToString(",") { fmt(it.coerceIn(0.0, 1.0)) }
                    if (met != null) mr.props["metallic"] = fmt(met.coerceIn(0.0, 1.0)); if (rough != null) mr.props["roughness"] = fmt(rough.coerceIn(0.0, 1.0))
                    if (prim == "Plane") os.scl = doubleArrayOf(os.scl[0] * 10, os.scl[1], os.scl[2] * 10)     // Unity's Plane is 10x10
                    if (prim == "Cylinder" && meshFile == "10206") os.scl = doubleArrayOf(os.scl[0], os.scl[1] * 2, os.scl[2])   // Unity cylinder height is 2
                } else {
                    val p = meshGuid?.let { guidPath[it] }
                    val dest = p?.let { assets.resolve(it) }
                    if (dest != null && AssetKind.ext(dest) in AssetKind.MODEL) { os.add("ModelRenderer", "asset" to Schema.esc(dest)); plan.features.add("models"); plan.notes.add("$path: model ${p.substringAfterLast('/')} on '${os.name}' - check its orientation (Unity -> HIND handedness)") }
                    else plan.issue(Level.ERROR, "asset.missing", "$path: mesh of '${os.name}' (${p ?: "built-in/unknown"}) is missing or in an unsupported format (FBX etc.)", path)
                }
            }
            spec.add(os)
        }
        if (camera2d) plan.features.add("2d")
        return spec
    }
}
