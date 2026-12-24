// Tests of the universal project importer: analysis, conversion, import, running the result in the real engine, re-export.
package com.hindstudio.hindengine

import com.hindstudio.hindengine.importer.*
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

private val luaCheck: (String, String) -> String? = { s, n -> Native.str(Native.checkLua(Native.bytes(s), Native.bytes(n))) }
private fun tmpDir(p: String) = File.createTempFile(p, "").apply { delete(); mkdirs() }

private fun zipOf(files: Map<String, ByteArray>, extra: List<Pair<String, ByteArray>> = emptyList()): File {
    val f = File.createTempFile("proj", ".zip")
    ZipOutputStream(f.outputStream()).use { z -> for ((n, d) in files.entries + extra.map { java.util.AbstractMap.SimpleEntry(it.first, it.second) }) { z.putNextEntry(ZipEntry(n)); z.write(d); z.closeEntry() } }
    return f
}
private fun t(s: String) = s.toByteArray(Charsets.UTF_8)
private fun png(w: Int, h: Int, rgb: Int = 0xFF3030): ByteArray {
    val im = BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB)
    for (y in 0 until h) for (x in 0 until w) im.setRGB(x, y, (0xFF shl 24) or rgb)
    val o = ByteArrayOutputStream(); javax.imageio.ImageIO.write(im, "png", o); return o.toByteArray()
}
private fun wav(): ByteArray {
    val n = 800; val bb = java.nio.ByteBuffer.allocate(44 + n * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN)
    bb.put("RIFF".toByteArray()).putInt(36 + n * 2).put("WAVEfmt ".toByteArray()).putInt(16).putShort(1).putShort(1).putInt(8000).putInt(16000).putShort(2).putShort(16)
    bb.put("data".toByteArray()).putInt(n * 2); for (i in 0 until n) bb.putShort((Math.sin(i * 0.2) * 8000).toInt().toShort())
    return bb.array()
}
private fun quadGlb(r: Double = 0.2, g: Double = 0.6, b: Double = 0.9, animations: Boolean = false): ByteArray {
    val bin = java.nio.ByteBuffer.allocate(48 + 48 + 12).order(java.nio.ByteOrder.LITTLE_ENDIAN)
    floatArrayOf(-0.5f, -0.5f, 0f, 0.5f, -0.5f, 0f, 0.5f, 0.5f, 0f, -0.5f, 0.5f, 0f).forEach { bin.putFloat(it) }
    floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 0f, 0f, 1f, 0f, 0f, 1f).forEach { bin.putFloat(it) }
    shortArrayOf(0, 1, 2, 0, 2, 3).forEach { bin.putShort(it) }
    val json = linkedMapOf<String, Any?>("asset" to mapOf("version" to "2.0"), "scene" to 0, "scenes" to listOf(mapOf("nodes" to listOf(0))), "nodes" to listOf(mapOf("mesh" to 0)),
        "meshes" to listOf(mapOf("primitives" to listOf(mapOf("attributes" to mapOf("POSITION" to 0, "NORMAL" to 1), "indices" to 2, "material" to 0)))),
        "materials" to listOf(mapOf("pbrMetallicRoughness" to mapOf("baseColorFactor" to listOf(r, g, b, 1.0), "metallicFactor" to 0, "roughnessFactor" to 0.8))),
        "accessors" to listOf(mapOf("bufferView" to 0, "componentType" to 5126, "count" to 4, "type" to "VEC3", "min" to listOf(-0.5, -0.5, 0.0), "max" to listOf(0.5, 0.5, 0.0)),
            mapOf("bufferView" to 1, "componentType" to 5126, "count" to 4, "type" to "VEC3"), mapOf("bufferView" to 2, "componentType" to 5123, "count" to 6, "type" to "SCALAR")),
        "bufferViews" to listOf(mapOf("buffer" to 0, "byteOffset" to 0, "byteLength" to 48), mapOf("buffer" to 0, "byteOffset" to 48, "byteLength" to 48), mapOf("buffer" to 0, "byteOffset" to 96, "byteLength" to 12)),
        "buffers" to listOf(mapOf("byteLength" to 108)))
    if (animations) json["animations"] = listOf(mapOf("name" to "walk", "channels" to emptyList<Any>(), "samplers" to emptyList<Any>()))
    return Glb.build(json, bin.array())
}

private fun open(files: Map<String, ByteArray>, name: String = "test.zip", extra: List<Pair<String, ByteArray>> = emptyList()): ImportSession = ImportSession.open(zipOf(files, extra), name, luaCheck)
private fun ImportPlan.has(code: String) = issues.any { it.code == code }
private fun ImportPlan.errors() = issues.filter { it.level == Level.ERROR }
private fun ImportPlan.warnings() = issues.filter { it.level == Level.WARNING }
private fun ImportPlan.dump(): String = issues.joinToString("; ") { "${it.level}:${it.code}:${it.message}" }

private fun readPos(name: String): List<Double> {
    val id = parseTree().first { it.name == name }.id
    val v = parseDescribe(Native.str(Native.describe(id)))!!.comps[0].props.first { it.key == "pos" }.value
    return v.split(',').map { it.toDouble() }
}
private fun readRot(name: String): List<Double> {
    val id = parseTree().first { it.name == name }.id
    return parseDescribe(Native.str(Native.describe(id)))!!.comps[0].props.first { it.key == "rot" }.value.split(',').map { it.toDouble() }
}

/** Loads a scene of an imported project into the native engine and runs it for [steps] frames; returns the script log. */
private fun runProject(dir: File, scene: String, steps: Int): String {
    Native.clear()
    Native.setAssetRoot(Native.bytes(File(dir, "assets").absolutePath))
    check(Native.deserialize(Native.bytes(File(dir, "scenes/$scene.hscene").readText()), true), "engine loads scene $scene")
    Native.preloadModels()
    Native.setPlay(true)
    for (i in 0 until steps) Native.step(1f / 60f)
    return Native.str(Native.takeScriptLog())
}

fun runImporterTests() {
    println("[importer: HIND package round trip]")
    // ---- a project made with the editor's own file layout
    val proj = tmpDir("hindproj")
    ProjectStore.scenesDir(proj); val assets = ProjectStore.assetsDir(proj)
    File(assets, "ship.glb").writeBytes(quadGlb())
    File(assets, "hero.png").writeBytes(png(32, 32))
    File(assets, "boom.wav").writeBytes(wav())
    File(assets, "spin.lua").writeText("function onUpdate(dt) self:setRotation(0, Time.time * 90, 0) log('tick') end\n")
    val scene = "HIND_SCENE\t2\nCAM\t35\t25\t12\t0\t0.5\t0\n" +
        "G\t1\t0\t1\t0,0.5,0\t0,0,0\t1,1,1\tShip\tUntagged\nC\t1\tModelRenderer\tasset=ship.glb\nC\t1\tBoxCollider\nC\t1\tScript\tfile=spin.lua\nC\t1\tAudioSource\tclip=boom.wav\n" +
        "G\t2\t0\t1\t0,0,0\t0,0,0\t1,1,1\tSprite\tUntagged\nC\t2\tSpriteRenderer\timage=hero.png\n" +
        "G\t3\t1\t1\t1,0,0\t0,0,0\t1,1,1\tChild\tUntagged\nC\t3\tRigidbody\n"
    ProjectStore.writeScene(proj, "Main", t(scene))
    ProjectStore.writeScene(proj, "Level2", t("HIND_SCENE\t2\nCAM\t35\t25\t12\t0\t0.5\t0\nG\t1\t0\t1\t0,0,0\t0,0,0\t1,1,1\tOnly\tUntagged\n"))
    ProjectStore.cfgSet(proj, "gameName", "Round Trip"); ProjectStore.setStartScene(proj, "Level2")
    val hpp = File.createTempFile("game", ".hpp")
    val manifest = PackageWriter.export(proj, hpp)
    check(manifest.startScene == "Level2" && manifest.scenes.map { it.name } == listOf("Level2", "Main"), "manifest scenes + start scene")
    check(manifest.components.toSet() == setOf("ModelRenderer", "BoxCollider", "Script", "AudioSource", "SpriteRenderer", "Rigidbody"), "manifest components ${manifest.components}")
    check(manifest.minEngineVersion == "0.3.5" && "2d" in manifest.features && "scripting" in manifest.features && "physics" in manifest.features, "min engine + features: ${manifest.minEngineVersion} ${manifest.features}")
    check(manifest.assets.size == 4 && manifest.assets.all { it.sha256.length == 64 }, "manifest assets with hashes")
    check(manifest.settings["package"] == "com.hind.game.roundtrip" && manifest.settings["orientation"] == "landscape", "default Android settings in manifest ${manifest.settings}")
    ImportSession.open(hpp, "game.hpp", luaCheck).use { s ->
        val p = s.plan
        check(p.kind == ProjectKind.HIND_PACKAGE && p.canImport && p.errors().isEmpty(), "HPP analysed without errors: ${p.dump()}")
        check(p.startScene == "Level2" && p.scenes.size == 2 && p.name == "Round Trip", "HPP name/start scene")
        check(p.sceneInfos["Main"]!!.objectCount == 3 && p.sceneInfos["Main"]!!.componentCounts["Script"] == 1, "scene facts")
        val text = ImportReport.text(p, false)
        check(text.contains("Ready to import") && text.contains("HIND Project Package") && ImportReport.text(p, true).contains("جاهز للاستيراد"), "preview text (en + ar)")
        val target = tmpDir("imported")
        val r = s.import(target)
        check(r.ok && r.problems.isEmpty(), "HPP imported: ${r.problems}")
        check(File(target, "scenes/Main.hscene").readText() == scene, "scene text identical after round trip")
        check(File(assets, "ship.glb").readBytes().contentEquals(File(target, "assets/ship.glb").readBytes()), "asset bytes identical")
        check(ProjectStore.startScene(target) == "Level2" && ProjectStore.cfgGet(target, "gameName") == "Round Trip", "project.cfg restored")
        // run it
        val log = runProject(target, "Main", 3)
        check(log.contains("I:tick"), "imported scripted scene runs in the engine: $log")
        Native.setPlay(false)
    }

    println("[importer: HPP validation]")
    run {   // tampered asset
        val files = HashMap<String, ByteArray>()
        java.util.zip.ZipFile(hpp).use { z -> for (e in z.entries()) files[e.name] = z.getInputStream(e).readBytes() }
        val bad = HashMap(files); bad["assets/hero.png"] = png(8, 8, 0x00FF00)
        open(bad).use { check(it.plan.has("asset.hash") && it.plan.canImport, "tampered asset detected, import still possible") }
        val missing = HashMap(files); missing.remove("assets/boom.wav")
        open(missing).use { check(it.plan.has("asset.missing"), "asset missing from archive detected") }
        val newer = HashMap(files); newer[PackageFormat.MANIFEST] = t(String(files[PackageFormat.MANIFEST]!!).replace("\"minVersion\": \"0.3.5\"", "\"minVersion\": \"9.0.0\""))
        open(newer).use { check(it.plan.has("manifest.engine") && !it.plan.canImport, "package needing a newer engine is refused: ${it.plan.dump()}") }
        val fv = HashMap(files); fv[PackageFormat.MANIFEST] = t(String(files[PackageFormat.MANIFEST]!!).replace("\"formatVersion\": 1", "\"formatVersion\": 7"))
        open(fv).use { check(it.plan.has("manifest.formatVersion") && !it.plan.canImport, "newer package format refused") }
        val broken = HashMap(files); broken[PackageFormat.MANIFEST] = t("{ not json")
        open(broken).use { check(it.plan.has("manifest.invalid") && !it.plan.canImport, "invalid manifest refused") }
        val wrongFmt = HashMap(files); wrongFmt[PackageFormat.MANIFEST] = t("{\"format\":\"something-else\",\"formatVersion\":1}")
        open(wrongFmt).use { check(it.plan.has("manifest.invalid"), "wrong format name refused") }
        val future = HashMap(files); future["scenes/Main.hscene"] = t(String(files["scenes/Main.hscene"]!!) + "G\t9\t0\t1\t0,0,0\t0,0,0\t1,1,1\tX\tUntagged\nC\t9\tHologram\tx=1\n")
        open(future).use { check(it.plan.has("scene.component") && it.plan.dump().contains("needs a newer HIND ENGINE"), "component from a future engine reported") }
        val relink = HashMap(files); relink["scenes/Main.hscene"] = t(String(files["scenes/Main.hscene"]!!).replace("asset=ship.glb", "asset=models/SHIP.GLB"))
        open(relink).use { check(it.plan.errors().none { e -> e.code == "asset.missing" && e.message.contains("SHIP") } && it.plan.bindings.any { b -> b.contains("re-linked") }, "wrong-case / wrong-folder reference re-linked automatically") }
    }
    runImporterTests2()
}


