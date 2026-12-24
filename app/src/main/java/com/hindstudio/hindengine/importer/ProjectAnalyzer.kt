package com.hindstudio.hindengine.importer

/**
 * Reads a ZIP, decides what kind of project it is, builds an [ImportPlan] (files to write, scenes, dependencies, problems) without touching
 * the device storage, so the user can preview everything before importing. [luaCheck] returns "" / null for valid Lua, else the syntax error.
 */
class ProjectAnalyzer(private val luaCheck: (String, String) -> String?, private val engineVersion: String = PackageFormat.ENGINE_VERSION) {
    private val IGNORED_DIRS = listOf("Library/", "Temp/", "Logs/", "obj/", "UserSettings/", "node_modules/", ".godot/", ".import/", "Packages/", "Intermediate/", "Binaries/", "DerivedDataCache/", "Saved/", ".vs/", ".idea/", "build/", ".gradle/")

    fun analyze(zip: ZipSource, fallbackName: String): ImportPlan {
        val plan = ImportPlan(ProjectKind.UNKNOWN, fallbackName.removeSuffix(".zip").removeSuffix(".hpp").ifBlank { "Game" })
        for ((n, why) in zip.rejected) plan.issue(Level.WARNING, "zip.rejected", "'$n' was not read: $why")
        if (zip.entries.isEmpty()) { plan.issue(Level.ERROR, "zip.empty", "the archive contains no files", fatal = true); return plan }
        plan.kind = detect(zip)
        val assets = AssetIndex()
        try {
            when (plan.kind) {
                ProjectKind.HIND_PACKAGE -> fromPackage(zip, plan, assets)
                ProjectKind.HIND_PROJECT -> fromHindProject(zip, plan, assets)
                ProjectKind.GAME_JSON -> fromGameJson(zip, plan, assets)
                ProjectKind.UNITY -> { collectAssets(zip, plan, assets, stripPrefix = ""); UnityConverter.convert(zip, assets, plan) }
                ProjectKind.GODOT -> { collectAssets(zip, plan, assets, stripPrefix = ""); GodotConverter.convert(zip, assets, plan) }
                ProjectKind.UNREAL -> {
                    plan.unsupported.add("Unreal Engine project: .uasset / .umap / Blueprints are proprietary binary formats and can't be converted")
                    collectAssets(zip, plan, assets, ""); assemble(zip, plan, assets)
                    if (plan.scenes.isEmpty()) plan.issue(Level.ERROR, "unreal.none", "nothing usable was found: export your Unreal content to GLB/PNG/WAV first", fatal = true)
                }
                ProjectKind.WEB_GAME -> {
                    plan.unsupported.add("HTML5/JavaScript game: its code (index.html / .js) can't run in HIND ENGINE (no WebView by design); only its assets are imported")
                    collectAssets(zip, plan, assets, ""); assemble(zip, plan, assets)
                    if (plan.scenes.isEmpty()) plan.issue(Level.ERROR, "web.none", "no models or images were found to build a scene from", fatal = true)
                }
                else -> { collectAssets(zip, plan, assets, ""); assemble(zip, plan, assets) }
            }
        } catch (e: Exception) {
            plan.issue(Level.ERROR, "analyze.crash", "the project could not be analysed: ${e.javaClass.simpleName}: ${e.message}", fatal = true)
        }
        finish(zip, plan, assets)
        return plan
    }

    // ------------------------------------------------------------------ detection
    fun detect(zip: ZipSource): ProjectKind {
        val names = zip.entries.map { it.name }
        return when {
            zip.has(PackageFormat.MANIFEST) -> ProjectKind.HIND_PACKAGE
            names.any { it == PackageFormat.GAME_JSON || (it.endsWith("/" + PackageFormat.GAME_JSON) && it.count { c -> c == '/' } <= 1) } -> ProjectKind.GAME_JSON
            names.any { it.startsWith("scenes/") && it.endsWith(".hscene") } -> ProjectKind.HIND_PROJECT
            zip.has("ProjectSettings/ProjectVersion.txt") || (names.any { it.startsWith("Assets/") && it.endsWith(".meta") } && names.any { it.endsWith(".unity") }) -> ProjectKind.UNITY
            zip.has("project.godot") -> ProjectKind.GODOT
            names.any { it.endsWith(".uproject") } -> ProjectKind.UNREAL
            zip.has("index.html") && names.any { it.endsWith(".js") } && names.none { AssetKind.ext(it) in AssetKind.MODEL } -> ProjectKind.WEB_GAME
            else -> ProjectKind.GENERIC
        }
    }

