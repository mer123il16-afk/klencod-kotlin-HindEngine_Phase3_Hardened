package com.hindstudio.hindengine.importer

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64

object Glb {
    fun build(json: Map<String, Any?>, bin: ByteArray): ByteArray {
        var js = MiniJson.write(json, pretty = false).toByteArray(Charsets.UTF_8)
        val jsPad = (4 - js.size % 4) % 4
        js = js + ByteArray(jsPad) { ' '.code.toByte() }
        val binPad = (4 - bin.size % 4) % 4
        val total = 12 + 8 + js.size + (if (bin.isNotEmpty()) 8 + bin.size + binPad else 0)
        val bb = ByteBuffer.allocate(total).order(ByteOrder.LITTLE_ENDIAN)
        bb.putInt(0x46546C67).putInt(2).putInt(total)
        bb.putInt(js.size).putInt(0x4E4F534A).put(js)
        if (bin.isNotEmpty()) { bb.putInt(bin.size + binPad).putInt(0x004E4942).put(bin); repeat(binPad) { bb.put(0) } }
        return bb.array()
    }

    /** Returns the JSON chunk of a GLB (or null if it is not a valid GLB). */
    fun readJson(glb: ByteArray): Map<String, Any?>? {
        if (glb.size < 20) return null
        val bb = ByteBuffer.wrap(glb).order(ByteOrder.LITTLE_ENDIAN)
        if (bb.getInt(0) != 0x46546C67 || bb.getInt(4) != 2) return null
        val len = bb.getInt(12)
        if (bb.getInt(16) != 0x4E4F534A || len < 2 || 20 + len > glb.size) return null
        return try { MiniJson.obj(MiniJson.parse(String(glb, 20, len, Charsets.UTF_8))) } catch (e: MiniJson.JsonError) { null }
    }
}

/** What a model file contains and which parts the engine can't use. */
class ModelInfo(val meshes: Int, val materials: Int, val images: Int, val animations: Int, val skins: Int, val unsupportedExtensions: List<String>, val externalUris: List<String>)

object ModelInspector {
    private val UNSUPPORTED_EXT = setOf("KHR_draco_mesh_compression", "EXT_meshopt_compression", "KHR_texture_basisu", "EXT_texture_webp")
    fun inspect(json: Map<String, Any?>): ModelInfo {
        fun n(k: String) = MiniJson.list(json[k])?.size ?: 0
        val req = (MiniJson.list(json["extensionsRequired"]) ?: emptyList()).mapNotNull { MiniJson.str(it) }.filter { it in UNSUPPORTED_EXT }
        val uris = ArrayList<String>()
        for (k in listOf("buffers", "images")) for (e in MiniJson.list(json[k]) ?: emptyList()) MiniJson.str(MiniJson.obj(e)?.get("uri"))?.let { if (!it.startsWith("data:")) uris.add(it) }
        return ModelInfo(n("meshes"), n("materials"), n("images"), n("animations"), n("skins"), req, uris)
    }
}

object GltfPacker {
    class Result(val glb: ByteArray?, val missing: List<String>, val error: String? = null)

    private fun mimeOf(name: String) = when (AssetKind.ext(name)) { "png" -> "image/png"; "jpg", "jpeg" -> "image/jpeg"; "bmp" -> "image/bmp"; "tga" -> "image/tga"; "gif" -> "image/gif"; else -> "image/png" }

