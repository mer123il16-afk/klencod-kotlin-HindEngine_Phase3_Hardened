package com.hindstudio.hindengine.importer

/**
 * hind-game.json: a plain JSON description of a whole game that any AI assistant can write (see docs/HIND_PROJECT_FORMAT.md).
 * Converted into HIND scenes + prefabs; every value is validated against the engine schema.
 */
object GameJsonConverter {
    private val RESOLVE_KEYS = mapOf("ModelRenderer" to "asset", "SpriteRenderer" to "image", "AudioSource" to "clip", "Script" to "file")

    class Ctx(val plan: ImportPlan, val assets: AssetIndex, val baseDir: String = "")

    fun convert(root: Map<String, Any?>, ctx: Ctx) {
        val plan = ctx.plan
        MiniJson.str(root["name"])?.let { plan.name = it }
        plan.description = MiniJson.str(root["description"]) ?: ""
        plan.author = MiniJson.str(root["author"]) ?: ""
        MiniJson.obj(root["settings"])?.forEach { (k, v) -> plan.settings[k] = v?.toString() ?: "" }
        val v = MiniJson.num(root["version"])?.toInt() ?: 1
        if (v > 1) plan.issue(Level.ERROR, "game.version", "hind-game.json version $v is newer than this engine understands (1)", PackageFormat.GAME_JSON, fatal = true)
        val scenes = MiniJson.list(root["scenes"])
        if (scenes.isNullOrEmpty()) { plan.issue(Level.ERROR, "game.noScenes", "hind-game.json has no \"scenes\" array", PackageFormat.GAME_JSON, fatal = true); return }
        for ((i, sv) in scenes.withIndex()) {
            val so = MiniJson.obj(sv)
            if (so == null) { plan.issue(Level.ERROR, "game.scene", "scenes[$i] must be an object", PackageFormat.GAME_JSON); continue }
            val name = safeSceneName(MiniJson.str(so["name"]) ?: "Scene${i + 1}")
            if (plan.scenes.any { it.name == name }) { plan.issue(Level.ERROR, "game.sceneDup", "two scenes are called '$name'", PackageFormat.GAME_JSON); continue }
            val spec = SceneSpec(name)
            MiniJson.obj(so["environment"])?.let { env ->
                for ((k, raw) in env) {
                    val def = Schema.environment.firstOrNull { it.name == k }
                    if (def == null) { plan.issue(Level.WARNING, "game.envProp", "environment has no property '$k' (ignored)", name); continue }
                    val enc = Schema.encode(def, raw)
                    if (enc.value == null) plan.issue(Level.WARNING, "game.envValue", "environment.$k: ${enc.error} (ignored)", name) else { spec.env[k] = enc.value; enc.warning?.let { w -> plan.issue(Level.INFO, "game.clamp", "environment.$k: $w", name) } }
                }
            }
            MiniJson.list(so["camera"])?.let { c -> if (c.size == 6 && c.all { it is Number }) spec.cam = c.map { (it as Number).toDouble() }.toDoubleArray() }
            buildObjects(MiniJson.list(so["objects"]) ?: emptyList(), spec, ctx, name)
            plan.scenes.add(PlannedScene(name, SceneWriter.write(spec)))
        }
        for ((i, pv) in (MiniJson.list(root["prefabs"]) ?: emptyList()).withIndex()) {
            val po = MiniJson.obj(pv) ?: continue
            val pname = AssetKind.safeName(MiniJson.str(po["name"]) ?: "Prefab${i + 1}").removeSuffix(".hprefab")
            val spec = SceneSpec(pname)
            buildObjects(MiniJson.list(po["objects"]) ?: emptyList(), spec, ctx, "prefab $pname")
            if (spec.objs.isEmpty()) { plan.issue(Level.WARNING, "game.prefabEmpty", "prefab '$pname' has no objects", pname); continue }
            val text = SceneWriter.writePrefab(spec)
            plan.files.add(PlanFile("assets/$pname.hprefab", "prefab", PackageFormat.GAME_JSON, "generate", text.length.toLong()) { text.toByteArray(Charsets.UTF_8) })
        }
        plan.startScene = MiniJson.str(root["startScene"]) ?: plan.scenes.firstOrNull()?.name ?: ""
        plan.notes.add("hind-game.json: ${plan.scenes.size} scene(s) generated")
    }

    fun safeSceneName(n: String) = AssetKind.safeName(n).removeSuffix(".hscene").ifEmpty { "Scene" }

    private fun vec3(v: Any?, def: DoubleArray): DoubleArray = (MiniJson.list(v))?.takeIf { it.size >= 3 && it.all { x -> x is Number } }?.take(3)?.map { (it as Number).toDouble() }?.toDoubleArray() ?: def