    // ------------------------------------------------------------------ HIND package / project
    private fun fromPackage(zip: ZipSource, plan: ImportPlan, assets: AssetIndex) {
        val m = try { Manifest.parse(zip.readText(PackageFormat.MANIFEST)) } catch (e: ManifestError) {
            plan.issue(Level.ERROR, "manifest.invalid", e.message ?: "invalid manifest", PackageFormat.MANIFEST, fatal = true); return
        }
        plan.name = m.name.ifBlank { plan.name }; plan.description = m.description; plan.author = m.author; plan.settings.putAll(m.settings)
        if (m.formatVersion > PackageFormat.FORMAT_VERSION) plan.issue(Level.ERROR, "manifest.formatVersion", "package format version ${m.formatVersion} is newer than this engine supports (${PackageFormat.FORMAT_VERSION})", PackageFormat.MANIFEST, fatal = true)
        if (PackageFormat.compareVersions(m.minEngineVersion, engineVersion) > 0)
            plan.issue(Level.ERROR, "manifest.engine", "this package needs HIND ENGINE ${m.minEngineVersion} or newer (installed: $engineVersion)", PackageFormat.MANIFEST, fatal = true)
        if (m.scriptApi > PackageFormat.SCRIPT_API) plan.issue(Level.ERROR, "manifest.scriptApi", "package uses script API ${m.scriptApi}, engine provides ${PackageFormat.SCRIPT_API}", PackageFormat.MANIFEST)
        fromHindLayout(zip, plan, assets)
        // integrity: every listed asset must exist and match its hash
        for (a in m.assets) {
            if (!zip.has(a.path)) { plan.issue(Level.ERROR, "asset.missing", "listed in the manifest but not in the archive: ${a.path}", PackageFormat.MANIFEST); continue }
            if (a.sha256.isNotEmpty() && PackageFormat.sha256(zip.read(a.path)) != a.sha256) plan.issue(Level.ERROR, "asset.hash", "${a.path} was modified or is corrupted (SHA-256 does not match the manifest)", PackageFormat.MANIFEST)
        }
        for (s in m.scenes) if (!zip.has(s.file)) plan.issue(Level.ERROR, "scene.missing", "scene '${s.name}' is listed in the manifest but ${s.file} is missing", PackageFormat.MANIFEST)
        val listed = m.assets.map { it.path }.toSet()
        for (e in zip.entries) if (e.name.startsWith("assets/") && e.name !in listed) plan.issue(Level.INFO, "asset.unlisted", "${e.name} is in the archive but not in the manifest (imported anyway)", PackageFormat.MANIFEST)
        if (m.startScene.isNotEmpty()) plan.startScene = m.startScene
        plan.notes.add("HIND Project Package v${m.formatVersion} (made with engine ${m.engineVersion})")
    }

    private fun fromHindProject(zip: ZipSource, plan: ImportPlan, assets: AssetIndex) {
        fromHindLayout(zip, plan, assets)
        if (zip.has("project.cfg")) {
            val cfg = zip.readText("project.cfg").lines().filter { it.contains('=') }.associate { it.substringBefore('=') to it.substringAfter('=') }
            (cfg["startScene"] ?: cfg["lastScene"])?.let { plan.startScene = it }
        }
        plan.notes.add("HIND ENGINE project folder")
    }

    /** Layout: a scenes folder (.hscene files) plus an assets folder (prefabs live inside assets). */
    private fun fromHindLayout(zip: ZipSource, plan: ImportPlan, assets: AssetIndex) {
        for (e in zip.entries) {
            val n = e.name
            if (n.startsWith("scenes/") && n.endsWith(".hscene") && n.count { it == '/' } == 1) plan.scenes.add(PlannedScene(n.removePrefix("scenes/").removeSuffix(".hscene"), zip.readText(n)))
        }
        collectAssets(zip, plan, assets, stripPrefix = "assets/", only = { it.startsWith("assets/") })
        plan.scenes.sortBy { it.name }
    }