private val GAME3D = """
{ "format": "hind-game", "version": 1, "name": "Crate Runner", "author": "AI", "startScene": "Main",
  "settings": { "package": "com.example.crate", "orientation": "landscape" },
  "scenes": [ { "name": "Main",
    "environment": { "skyTop": [0.1, 0.3, 0.7], "exposure": 1.2, "fog": true, "bloom": false },
    "objects": [
      { "name": "Ground", "primitive": "Plane", "color": "#406040", "scale": [30, 1, 30] },
      { "name": "Sun", "components": [ { "type": "Light", "kind": "Sun", "intensity": 1 } ], "rotation": [40, 30, 0], "position": [0, 6, 0] },
      { "name": "Start", "tag": "Player", "components": [ { "type": "PlayerController", "speed": 6 } ], "position": [0, 0, 8] },
      { "name": "Crate", "model": "models/crate.glb", "position": [2, 0.5, 0], "script": "scripts/spin.lua", "components": [ { "type": "Rigidbody", "mass": 2 } ] },
      { "name": "Hatch", "parent": "Crate", "position": [0, 1, 0], "primitive": "Cube", "color": [1, 0.5, 0] },
      { "name": "Door", "position": [0, 1, 0], "components": [ { "type": "Animator", "loop": true, "keyframes": [
          { "time": 0, "position": [0, 1, 0] }, { "time": 1, "position": [3, 1, 0] } ] } ], "primitive": "Cube" },
      { "name": "Fire", "components": [ { "type": "ParticleSystem", "rate": 50, "startColor": "#ff8800" } ] },
      { "name": "Boom", "components": [ { "type": "AudioSource", "clip": "boom.wav", "loop": true } ] }
    ] },
    { "name": "Win", "objects": [ { "name": "Trophy", "primitive": "Sphere" } ] } ],
  "prefabs": [ { "name": "Bullet", "objects": [ { "name": "Bullet", "primitive": "Sphere", "scale": [0.2, 0.2, 0.2], "components": [ { "type": "Rigidbody" } ] } ] } ]
}"""

private fun runImporterTests2() {
    println("[importer: hind-game.json (AI generated 3D game)]")
    val spin = "local n = 0\nfunction onStart() log('crate ready', self:getName()) end\nfunction onUpdate(dt) n = n + 1; self:setRotation(0, n, 0); if n == 5 then local b = instantiate('Bullet', 0, 3, 0); log('bullet', b:getName()) end; if n == 8 then loadScene('Win') end end\n"
    val files = mapOf("hind-game.json" to t(GAME3D), "models/crate.glb" to quadGlb(), "scripts/spin.lua" to t(spin), "boom.wav" to wav())
    open(files, "crate.zip").use { s ->
        val p = s.plan
        check(p.kind == ProjectKind.GAME_JSON && p.canImport && p.errors().isEmpty(), "game json analysed: ${p.dump()}")
        check(p.name == "Crate Runner" && p.scenes.map { it.name } == listOf("Main", "Win") && p.startScene == "Main", "scenes / start")
        check(p.bindings.any { it.contains("models/crate.glb") && it.contains("crate.glb") } && p.bindings.any { it.contains("scripts/spin.lua") }, "paths resolved to flat assets: ${p.bindings}")
        check(p.files.any { it.dest == "assets/Bullet.hprefab" } && p.files.any { it.dest == "assets/crate.glb" }, "prefab generated, model copied")
        check(p.components.containsAll(listOf("Light", "PlayerController", "Rigidbody", "Animator", "ParticleSystem", "AudioSource", "Script", "ModelRenderer")), "components detected ${p.components}")
        check(p.minEngineVersion == "0.3.4" && "particles" in p.features && "physics" in p.features, "min version ${p.minEngineVersion}")
        check(p.sceneInfos["Main"]!!.objectCount == 8, "object count")
        val target = tmpDir("crate")
        val r = s.import(target)
        check(r.ok && r.problems.isEmpty(), "imported: ${r.problems}")
        val log = runProject(target, "Main", 12)
        check(log.contains("I:crate ready  Crate"), "script ran: $log")
        check(log.contains("I:bullet  Bullet"), "instantiate() of the generated prefab works: $log")
        check(Native.str(Native.takeSceneRequest()) == "Win", "loadScene('Win') requested")
        val tree = parseTree()
        check(tree.first { it.name == "Hatch" }.depth == 1 && tree.first { it.name == "Hatch" }.parent == tree.first { it.name == "Crate" }.id, "parent by name resolved")
        Native.setPlay(false)
        Native.clear(); Native.deserialize(Native.bytes(File(target, "scenes/Main.hscene").readText()), true)
        val env = Native.str(Native.describeEnv())
        check(env.contains("P\tfog\tb\t1") && env.contains("P\tbloom\tb\t0") && env.contains("P\texposure\tf\t1.2"), "environment imported")
        val ground = parseDescribe(Native.str(Native.describe(parseTree().first { it.name == "Ground" }.id)))!!.comps[1]
        check(ground.props.first { it.key == "color" }.value.startsWith("0.2509") , "#406040 color converted: ${ground.props.first { it.key == "color" }.value}")
        val door = parseDescribe(Native.str(Native.describe(parseTree().first { it.name == "Door" }.id)))!!.comps.first { it.name == "Animator" }
        check(door.props.first { it.key == "keys" }.value == "2 keys / 1.00 s", "Animator keyframes imported")
    }
    println("[importer: broken AI project reports every problem]")
    val bad = """{ "version": 1, "scenes": [ { "name": "Main", "environment": { "exposure": 99, "nothing": 1 }, "objects": [
        { "name": "A", "parent": "B", "components": [ { "type": "Rigidbody", "mass": -5, "wobble": 1 }, { "type": "Teleporter" }, { "type": "Light", "kind": "Laser" } ] },
        { "name": "B", "parent": "A", "model": "missing.glb" },
        { "name": "C", "parent": "Nobody", "script": "nope.lua", "components": [ { "type": "SpriteRenderer", "image": "ghost.png", "color": "red" } ] } ] } ] }"""
    open(mapOf("hind-game.json" to t(bad))).use { s ->
        val p = s.plan
        check(p.canImport, "still importable (problems are per-component)")
        for (code in listOf("game.unknownComponent", "game.property", "game.value", "game.parent", "game.cycle", "asset.missing", "game.envProp")) check(p.has(code), "reports $code")
        check(p.issues.any { it.code == "game.clamp" && it.message.contains("mass") }, "clamped mass reported")
        check(p.errors().count { it.code == "asset.missing" } >= 3, "all three missing files reported (${p.errors().count { it.code == "asset.missing" }})")
        val t = s.import(tmpDir("bad"))
        check(t.ok, "imports with problems: ${t.problems}")
        Native.clear(); check(Native.deserialize(Native.bytes(s.plan.scenes[0].text), true) && Native.count() == 3, "engine still loads the broken-but-sanitised scene")
    }
    open(mapOf("hind-game.json" to t("{ nope"))).use { check(it.plan.has("game.json") && !it.plan.canImport, "invalid JSON refused") }
    open(mapOf("hind-game.json" to t("{\"version\": 5, \"scenes\": []}"))).use { check(it.plan.has("game.version") && !it.plan.canImport, "future version refused") }
    open(mapOf("hind-game.json" to t("{\"scenes\": []}"))).use { check(it.plan.has("game.noScenes") && !it.plan.canImport, "no scenes refused") }

    println("[importer: 2D game]")
    val game2d = """{ "version": 1, "name": "Pixel Hop", "scenes": [ { "name": "Level", "environment": { "camera2D": true, "orthoSize": 4 }, "objects": [
        { "name": "Hero", "sprite": "img/hero.png", "components": [ { "type": "SpriteRenderer", "pixelsPerUnit": 16, "filter": "Pixel", "sortOrder": 2 }, { "type": "Rigidbody", "mass": 1 }, { "type": "BoxCollider" }, { "type": "Script", "file": "hero.lua" } ], "position": [0, 3, 0] },
        { "name": "Floor", "sprite": "img/tile.png", "scale": [10, 1, 1], "position": [0, -1, 0], "components": [ { "type": "BoxCollider" } ] } ] } ] }"""
    val hero = "function onUpdate(dt) Camera.setPosition(self:getPosition()); if Input.moveX > 0 then self:translate(2*dt, 0, 0) end end\nfunction onStart() log('2d start') end\n"
    open(mapOf("hind-game.json" to t(game2d), "img/hero.png" to png(16, 16, 0x30FF30), "img/tile.png" to png(32, 8), "hero.lua" to t(hero))).use { s ->
        val p = s.plan
        check(p.canImport && p.errors().isEmpty() && p.settings["dimension"] == "2D" && "2d" in p.features, "2D project analysed: ${p.dump()} ${p.settings}")
        check(p.minEngineVersion == "0.3.5", "2D needs 0.3.5")
        val dir = tmpDir("hop"); check(s.import(dir).ok, "2D import ok")
        val log = runProject(dir, "Level", 1)
        check(log.contains("I:2d start"), "2D scene starts: $log")
        Native.moveInput(1f, 0f)
        for (i in 0 until 90) Native.step(1f / 60f)
        val hp = readPos("Hero")
        check(hp[1] < 3.0 && hp[1] > -1.0 && hp[0] > 1.0, "hero fell under physics and walked right: $hp")
        Native.setPlay(false)
    }
    runImporterTests3()
}


