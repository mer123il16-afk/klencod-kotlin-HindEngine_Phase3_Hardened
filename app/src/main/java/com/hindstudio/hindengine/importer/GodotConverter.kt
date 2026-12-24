package com.hindstudio.hindengine.importer

/**
 * Godot 4 text scenes (.tscn) -> HIND scenes. Converts: node hierarchy and transforms, primitive meshes, GLB/glTF/OBJ meshes, simple
 * materials, lights, rigid/static bodies with box/sphere shapes, 3D audio, Sprite2D/Camera2D. NOT converted: GDScript, shaders, animations,
 * Control/UI nodes, TileMaps, navigation, particles, instanced sub-scenes, binary .scn files.
 */
object GodotConverter {
    private class Node(val name: String, val type: String, val parent: String?, val props: MutableMap<String, String> = LinkedHashMap(), var instance: Boolean = false, val instanceRef: String? = null)
    private class Sub(val type: String, val props: MutableMap<String, String> = LinkedHashMap())

    private val SECTION = Regex("""^\[(\w+)\s*(.*)\]\s*$""")
    private val ATTR = Regex("""(\w+)=("([^"]*)"|[^\s\]]+)""")

    private fun nums(v: String?): List<Double> = if (v == null) emptyList() else Regex("""-?\d+(?:\.\d+)?(?:[eE][-+]?\d+)?""").findAll(v.substringAfter('(')).map { it.value.toDouble() }.toList()
    private fun extId(v: String?): String? = v?.let { Regex("""(?:Ext|Sub)Resource\(\s*"?([^")]+)"?\s*\)""").find(it)?.groupValues?.get(1) }
    private fun str(v: String?): String? = v?.trim()?.removeSurrounding("\"")