    // ------------------------------------------------------------------ hind-game.json
    private fun fromGameJson(zip: ZipSource, plan: ImportPlan, assets: AssetIndex) {
        val jsonPath = zip.entries.map { it.name }.first { it == PackageFormat.GAME_JSON || it.endsWith("/" + PackageFormat.GAME_JSON) }
        val dir = jsonPath.substringBeforeLast('/', "")
        collectAssets(zip, plan, assets, "")
        val root = try { MiniJson.obj(MiniJson.parse(zip.readText(jsonPath))) } catch (e: MiniJson.JsonError) {
            plan.issue(Level.ERROR, "game.json", "hind-game.json is not valid JSON: ${e.message}", jsonPath, fatal = true); return
        }
        if (root == null) { plan.issue(Level.ERROR, "game.json", "hind-game.json must contain a JSON object", jsonPath, fatal = true); return }
        if (MiniJson.str(root["format"]).let { it != null && it != "hind-game" }) plan.issue(Level.WARNING, "game.format", "\"format\" is '${root["format"]}', expected 'hind-game'", jsonPath)
        GameJsonConverter.convert(root, GameJsonConverter.Ctx(plan, assets, dir))
    }

    // ------------------------------------------------------------------ assets
    private fun collectAssets(zip: ZipSource, plan: ImportPlan, assets: AssetIndex, stripPrefix: String, only: (String) -> Boolean = { true }) {
        val entries = zip.entries.filter { e -> only(e.name) && IGNORED_DIRS.none { e.name.startsWith(it) || e.name.contains("/$it") } && !e.name.endsWith(".meta") }
        // pass 1: register names so references can resolve before conversion (converted models get a .glb name)
        data class Item(val name: String, val role: String, val dest: String)
        val items = ArrayList<Item>()
        for (e in entries) {
            val (role, bad) = AssetKind.classify(e.name)
            if (e.name.startsWith("scenes/") || e.name == PackageFormat.MANIFEST || e.name == PackageFormat.GAME_JSON || e.name.endsWith("/" + PackageFormat.GAME_JSON) || e.name == "project.cfg") continue
            if (role == "scene") continue
            if (bad != null) { if (role != "data") plan.unsupported.add("${e.name}: $bad"); if (role != "font") continue }
            if (role == "other") continue
            if (role == "script" && e.name.endsWith(".lua").not()) continue
            if (role == "data" && (e.name.startsWith("ProjectSettings/") || e.name.endsWith("package.json") || e.name.endsWith("package-lock.json"))) continue
            if (role == "data" && e.size > 20L * 1024 * 1024) continue
            val base = AssetKind.safeName(e.name)
            val preferred = if (AssetKind.ext(e.name) == "gltf" || AssetKind.ext(e.name) == "obj") base.substringBeforeLast('.') + ".glb" else base
            items.add(Item(e.name, role, assets.register(e.name, preferred)))
        }
        // pass 2: plan files
        for (it in items) {
            val ext = AssetKind.ext(it.name)
            when {
                ext == "gltf" -> modelFromGltf(zip, plan, it.name, it.dest)
                ext == "obj" -> modelFromObj(zip, plan, it.name, it.dest)
                ext == "glb" -> {
                    plan.files.add(PlanFile("assets/${it.dest}", "model", it.name, "copy", zip.size(it.name)) { zip.read(it.name) })
                    inspectModel(zip.read(it.name).let { b -> Glb.readJson(b) }, it.name, plan, zip, "")
                }
                else -> plan.files.add(PlanFile("assets/${it.dest}", it.role, it.name, "copy", zip.size(it.name)) { zip.read(it.name) })
            }
            if (it.dest != AssetKind.safeName(it.name) && ext !in listOf("gltf", "obj")) plan.bindings.add("renamed: ${it.name} -> assets/${it.dest}")
        }
    }

