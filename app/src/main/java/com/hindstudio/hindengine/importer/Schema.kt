package com.hindstudio.hindengine.importer

/**
 * Component / environment property schema of the engine (mirrors Components.cpp; a test compares both through JNI so they can't drift).
 * Used to validate and encode the properties of foreign projects and of hind-game.json files.
 */
class PropDef(val name: String, val kind: Char, val min: Float = 0f, val max: Float = 0f, val options: List<String> = emptyList())

object Schema {
    private fun f(n: String, a: Float, b: Float) = PropDef(n, 'f', a, b)
    private fun b(n: String) = PropDef(n, 'b')
    private fun c(n: String) = PropDef(n, 'c', 0f, 1f)
    private fun v(n: String) = PropDef(n, 'v')
    private fun s(n: String) = PropDef(n, 's')
    private fun e(n: String, vararg o: String) = PropDef(n, 'e', 0f, (o.size - 1).toFloat(), o.toList())

    val components: Map<String, List<PropDef>> = linkedMapOf(
        "MeshRenderer" to listOf(e("mesh", "Cube", "Sphere", "Plane", "Cylinder", "Cone"), c("color"), f("metallic", 0f, 1f), f("roughness", 0f, 1f), b("castShadow")),
        "ModelRenderer" to listOf(s("asset"), c("tint"), f("metallic", 0f, 1f), f("roughness", 0f, 1f), b("castShadow")),
        "Light" to listOf(e("kind", "Point", "Spot", "Sun"), c("color"), f("intensity", 0f, 100f), f("range", 0.1f, 500f), f("angle", 1f, 89f)),
        "BoxCollider" to listOf(b("enabled"), b("autoFit"), v("center"), v("size")),
        "PlayerController" to listOf(f("speed", 0.1f, 50f), f("jumpSpeed", 0f, 50f), f("gravity", 0.1f, 100f), f("eyeHeight", 0.2f, 5f), f("radius", 0.05f, 3f), f("height", 0.3f, 6f)),
        "Rigidbody" to listOf(f("mass", 0.01f, 1000f), b("useGravity"), b("isKinematic"), f("drag", 0f, 10f), f("bounciness", 0f, 1f), f("friction", 0f, 1f)),
        "Animator" to listOf(b("loop"), b("pingPong"), b("playOnStart"), f("speed", 0.05f, 10f)),
        "AudioSource" to listOf(s("clip"), f("volume", 0f, 1f), b("loop"), b("playOnStart"), b("spatial"), f("minDistance", 0.1f, 100f), f("maxDistance", 1f, 500f)),
        "Script" to listOf(s("file")),
        "NavAgent" to listOf(b("enabled"), s("target"), f("speed", 0.1f, 30f), f("stoppingDistance", 0.05f, 20f), f("radius", 0.05f, 3f)),
        "Terrain" to listOf(e("resolution", "32", "64", "128"), f("sizeX", 5f, 1000f), f("sizeZ", 5f, 1000f), f("maxHeight", 1f, 200f), f("roughness", 0f, 1f)),
        "ParticleSystem" to listOf(f("maxParticles", 1f, 5000f), f("rate", 0f, 1000f), f("lifetime", 0.05f, 30f), f("speed", 0f, 100f), f("spread", 0f, 180f),
            f("gravity", -50f, 50f), f("drag", 0f, 20f), f("startSize", 0.005f, 20f), f("endSize", 0f, 20f), c("startColor"), c("endColor"),
            f("startAlpha", 0f, 1f), f("endAlpha", 0f, 1f), b("additive"), b("loop"), f("duration", 0.1f, 60f), b("playOnStart")),
        "UIElement" to listOf(e("kind", "Panel", "Text", "Button"), e("anchor", "TopLeft", "Top", "TopRight", "Left", "Center", "Right", "BottomLeft", "Bottom", "BottomRight", "Stretch"),
            f("x", -4000f, 4000f), f("y", -4000f, 4000f), f("w", 0f, 4000f), f("h", 0f, 4000f), c("color"), f("alpha", 0f, 1f), s("text"), f("fontSize", 6f, 300f), c("textColor"),
            e("align", "Left", "Center", "Right"), f("fill", 0f, 1f), s("onClick"), b("interactable")),
        "SpriteRenderer" to listOf(s("image"), c("color"), f("alpha", 0f, 1f), f("pixelsPerUnit", 1f, 2000f), f("sortOrder", -100f, 100f), b("flipX"), b("flipY"), e("filter", "Smooth", "Pixel"))
    )

    val environment: List<PropDef> = listOf(c("skyTop"), c("skyBottom"), b("fog"), f("fogDensity", 0f, 0.2f), c("fogColor"), f("exposure", 0.2f, 4f), f("ambient", 0f, 3f),
        b("camera2D"), f("orthoSize", 0.5f, 200f), b("bloom"), f("bloomThreshold", 0f, 1f), f("bloomIntensity", 0f, 2f))

    /** Hidden data properties saved by some components (not shown in the Inspector). */
    val hidden = setOf("_keys", "_h", "_l")