private fun objText(): String = """
mtllib crate.mtl
o Crate
v -1 0 -1
v 1 0 -1
v 1 0 1
v -1 0 1
v 0 2 0
vt 0 0
vt 1 0
vt 1 1
vt 0 1
vt 0.5 0.5
vn 0 -1 0
vn 0 0.4 -0.9
usemtl wood
f 1/1/1 2/2/1 3/3/1 4/4/1
usemtl plain
f 1/1 2/2 5/5
f 2 3 5
f -3 -2 -1
"""

private fun gltfWithExternalFiles(): Triple<String, ByteArray, ByteArray> {
    val bin = java.nio.ByteBuffer.allocate(48 + 48 + 12).order(java.nio.ByteOrder.LITTLE_ENDIAN)
    floatArrayOf(-0.5f, 0f, -0.5f, 0.5f, 0f, -0.5f, 0.5f, 1f, 0.5f, -0.5f, 1f, 0.5f).forEach { bin.putFloat(it) }
    floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 0f, 0f, 1f, 0f, 0f, 1f).forEach { bin.putFloat(it) }
    shortArrayOf(0, 1, 2, 0, 2, 3).forEach { bin.putShort(it) }
    val json = mapOf("asset" to mapOf("version" to "2.0"), "scene" to 0, "scenes" to listOf(mapOf("nodes" to listOf(0))), "nodes" to listOf(mapOf("mesh" to 0)),
        "meshes" to listOf(mapOf("primitives" to listOf(mapOf("attributes" to mapOf("POSITION" to 0, "NORMAL" to 1), "indices" to 2, "material" to 0)))),
        "materials" to listOf(mapOf("pbrMetallicRoughness" to mapOf("baseColorTexture" to mapOf("index" to 0)))),
        "textures" to listOf(mapOf("source" to 0)), "images" to listOf(mapOf("uri" to "tex/tower%20skin.png")),
        "accessors" to listOf(mapOf("bufferView" to 0, "componentType" to 5126, "count" to 4, "type" to "VEC3", "min" to listOf(-0.5, 0.0, -0.5), "max" to listOf(0.5, 1.0, 0.5)),
            mapOf("bufferView" to 1, "componentType" to 5126, "count" to 4, "type" to "VEC3"), mapOf("bufferView" to 2, "componentType" to 5123, "count" to 6, "type" to "SCALAR")),
        "bufferViews" to listOf(mapOf("buffer" to 0, "byteOffset" to 0, "byteLength" to 48), mapOf("buffer" to 0, "byteOffset" to 48, "byteLength" to 48), mapOf("buffer" to 0, "byteOffset" to 96, "byteLength" to 12)),
        "buffers" to listOf(mapOf("uri" to "tower.bin", "byteLength" to 108)))
    return Triple(MiniJson.write(json), bin.array(), png(8, 8, 0x8080FF))
}