    private fun inspectModel(json: Map<String, Any?>?, origin: String, plan: ImportPlan, zip: ZipSource?, dir: String) {
        if (json == null) { plan.issue(Level.ERROR, "model.invalid", "not a valid GLB/glTF file", origin); return }
        val info = ModelInspector.inspect(json)
        if (info.animations > 0) plan.issue(Level.WARNING, "model.animations", "contains ${info.animations} animation(s): skeletal/clip animation from model files is not played by the engine (use the Animator component or Lua)", origin)
        if (info.skins > 0) plan.issue(Level.WARNING, "model.skins", "contains ${info.skins} skinned mesh(es): the model is drawn in its bind pose", origin)
        for (x in info.unsupportedExtensions) plan.issue(Level.ERROR, "model.extension", "requires the glTF extension $x which the engine can't decode (re-export without compression)", origin)
        if (info.meshes == 0) plan.issue(Level.WARNING, "model.empty", "contains no meshes", origin)
    }

    private fun relative(dir: String, rel: String): String {
        val out = ArrayList<String>()
        for (p in (if (dir.isEmpty()) rel else "$dir/$rel").replace('\\', '/').split('/')) { if (p.isEmpty() || p == ".") continue; if (p == "..") { if (out.isNotEmpty()) out.removeAt(out.size - 1) } else out.add(p) }
        return out.joinToString("/")
    }

    private fun modelFromGltf(zip: ZipSource, plan: ImportPlan, origin: String, dest: String) {
        val dir = origin.substringBeforeLast('/', "")
        val text = zip.readText(origin)
        val res by lazy { GltfPacker.pack(text) { uri -> val p = relative(dir, uri); if (zip.has(p)) zip.read(p) else null } }
        if (res.glb == null) { plan.issue(Level.ERROR, "model.gltf", "${res.error}", origin); return }
        inspectModel(Glb.readJson(res.glb!!), origin, plan, zip, dir)
        plan.files.add(PlanFile("assets/$dest", "model", origin, "convert", res.glb!!.size.toLong()) { res.glb!! })
        plan.notes.add("$origin: glTF packed into a self-contained GLB (embedded buffers/textures)")
    }

    private fun modelFromObj(zip: ZipSource, plan: ImportPlan, origin: String, dest: String) {
        val dir = origin.substringBeforeLast('/', "")
        val res by lazy {
            ObjConverter.convert(zip.readText(origin), { n -> relative(dir, n).takeIf { zip.has(it) }?.let { zip.readText(it) } }, { n -> relative(dir, n.replace('\\', '/')).takeIf { zip.has(it) }?.let { zip.read(it) } })
        }
        if (res.glb == null) { plan.issue(Level.ERROR, "model.obj", "${res.error}", origin); return }
        for (w in res.warnings) plan.issue(Level.WARNING, "model.obj", w, origin)
        plan.files.add(PlanFile("assets/$dest", "model", origin, "convert", res.glb!!.size.toLong()) { res.glb!! })
        plan.notes.add("$origin: OBJ converted to GLB (${res.faces} faces, materials from MTL)")
    }

    // ------------------------------------------------------------------ loose files -> a scene
    private fun norm(s: String) = s.lowercase().filter { it.isLetterOrDigit() }