    fun buildObjects(list: List<Any?>, spec: SceneSpec, ctx: Ctx, where: String) {
        val plan = ctx.plan
        val byName = LinkedHashMap<String, Int>()
        val parentRef = ArrayList<String?>()
        for ((i, ov) in list.withIndex()) {
            val o = MiniJson.obj(ov)
            if (o == null) { plan.issue(Level.ERROR, "game.object", "objects[$i] must be an object", where); parentRef.add(null); spec.add(ObjSpec("Object")); continue }
            val name = MiniJson.str(o["name"]) ?: "Object${i + 1}"
            val os = ObjSpec(name)
            os.pos = vec3(o["position"], os.pos); os.rot = vec3(o["rotation"], os.rot); os.scl = vec3(o["scale"], os.scl)
            os.active = MiniJson.bool(o["active"]) ?: true
            MiniJson.str(o["tag"])?.let { os.tag = it }
            val idx = spec.add(os)
            if (byName.containsKey(name)) plan.issue(Level.INFO, "game.dupName", "several objects are called '$name' (parents/targets use the first one)", where) else byName[name] = idx
            parentRef.add(MiniJson.str(o["parent"]))

            val comps = ArrayList<Map<String, Any?>>()
            MiniJson.list(o["components"])?.forEach { c -> MiniJson.obj(c)?.let { comps.add(it) } ?: plan.issue(Level.ERROR, "game.component", "'$name': a component must be an object", where) }
            // shorthands
            MiniJson.str(o["model"])?.let { comps.add(mapOf("type" to "ModelRenderer", "asset" to it)); comps.add(mapOf("type" to "BoxCollider")) }
            MiniJson.str(o["sprite"])?.let { comps.add(mapOf("type" to "SpriteRenderer", "image" to it)) }
            MiniJson.str(o["script"])?.let { comps.add(mapOf("type" to "Script", "file" to it)) }
            MiniJson.str(o["primitive"])?.let { p ->
                val m = LinkedHashMap<String, Any?>(); m["type"] = "MeshRenderer"; m["mesh"] = p; o["color"]?.let { m["color"] = it }; comps.add(m)
                if (!p.equals("plane", true)) comps.add(mapOf("type" to "BoxCollider"))
            }
            for (c in comps) addComponent(os, c, ctx, "$where / $name")
        }
        for ((i, pr) in parentRef.withIndex()) {
            if (pr == null) continue
            val p = byName[pr]
            if (p == null) { plan.issue(Level.WARNING, "game.parent", "'${spec.objs[i].name}': parent '$pr' not found (placed at the root)", where); continue }
            if (p == i + 1) { plan.issue(Level.WARNING, "game.parent", "'${spec.objs[i].name}' cannot be its own parent", where); continue }
            spec.objs[i].parent = p
        }
        for (i in spec.objs.indices) {                         // break cycles created by name references
            val seen = HashSet<Int>(); var cur = i + 1
            while (cur != 0 && seen.add(cur)) cur = spec.objs[cur - 1].parent
            if (cur != 0) { plan.issue(Level.WARNING, "game.cycle", "parent cycle through '${spec.objs[i].name}' was broken", where); spec.objs[i].parent = 0 }
        }
    }

    private fun addComponent(os: ObjSpec, c: Map<String, Any?>, ctx: Ctx, where: String) {
        val plan = ctx.plan
        val type = MiniJson.str(c["type"])
        if (type == null) { plan.issue(Level.ERROR, "game.componentType", "$where: component without \"type\"", where); return }
        val defs = Schema.components[type]
        if (defs == null) { plan.issue(Level.ERROR, "game.unknownComponent", "$where: unknown component '$type' (known: ${Schema.components.keys.joinToString()})", where); return }
        val spec = CompSpec(type)
        val src: Map<String, Any?> = MiniJson.obj(c["props"]) ?: c
        for ((k, raw) in src) {
            if (k == "type" || k == "props" || (type == "Animator" && k == "keyframes")) continue
            val def = defs.firstOrNull { it.name == k }
            if (def == null) { plan.issue(Level.WARNING, "game.property", "$where: $type has no property '$k' (ignored)", where); continue }
            var value: Any? = raw
            if (RESOLVE_KEYS[type] == k && raw is String) {
                val dest = ctx.assets.resolve(raw, ctx.baseDir)
                if (dest != null) { value = dest; if (dest != raw) plan.bindings.add("$where: '$raw' -> assets/$dest") }
                else if (type != "Script" || true) plan.issue(Level.ERROR, "asset.missing", "$where: $type.$k refers to '$raw' which is not in the archive", where)
            }
            val enc = Schema.encode(def, value)
            if (enc.value == null) plan.issue(Level.ERROR, "game.value", "$where: $type.$k ${enc.error}", where)
            else { spec.props[k] = enc.value; enc.warning?.let { plan.issue(Level.INFO, "game.clamp", "$where: $type.$k $it", where) } }
        }
        if (type == "Animator") MiniJson.list(c["keyframes"])?.let { kfs ->
            val parts = ArrayList<String>()
            for (kv in kfs) {
                val k = MiniJson.obj(kv) ?: continue
                val t = MiniJson.num(k["time"]) ?: continue
                if (t < 0 || t > 3600) { plan.issue(Level.WARNING, "game.keyframe", "$where: keyframe time $t out of range (skipped)", where); continue }
                val p = vec3(k["position"], os.pos); val r = vec3(k["rotation"], os.rot); val s = vec3(k["scale"], os.scl)
                parts.add((listOf(t) + p.toList() + r.toList() + s.toList()).joinToString(" ") { String.format(java.util.Locale.US, "%.6g", it) })
            }
            if (parts.isNotEmpty()) spec.props["_keys"] = parts.joinToString("|")
        }
        os.comps.removeAll { it.type == type }
        os.comps.add(spec)
    }
}