private fun runImporterTests3() {
    println("[importer: loose files (OBJ + MTL, external glTF, sounds, scripts)]")
    val (gltf, gbin, gpng) = gltfWithExternalFiles()
    val loose = mapOf(
        "models/crate.obj" to t(objText()), "models/crate.mtl" to t("newmtl wood\nKd 0.6 0.4 0.2\nNs 100\nmap_Kd tex\\wood.png\nnewmtl plain\nKd 0.9 0.9 0.9\nd 0.5\n"),
        "models/tex/wood.png" to png(16, 16, 0x996633),
        "models/tower.gltf" to t(gltf), "models/tower.bin" to gbin, "models/tex/tower skin.png" to gpng,
        "ship.glb" to quadGlb(animations = true), "rocket.fbx" to ByteArray(10),
        "audio/bgm_theme.wav" to wav(), "audio/explosion.wav" to wav(), "audio/jingle.mid" to ByteArray(4), "ui/button.webp" to ByteArray(4),
        "scripts/main.lua" to t("function onStart() log('main running') end\n"), "scripts/Crate.lua" to t("function onUpdate(dt) self:translate(0, 0, 0) end\n"),
        "scripts/orphan.lua" to t("-- os.execute('nothing')\nlocal s = 'os.exit()'\n"), "scripts/Player.cs" to t("class P : MonoBehaviour {}"))
    open(loose, "pack.zip").use { s ->
        val p = s.plan
        check(p.kind == ProjectKind.GENERIC && p.canImport && p.scenes.size == 1 && p.scenes[0].name == "Main", "loose files assembled into a scene: ${p.dump()}")
        check(p.errors().isEmpty(), "no errors: ${p.errors().map { it.message }}")
        check(p.files.any { it.dest == "assets/crate.glb" && it.action == "convert" } && p.files.any { it.dest == "assets/tower.glb" && it.action == "convert" }, "OBJ and glTF converted to GLB")
        check(p.bindings.any { it.contains("GameManager") && it.contains("main.lua") } && p.bindings.any { it.contains("Crate.lua") && it.contains("'crate'") } && p.bindings.any { it.contains("bgm_theme.wav") }, "auto-binding: ${p.bindings}")
        check(p.unsupported.any { it.contains("rocket.fbx") } && p.unsupported.any { it.contains("button.webp") } && p.unsupported.any { it.contains("jingle.mid") } && p.unsupported.any { it.contains("Player.cs") }, "unsupported files listed: ${p.unsupported}")
        check(p.has("model.animations"), "model with animations warned")
        check(!p.warnings().any { it.where == "orphan.lua" && it.code == "script.blocked" }, "os./io. inside comments and strings do not trigger warnings")
        check(p.issues.any { it.code == "script.unused" && it.where == "orphan.lua" }, "unused script reported")
        val text = ImportReport.text(p, false)
        check(text.contains("Can't be converted") && text.contains("rocket.fbx") && text.contains("Warnings"), "preview lists what can't be converted")
        val dir = tmpDir("loose"); val r = s.import(dir)
        check(r.ok && r.problems.isEmpty(), "imported: ${r.problems}")
        // the converted models are real, loadable glTF: the native loader (tinygltf) must accept them
        Native.clear(); Native.setAssetRoot(Native.bytes(File(dir, "assets").absolutePath))
        check(Native.deserialize(Native.bytes(File(dir, "scenes/Main.hscene").readText()), true), "scene loads")
        val failed = Native.preloadModels()
        check(failed == 0, "native engine loads every converted model (failed=$failed, ${Native.str(Native.getModelError())})")
        val glb = Glb.readJson(File(dir, "assets/crate.glb").readBytes())!!
        val info = ModelInspector.inspect(glb)
        check(info.meshes == 1 && info.materials == 2 && info.images == 1, "OBJ -> GLB structure: meshes=${info.meshes} materials=${info.materials} images=${info.images}")
        val tower = Glb.readJson(File(dir, "assets/tower.glb").readBytes())!!
        check(ModelInspector.inspect(tower).externalUris.isEmpty() && ModelInspector.inspect(tower).images == 1, "glTF is self-contained (no external uris)")
        val log = runProject(dir, "Main", 3)
        check(log.contains("I:main running"), "entry script runs: $log")
        Native.setPlay(false)
    }
    open(mapOf("a.gltf" to t(gltf), "a.bin" to gbin)).use { check(it.plan.errors().any { e -> e.message.contains("tower skin") || e.message.contains("missing files") }, "glTF with a missing texture file reported") }
    open(mapOf("b.obj" to t("o x\n# nothing"))).use { check(it.plan.has("model.obj") && !it.plan.canImport, "OBJ without faces reported") }

    println("[importer: scripts are checked against the HIND API]")
    val scripts = """{ "version": 1, "scenes": [ { "name": "Main", "objects": [
        { "name": "Hero", "script": "a.lua" }, { "name": "B", "script": "b.lua" }, { "name": "C", "script": "c.lua" }, { "name": "D", "script": "d.lua" } ] } ] }"""
    val sfiles = mapOf("hind-game.json" to t(scripts),
        "a.lua" to t("function onUpdate() transform.position = Vector3(1,2,3) end\n"),
        "b.lua" to t("function onUpdate() os.execute('rm -rf /'); self:rotate(1); local x = Time.deltaTime; if Input.GetKey('w') then end end\n"),
        "c.lua" to t("function onStart(  \n"),
        "d.lua" to t("function onStart() loadScene('Nope'); instantiate('Ghost'); find('Hero'); find('Missing') end\n"))
    open(sfiles).use { s ->
        val p = s.plan
        for (code in listOf("script.foreignApi", "script.blocked", "script.unknownMethod", "script.unknownField", "script.syntax", "script.scene", "script.prefab", "script.find")) check(p.has(code), "script check reports $code")
        check(p.issues.count { it.code == "script.find" } == 1, "find('Hero') is fine, find('Missing') is reported")
        check(p.canImport, "still importable")
    }

    println("[importer: Unity project conversion]")
    val sg = "5d0e0d0e0d0e0d0e0d0e0d0e0d0e0d01"; val matG = "5d0e0d0e0d0e0d0e0d0e0d0e0d0e0d02"; val sndG = "5d0e0d0e0d0e0d0e0d0e0d0e0d0e0d03"; val cs = "5d0e0d0e0d0e0d0e0d0e0d0e0d0e0d04"
    val fbx = "5d0e0d0e0d0e0d0e0d0e0d0e0d0e0d05"; val spr = "5d0e0d0e0d0e0d0e0d0e0d0e0d0e0d06"
    fun meta(g: String, extra: String = "") = t("fileFormatVersion: 2\nguid: $g\n$extra")
    val prim = "0000000000000000e000000000000000"
    val main = """%YAML 1.1
%TAG !u! tag:unity3d.com,2011:
--- !u!1 &100
GameObject:
  m_Name: Cube
  m_TagString: Untagged
  m_IsActive: 1
  m_Component:
  - component: {fileID: 101}
  - component: {fileID: 102}
  - component: {fileID: 103}
  - component: {fileID: 104}
  - component: {fileID: 105}
  - component: {fileID: 106}
--- !u!4 &101
Transform:
  m_GameObject: {fileID: 100}
  m_LocalRotation: {x: 0, y: 0, z: 0, w: 1}
  m_LocalPosition: {x: 1, y: 0.5, z: 4}
  m_LocalScale: {x: 1, y: 1, z: 1}
  m_Father: {fileID: 0}
--- !u!33 &102
MeshFilter:
  m_GameObject: {fileID: 100}
  m_Mesh: {fileID: 10202, guid: $prim, type: 0}
--- !u!23 &103
MeshRenderer:
  m_GameObject: {fileID: 100}
  m_Materials:
  - {fileID: 2100000, guid: $matG, type: 2}
--- !u!65 &104
BoxCollider:
  m_GameObject: {fileID: 100}
  m_Size: {x: 1, y: 2, z: 1}
  m_Center: {x: 0, y: 0, z: 0.5}
--- !u!54 &105
Rigidbody:
  m_GameObject: {fileID: 100}
  m_Mass: 3
  m_Drag: 0.5
  m_UseGravity: 1
  m_IsKinematic: 0
--- !u!114 &106
MonoBehaviour:
  m_GameObject: {fileID: 100}
  m_Script: {fileID: 11500000, guid: $cs, type: 3}
--- !u!1 &200
GameObject:
  m_Name: Child
  m_IsActive: 0
  m_Component:
  - component: {fileID: 201}
  - component: {fileID: 202}
--- !u!4 &201
Transform:
  m_GameObject: {fileID: 200}
  m_LocalRotation: {x: 0, y: 0.7071068, z: 0, w: 0.7071068}
  m_LocalPosition: {x: 0, y: 2, z: 1}
  m_LocalScale: {x: 1, y: 1, z: 1}
  m_Father: {fileID: 101}
--- !u!33 &202
MeshFilter:
  m_GameObject: {fileID: 200}
  m_Mesh: {fileID: 10207, guid: $prim, type: 0}
--- !u!1 &300
GameObject:
  m_Name: Sun
  m_Component:
  - component: {fileID: 301}
  - component: {fileID: 302}
--- !u!4 &301
Transform:
  m_GameObject: {fileID: 300}
  m_LocalRotation: {x: 0.4226183, y: 0, z: 0, w: 0.9063078}
  m_LocalPosition: {x: 0, y: 10, z: 0}
  m_LocalScale: {x: 1, y: 1, z: 1}
  m_Father: {fileID: 0}
--- !u!108 &302
Light:
  m_GameObject: {fileID: 300}
  m_Type: 1
  m_Color: {r: 1, g: 0.9, b: 0.8, a: 1}
  m_Intensity: 1.5
--- !u!1 &500
GameObject:
  m_Name: Ship
  m_Component:
  - component: {fileID: 501}
  - component: {fileID: 502}
--- !u!4 &501
Transform:
  m_GameObject: {fileID: 500}
  m_LocalRotation: {x: 0, y: 0, z: 0, w: 1}
  m_LocalPosition: {x: 3, y: 0, z: -4}
  m_LocalScale: {x: 2, y: 2, z: 2}
  m_Father: {fileID: 0}
--- !u!33 &502
MeshFilter:
  m_GameObject: {fileID: 500}
  m_Mesh: {fileID: 4300000, guid: $sg, type: 3}
--- !u!1 &600
GameObject:
  m_Name: Rocket
  m_Component:
  - component: {fileID: 601}
  - component: {fileID: 602}
--- !u!4 &601
Transform:
  m_GameObject: {fileID: 600}
  m_LocalRotation: {x: 0, y: 0, z: 0, w: 1}
  m_LocalPosition: {x: 0, y: 0, z: 0}
  m_LocalScale: {x: 1, y: 1, z: 1}
  m_Father: {fileID: 0}
--- !u!33 &602
MeshFilter:
  m_GameObject: {fileID: 600}
  m_Mesh: {fileID: 4300000, guid: $fbx, type: 3}
--- !u!1 &700
GameObject:
  m_Name: Speaker
  m_Component:
  - component: {fileID: 701}
  - component: {fileID: 702}
  - component: {fileID: 703}
--- !u!4 &701
Transform:
  m_GameObject: {fileID: 700}
  m_LocalRotation: {x: 0, y: 0, z: 0, w: 1}
  m_LocalPosition: {x: -2, y: 1, z: 0}
  m_LocalScale: {x: 1, y: 1, z: 1}
  m_Father: {fileID: 0}
--- !u!82 &702
AudioSource:
  m_GameObject: {fileID: 700}
  m_audioClip: {fileID: 8300000, guid: $sndG, type: 3}
  m_PlayOnAwake: 1
  Loop: 1
  m_Volume: 0.8
--- !u!218 &703
Terrain:
  m_GameObject: {fileID: 700}
--- !u!1001 &900
PrefabInstance:
  m_Modification: {}
"""
    val level2 = """--- !u!1 &10
GameObject:
  m_Name: Main Camera
  m_Component:
  - component: {fileID: 11}
  - component: {fileID: 12}
--- !u!4 &11
Transform:
  m_GameObject: {fileID: 10}
  m_LocalRotation: {x: 0, y: 0, z: 0, w: 1}
  m_LocalPosition: {x: 0, y: 0, z: -10}
  m_LocalScale: {x: 1, y: 1, z: 1}
  m_Father: {fileID: 0}
--- !u!20 &12
Camera:
  m_GameObject: {fileID: 10}
  orthographic: 1
  orthographic size: 3.5
--- !u!1 &20
GameObject:
  m_Name: Hero
  m_Component:
  - component: {fileID: 21}
  - component: {fileID: 22}
  - component: {fileID: 23}
  - component: {fileID: 24}
--- !u!4 &21
Transform:
  m_GameObject: {fileID: 20}
  m_LocalRotation: {x: 0, y: 0, z: 0, w: 1}
  m_LocalPosition: {x: 1, y: 2, z: 5}
  m_LocalScale: {x: 1, y: 1, z: 1}
  m_Father: {fileID: 0}
--- !u!212 &22
SpriteRenderer:
  m_GameObject: {fileID: 20}
  m_Sprite: {fileID: 21300000, guid: $spr, type: 3}
  m_Color: {r: 1, g: 0.5, b: 0.5, a: 1}
  m_FlipX: 1
  m_SortingOrder: 3
--- !u!50 &23
Rigidbody2D:
  m_GameObject: {fileID: 20}
  m_Mass: 2
  m_GravityScale: 1
  m_BodyType: 0
--- !u!61 &24
BoxCollider2D:
  m_GameObject: {fileID: 20}
  m_Size: {x: 1, y: 2}
  m_Offset: {x: 0, y: 0.5}
"""
    val unity = mapOf(
        "ProjectSettings/ProjectVersion.txt" to t("m_EditorVersion: 2022.3.1f1\n"), "ProjectSettings/ProjectSettings.asset" to t("PlayerSettings:\n  productName: Space Test\n"),
        "ProjectSettings/EditorBuildSettings.asset" to t("EditorBuildSettings:\n  m_Scenes:\n  - enabled: 1\n    path: Assets/Scenes/Level2.unity\n  - enabled: 1\n    path: Assets/Scenes/Main.unity\n"),
        "Assets/Scenes/Main.unity" to t(main), "Assets/Scenes/Level2.unity" to t(level2),
        "Assets/Models/ship.glb" to quadGlb(), "Assets/Models/ship.glb.meta" to meta(sg), "Assets/Models/rocket.fbx" to ByteArray(4), "Assets/Models/rocket.fbx.meta" to meta(fbx),
        "Assets/Materials/Red.mat" to t("Material:\n  m_SavedProperties:\n    m_Floats:\n    - _Metallic: 0.5\n    - _Glossiness: 0.25\n    m_Colors:\n    - _Color: {r: 1, g: 0, b: 0, a: 1}\n"),
        "Assets/Materials/Red.mat.meta" to meta(matG), "Assets/Audio/boom.wav" to wav(), "Assets/Audio/boom.wav.meta" to meta(sndG),
        "Assets/Sprites/hero.png" to png(32, 32), "Assets/Sprites/hero.png.meta" to meta(spr, "TextureImporter:\n  spritePixelsToUnits: 32\n"),
        "Assets/Scripts/Player.cs" to t("public class Player : MonoBehaviour {}"), "Assets/Scripts/Player.cs.meta" to meta(cs),
        "Library/cache.bin" to ByteArray(100))
    open(unity, "SpaceTest.zip").use { s ->
        val p = s.plan
        check(p.kind == ProjectKind.UNITY && p.canImport && p.scenes.size == 2, "Unity project converted: ${p.dump()}")
        check(p.name == "Space Test" && p.startScene == "Scenes_Level2", "name + start scene from build settings: ${p.name} / ${p.startScene}")
        check(p.files.none { it.origin.startsWith("Library/") } && p.files.any { it.dest == "assets/ship.glb" } && p.files.any { it.dest == "assets/hero.png" }, "assets collected, Library ignored")
        check(p.unsupported.any { it.contains("Player.cs") } && p.unsupported.any { it.contains("Terrain") } && p.unsupported.any { it.contains("prefab instance") } && p.unsupported.any { it.contains("rocket.fbx") }, "what can't be converted is listed: ${p.unsupported}")
        check(p.errors().any { it.code == "asset.missing" && it.message.contains("Rocket") }, "FBX mesh reported as missing for 'Rocket'")
        val dir = tmpDir("unity"); check(s.import(dir).ok, "Unity import")
        Native.clear(); Native.setAssetRoot(Native.bytes(File(dir, "assets").absolutePath))
        Native.deserialize(Native.bytes(File(dir, "scenes/Scenes_Main.hscene").readText()), true)
        check(Native.preloadModels() == 0, "converted scene's models load")
        val tree = parseTree()
        check(tree.first { it.name == "Child" }.parent == tree.first { it.name == "Cube" }.id && !tree.first { it.name == "Child" }.active, "hierarchy + inactive flag")
        check(readPos("Cube").let { Math.abs(it[2] - (-4.0)) < 1e-6 && Math.abs(it[1] - 0.5) < 1e-6 }, "Unity z axis mirrored: ${readPos("Cube")}")
        check(readPos("Ship").let { Math.abs(it[2] - 4.0) < 1e-6 }, "Ship z mirrored")
        check(Math.abs(readRot("Child")[1] - (-90.0)) < 0.01, "Unity +90 deg about Y becomes -90 in the right-handed engine: ${readRot("Child")}")
        val cubeD = parseDescribe(Native.str(Native.describe(tree.first { it.name == "Cube" }.id)))!!
        val mr = cubeD.comps.first { it.name == "MeshRenderer" }
        check(mr.props.first { it.key == "color" }.value == "1,0,0" && mr.props.first { it.key == "metallic" }.value == "0.5" && mr.props.first { it.key == "roughness" }.value == "0.75", "material colour / metallic / smoothness converted")
        check(cubeD.comps.first { it.name == "Rigidbody" }.props.first { it.key == "mass" }.value == "3", "Rigidbody mass")
        val bc = cubeD.comps.first { it.name == "BoxCollider" }
        check(bc.props.first { it.key == "autoFit" }.value == "0" && bc.props.first { it.key == "size" }.value == "1,2,1" && bc.props.first { it.key == "center" }.value == "0,0,-0.5", "BoxCollider size / center (z mirrored)")
        val sunId = tree.first { it.name == "Sun" }.id
        val sunRot = readRot("Sun")
        val m = RotMath.fromEuler(sunRot[0], sunRot[1], sunRot[2])
        val dirX = -m[0][1]; val dirY = -m[1][1]; val dirZ = -m[2][1]          // our light shines along local -Y
        check(Math.abs(dirX) < 1e-3 && Math.abs(dirY - (-Math.sin(Math.toRadians(50.0)))) < 1e-3 && Math.abs(dirZ - (-Math.cos(Math.toRadians(50.0)))) < 1e-3, "directional light direction preserved: ($dirX,$dirY,$dirZ)")
        check(parseDescribe(Native.str(Native.describe(sunId)))!!.comps.first { it.name == "Light" }.props.first { it.key == "kind" }.value == "2", "Directional -> Sun")
        check(parseDescribe(Native.str(Native.describe(tree.first { it.name == "Speaker" }.id)))!!.comps.any { it.name == "AudioSource" }, "AudioSource converted")
        Native.clear()
        Native.deserialize(Native.bytes(File(dir, "scenes/Scenes_Level2.hscene").readText()), true)
        val env = Native.str(Native.describeEnv())
        check(env.contains("P\tcamera2D\tb\t1") && env.contains("P\torthoSize\tf\t3.5"), "orthographic camera -> camera2D: $env")
        val hero = parseDescribe(Native.str(Native.describe(parseTree().first { it.name == "Hero" }.id)))!!
        val sp = hero.comps.first { it.name == "SpriteRenderer" }
        check(sp.props.first { it.key == "pixelsPerUnit" }.value == "32" && sp.props.first { it.key == "flipX" }.value == "1" && sp.props.first { it.key == "sortOrder" }.value == "3", "sprite settings (ppu from .meta)")
        check(hero.comps.any { it.name == "Rigidbody" } && hero.comps.first { it.name == "BoxCollider" }.props.first { it.key == "size" }.value == "1,2,0.2", "2D physics converted")
        val log = runProject(dir, "Scenes_Main", 30)
        check(Native.count() >= 5, "converted Unity scene runs ($log)")
        Native.setPlay(false)
    }
    runImporterTests4()
}