    private fun assemble(zip: ZipSource, plan: ImportPlan, assets: AssetIndex) {
        val models = plan.files.filter { it.role == "model" }.map { it.dest.substringAfter("assets/") }
        val consumed = HashSet<String>()                                    // textures that belong to models are not sprites
        for (f in plan.files.filter { it.role == "model" && it.action == "convert" }) consumed.addAll(textureNamesOf(zip, f.origin, assets))
        val images = plan.files.filter { it.role == "image" && it.dest.substringAfter("assets/") !in consumed }.map { it.dest.substringAfter("assets/") }
        val audio = plan.files.filter { it.role == "audio" }.map { it.dest.substringAfter("assets/") }
        val scripts = plan.files.filter { it.role == "script" }.map { it.dest.substringAfter("assets/") }
        if (models.isEmpty() && images.isEmpty() && scripts.isEmpty() && audio.isEmpty()) { plan.issue(Level.ERROR, "generic.empty", "no models, images, sounds or scripts that the engine can use were found", fatal = true); return }
        val spec = SceneSpec("Main")
        val twoD = models.isEmpty() && images.isNotEmpty()
        if (twoD) {
            spec.env["camera2D"] = "1"
            spec.env["skyTop"] = "0.08,0.09,0.12"; spec.env["skyBottom"] = "0.08,0.09,0.12"
            var x = 0.0
            for (img in images.take(60)) {
                val o = ObjSpec(img.substringBeforeLast('.')); o.pos = doubleArrayOf(x, 0.0, 0.0)
                o.add("SpriteRenderer", "image" to Schema.esc(img)); spec.add(o); x += 2.5
            }
            if (images.size > 60) plan.issue(Level.INFO, "generic.limit", "only the first 60 images were placed in the generated scene", "Main")
            plan.notes.add("2D scene generated: ${minOf(images.size, 60)} sprite(s) in a row (orthographic camera)")
        } else {
            val g = ObjSpec("Ground"); g.scl = doubleArrayOf(40.0, 1.0, 40.0); g.add("MeshRenderer", "mesh" to "2", "color" to "0.45,0.5,0.45", "roughness" to "0.9", "castShadow" to "0"); spec.add(g)
            val sun = ObjSpec("Sun"); sun.pos = doubleArrayOf(0.0, 6.0, 0.0); sun.rot = doubleArrayOf(40.0, 30.0, 0.0); sun.add("Light", "kind" to "2", "intensity" to "1"); spec.add(sun)
            val ps = ObjSpec("Player Start", tag = "Player"); ps.pos = doubleArrayOf(0.0, 0.0, 8.0); ps.add("PlayerController"); spec.add(ps)
            for ((i, m) in models.take(60).withIndex()) {
                val o = ObjSpec(m.substringBeforeLast('.')); o.pos = doubleArrayOf((i % 5) * 4.0 - 8.0, 0.0, -(i / 5) * 4.0)
                o.add("ModelRenderer", "asset" to Schema.esc(m)); o.add("BoxCollider"); spec.add(o)
            }
            if (models.isNotEmpty()) plan.notes.add("3D scene generated: ground, sun, player start and ${minOf(models.size, 60)} model(s) on a grid (scale/position them in the editor)")
            if (models.size > 60) plan.issue(Level.INFO, "generic.limit", "only the first 60 models were placed in the generated scene", "Main")
        }
        val musicLike = audio.firstOrNull { norm(it).let { n -> n.contains("music") || n.contains("bgm") || n.contains("theme") || n.contains("ambient") } }
        if (musicLike != null) { val o = ObjSpec("Music"); o.add("AudioSource", "clip" to Schema.esc(musicLike), "loop" to "1", "spatial" to "0", "volume" to "0.6"); spec.add(o); plan.bindings.add("music: $musicLike -> object 'Music' (looping, non-3D)") }
        // scripts: entry-point names go on a manager object, the others attach to the object with the same name
        val entry = scripts.firstOrNull { norm(it.substringBeforeLast('.')) in setOf("main", "game", "init", "start", "manager", "gamemanager", "boot") }
        if (entry != null) { val o = ObjSpec("GameManager"); o.add("Script", "file" to Schema.esc(entry)); spec.add(o); plan.bindings.add("script: $entry -> object 'GameManager' (entry point)") }
        for (s in scripts) {
            if (s == entry) continue
            val sn = norm(s.substringBeforeLast('.'))
            val target = spec.objs.firstOrNull { norm(it.name) == sn && it.comp("Script") == null }
            if (target != null) { target.add("Script", "file" to Schema.esc(s)); plan.bindings.add("script: $s -> object '${target.name}' (same name)") }
        }
        plan.scenes.add(PlannedScene("Main", SceneWriter.write(spec)))
        plan.startScene = "Main"
        plan.notes.add("no scene files were found: a starting scene was assembled from the loose files")
    }

