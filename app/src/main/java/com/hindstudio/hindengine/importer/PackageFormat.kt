package com.hindstudio.hindengine.importer

import java.io.File
import java.security.MessageDigest

/** HIND Project Package (HPP): a ZIP with hind.manifest.json, a scenes folder (.hscene files), an assets folder and an optional project.cfg. */
object PackageFormat {
    const val FORMAT = "hind-project-package"
    const val FORMAT_VERSION = 1
    const val ENGINE_VERSION = "0.3.6"
    const val SCRIPT_API = 1
    const val MANIFEST = "hind.manifest.json"
    const val GAME_JSON = "hind-game.json"
    const val EXTENSION = "hpp"

    /** Engine version that introduced each component (used to compute the package's minimum engine version). */
    val COMPONENT_SINCE = mapOf(
        "MeshRenderer" to "0.3.0", "ModelRenderer" to "0.3.0", "Light" to "0.3.0", "BoxCollider" to "0.3.0", "PlayerController" to "0.3.0",
        "Rigidbody" to "0.3.2", "Animator" to "0.3.2", "AudioSource" to "0.3.2",
        "Script" to "0.3.3", "NavAgent" to "0.3.3", "Terrain" to "0.3.4", "ParticleSystem" to "0.3.4", "SpriteRenderer" to "0.3.5", "UIElement" to "0.3.6")

    val FEATURE_OF_COMPONENT = mapOf(
        "Rigidbody" to "physics", "Animator" to "animation", "AudioSource" to "audio", "Script" to "scripting", "NavAgent" to "navigation",
        "Terrain" to "terrain", "ParticleSystem" to "particles", "SpriteRenderer" to "2d", "UIElement" to "ui", "Light" to "lighting", "ModelRenderer" to "models")

    fun compareVersions(a: String, b: String): Int {
        val x = a.split('.', '-').map { it.toIntOrNull() ?: 0 }
        val y = b.split('.', '-').map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(x.size, y.size, 3)) { val d = (x.getOrElse(i) { 0 }).compareTo(y.getOrElse(i) { 0 }); if (d != 0) return d }
        return 0
    }

    fun sha256(data: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(data).joinToString("") { "%02x".format(it) }
    fun sha256(f: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { i -> val buf = ByteArray(65536); while (true) { val n = i.read(buf); if (n < 0) break; md.update(buf, 0, n) } }
        return md.digest().joinToString("") { "%02x".format(it) }
    }
}

class SceneEntry(val name: String, val file: String, val objects: Int)
class AssetEntry(val path: String, val type: String, val size: Long, val sha256: String)

class Manifest(
    val name: String,
    val description: String = "",
    val author: String = "",
    val startScene: String,
    val scenes: List<SceneEntry>,
    val assets: List<AssetEntry>,
    val components: List<String>,
    val features: List<String>,
    val engineVersion: String = PackageFormat.ENGINE_VERSION,
    val minEngineVersion: String = PackageFormat.ENGINE_VERSION,
    val formatVersion: Int = PackageFormat.FORMAT_VERSION,
    val scriptApi: Int = PackageFormat.SCRIPT_API,
    val settings: Map<String, String> = emptyMap(),
    val source: String = "hind",
    val generator: String = "HIND ENGINE"
) {
    fun toJson(): String = MiniJson.write(linkedMapOf(
        "format" to PackageFormat.FORMAT,
        "formatVersion" to formatVersion,
        "engine" to linkedMapOf("name" to "HIND ENGINE", "version" to engineVersion, "minVersion" to minEngineVersion, "scriptApi" to scriptApi),
        "project" to linkedMapOf("name" to name, "description" to description, "author" to author, "source" to source),
        "startScene" to startScene,
        "scenes" to scenes.map { linkedMapOf("name" to it.name, "file" to it.file, "objects" to it.objects) },
        "assets" to assets.map { linkedMapOf("path" to it.path, "type" to it.type, "size" to it.size, "sha256" to it.sha256) },
        "dependencies" to linkedMapOf("components" to components, "features" to features, "scriptApi" to scriptApi),
        "settings" to settings,
        "generator" to generator))

    companion object {
        /** Returns the manifest or throws ManifestError with a human readable reason. */
        fun parse(text: String): Manifest {
            val root = try { MiniJson.obj(MiniJson.parse(text)) } catch (e: MiniJson.JsonError) { throw ManifestError("manifest is not valid JSON: ${e.message}") }
                ?: throw ManifestError("manifest must be a JSON object")
            if (MiniJson.str(root["format"]) != PackageFormat.FORMAT) throw ManifestError("not a HIND Project Package (format != ${PackageFormat.FORMAT})")
            val fv = MiniJson.num(root["formatVersion"])?.toInt() ?: throw ManifestError("formatVersion is missing")
            val eng = MiniJson.obj(root["engine"]) ?: emptyMap()
            val proj = MiniJson.obj(root["project"]) ?: emptyMap()
            val dep = MiniJson.obj(root["dependencies"]) ?: emptyMap()
            val scenes = (MiniJson.list(root["scenes"]) ?: emptyList()).mapNotNull { MiniJson.obj(it) }.map {
                SceneEntry(MiniJson.str(it["name"]) ?: "", MiniJson.str(it["file"]) ?: "", MiniJson.num(it["objects"])?.toInt() ?: 0) }
            val assets = (MiniJson.list(root["assets"]) ?: emptyList()).mapNotNull { MiniJson.obj(it) }.map {
                AssetEntry(MiniJson.str(it["path"]) ?: "", MiniJson.str(it["type"]) ?: "other", MiniJson.num(it["size"])?.toLong() ?: 0L, MiniJson.str(it["sha256"]) ?: "") }
            val settings = (MiniJson.obj(root["settings"]) ?: emptyMap()).mapValues { it.value?.toString() ?: "" }
            return Manifest(
                name = MiniJson.str(proj["name"]) ?: "Game", description = MiniJson.str(proj["description"]) ?: "", author = MiniJson.str(proj["author"]) ?: "",
                startScene = MiniJson.str(root["startScene"]) ?: scenes.firstOrNull()?.name ?: "",
                scenes = scenes, assets = assets,
                components = (MiniJson.list(dep["components"]) ?: emptyList()).mapNotNull { MiniJson.str(it) },
                features = (MiniJson.list(dep["features"]) ?: emptyList()).mapNotNull { MiniJson.str(it) },
                engineVersion = MiniJson.str(eng["version"]) ?: "0", minEngineVersion = MiniJson.str(eng["minVersion"]) ?: "0",
                formatVersion = fv, scriptApi = MiniJson.num(dep["scriptApi"])?.toInt() ?: MiniJson.num(eng["scriptApi"])?.toInt() ?: 1,
                settings = settings, source = MiniJson.str(proj["source"]) ?: "hind", generator = MiniJson.str(root["generator"]) ?: "")
        }
    }
}

class ManifestError(msg: String) : Exception(msg)