private fun runImporterTests4() {
    println("[importer: Godot project conversion]")
    val main = """[gd_scene load_steps=5 format=3 uid="uid://abc"]

[ext_resource type="PackedScene" path="res://models/ship.glb" id="1_ship"]
[ext_resource type="AudioStream" path="res://boom.wav" id="2_snd"]
[ext_resource type="Script" path="res://player.gd" id="3_scr"]

[sub_resource type="BoxMesh" id="BoxMesh_a"]
size = Vector3(2, 1, 3)

[sub_resource type="StandardMaterial3D" id="Mat_a"]
albedo_color = Color(0.2, 0.4, 0.8, 1)
metallic = 0.3
roughness = 0.6

[sub_resource type="BoxShape3D" id="Shape_a"]
size = Vector3(2, 1, 3)

[node name="Root" type="Node3D"]

[node name="Box" type="RigidBody3D" parent="."]
transform = Transform3D(1, 0, 0, 0, 1, 0, 0, 0, 1, 1, 2, -3)
mass = 4.0
script = ExtResource("3_scr")

[node name="Mesh" type="MeshInstance3D" parent="Box"]
mesh = SubResource("BoxMesh_a")
material_override = SubResource("Mat_a")

[node name="Shape" type="CollisionShape3D" parent="Box"]
shape = SubResource("Shape_a")

[node name="Sun" type="DirectionalLight3D" parent="."]
transform = Transform3D(1, 0, 0, 0, 0.866, 0.5, 0, -0.5, 0.866, 0, 5, 0)
light_energy = 1.2

[node name="Boom" type="AudioStreamPlayer3D" parent="."]
stream = ExtResource("2_snd")
autoplay = true

[node name="Cam" type="Camera3D" parent="."]

[node name="Ship" parent="." instance=ExtResource("1_ship")]
transform = Transform3D(2, 0, 0, 0, 2, 0, 0, 0, 2, -4, 0, 1)

[node name="Inst" parent="." instance=ExtResource("9_missing")]
"""
    val level2d = """[gd_scene format=3]

[ext_resource type="Texture2D" path="res://hero.png" id="1_h"]

[node name="World" type="Node2D"]

[node name="Hero" type="Sprite2D" parent="."]
position = Vector2(100, -50)
texture = ExtResource("1_h")

[node name="Camera" type="Camera2D" parent="."]
"""
    val godot = mapOf("project.godot" to t("config_version=5\n[application]\nconfig/name=\"Godot Test\"\nrun/main_scene=\"res://main.tscn\"\n[display]\nwindow/size/viewport_height=720\n"),
        "main.tscn" to t(main), "level2d.tscn" to t(level2d), "models/ship.glb" to quadGlb(), "boom.wav" to wav(), "hero.png" to png(16, 16), "player.gd" to t("extends RigidBody3D"),
        ".godot/imported/x.bin" to ByteArray(5), "shader.gdshader" to t("shader_type spatial;"),
        "ui.tscn" to t("""[gd_scene format=3]

[node name="UI" type="CanvasLayer"]

[node name="Title" type="Label" parent="."]
position = Vector2(100, 50)
size = Vector2(300, 40)
text = "Score: 0"
horizontal_alignment = 1

[node name="Start" type="Button" parent="."]
offset_left = 100.0
offset_top = 120.0
offset_right = 300.0
offset_bottom = 180.0
text = "Start"

[node name="Back" type="ColorRect" parent="."]
position = Vector2(0, 0)
size = Vector2(50, 50)
color = Color(1, 0, 0, 0.5)

[node name="Box" type="VBoxContainer" parent="."]
"""))
    open(godot, "godot.zip").use { s ->
        val p = s.plan
        check(p.kind == ProjectKind.GODOT && p.canImport && p.scenes.map { it.name }.toSet() == setOf("main", "level2d", "ui"), "Godot project converted: ${p.dump()}")
        check(p.name == "Godot Test" && p.startScene == "main", "name + main scene")
        check(p.unsupported.any { it.contains("player.gd") } && p.unsupported.any { it.contains("instanced sub-scene") } && p.unsupported.any { it.contains("gdshader") }, "GDScript / instances / shaders listed: ${p.unsupported}")
        val dir = tmpDir("godot"); check(s.import(dir).ok, "Godot import")
        Native.clear(); Native.setAssetRoot(Native.bytes(File(dir, "assets").absolutePath))
        Native.deserialize(Native.bytes(File(dir, "scenes/main.hscene").readText()), true)
        check(Native.preloadModels() == 0, "instanced GLB became a loadable ModelRenderer")
        val tree = parseTree()
        check(tree.map { it.name }.containsAll(listOf("Root", "Box", "Mesh", "Sun", "Boom", "Ship")) && tree.none { it.name == "Shape" }, "nodes: ${tree.map { it.name }}")
        check(tree.first { it.name == "Mesh" }.parent == tree.first { it.name == "Box" }.id, "parent paths resolved")
        check(readPos("Box") == listOf(1.0, 2.0, -3.0), "Godot is right-handed: positions kept: ${readPos("Box")}")
        val box = parseDescribe(Native.str(Native.describe(tree.first { it.name == "Box" }.id)))!!
        check(box.comps.first { it.name == "Rigidbody" }.props.first { it.key == "mass" }.value == "4" && box.comps.first { it.name == "BoxCollider" }.props.first { it.key == "size" }.value == "2,1,3", "RigidBody3D + BoxShape3D -> Rigidbody + BoxCollider")
        val mesh = parseDescribe(Native.str(Native.describe(tree.first { it.name == "Mesh" }.id)))!!
        check(mesh.comps[0].props.first { it.key == "scl" }.value == "2,1,3" && mesh.comps.first { it.name == "MeshRenderer" }.props.first { it.key == "color" }.value == "0.2,0.4,0.8", "BoxMesh size -> scale, material colour")
        val r = readRot("Sun"); val m = RotMath.fromEuler(r[0], r[1], r[2])
        check(Math.abs(-m[0][1]) < 1e-3 && Math.abs(-m[1][1] - (-0.5)) < 5e-3 && Math.abs(-m[2][1] - (-0.866)) < 5e-3, "light direction (0,-0.5,-0.866) preserved: (${-m[0][1]}, ${-m[1][1]}, ${-m[2][1]})")
        check(readPos("Ship") == listOf(-4.0, 0.0, 1.0) && parseDescribe(Native.str(Native.describe(tree.first { it.name == "Ship" }.id)))!!.comps[0].props.first { it.key == "scl" }.value == "2,2,2", "scale from the transform basis")
        Native.clear(); Native.deserialize(Native.bytes(File(dir, "scenes/level2d.hscene").readText()), true)
        check(Native.str(Native.describeEnv()).contains("P\torthoSize\tf\t3.6") && Native.str(Native.describeEnv()).contains("P\tcamera2D\tb\t1"), "Camera2D -> camera2D, size from the viewport height")
        check(readPos("Hero") == listOf(1.0, 0.5, 0.0), "Sprite2D: 100 px -> 1 unit, y axis flipped: ${readPos("Hero")}")
    }

    run {   // Godot UI controls
        open(godot, "godot.zip").use { s ->
            val dir = tmpDir("godotui"); check(s.import(dir).ok, "Godot UI import")
            Native.clear(); Native.setAssetRoot(Native.bytes(File(dir, "assets").absolutePath))
            Native.deserialize(Native.bytes(File(dir, "scenes/ui.hscene").readText()), true)
            fun ui(name: String) = parseDescribe(Native.str(Native.describe(parseTree().first { it.name == name }.id)))!!.comps.first { it.name == "UIElement" }.props.associate { it.key to it.value }
            val title = ui("Title"); val start = ui("Start"); val back = ui("Back")
            check(title["kind"] == "1" && title["text"] == "Score: 0" && title["x"] == "100" && title["y"] == "50" && title["w"] == "300" && title["align"] == "1" && title["alpha"] == "0", "Label -> text element: $title")
            check(start["kind"] == "2" && start["text"] == "Start" && start["w"] == "200" && start["h"] == "60" && start["x"] == "100", "Button (offsets) -> button element: $start")
            check(back["kind"] == "0" && back["color"] == "1,0,0" && back["alpha"] == "0.5" && back["w"] == "50", "ColorRect -> panel")
            check(s.plan.unsupported.any { it.contains("Box") && it.contains("VBoxContainer") } && s.plan.unsupported.any { it.contains("signals") }, "containers and button signals reported")
            check("ui" in s.plan.features && s.plan.minEngineVersion == "0.3.6", "UI needs 0.3.6: ${s.plan.minEngineVersion}")
        }
    }

    println("[importer: Unreal / web games are reported honestly]")
    open(mapOf("My.uproject" to t("{}"), "Content/Hero.uasset" to ByteArray(10), "Content/Map.umap" to ByteArray(10))).use { s ->
        check(s.plan.kind == ProjectKind.UNREAL && !s.plan.canImport && s.plan.unsupported.any { it.contains("proprietary") } && s.plan.has("unreal.none"), "Unreal-only project refused: ${s.plan.dump()}")
    }
    open(mapOf("My.uproject" to t("{}"), "Content/Hero.uasset" to ByteArray(10), "Content/Exports/tree.glb" to quadGlb())).use { s ->
        check(s.plan.kind == ProjectKind.UNREAL && s.plan.canImport && s.plan.scenes.size == 1 && s.plan.unsupported.any { it.contains("Hero.uasset") || it.contains("proprietary") }, "Unreal project with exported GLB: assets only")
    }
    open(mapOf("index.html" to t("<canvas>"), "js/game.js" to t("const x=1"), "img/player.png" to png(8, 8), "img/enemy.png" to png(8, 8), "audio/hit.wav" to wav())).use { s ->
        val p = s.plan
        check(p.kind == ProjectKind.WEB_GAME && p.canImport && p.unsupported.any { it.contains("JavaScript") } && p.settings["dimension"] == "2D" && p.scenes[0].text.contains("camera2D=1"), "HTML5 game: assets imported as a 2D scene, code reported: ${p.dump()}")
        check(p.files.none { it.dest.endsWith(".js") }, "JavaScript is not imported")
    }

    println("[importer: hostile / broken archives]")
    run {
        val evil = zipOf(mapOf("hind-game.json" to t("{\"version\":1,\"scenes\":[{\"name\":\"M\",\"objects\":[]}]}")), listOf("../evil.txt" to t("x"), "/abs/evil.txt" to t("x"), "C:/win.txt" to t("x"), "a/../../b.txt" to t("x"),
            "__MACOSX/._junk" to t("x"), "assets/.DS_Store" to t("x")))
        ZipSource(evil).use { z -> check(z.rejected.size == 4 && z.entries.map { it.name } == listOf("hind-game.json"), "zip-slip / absolute paths rejected, junk skipped: ${z.rejected.map { it.first }}") }
        ImportSession.open(evil, "evil.zip", luaCheck).use { check(it.plan.issues.count { i -> i.code == "zip.rejected" } == 4, "rejections shown to the user") }
        val bomb = zipOf(mapOf("hind-game.json" to t("{\"version\":1,\"scenes\":[{\"name\":\"M\"}]}"), "big.bin" to ByteArray(12 * 1024 * 1024)))
        ZipSource(bomb).use { z -> check(z.rejected.any { it.second.contains("zip bomb") } && !z.has("big.bin"), "zip bomb rejected") }
        val many = zipOf((0 until 20).associate { "f$it.txt" to t("x") })
        ZipSource(many, maxEntries = 5).use { z -> check(z.rejected.any { it.second.contains("too many files") } && z.entries.size == 5, "entry-count limit") }
        val junk = File.createTempFile("junk", ".zip").apply { writeBytes(ByteArray(500) { (it * 7).toByte() }) }
        ImportSession.open(junk, "junk.zip", luaCheck).use { check(it.plan.has("zip.invalid") && !it.plan.canImport, "a non-ZIP file gives a clear error") }
        val empty = zipOf(emptyMap())
        ImportSession.open(empty, "empty.zip", luaCheck).use { check(it.plan.has("zip.empty") && !it.plan.canImport, "empty archive refused") }
        val nested = zipOf(mapOf("MyGame/hind-game.json" to t("{\"version\":1,\"scenes\":[{\"name\":\"Main\",\"objects\":[{\"name\":\"A\",\"primitive\":\"Cube\"}]}]}")))
        ImportSession.open(nested, "n.zip", luaCheck).use { check(it.plan.kind == ProjectKind.GAME_JSON && it.plan.canImport && it.zip!!.rootPrefix == "MyGame/", "single top-level folder is stripped") }
        // the importer itself refuses to write outside the project
        val plan = ImportPlan(ProjectKind.GENERIC, "x"); plan.scenes.add(PlannedScene("Main", "HIND_SCENE\t2\n"))
        plan.files.add(PlanFile("assets/../escaped.txt", "data", "x", "copy", 1) { t("x") })
        val victim = tmpDir("victim"); val res = ProjectImporter.apply(plan, File(victim, "proj").apply { mkdirs() })
        check(res.problems.any { it.contains("outside assets") } && !File(victim, "proj/escaped.txt").exists() && !File(victim, "escaped.txt").exists(), "path traversal blocked while writing")
        check(!ProjectImporter.apply(ImportPlan(ProjectKind.UNKNOWN, "n"), tmpDir("none")).ok, "empty plan is not imported")
    }

    println("[importer: schema matches the native engine]")
    for ((type, defs) in Schema.components) {
        Native.clear()
        val id = Native.add(9, Native.bytes("T"))
        check(Native.addComponent(id, Native.bytes(type)), "engine knows component $type")
        val comp = parseDescribe(Native.str(Native.describe(id)))!!.comps.first { it.name == type }
        val actual = comp.props.filter { it.key != "keys" }
        check(actual.map { it.key } == defs.map { it.name }, "$type property names/order match: engine=${actual.map { it.key }} schema=${defs.map { it.name }}")
        for ((a, d) in actual.zip(defs)) {
            val same = a.kind == d.kind && (d.kind != 'f' || (Math.abs(a.min - d.min) < 1e-4 && Math.abs(a.max - d.max) < 1e-4)) && (d.kind != 'e' || a.extra.split(',') == d.options)
            if (!same) check(false, "$type.${d.name}: engine kind=${a.kind} range=${a.min}..${a.max} opts=${a.extra} vs schema kind=${d.kind} ${d.min}..${d.max} ${d.options}") else check(true, "")
        }
    }
    Native.clear()
    val envLines = Native.str(Native.describeEnv()).lines().filter { it.startsWith("P\t") }.map { it.split('\t') }
    check(envLines.map { it[1] } == Schema.environment.map { it.name } && envLines.zip(Schema.environment).all { (l, d) -> l[2][0] == d.kind }, "environment schema matches")

    println("[importer: edit + re-export + run]")
    val crate = File.createTempFile("crate", ".zip")
    java.util.zip.ZipOutputStream(crate.outputStream()).use { z -> mapOf("hind-game.json" to t(GAME3D), "models/crate.glb" to quadGlb(), "scripts/spin.lua" to t("function onUpdate(dt) end"), "boom.wav" to wav())
        .forEach { (n, d) -> z.putNextEntry(java.util.zip.ZipEntry(n)); z.write(d); z.closeEntry() } }
    ImportSession.open(crate, "crate.zip", luaCheck).use { s ->
        val dir = tmpDir("editme"); check(s.import(dir).ok, "import for editing")
        Native.clear(); Native.setAssetRoot(Native.bytes(File(dir, "assets").absolutePath))
        Native.deserialize(Native.bytes(File(dir, "scenes/Main.hscene").readText()), true)
        val id = parseTree().first { it.name == "Crate" }.id
        check(Native.setProp(id, 0, Native.bytes("pos"), Native.bytes("7,0.5,-3")), "edit in the engine")
        Native.add(0, Native.bytes("NewCube"))
        ProjectStore.writeScene(dir, "Main", Native.serialize())
        ProjectStore.cfgSet(dir, "gameName", "Crate Runner Edited")
        val out = File.createTempFile("reexp", ".hpp")
        val m = PackageWriter.export(dir, out)
        check(m.name == "Crate Runner Edited" && m.scenes.first { it.name == "Main" }.objects == 9 && m.assets.any { it.path == "assets/Bullet.hprefab" }, "re-exported manifest reflects the edit")
        ImportSession.open(out, "re.hpp", luaCheck).use { s2 ->
            check(s2.plan.errors().isEmpty() && s2.plan.canImport, "re-exported package is clean: ${s2.plan.dump()}")
            val dir2 = tmpDir("again"); check(s2.import(dir2).ok, "re-import")
            Native.clear(); Native.setAssetRoot(Native.bytes(File(dir2, "assets").absolutePath))
            Native.deserialize(Native.bytes(File(dir2, "scenes/Main.hscene").readText()), true)
            check(readPos("Crate")[0] == 7.0 && parseTree().any { it.name == "NewCube" }, "edited scene survives export + import")
            check(File(dir, "assets/crate.glb").readBytes().contentEquals(File(dir2, "assets/crate.glb").readBytes()), "assets unchanged")
        }
    }

    runImporterTests5()
    runImporterTests6()
    runImporterFixes()
    runImporterFuzz()
}