    fun isKnownComponent(t: String) = components.containsKey(t)
    fun prop(type: String, name: String): PropDef? = components[type]?.firstOrNull { it.name == name } ?: environmentProp(type, name)
    private fun environmentProp(type: String, name: String): PropDef? = if (type == "ENV") environment.firstOrNull { it.name == name } else null

    class Encoded(val value: String?, val warning: String? = null, val error: String? = null)

    private fun fnum(x: Double): String { val s = String.format(java.util.Locale.US, "%.7g", x); return if (s.contains('e') || s.contains('E')) s else s.trimEnd('0').trimEnd('.').ifEmpty { "0" } }

    /** Converts a JSON-ish value to the text the engine's scene format expects. */
    fun encode(def: PropDef, raw: Any?): Encoded {
        when (def.kind) {
            'f' -> {
                val d = (raw as? Number)?.toDouble() ?: (raw as? String)?.toDoubleOrNull() ?: return Encoded(null, error = "expected a number")
                if (d.isNaN() || d.isInfinite()) return Encoded(null, error = "number is not finite")
                val c = d.coerceIn(def.min.toDouble(), def.max.toDouble())
                return Encoded(fnum(c), if (c != d) "value ${fnum(d)} clamped to ${fnum(c)} (allowed ${fnum(def.min.toDouble())}..${fnum(def.max.toDouble())})" else null)
            }
            'b' -> return when (raw) {
                is Boolean -> Encoded(if (raw) "1" else "0")
                is Number -> Encoded(if (raw.toDouble() != 0.0) "1" else "0")
                is String -> Encoded(if (raw.equals("true", true) || raw == "1") "1" else if (raw.equals("false", true) || raw == "0") "0" else null, error = if (raw.lowercase() in listOf("true", "false", "1", "0")) null else "expected true/false")
                else -> Encoded(null, error = "expected true/false")
            }
            'e' -> {
                val idx = when (raw) {
                    is Number -> raw.toInt()
                    is String -> def.options.indexOfFirst { it.equals(raw, true) }.takeIf { it >= 0 } ?: raw.toIntOrNull() ?: -1
                    else -> -1
                }
                return if (idx in def.options.indices) Encoded(idx.toString()) else Encoded(null, error = "expected one of ${def.options.joinToString("/")}")
            }
            'c' -> {
                val arr: List<Double>? = when (raw) {
                    is List<*> -> if (raw.size >= 3 && raw.all { it is Number }) raw.take(3).map { (it as Number).toDouble() } else null
                    is String -> if (raw.startsWith("#") && (raw.length == 7 || raw.length == 9)) (0..2).mapNotNull { raw.substring(1 + it * 2, 3 + it * 2).toIntOrNull(16)?.div(255.0) }.takeIf { it.size == 3 } else null
                    else -> null
                }
                if (arr == null) return Encoded(null, error = "expected [r,g,b] (0..1 or 0..255) or \"#rrggbb\"")
                val scale = if (arr.any { it > 1.0 }) 255.0 else 1.0
                val v = arr.map { (it / scale).coerceIn(0.0, 1.0) }
                return Encoded(v.joinToString(",") { fnum(it) })
            }
            'v' -> {
                val arr = (raw as? List<*>)?.takeIf { it.size >= 3 && it.all { x -> x is Number } }?.take(3)?.map { (it as Number).toDouble() }
                    ?: return Encoded(null, error = "expected [x,y,z]")
                if (arr.any { it.isNaN() || it.isInfinite() }) return Encoded(null, error = "number is not finite")
                return Encoded(arr.joinToString(",") { fnum(it) })
            }
            's' -> return if (raw is String) Encoded(esc(raw)) else Encoded(null, error = "expected a string")
        }
        return Encoded(null, error = "unsupported property kind")
    }

    /** Same escaping as the C++ scene writer: % tab newline CR = , (UTF-8 bytes of other characters are kept as they are). */
    fun esc(s: String): String {
        val out = java.io.ByteArrayOutputStream()
        for (b in s.toByteArray(Charsets.UTF_8)) {
            val c = b.toInt() and 0xFF
            if (c == '%'.code || c == '\t'.code || c == '\n'.code || c == '\r'.code || c == '='.code || c == ','.code) {
                out.write('%'.code); out.write("0123456789ABCDEF"[c shr 4].code); out.write("0123456789ABCDEF"[c and 15].code)
            } else out.write(c)
        }
        return String(out.toByteArray(), Charsets.UTF_8)
    }

    fun unesc(s: String): String {
        val out = java.io.ByteArrayOutputStream()
        val bytes = s.toByteArray(Charsets.UTF_8)
        var i = 0
        while (i < bytes.size) {
            val c = bytes[i].toInt() and 0xFF
            if (c == '%'.code && i + 2 < bytes.size + 0 && Character.digit(bytes[i + 1].toInt().toChar(), 16) >= 0 && Character.digit(bytes[i + 2].toInt().toChar(), 16) >= 0) {
                out.write(Character.digit(bytes[i + 1].toInt().toChar(), 16) * 16 + Character.digit(bytes[i + 2].toInt().toChar(), 16)); i += 3
            } else { out.write(c); i++ }
        }
        return String(out.toByteArray(), Charsets.UTF_8)
    }
}