    fun convert(zip: ZipSource, assets: AssetIndex, plan: ImportPlan) {
        val proj = if (zip.has("project.godot")) zip.readText("project.godot") else ""
        Regex("""config/name="([^"]*)"""").find(proj)?.let { plan.name = it.groupValues[1] }
        val mainScene = Regex("""run/main_scene="res://([^"]*)"""").find(proj)?.groupValues?.get(1)
        val viewH = Regex("""viewport_height=(\d+)""").find(proj)?.groupValues?.get(1)?.toDoubleOrNull() ?: 648.0
        var first: String? = null
        for (path in zip.entries.map { it.name }.filter { it.endsWith(".tscn") }.sorted()) {
            val name = GameJsonConverter.safeSceneName(path.removeSuffix(".tscn").substringAfterLast('/'))
            var unique = name; var k = 2
            while (plan.scenes.any { it.name == unique }) unique = name + "_" + k++
            val spec = convertScene(zip.readText(path), path, assets, plan, unique, viewH)
            plan.scenes.add(PlannedScene(unique, SceneWriter.write(spec)))
            if (path == mainScene) plan.startScene = unique
            if (first == null) first = unique
        }
        zip.entries.filter { it.name.endsWith(".scn") || it.name.endsWith(".res") }.forEach { plan.unsupported.add("${it.name}: binary Godot resource (export scenes as text .tscn)") }
        if (plan.startScene.isEmpty()) plan.startScene = first ?: ""
        if (plan.scenes.isEmpty()) plan.issue(Level.ERROR, "godot.noScenes", "no .tscn text scenes found (binary .scn files can't be read)", fatal = true)
    }

    private fun convertScene(text: String, path: String, assets: AssetIndex, plan: ImportPlan, sceneName: String, viewH: Double): SceneSpec {
        val ext = HashMap<String, Pair<String, String>>()          // id -> (type, path)
        val subs = HashMap<String, Sub>()
        val nodes = ArrayList<Node>()
        var cur: Any? = null
        for (raw in text.lineSequence()) {
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith(";")) continue
            val m = SECTION.find(line)
            if (m != null && !line.contains(" = ")) {
                val attrs = ATTR.findAll(m.groupValues[2]).associate { it.groupValues[1] to (it.groups[3]?.value ?: it.groupValues[2]) }
                when (m.groupValues[1]) {
                    "ext_resource" -> { ext[attrs["id"] ?: ""] = (attrs["type"] ?: "") to (attrs["path"] ?: ""); cur = null }
                    "sub_resource" -> { val s = Sub(attrs["type"] ?: ""); subs[attrs["id"] ?: ""] = s; cur = s }
                    "node" -> { val n = Node(attrs["name"] ?: "Node", attrs["type"] ?: "", attrs["parent"], instance = line.contains("instance="), instanceRef = extId(attrs["instance"])); nodes.add(n); cur = n }
                    else -> cur = null
                }
            } else {
                val eq = line.indexOf(" = ")
                if (eq > 0) { val k = line.substring(0, eq).trim(); val v = line.substring(eq + 3).trim()
                    when (val c = cur) { is Node -> c.props[k] = v; is Sub -> c.props[k] = v } }
            }
        }
        val spec = SceneSpec(sceneName)
        val index = HashMap<String, Int>()                          // node path -> object index
        val uiAbs = HashMap<String, DoubleArray>()                    // node path -> absolute pixel position of Control nodes
        val where = path
        var is2D = false

        fun mesh(n: Node): Triple<String?, DoubleArray, String?> {   // (primitive, scale, modelAsset)
            val mid = extId(n.props["mesh"])
            if (mid != null) {
                val sub = subs[mid]
                val e = ext[mid]
                if (e != null) { val dest = assets.resolve(e.second); if (dest != null && AssetKind.ext(dest) in AssetKind.MODEL) return Triple(null, doubleArrayOf(1.0, 1.0, 1.0), dest)
                    plan.issue(Level.ERROR, "asset.missing", "$where: mesh '${e.second}' is not available (unsupported or missing)", where); return Triple("Cube", doubleArrayOf(1.0, 1.0, 1.0), null) }
                if (sub != null) {
                    val p = sub.props
                    fun v3(k: String, d: DoubleArray) = nums(p[k]).let { if (it.size >= 3) doubleArrayOf(it[0], it[1], it[2]) else d }
                    return when (sub.type) {
                        "BoxMesh" -> Triple("Cube", v3("size", doubleArrayOf(1.0, 1.0, 1.0)), null)
                        "SphereMesh" -> { val r = nums(p["radius"]).firstOrNull() ?: 0.5; val h = nums(p["height"]).firstOrNull() ?: 1.0; Triple("Sphere", doubleArrayOf(r * 2, h, r * 2), null) }
                        "CylinderMesh" -> { val tr = nums(p["top_radius"]).firstOrNull() ?: 0.5; val br = nums(p["bottom_radius"]).firstOrNull() ?: 0.5; val h = nums(p["height"]).firstOrNull() ?: 2.0
                            Triple(if (tr < br * 0.2) "Cone" else "Cylinder", doubleArrayOf(maxOf(tr, br) * 2, h, maxOf(tr, br) * 2), null) }
                        "CapsuleMesh" -> { val r = nums(p["radius"]).firstOrNull() ?: 0.5; val h = nums(p["height"]).firstOrNull() ?: 2.0; plan.issue(Level.INFO, "godot.approx", "$where: CapsuleMesh approximated by a cylinder", where); Triple("Cylinder", doubleArrayOf(r * 2, h, r * 2), null) }
                        "PlaneMesh", "QuadMesh" -> { val s = nums(p["size"]).let { if (it.size >= 2) it else listOf(2.0, 2.0) }; Triple("Plane", doubleArrayOf(s[0], 1.0, s[1]), null) }
                        else -> { plan.issue(Level.WARNING, "godot.mesh", "$where: mesh type ${sub.type} is not supported (shown as a cube)", where); Triple("Cube", doubleArrayOf(1.0, 1.0, 1.0), null) }
                    }
                }
            }
            return Triple("Cube", doubleArrayOf(1.0, 1.0, 1.0), null)
        }
        fun material(n: Node): Triple<List<Double>?, Double?, Double?> {
            val mid = extId(n.props["material_override"]) ?: extId(n.props["surface_material_override/0"]) ?: extId(subs[extId(n.props["mesh"]) ?: ""]?.props?.get("material"))
            val sm = subs[mid ?: ""] ?: return Triple(null, null, null)
            val col = nums(sm.props["albedo_color"]).takeIf { it.size >= 3 }
            return Triple(col, nums(sm.props["metallic"]).firstOrNull(), nums(sm.props["roughness"]).firstOrNull())
        }

        for (n in nodes) {
            val parentPath = n.parent
            val path0 = if (parentPath == null) "." else if (parentPath == ".") n.name else "$parentPath/${n.name}"
            val parentIdx = if (parentPath == null) 0 else if (parentPath == ".") (index["."] ?: 0) else (index[parentPath] ?: 0)
            val key = if (parentPath == null) "." else path0
            val instModel = n.instanceRef?.let { ext[it] }?.let { assets.resolve(it.second) }?.takeIf { AssetKind.ext(it) in AssetKind.MODEL }
            if (n.instance && instModel == null) plan.unsupported.add("$where: node '${n.name}' is an instanced sub-scene (not supported)")
            when (n.type) {
                "CollisionShape3D", "CollisionShape2D" -> {
                    val po = spec.objs.getOrNull(parentIdx - 1)
                    val sub = subs[extId(n.props["shape"]) ?: ""]
                    if (po != null && sub != null) {
                        val size = when (sub.type) {
                            "BoxShape3D" -> nums(sub.props["size"]).let { if (it.size >= 3) it else listOf(1.0, 1.0, 1.0) }
                            "SphereShape3D" -> nums(sub.props["radius"]).firstOrNull().let { val r = it ?: 0.5; plan.issue(Level.INFO, "godot.approx", "$where: SphereShape3D approximated by a box", where); listOf(r * 2, r * 2, r * 2) }
                            "CapsuleShape3D", "CylinderShape3D" -> { val r = nums(sub.props["radius"]).firstOrNull() ?: 0.5; val h = nums(sub.props["height"]).firstOrNull() ?: 2.0; plan.issue(Level.INFO, "godot.approx", "$where: ${sub.type} approximated by a box", where); listOf(r * 2, h, r * 2) }
                            "RectangleShape2D" -> nums(sub.props["size"]).let { if (it.size >= 2) listOf(it[0] / 100.0, it[1] / 100.0, 0.2) else listOf(1.0, 1.0, 0.2) }
                            else -> { plan.issue(Level.WARNING, "godot.shape", "$where: collision shape ${sub.type} is not supported (a box fitted to the mesh is used)", where); null }
                        }
                        val ctr = nums(n.props["position"]).let { if (it.size >= 3) it else if (it.size >= 2) listOf(it[0] / 100.0, -it[1] / 100.0, 0.0) else listOf(0.0, 0.0, 0.0) }
                        po.add("BoxCollider").also { c -> if (size != null) { c.props["autoFit"] = "0"; c.props["size"] = size.take(3).joinToString(",") { fmt(it) }; c.props["center"] = ctr.take(3).joinToString(",") { fmt(it) } } }
                    }
                    continue
                }
                "Camera3D", "WorldEnvironment", "Timer", "VBoxContainer", "HBoxContainer", "GridContainer", "MarginContainer", "CenterContainer", "ScrollContainer", "TextureRect", "ProgressBar", "LineEdit", "TextEdit", "CheckBox", "OptionButton", "TabContainer" -> {
                    if (n.type.endsWith("Container") || n.type in setOf("TextureRect", "ProgressBar", "LineEdit", "TextEdit", "CheckBox", "OptionButton")) plan.unsupported.add("$where: UI node '${n.name}' (${n.type}) is not converted (containers / textures / inputs: place Panel, Text and Button elements by hand)")
                    else if (n.type == "Camera3D") plan.notes.add("$where: Camera3D '${n.name}' ignored (the first-person play camera / PlayerController is used)")
                }
            }
            val os = ObjSpec(n.name)
            os.parent = parentIdx
            // transform
            val t = nums(n.props["transform"])
            val is2 = n.type in setOf("Node2D", "Sprite2D", "Camera2D", "AnimatedSprite2D", "StaticBody2D", "RigidBody2D", "CharacterBody2D", "Area2D", "CollisionShape2D")
            if (t.size >= 12) {
                val basis = arrayOf(doubleArrayOf(t[0], t[1], t[2]), doubleArrayOf(t[3], t[4], t[5]), doubleArrayOf(t[6], t[7], t[8]))
                val (eu, sc) = RotMath.decompose(basis)
                os.rot = eu; os.scl = sc; os.pos = doubleArrayOf(t[9], t[10], t[11])
            } else {
                nums(n.props["position"]).let { if (it.size >= 3) os.pos = doubleArrayOf(it[0], it[1], it[2]) else if (it.size >= 2 && is2) os.pos = doubleArrayOf(it[0] / 100.0, -it[1] / 100.0, 0.0) }
                nums(n.props["scale"]).let { if (it.size >= 3) os.scl = doubleArrayOf(it[0], it[1], it[2]) else if (it.size >= 2) os.scl = doubleArrayOf(it[0], it[1], 1.0) }
                nums(n.props["rotation"]).let { if (it.size >= 3) os.rot = doubleArrayOf(Math.toDegrees(it[0]), Math.toDegrees(it[1]), Math.toDegrees(it[2])) else if (it.size == 1 && is2) os.rot = doubleArrayOf(0.0, 0.0, -Math.toDegrees(it[0])) }
            }
            if (n.props["visible"]?.trim() == "false") os.active = false
            if (instModel != null) { os.add("ModelRenderer", "asset" to Schema.esc(instModel)); os.add("BoxCollider"); plan.features.add("models") }
            when (n.type) {
                "MeshInstance3D" -> {
                    val (prim, sc, model) = mesh(n)
                    val (col, met, rough) = material(n)
                    os.scl = doubleArrayOf(os.scl[0] * sc[0], os.scl[1] * sc[1], os.scl[2] * sc[2])
                    if (model != null) { os.add("ModelRenderer", "asset" to Schema.esc(model)); plan.features.add("models") }
                    else {
                        val c = os.add("MeshRenderer", "mesh" to listOf("Cube", "Sphere", "Plane", "Cylinder", "Cone").indexOf(prim).toString())
                        if (col != null) c.props["color"] = col.take(3).joinToString(",") { fmt(it.coerceIn(0.0, 1.0)) }
                        if (met != null) c.props["metallic"] = fmt(met.coerceIn(0.0, 1.0)); if (rough != null) c.props["roughness"] = fmt(rough.coerceIn(0.0, 1.0))
                    }
                }
                "OmniLight3D", "SpotLight3D", "DirectionalLight3D" -> {
                    val kind = when (n.type) { "OmniLight3D" -> 0; "SpotLight3D" -> 1; else -> 2 }
                    val c = os.add("Light", "kind" to kind.toString())
                    nums(n.props["light_color"]).takeIf { it.size >= 3 }?.let { c.props["color"] = it.take(3).joinToString(",") { v -> fmt(v.coerceIn(0.0, 1.0)) } }
                    val energy = nums(n.props["light_energy"]).firstOrNull() ?: 1.0
                    c.props["intensity"] = fmt((if (kind == 2) energy else energy * 3).coerceIn(0.0, 100.0))
                    nums(n.props[if (kind == 1) "spot_range" else "omni_range"]).firstOrNull()?.let { c.props["range"] = fmt(it.coerceIn(0.1, 500.0)) }
                    nums(n.props["spot_angle"]).firstOrNull()?.let { c.props["angle"] = fmt(it.coerceIn(1.0, 89.0)) }
                    val (eu, _) = RotMath.decompose(RotMath.mul(RotMath.fromEuler(os.rot[0], os.rot[1], os.rot[2]), RotMath.LIGHT_FIX)); os.rot = eu
                }
                "RigidBody3D", "RigidBody2D" -> {
                    val c = os.add("Rigidbody")
                    nums(n.props["mass"]).firstOrNull()?.let { c.props["mass"] = fmt(it.coerceIn(0.01, 1000.0)) }
                    nums(n.props["gravity_scale"]).firstOrNull()?.let { if (it == 0.0) c.props["useGravity"] = "0" }
                    if (n.props["freeze"]?.trim() == "true" || n.props["freeze_mode"] != null && n.props["freeze"]?.trim() == "true") c.props["isKinematic"] = "1"
                    plan.features.add("physics")
                    if (os.comp("BoxCollider") == null) os.add("BoxCollider")
                }
                "StaticBody3D", "CharacterBody3D", "Area3D", "StaticBody2D", "CharacterBody2D", "Area2D" -> {
                    os.add("BoxCollider")
                    if (n.type.startsWith("Character")) plan.issue(Level.WARNING, "godot.character", "$where: ${n.type} '${n.name}' becomes a static collider (its movement code is GDScript and can't be converted)", where)
                }
                "AudioStreamPlayer3D", "AudioStreamPlayer", "AudioStreamPlayer2D" -> {
                    val e = ext[extId(n.props["stream"]) ?: ""]
                    val dest = e?.let { assets.resolve(it.second) }
                    if (dest != null) {
                        val c = os.add("AudioSource", "clip" to Schema.esc(dest), "playOnStart" to (if (n.props["autoplay"]?.trim() == "true") "1" else "0"))
                        if (n.type == "AudioStreamPlayer") c.props["spatial"] = "0"
                        nums(n.props["volume_db"]).firstOrNull()?.let { db -> c.props["volume"] = fmt(Math.pow(10.0, db / 20.0).coerceIn(0.0, 1.0)) }
                        plan.features.add("audio")
                    } else plan.issue(Level.WARNING, "asset.missing", "$where: audio stream of '${n.name}' not found/unsupported", where)
                }
                "Sprite2D", "AnimatedSprite2D" -> {
                    is2D = true
                    val e = ext[extId(n.props["texture"]) ?: ""]
                    val dest = e?.let { assets.resolve(it.second) }
                    if (n.type == "AnimatedSprite2D") plan.unsupported.add("$where: AnimatedSprite2D '${n.name}' (frame animations are not supported)")
                    if (dest != null) { val c = os.add("SpriteRenderer", "image" to Schema.esc(dest), "pixelsPerUnit" to "100"); nums(n.props["modulate"]).takeIf { it.size >= 3 }?.let { c.props["color"] = it.take(3).joinToString(",") { v -> fmt(v.coerceIn(0.0, 1.0)) } } }
                    else plan.issue(Level.ERROR, "asset.missing", "$where: texture of '${n.name}' not found/unsupported", where)
                    os.pos = doubleArrayOf(os.pos[0], os.pos[1], 0.0)
                }
                "Camera2D" -> { is2D = true; spec.env["camera2D"] = "1"; spec.env["orthoSize"] = fmt((viewH / 200.0).coerceIn(0.5, 200.0)) }
                "Label", "Button", "LinkButton", "Panel", "PanelContainer", "ColorRect" -> {
                    // Control nodes: pixel positions of the project's viewport -> the engine's 720-unit-high screen
                    val f = 720.0 / viewH
                    val parentAbs = uiAbs[parentPath?.let { if (it == ".") "." else it } ?: ""] ?: doubleArrayOf(0.0, 0.0)
                    val pos = nums(n.props["position"]).let { if (it.size >= 2) it else listOf(nums(n.props["offset_left"]).firstOrNull() ?: 0.0, nums(n.props["offset_top"]).firstOrNull() ?: 0.0) }
                    val sz = nums(n.props["size"]).takeIf { it.size >= 2 } ?: nums(n.props["custom_minimum_size"]).takeIf { it.size >= 2 }
                        ?: run { val l = nums(n.props["offset_left"]).firstOrNull(); val r = nums(n.props["offset_right"]).firstOrNull(); val t = nums(n.props["offset_top"]).firstOrNull(); val b2 = nums(n.props["offset_bottom"]).firstOrNull()
                            if (l != null && r != null && t != null && b2 != null) listOf(r - l, b2 - t) else if (n.type == "Label") listOf(200.0, 40.0) else listOf(160.0, 50.0) }
                    val ax = parentAbs[0] + pos[0]; val ay = parentAbs[1] + pos[1]
                    uiAbs[key] = doubleArrayOf(ax, ay)
                    val kind = when (n.type) { "Label" -> 1; "Button", "LinkButton" -> 2; else -> 0 }
                    val c = os.add("UIElement", "kind" to kind.toString(), "anchor" to "0", "x" to fmt((ax * f).coerceIn(-4000.0, 4000.0)), "y" to fmt((ay * f).coerceIn(-4000.0, 4000.0)),
                        "w" to fmt((sz[0] * f).coerceIn(0.0, 4000.0)), "h" to fmt((sz[1] * f).coerceIn(0.0, 4000.0)))
                    str(n.props["text"])?.let { c.props["text"] = Schema.esc(it.replace("\\n", "\n")) }
                    if (kind == 1) { c.props["alpha"] = "0" ; val ha = nums(n.props["horizontal_alignment"]).firstOrNull()?.toInt(); c.props["align"] = (ha ?: 0).coerceIn(0, 2).toString() }
                    if (n.type == "ColorRect") nums(n.props["color"]).takeIf { it.size >= 3 }?.let { c.props["color"] = it.take(3).joinToString(",") { v -> fmt(v.coerceIn(0.0, 1.0)) }; c.props["alpha"] = fmt((it.getOrNull(3) ?: 1.0).coerceIn(0.0, 1.0)) }
                    nums(n.props["theme_override_font_sizes/font_size"]).firstOrNull()?.let { c.props["fontSize"] = fmt((it * f).coerceIn(6.0, 300.0)) }
                    if (kind == 2) plan.unsupported.add("$where: button '${n.name}' signals (pressed -> GDScript) are not converted: set its onClick to a Lua function or scene:Name")
                    plan.features.add("ui")
                }
                "GPUParticles3D", "CPUParticles3D", "NavigationRegion3D", "TileMap", "AnimationPlayer", "AnimationTree", "Skeleton3D" ->
                    plan.unsupported.add("$where: ${n.type} '${n.name}' is not supported")
            }
            val script = ext[extId(n.props["script"]) ?: ""]
            if (script != null) {
                val ex = AssetKind.ext(script.second)
                if (ex == "lua") { assets.resolve(script.second)?.let { os.add("Script", "file" to Schema.esc(it)); plan.features.add("scripting") } }
                else plan.unsupported.add("$where: script ${script.second} on '${n.name}' (${AssetKind.classify(script.second).second ?: "not Lua"})")
            }
            val idx = spec.add(os)
            index[key] = idx
            if (parentPath == null) index["."] = idx
        }
        if (is2D) { spec.env["camera2D"] = "1" }
        return spec
    }

    private fun fmt(d: Double) = String.format(java.util.Locale.US, "%.6g", d).let { if (it.contains('e')) it else it.trimEnd('0').trimEnd('.').ifEmpty { "0" } }
}