    private fun textureNamesOf(zip: ZipSource, origin: String, assets: AssetIndex): Set<String> {
        val dir = origin.substringBeforeLast('/', "")
        val out = HashSet<String>()
        val text = try { zip.readText(origin) } catch (e: Exception) { return out }
        if (origin.endsWith(".obj")) for (m in Regex("""(?m)^mtllib\s+(.+)$""").findAll(text)) { val p = relative(dir, m.groupValues[1].trim()); if (zip.has(p)) for (t in Regex("""(?mi)^\s*map_Kd\s+(.+)$""").findAll(zip.readText(p))) assets.nameOf(relative(dir, t.groupValues[1].trim().replace('\\', '/')))?.let { out.add(it) } }
        else MiniJson.list(MiniJson.obj(try { MiniJson.parse(text) } catch (e: MiniJson.JsonError) { null })?.get("images"))?.forEach { im -> MiniJson.str(MiniJson.obj(im)?.get("uri"))?.let { u -> assets.nameOf(relative(dir, u))?.let { out.add(it) } } }
        return out
    }

    // ------------------------------------------------------------------ cross checks, linking, dependencies
    private fun finish(zip: ZipSource, plan: ImportPlan, assets: AssetIndex) {
        if (plan.fatal.isNotEmpty() && plan.scenes.isEmpty()) return
        val dests = plan.files.filter { it.role != "config" }.associate { it.dest.substringAfter("assets/") to it }
        val byLower = HashMap<String, MutableList<String>>()
        for (d in dests.keys) byLower.getOrPut(d.lowercase()) { ArrayList() }.add(d)
        val byBase = HashMap<String, MutableList<String>>()
        for (d in dests.keys) byBase.getOrPut(d.substringAfterLast('/').lowercase()) { ArrayList() }.add(d)
        fun relink(kind: String, name: String): String? {
            if (dests.containsKey(name)) return null
            val ci = byLower[name.lowercase()]
            if (ci != null && ci.size == 1) return ci[0]
            val bn = byBase[name.substringAfterLast('/').substringAfterLast('\\').lowercase()]
            if (bn != null && bn.size == 1) return bn[0]
            if (kind == "model") { val glb = name.substringBeforeLast('.') + ".glb"; if (dests.containsKey(glb)) return glb }
            return null
        }
        val prefabNames = plan.files.filter { it.role == "prefab" }.map { it.dest.substringAfterLast('/').removeSuffix(".hprefab") }.toSet()
        val sceneNames = plan.scenes.map { it.name }.toSet()
        // scenes: relink references, scan, validate
        val allObjectNames = HashSet<String>()
        val usedScripts = HashSet<String>()
        for (sc in plan.scenes) {
            val (text, n) = SceneRewrite.mapRefs(sc.text) { kind, name -> relink(kind, name)?.also { plan.bindings.add("${sc.name}: $kind reference '$name' re-linked to '$it'") } }
            if (n > 0) sc.text = text
            val info = SceneScan.scan(sc.text, sc.name)
            plan.sceneInfos[sc.name] = info
            plan.issues.addAll(info.issues)
            allObjectNames.addAll(info.objectNames)
            for ((kind, names) in info.assetRefs) for (nm in names) {
                val ok = dests.containsKey(nm)
                if (kind == "script") usedScripts.add(nm)
                if (!ok) plan.issue(Level.ERROR, "asset.missing", "scene '${sc.name}' uses $kind '$nm' which is not in the project" + (suggest(nm, dests.keys)?.let { " (did you mean '$it'?)" } ?: ""), sc.name)
                else { val role = dests[nm]!!.role; val expected = mapOf("model" to "model", "sprite" to "image", "audio" to "audio", "script" to "script")[kind]
                    if (role != expected) plan.issue(Level.ERROR, "asset.type", "scene '${sc.name}': '$nm' is a $role but is used as $kind", sc.name) }
            }
            for (t in info.navTargets) if (t != "Player" && t.isNotEmpty() && t !in info.objectNames) plan.issue(Level.WARNING, "nav.target", "NavAgent target '$t' is not an object of scene '${sc.name}'", sc.name)
            for ((c, k) in info.componentCounts) { plan.components.add(c); PackageFormat.FEATURE_OF_COMPONENT[c]?.let { plan.features.add(it) } }
            if (info.camera2D) plan.features.add("2d")
        }
        for (f in plan.files.filter { it.role == "prefab" }.toList()) {
            val t = String(f.data(), Charsets.UTF_8)
            val (nt, n) = SceneRewrite.mapRefs(t) { kind, name -> relink(kind, name) }
            if (n > 0) {                                           // keep the corrected text: the plan must write what was checked
                val bytes = nt.toByteArray(Charsets.UTF_8)
                plan.files[plan.files.indexOf(f)] = PlanFile(f.dest, f.role, f.origin, "convert", bytes.size.toLong()) { bytes }
            }
            val info = SceneScan.scan(t.replace("HIND_PREFAB", "HIND_SCENE"), f.dest)
            plan.issues.addAll(info.issues.filter { it.level == Level.ERROR })
            for ((c, _) in info.componentCounts) { plan.components.add(c); PackageFormat.FEATURE_OF_COMPONENT[c]?.let { plan.features.add(it) } }
            for ((kind, names) in info.assetRefs) for (nm in names) { if (kind == "script") usedScripts.add(nm); if (!dests.containsKey(nm) && relink(kind, nm) == null) plan.issue(Level.ERROR, "asset.missing", "prefab '${f.dest.substringAfterLast('/')}' uses $kind '$nm' which is not in the project", f.dest) }
            if (n > 0) plan.notes.add("prefab ${f.dest}: $n reference(s) re-linked")
            allObjectNames.addAll(info.objectNames)
        }
        // scripts
        for (f in plan.files.filter { it.role == "script" }) {
            val name = f.dest.substringAfter("assets/")
            val src = String(f.data(), Charsets.UTF_8)
            val res = LuaScan.analyze(src, name, luaCheck)
            plan.issues.addAll(res.issues)
            plan.features.add("scripting")
            for (p in res.instantiateCalls) if (p.removeSuffix(".hprefab") !in prefabNames) plan.issue(Level.ERROR, "script.prefab", "calls instantiate('$p') but there is no prefab with that name", name)
            for (s in res.loadSceneCalls) if (s !in sceneNames) plan.issue(Level.ERROR, "script.scene", "calls loadScene('$s') but there is no scene with that name", name)
            for (o in res.findCalls) if (o !in allObjectNames) plan.issue(Level.WARNING, "script.find", "looks for an object named '$o' which no scene or prefab contains (it may be created at run time)", name)
            if (name !in usedScripts) plan.issue(Level.INFO, "script.unused", "is not attached to any object", name)
        }
        // assets nobody uses
        val referenced = plan.sceneInfos.values.flatMap { i -> i.assetRefs.values.flatten() }.toSet() + usedScripts
        for ((n, f) in dests) if (f.role in setOf("model", "image", "audio") && n !in referenced && plan.kind != ProjectKind.GENERIC) plan.issue(Level.INFO, "asset.unused", "$n is not used by any scene", n)
        // dependencies
        plan.components.removeAll { !Schema.isKnownComponent(it) }
        for (c in plan.components) {
            val since = PackageFormat.COMPONENT_SINCE[c] ?: continue
            if (PackageFormat.compareVersions(since, plan.minEngineVersion) > 0) plan.minEngineVersion = since
        }
        // start scene
        if (plan.scenes.isNotEmpty() && plan.scenes.none { it.name == plan.startScene }) {
            if (plan.startScene.isNotEmpty()) plan.issue(Level.WARNING, "scene.start", "start scene '${plan.startScene}' does not exist; '${plan.scenes[0].name}' is used", fatal = false)
            plan.startScene = plan.scenes[0].name
        }
        if (plan.scenes.isEmpty() && plan.fatal.isEmpty()) plan.issue(Level.ERROR, "scene.none", "the project has no scenes", fatal = true)
        if (plan.sceneInfos.values.none { it.objectCount > 0 } && plan.scenes.isNotEmpty()) plan.issue(Level.WARNING, "scene.empty", "all scenes are empty")
        val total = plan.files.sumOf { it.size }
        if (total > 500L * 1024 * 1024) plan.issue(Level.WARNING, "size.large", "the project is ${total / 1048576} MB; low-end phones may run out of memory")
        if (plan.settings["orientation"] == null) plan.settings["orientation"] = "landscape"
        plan.settings.putIfAbsent("dimension", if (plan.sceneInfos.values.any { it.camera2D }) "2D" else "3D")
    }

    private fun suggest(name: String, known: Set<String>): String? {
        val b = name.substringAfterLast('/').lowercase().substringBeforeLast('.')
        return known.firstOrNull { it.lowercase().substringBeforeLast('.') == b }
    }
}