    /** Embeds the external .bin buffers and images of a .gltf into one self-contained GLB (flattened asset folders break relative paths). */
    fun pack(gltfText: String, load: (String) -> ByteArray?): Result {
        val root = try { MiniJson.obj(MiniJson.parse(gltfText)) } catch (e: MiniJson.JsonError) { return Result(null, emptyList(), "invalid glTF JSON: ${e.message}") }
            ?: return Result(null, emptyList(), "glTF must be a JSON object")
        val missing = ArrayList<String>()
        fun bytesOf(uri: String): ByteArray? {
            if (uri.startsWith("data:")) { val i = uri.indexOf("base64,"); return if (i < 0) null else try { Base64.getDecoder().decode(uri.substring(i + 7)) } catch (e: IllegalArgumentException) { null } }
            val dec = try { java.net.URLDecoder.decode(uri.replace("+", "%2B"), "UTF-8") } catch (e: Exception) { uri }
            val b = load(dec)
            if (b == null) missing.add(dec)
            return b
        }
        val bin = ByteArrayOutputStream()
        val offsets = ArrayList<Int>()
        for (b in MiniJson.list(root["buffers"]) ?: emptyList()) {
            val uri = MiniJson.str(MiniJson.obj(b)?.get("uri"))
            val data = if (uri == null) ByteArray(0) else bytesOf(uri) ?: ByteArray(MiniJson.num(MiniJson.obj(b)?.get("byteLength"))?.toInt() ?: 0)
            offsets.add(bin.size()); bin.write(data); repeat((4 - data.size % 4) % 4) { bin.write(0) }
        }
        val views = ArrayList<Any?>()
        for (v in MiniJson.list(root["bufferViews"]) ?: emptyList()) {
            val m = LinkedHashMap(MiniJson.obj(v) ?: emptyMap())
            val bi = MiniJson.num(m["buffer"])?.toInt() ?: 0
            m["buffer"] = 0
            m["byteOffset"] = (MiniJson.num(m["byteOffset"])?.toInt() ?: 0) + (offsets.getOrNull(bi) ?: 0)
            views.add(m)
        }
        val images = ArrayList<Any?>()
        for (im in MiniJson.list(root["images"]) ?: emptyList()) {
            val m = LinkedHashMap(MiniJson.obj(im) ?: emptyMap())
            val uri = MiniJson.str(m["uri"])
            if (uri != null) {
                val data = bytesOf(uri)
                if (data != null) {
                    val off = bin.size(); bin.write(data); repeat((4 - data.size % 4) % 4) { bin.write(0) }
                    views.add(linkedMapOf("buffer" to 0, "byteOffset" to off, "byteLength" to data.size))
                    m.remove("uri"); m["bufferView"] = views.size - 1
                    m["mimeType"] = MiniJson.str(m["mimeType"]) ?: (if (uri.startsWith("data:")) uri.substringAfter("data:").substringBefore(';') else mimeOf(uri))
                }
            }
            images.add(m)
        }
        val out = LinkedHashMap(root)
        out["buffers"] = listOf(linkedMapOf("byteLength" to bin.size()))
        out["bufferViews"] = views
        if (images.isNotEmpty()) out["images"] = images
        if (missing.isNotEmpty()) return Result(null, missing, "missing files: ${missing.joinToString()}")
        return Result(Glb.build(out, bin.toByteArray()), emptyList())
    }
}

object ObjConverter {
    class Result(val glb: ByteArray?, val warnings: List<String>, val error: String? = null, val faces: Int = 0)
    private class Mat(var name: String) { var kd = doubleArrayOf(0.8, 0.8, 0.8); var alpha = 1.0; var ns = 0.0; var ke = doubleArrayOf(0.0, 0.0, 0.0); var mapKd: String? = null }
    private class Group(val mat: String) {
        val pos = ArrayList<Float>(); val nor = ArrayList<Float>(); val uv = ArrayList<Float>(); val idx = ArrayList<Int>(); val cache = HashMap<Long, Int>()
    }