private fun runImporterTests5() {
    println("[importer: Android project export]")
    val template = File(System.getProperty("hind.template") ?: "app/src/main/assets/runtime_template.zip")
    check(template.isFile && template.length() > 100_000, "runtime template present (${template.length()} bytes)")
    val dir = tmpDir("androidgame")
    ProjectStore.scenesDir(dir); val assetsD = ProjectStore.assetsDir(dir)
    File(assetsD, "ship.glb").writeBytes(quadGlb()); File(assetsD, "icon.png").writeBytes(png(64, 64, 0x2060FF)); File(assetsD, "spin.lua").writeText("function onUpdate(dt) end\n")
    ProjectStore.writeScene(dir, "Main", t("HIND_SCENE\t2\nCAM\t35\t25\t12\t0\t0.5\t0\nG\t1\t0\t1\t0,0,0\t0,0,0\t1,1,1\tShip\tUntagged\nC\t1\tModelRenderer\tasset=ship.glb\nC\t1\tScript\tfile=spin.lua\n"))
    for ((k, v) in mapOf("gameName" to "Cool & <Game>", "package" to "com.mystudio.coolgame", "versionName" to "2.1", "versionCode" to "5", "orientation" to "portrait", "icon" to "icon.png")) ProjectStore.cfgSet(dir, k, v)
    val out = File.createTempFile("android_export", ".zip")
    val r = AndroidExport.build(template, dir, out)
    check(r.ok && r.problems.isEmpty(), "export succeeded: ${r.problems} ${r.notes}")
    java.util.zip.ZipFile(out).use { z ->
        fun text(n: String) = String(z.getInputStream(z.getEntry(n) ?: error("missing $n")).readBytes(), Charsets.UTF_8)
        val gradle = text("app/build.gradle.kts")
        check(gradle.contains("applicationId = \"com.mystudio.coolgame\"") && gradle.contains("versionCode = 5") && gradle.contains("versionName = \"2.1\""), "applicationId / version patched")
        val mf = text("app/src/main/AndroidManifest.xml")
        check(mf.contains(".GameActivity") && mf.contains("sensorPortrait") && mf.contains("@drawable/game_icon") && !mf.contains("SplashActivity"), "manifest launches the game directly")
        check(text("app/src/main/res/values/strings.xml").contains("Cool &amp; &lt;Game&gt;"), "app name XML-escaped")
        check(z.getEntry("app/src/main/res/drawable-nodpi/game_icon.png") != null, "icon installed")
        for (n in listOf("app/src/main/cpp/engine/Engine.cpp", "app/src/main/cpp/third_party/lua/lvm.c", "app/src/main/cpp/CMakeLists.txt", "app/src/main/java/com/hindstudio/hindengine/GameActivity.kt", ".github/workflows/android.yml", "settings.gradle.kts", "EXPORT_README.md"))
            check(z.getEntry(n) != null, "project contains $n")
        check(z.entries().asSequence().none { it.name.endsWith("runtime_template.zip") || it.name.startsWith("tests/") }, "no recursive template / test files")
        val m = Manifest.parse(text("app/src/main/assets/game/hind.manifest.json"))
        check(m.name == "Cool & <Game>" && m.settings["package"] == "com.mystudio.coolgame" && m.scenes.size == 1 && m.assets.size == 3, "game manifest embedded")
        for (a in m.assets) check(PackageFormat.sha256(z.getInputStream(z.getEntry("app/src/main/assets/game/${a.path}")).readBytes()) == a.sha256, "embedded ${a.path} matches its hash")
        // the embedded game folder is a valid HIND package by itself
        val gameZip = File.createTempFile("game", ".zip")
        ZipOutputStream(gameZip.outputStream()).use { zo -> for (e in z.entries()) if (e.name.startsWith("app/src/main/assets/game/") && !e.isDirectory) { zo.putNextEntry(ZipEntry(e.name.removePrefix("app/src/main/assets/game/"))); zo.write(z.getInputStream(e).readBytes()); zo.closeEntry() } }
        ImportSession.open(gameZip, "game.zip", luaCheck).use { check(it.plan.kind == ProjectKind.HIND_PACKAGE && it.plan.canImport && it.plan.errors().isEmpty(), "embedded game re-imports cleanly: ${it.plan.dump()}") }
    }
    for ((pkg, why) in listOf("MyGame" to "no dots", "com.class.x" to "java keyword", "1com.x" to "starts with a digit", "com..x" to "empty part", "Com.Studio" to "uppercase", "com.studio.my-game" to "dash")) {
        check(!AndroidExport.validPackage(pkg), "package '$pkg' rejected ($why)")
        ProjectStore.cfgSet(dir, "package", pkg)
        check(!AndroidExport.build(template, dir, File.createTempFile("bad", ".zip")).ok, "export refuses package '$pkg'")
    }
    check(AndroidExport.validPackage("com.studio.game_2") && AndroidExport.validPackage("org.example.x1"), "valid packages accepted")
    ProjectStore.cfgSet(dir, "package", "com.mystudio.coolgame"); ProjectStore.cfgSet(dir, "versionCode", "0")
    check(AndroidExport.build(template, dir, File.createTempFile("bad", ".zip")).problems.any { it.contains("version code") }, "bad version code refused")
    ProjectStore.cfgSet(dir, "versionCode", "1"); ProjectStore.cfgSet(dir, "icon", "ship.glb")
    val r2 = AndroidExport.build(template, dir, File.createTempFile("icon_fb", ".zip"))
    check(r2.ok && r2.notes.any { it.contains("must be a PNG") }, "a non-PNG icon falls back to the default with a note")
    val emptyProj = tmpDir("emptyp"); ProjectStore.scenesDir(emptyProj); ProjectStore.assetsDir(emptyProj)
    check(!AndroidExport.build(template, emptyProj, File.createTempFile("empty_x", ".zip")).ok, "project without scenes refused")
    check(AndroidExport.xmlEscape("a&b<c>\"d'") == "a&amp;b&lt;c&gt;&quot;d\\'", "xml escaping")

    // the example inside the AI prompt / format spec must itself be a valid project
    for (docName in listOf("hind.prompt", "hind.format")) System.getProperty(docName)?.let { path ->
        val md = File(path).readText()
        val block = Regex("```json\\n(\\{\\s*\"format\":\\s*\"hind-game\".*?)```", RegexOption.DOT_MATCHES_ALL).find(md)?.groupValues?.get(1)
        check(block != null, "$docName contains a hind-game.json example")
        if (block != null) open(mapOf("hind-game.json" to t(block), "models/crate.glb" to quadGlb(), "scripts/crate.lua" to t("function onUpdate(dt) end"))).use { sess ->
            check(sess.plan.kind == ProjectKind.GAME_JSON && sess.plan.canImport && sess.plan.errors().isEmpty() && sess.plan.warnings().isEmpty(), "$docName example imports cleanly: ${sess.plan.dump()}")
            val td = tmpDir("docex"); check(sess.import(td).ok, "$docName example imports")
            check(runProject(td, sess.plan.startScene, 5).let { true }, "$docName example runs")
            Native.setPlay(false)
        }
    }
    System.getenv("HIND_GEN_DOCS")?.let { path ->        // documentation generator: the reference is produced from the same schema the importer validates with
        val sb = StringBuilder()
        fun row(d: PropDef): String {
            val type = when (d.kind) { 'f' -> "number ${d.min}..${d.max}"; 'b' -> "true/false"; 'e' -> "one of: " + d.options.joinToString(" | "); 'c' -> "color [r,g,b] (0..1) or \"#rrggbb\""; 'v' -> "[x, y, z]"; else -> "string" }
            return "| `${d.name}` | $type |"
        }
        sb.append("### Components (\"type\" values)\n\n")
        for ((name, defs) in Schema.components) {
            sb.append("**$name**\n\n| property | value |\n|---|---|\n")
            for (d in defs) sb.append(row(d)).append('\n')
            if (name == "Animator") sb.append("| `keyframes` | list of `{ \"time\": s, \"position\": [x,y,z], \"rotation\": [x,y,z], \"scale\": [x,y,z] }` (missing vectors use the object's own transform) |\n")
            sb.append('\n')
        }
        sb.append("### Scene \"environment\" properties\n\n| property | value |\n|---|---|\n")
        for (d in Schema.environment) sb.append(row(d)).append('\n')
        File(path).writeText(sb.toString())
    }
}