    /** [mtl] returns the text of a .mtl file by name; [texture] returns bytes of a texture referenced by a material. */
    fun convert(obj: String, mtl: (String) -> String?, texture: (String) -> ByteArray?, maxFaces: Int = 1_000_000): Result {
        val warnings = ArrayList<String>()
        val vs = ArrayList<DoubleArray>(); val vn = ArrayList<DoubleArray>(); val vt = ArrayList<DoubleArray>()
        val mats = LinkedHashMap<String, Mat>()
        val groups = LinkedHashMap<String, Group>()
        var cur = "default"
        var faces = 0
        fun parseMtl(text: String) {
            var m: Mat? = null
            for (raw in text.lineSequence()) {
                val t = raw.trim(); if (t.isEmpty() || t.startsWith("#")) continue
                val p = t.split(Regex("\\s+")); val key = p[0].lowercase()
                fun d(i: Int) = p.getOrNull(i)?.toDoubleOrNull() ?: 0.0
                when (key) {
                    "newmtl" -> { m = Mat(t.substring(6).trim()); mats[m.name] = m }
                    "kd" -> m?.kd = doubleArrayOf(d(1), d(2), d(3))
                    "d" -> m?.alpha = d(1)
                    "tr" -> m?.alpha = 1.0 - d(1)
                    "ns" -> m?.ns = d(1)
                    "ke" -> m?.ke = doubleArrayOf(d(1), d(2), d(3))
                    "map_kd" -> m?.mapKd = p.last()
                }
            }
        }
        for (raw in obj.lineSequence()) {
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("#")) continue
            val p = line.split(Regex("\\s+"))
            when (p[0]) {
                "v" -> if (p.size >= 4) vs.add(doubleArrayOf(p[1].toDoubleOrNull() ?: 0.0, p[2].toDoubleOrNull() ?: 0.0, p[3].toDoubleOrNull() ?: 0.0))
                "vn" -> if (p.size >= 4) vn.add(doubleArrayOf(p[1].toDoubleOrNull() ?: 0.0, p[2].toDoubleOrNull() ?: 0.0, p[3].toDoubleOrNull() ?: 0.0))
                "vt" -> if (p.size >= 3) vt.add(doubleArrayOf(p[1].toDoubleOrNull() ?: 0.0, p[2].toDoubleOrNull() ?: 0.0))
                "mtllib" -> for (n in p.drop(1)) { val t = mtl(n); if (t != null) parseMtl(t) else warnings.add("material library not found: $n") }
                "usemtl" -> cur = line.substring(6).trim().ifEmpty { "default" }
                "f" -> {
                    if (p.size < 4) continue
                    if (++faces > maxFaces) return Result(null, warnings, "model has more than $maxFaces faces")
                    fun idx(s: String, n: Int): Int { val k = s.toIntOrNull() ?: return -1; return if (k > 0) k - 1 else if (k < 0) n + k else -1 }
                    val corners = p.drop(1).map { tok ->
                        val a = tok.split('/')
                        Triple(idx(a[0], vs.size), if (a.size > 1 && a[1].isNotEmpty()) idx(a[1], vt.size) else -1, if (a.size > 2 && a[2].isNotEmpty()) idx(a[2], vn.size) else -1)
                    }
                    if (corners.any { it.first !in vs.indices }) { warnings.add("face with an invalid vertex index skipped"); continue }
                    val g = groups.getOrPut(cur) { Group(cur) }
                    // flat normal for faces without normals
                    val a = vs[corners[0].first]; val b = vs[corners[1].first]; val c = vs[corners[2].first]
                    val ux = b[0] - a[0]; val uy = b[1] - a[1]; val uz = b[2] - a[2]; val wx = c[0] - a[0]; val wy = c[1] - a[1]; val wz = c[2] - a[2]
                    var fx = uy * wz - uz * wy; var fy = uz * wx - ux * wz; var fz = ux * wy - uy * wx
                    val fl = Math.sqrt(fx * fx + fy * fy + fz * fz).let { if (it < 1e-12) 1.0 else it }; fx /= fl; fy /= fl; fz /= fl
                    fun vertex(cn: Triple<Int, Int, Int>): Int {
                        val hasN = cn.third in vn.indices
                        val key = if (hasN) (cn.first.toLong() shl 42) or (cn.second.toLong().and(0x1FFFFF) shl 21) or cn.third.toLong().and(0x1FFFFF) else -(faces.toLong() * 1_000_003 + cn.first)
                        g.cache[key]?.let { return it }
                        val v = vs[cn.first]
                        g.pos.add(v[0].toFloat()); g.pos.add(v[1].toFloat()); g.pos.add(v[2].toFloat())
                        if (hasN) { val n = vn[cn.third]; g.nor.add(n[0].toFloat()); g.nor.add(n[1].toFloat()); g.nor.add(n[2].toFloat()) } else { g.nor.add(fx.toFloat()); g.nor.add(fy.toFloat()); g.nor.add(fz.toFloat()) }
                        if (cn.second in vt.indices) { g.uv.add(vt[cn.second][0].toFloat()); g.uv.add((1.0 - vt[cn.second][1]).toFloat()) } else { g.uv.add(0f); g.uv.add(0f) }
                        val id = g.pos.size / 3 - 1
                        g.cache[key] = id
                        return id
                    }
                    val first = vertex(corners[0])
                    for (k in 1 until corners.size - 1) { g.idx.add(first); g.idx.add(vertex(corners[k])); g.idx.add(vertex(corners[k + 1])) }
                }
            }
        }
        if (groups.isEmpty()) return Result(null, warnings, "no faces found in the OBJ file")
        // ---- build glTF
        val bin = ByteArrayOutputStream()
        val views = ArrayList<Any?>(); val accessors = ArrayList<Any?>(); val prims = ArrayList<Any?>(); val materials = ArrayList<Any?>(); val textures = ArrayList<Any?>(); val images = ArrayList<Any?>()
        fun view(data: ByteArray, target: Int?): Int {
            val off = bin.size(); bin.write(data); repeat((4 - data.size % 4) % 4) { bin.write(0) }
            val m = linkedMapOf<String, Any?>("buffer" to 0, "byteOffset" to off, "byteLength" to data.size)
            if (target != null) m["target"] = target
            views.add(m); return views.size - 1
        }
        fun floats(a: List<Float>): ByteArray { val bb = ByteBuffer.allocate(a.size * 4).order(ByteOrder.LITTLE_ENDIAN); a.forEach { bb.putFloat(it) }; return bb.array() }
        val matIndex = HashMap<String, Int>()
        val texIndex = HashMap<String, Int>()
        for ((name, g) in groups) {
            val m = mats[name]
            if (m == null && name != "default") warnings.add("material '$name' is not defined in any .mtl (default grey used)")
            val mi = matIndex.getOrPut(name) {
                val mm = m ?: Mat(name)
                val pbr = linkedMapOf<String, Any?>("baseColorFactor" to listOf(mm.kd[0], mm.kd[1], mm.kd[2], mm.alpha.coerceIn(0.0, 1.0)), "metallicFactor" to 0.0,
                    "roughnessFactor" to (if (mm.ns > 0) (1.0 - Math.sqrt((mm.ns / 1000.0).coerceIn(0.0, 1.0))).coerceIn(0.05, 1.0) else 0.8))
                val tex = mm.mapKd
                if (tex != null) {
                    val ti = texIndex.getOrPut(tex) {
                        val data = texture(tex)
                        if (data == null) { warnings.add("texture not found: $tex"); -1 }
                        else { val vi = view(data, null); images.add(linkedMapOf("bufferView" to vi, "mimeType" to (when (AssetKind.ext(tex)) { "jpg", "jpeg" -> "image/jpeg"; "png" -> "image/png"; else -> "image/${AssetKind.ext(tex)}" })))
                            textures.add(linkedMapOf("source" to images.size - 1)); textures.size - 1 }
                    }
                    if (ti >= 0) { pbr["baseColorTexture"] = linkedMapOf("index" to ti); pbr["baseColorFactor"] = listOf(1.0, 1.0, 1.0, mm.alpha.coerceIn(0.0, 1.0)) }
                }
                val md = linkedMapOf<String, Any?>("name" to name, "pbrMetallicRoughness" to pbr, "doubleSided" to true)
                if (mm.ke.any { it > 0 }) md["emissiveFactor"] = mm.ke.map { it.coerceIn(0.0, 1.0) }
                if (mm.alpha < 0.99) md["alphaMode"] = "BLEND"
                materials.add(md); materials.size - 1
            }
            val n = g.pos.size / 3
            val mn = DoubleArray(3) { Double.MAX_VALUE }; val mx = DoubleArray(3) { -Double.MAX_VALUE }
            for (i in 0 until n) for (k in 0..2) { val x = g.pos[i * 3 + k].toDouble(); if (x < mn[k]) mn[k] = x; if (x > mx[k]) mx[k] = x }
            accessors.add(linkedMapOf("bufferView" to view(floats(g.pos), 34962), "componentType" to 5126, "count" to n, "type" to "VEC3", "min" to mn.toList(), "max" to mx.toList())); val ap = accessors.size - 1
            accessors.add(linkedMapOf("bufferView" to view(floats(g.nor), 34962), "componentType" to 5126, "count" to n, "type" to "VEC3")); val an = accessors.size - 1
            accessors.add(linkedMapOf("bufferView" to view(floats(g.uv), 34962), "componentType" to 5126, "count" to n, "type" to "VEC2")); val au = accessors.size - 1
            val ib = ByteBuffer.allocate(g.idx.size * 4).order(ByteOrder.LITTLE_ENDIAN); g.idx.forEach { ib.putInt(it) }
            accessors.add(linkedMapOf("bufferView" to view(ib.array(), 34963), "componentType" to 5125, "count" to g.idx.size, "type" to "SCALAR")); val ai = accessors.size - 1
            prims.add(linkedMapOf("attributes" to linkedMapOf("POSITION" to ap, "NORMAL" to an, "TEXCOORD_0" to au), "indices" to ai, "material" to mi))
        }
        val gltf = linkedMapOf<String, Any?>("asset" to linkedMapOf("version" to "2.0", "generator" to "HIND ENGINE OBJ converter"), "scene" to 0, "scenes" to listOf(linkedMapOf("nodes" to listOf(0))),
            "nodes" to listOf(linkedMapOf("mesh" to 0)), "meshes" to listOf(linkedMapOf("primitives" to prims)), "materials" to materials,
            "accessors" to accessors, "bufferViews" to views, "buffers" to listOf(linkedMapOf("byteLength" to bin.size())))
        if (images.isNotEmpty()) { gltf["images"] = images; gltf["textures"] = textures }
        return Result(Glb.build(gltf, bin.toByteArray()), warnings, null, faces)
    }
}