private fun runImporterTests6() {
    println("[importer: HUD / menu from hind-game.json, played with touch]")
    val game = """{ "version": 1, "name": "Menu Test", "scenes": [
        { "name": "Menu", "objects": [
          { "name": "Title", "components": [ { "type": "UIElement", "kind": "Text", "anchor": "Top", "y": 40, "w": 600, "h": 80, "text": "مرحبا Hello", "fontSize": 48, "alpha": 0 } ] },
          { "name": "PlayBtn", "components": [ { "type": "UIElement", "kind": "Button", "anchor": "Center", "w": 300, "h": 90, "text": "Play", "onClick": "scene:Game" } ] },
          { "name": "CountBtn", "components": [ { "type": "UIElement", "kind": "Button", "anchor": "Center", "y": 150, "w": 300, "h": 90, "text": "Count", "onClick": "bump" } ] },
          { "name": "Counter", "components": [ { "type": "UIElement", "kind": "Text", "anchor": "BottomLeft", "x": 20, "y": -20, "w": 300, "h": 40, "text": "0", "alpha": 0 } ] },
          { "name": "Health", "components": [ { "type": "UIElement", "kind": "Panel", "anchor": "TopLeft", "w": 200, "h": 20, "fill": 1 } ] },
          { "name": "Logic", "script": "logic.lua" } ] },
        { "name": "Game", "objects": [ { "name": "Cube", "primitive": "Cube" } ] } ] }"""
    val logic = "local n = 0\nfunction bump() n = n + 1; find('Counter'):setText(tostring(n)); find('Health'):setFill(1 - n / 4) end\n"
    open(mapOf("hind-game.json" to t(game), "logic.lua" to t(logic))).use { s ->
        val p = s.plan
        check(p.canImport && p.errors().isEmpty() && "ui" in p.features && p.minEngineVersion == "0.3.6", "UI game analysed: ${p.dump()} ${p.minEngineVersion}")
        val dir = tmpDir("menu"); check(s.import(dir).ok, "imported")
        Native.setFontPath(Native.bytes(File("app/src/main/assets/ui_font.ttf").absolutePath))
        Native.surfaceChanged(1280, 720)
        runProject(dir, "Menu", 1)
        fun ui(name: String) = parseDescribe(Native.str(Native.describe(parseTree().first { it.name == name }.id)))!!.comps.first { it.name == "UIElement" }.props.associate { it.key to it.value }
        check(ui("Title")["text"] == "مرحبا Hello", "Arabic + English text stored")
        check(!Native.uiTouch(10f, 700f, 0), "empty screen area is not a UI hit")
        repeat(3) { check(Native.uiTouch(640f, 360f + 150f, 0) && Native.uiTouch(640f, 510f, 2), "tap Count button") }
        check(ui("Counter")["text"] == "3" && Math.abs(ui("Health")["fill"]!!.toDouble() - 0.25) < 1e-6, "Lua handler updated text and fill: ${ui("Counter")} ${ui("Health")["fill"]}")
        check(Native.uiTouch(640f, 360f, 0) && Native.uiTouch(640f, 360f, 2) && Native.str(Native.takeSceneRequest()) == "Game", "Play button switches scene")
        Native.setPlay(false)
    }
}


// ---------------------------------------------------------------------------- fuzzing: hostile / garbled input must never throw or hang
private fun fuzzMutate(base: String, rnd: java.util.Random): String {
    val sb = StringBuilder(base)
    repeat(1 + rnd.nextInt(8)) {
        if (sb.isEmpty()) return@repeat
        val p = rnd.nextInt(sb.length)
        when (rnd.nextInt(8)) {
            0 -> sb.setCharAt(p, (rnd.nextInt(0x2FF)).toChar())
            1 -> sb.delete(p, minOf(sb.length, p + 1 + rnd.nextInt(30)))
            2 -> sb.insert(p, listOf("{", "}", "[", "]", "\"", ",", ":", "null", "1e999", "-0", "\\u", "\u0000", "\n", "\t", "%", "=", "NaN").random(kotlin.random.Random(rnd.nextLong())))
            3 -> { val q = rnd.nextInt(sb.length); sb.insert(p, sb.substring(q, minOf(sb.length, q + 1 + rnd.nextInt(40)))) }
            4 -> sb.insert(p, "9".repeat(1 + rnd.nextInt(30)))
            5 -> sb.insert(p, "\"".repeat(1 + rnd.nextInt(4)))
            6 -> sb.setCharAt(p, ' ')
            7 -> sb.insert(p, "[".repeat(rnd.nextInt(80)))
        }
    }
    return sb.toString()
}

private fun runImporterFixes() {
    println("[importer: regressions found by review]")
    // prefab references are re-linked in the file that gets written (they were only counted before)
    val pf = "HIND_PREFAB\t1\nG\t1\t0\t1\t0,0,0\t0,0,0\t1,1,1\tCrate\tUntagged\nC\t1\tModelRenderer\tasset=models/CRATE.GLB\n"
    open(mapOf("hind-game.json" to t("{\"version\":1,\"scenes\":[{\"name\":\"M\",\"objects\":[]}]}"), "assets/Crate.hprefab" to t(pf), "crate.glb" to quadGlb())).use { s ->
        check(s.plan.files.single { it.dest.endsWith("Crate.hprefab") }.let { String(it.data()) }.contains("asset=crate.glb"), "prefab text was corrected in the plan")
        val d = tmpDir("prefabfix"); check(s.import(d).ok, "imported")
        check(File(d, "assets/Crate.hprefab").readText().contains("asset=crate.glb") && !File(d, "assets/Crate.hprefab").readText().contains("CRATE"), "the imported prefab file points at the real asset")
        check(s.plan.errors().none { it.code == "asset.missing" }, "no false 'missing asset' for the prefab")
    }
    check(ProjectStore.sanitize("..") == "" && ProjectStore.sanitize(".hidden") == "hidden" && ProjectStore.sanitize("a/b\\c:d") == "a b c d" && ProjectStore.sanitize("لعبتي الجميلة") == "لعبتي الجميلة", "names: no dot-dot, Arabic kept")
    check(ProjectStore.sanitize("x".repeat(100)).length == 40 && ProjectStore.sanitize("a\u0000b\nc") == "a b c", "names: length + control characters")
    check(ProjectStore.sanitize("😀".repeat(30)).let { it.length <= 40 && !Character.isHighSurrogate(it.last()) }, "names: surrogate pairs are not cut")
}

private fun runImporterFuzz() {
    println("[importer: fuzzing]")
    val rnd = java.util.Random(2024)
    var crashes = 0; var runs = 0; var imported = 0
    val glb = quadGlb(); val pngB = png(8, 8); val w = wav()
    val objSrc = objText()
    val tscn = "[gd_scene format=3]\n[ext_resource type=\"Texture2D\" path=\"res://hero.png\" id=\"1_h\"]\n[sub_resource type=\"BoxMesh\" id=\"B\"]\nsize = Vector3(2, 1, 3)\n[node name=\"Root\" type=\"Node3D\"]\n[node name=\"M\" type=\"MeshInstance3D\" parent=\".\"]\nmesh = SubResource(\"B\")\ntransform = Transform3D(1, 0, 0, 0, 1, 0, 0, 0, 1, 1, 2, 3)\n[node name=\"L\" type=\"Label\" parent=\".\"]\ntext = \"x\"\nposition = Vector2(1, 2)\n"
    val unityScene = "--- !u!1 &100\nGameObject:\n  m_Name: Cube\n  m_Component:\n  - component: {fileID: 101}\n  - component: {fileID: 102}\n--- !u!4 &101\nTransform:\n  m_GameObject: {fileID: 100}\n  m_LocalRotation: {x: 0, y: 0.7, z: 0, w: 0.7}\n  m_LocalPosition: {x: 1, y: 2, z: 3}\n  m_LocalScale: {x: 1, y: 1, z: 1}\n  m_Father: {fileID: 0}\n--- !u!33 &102\nMeshFilter:\n  m_GameObject: {fileID: 100}\n  m_Mesh: {fileID: 10202, guid: 0000000000000000e000000000000000, type: 0}\n"
    fun attempt(files: Map<String, ByteArray>, extra: List<Pair<String, ByteArray>> = emptyList(), doImport: Boolean = true) {
        runs++
        try {
            val f = zipOf(files, extra)
            ImportSession.open(f, "fuzz.zip", luaCheck).use { s ->
                ImportReport.text(s.plan, rnd.nextBoolean())
                if (doImport && s.plan.canImport && runs % 5 == 0) { val d = tmpDir("fuzzproj"); s.import(d); imported++; d.deleteRecursively() }
            }
            f.delete()
        } catch (e: Throwable) { crashes++; if (crashes <= 5) println("  CRASH ${e.javaClass.simpleName}: ${e.message} ${e.stackTrace.take(3)}") }
    }
    val t0 = System.nanoTime()
    repeat(500) { attempt(mapOf("hind-game.json" to t(fuzzMutate(GAME3D, rnd)), "models/crate.glb" to glb, "scripts/spin.lua" to t("function onUpdate(dt) end"), "boom.wav" to w)) }
    repeat(250) { attempt(mapOf("a.obj" to t(fuzzMutate(objText(), rnd)), "crate.mtl" to t(fuzzMutate("newmtl wood\nKd 0.6 0.4 0.2\nmap_Kd t.png\n", rnd)), "t.png" to pngB)) }
    repeat(250) { attempt(mapOf("a.gltf" to t(fuzzMutate(gltfWithExternalFiles().first, rnd)), "tower.bin" to gltfWithExternalFiles().second)) }
    repeat(250) { attempt(mapOf("project.godot" to t("config/name=\"G\""), "main.tscn" to t(fuzzMutate(tscn, rnd)), "hero.png" to pngB)) }
    repeat(250) { attempt(mapOf("ProjectSettings/ProjectVersion.txt" to t("x"), "Assets/S.unity" to t(fuzzMutate(unityScene, rnd)))) }
    repeat(150) { attempt(mapOf(PackageFormat.MANIFEST to t(fuzzMutate(Manifest(name = "n", startScene = "Main", scenes = listOf(SceneEntry("Main", "scenes/Main.hscene", 1)), assets = emptyList(), components = emptyList(), features = emptyList()).toJson(), rnd)),
        "scenes/Main.hscene" to t(fuzzMutate("HIND_SCENE\t2\nG\t1\t0\t1\t0,0,0\t0,0,0\t1,1,1\tA\tUntagged\nC\t1\tLight\tkind=1\n", rnd)))) }
    repeat(200) { // random bytes inside valid ZIP entries with random names
        val files = HashMap<String, ByteArray>()
        repeat(1 + rnd.nextInt(6)) { files[listOf("hind-game.json", "a.glb", "b.png", "c.wav", "d.lua", "scenes/x.hscene", "Assets/a.unity", "project.godot", "index.html", "x.obj")[rnd.nextInt(10)]] = ByteArray(rnd.nextInt(300)).also { rnd.nextBytes(it) } }
        attempt(files)
    }
    // deep / long inputs
    attempt(mapOf("hind-game.json" to t("[".repeat(100000))))
    attempt(mapOf("hind-game.json" to t("{\"version\":1,\"scenes\":[{\"name\":\"" + "x".repeat(200000) + "\",\"objects\":[]}]}")))
    attempt(mapOf("hind-game.json" to t("{\"version\":1,\"scenes\":[{\"name\":\"M\",\"objects\":[" + (0 until 3000).joinToString(",") { "{\"name\":\"o$it\",\"primitive\":\"Cube\",\"position\":[$it,0,0]}" } + "]}]}")))
    val secs = (System.nanoTime() - t0) / 1e9
    check(crashes == 0, "importer survived $runs fuzzed archives without an exception ($imported imported, $crashes crashes, %.1f s)".format(secs))
}
