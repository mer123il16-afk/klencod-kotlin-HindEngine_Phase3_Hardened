package com.hindstudio.hindengine.importer

/** Small dependency-free JSON reader/writer (org.json is not available in plain JVM tests). Numbers are Double, objects keep order. */
object MiniJson {
    class JsonError(msg: String) : Exception(msg)

    fun parse(text: String): Any? {
        val p = Parser(text)
        p.ws()
        val v = p.value(0)
        p.ws()
        if (p.i < text.length) throw JsonError("unexpected data after the JSON value at ${p.i}")
        return v
    }

    private class Parser(val s: String) {
        var i = 0
        fun ws() { while (i < s.length && (s[i] == ' ' || s[i] == '\n' || s[i] == '\r' || s[i] == '\t' || s[i] == '\uFEFF')) i++ }
        fun err(m: String): Nothing = throw JsonError("$m at position $i")
        fun value(depth: Int): Any? {
            if (depth > 64) err("nesting too deep")
            ws()
            if (i >= s.length) err("unexpected end")
            return when (val c = s[i]) {
                '{' -> obj(depth)
                '[' -> arr(depth)
                '"' -> str()
                't' -> lit("true", true)
                'f' -> lit("false", false)
                'n' -> lit("null", null)
                else -> if (c == '-' || c in '0'..'9') num() else err("unexpected '$c'")
            }
        }
        fun lit(w: String, v: Any?): Any? { if (!s.startsWith(w, i)) err("bad literal"); i += w.length; return v }
        fun num(): Double {
            val st = i
            if (s[i] == '-') i++
            while (i < s.length && (s[i].isDigit() || s[i] in ".eE+-")) i++
            return s.substring(st, i).toDoubleOrNull() ?: err("bad number")
        }
        fun str(): String {
            i++
            val sb = StringBuilder()
            while (true) {
                if (i >= s.length) err("unterminated string")
                val c = s[i++]
                if (c == '"') return sb.toString()
                if (c == '\\') {
                    if (i >= s.length) err("bad escape")
                    when (val e = s[i++]) {
                        'n' -> sb.append('\n'); 't' -> sb.append('\t'); 'r' -> sb.append('\r'); 'b' -> sb.append('\b'); 'f' -> sb.append('\u000C')
                        '/', '\\', '"' -> sb.append(e)
                        'u' -> { if (i + 4 > s.length) err("bad \\u escape"); sb.append(s.substring(i, i + 4).toInt(16).toChar()); i += 4 }
                        else -> err("bad escape")
                    }
                } else sb.append(c)
            }
        }
        fun arr(depth: Int): List<Any?> {
            i++
            val out = ArrayList<Any?>()
            ws()
            if (i < s.length && s[i] == ']') { i++; return out }
            while (true) {
                out.add(value(depth + 1)); ws()
                if (i >= s.length) err("unterminated array")
                if (s[i] == ',') { i++; continue }
                if (s[i] == ']') { i++; return out }
                err("expected , or ]")
            }
        }
        fun obj(depth: Int): Map<String, Any?> {
            i++
            val out = LinkedHashMap<String, Any?>()
            ws()
            if (i < s.length && s[i] == '}') { i++; return out }
            while (true) {
                ws()
                if (i >= s.length || s[i] != '"') err("expected a key")
                val k = str(); ws()
                if (i >= s.length || s[i] != ':') err("expected :")
                i++
                out[k] = value(depth + 1); ws()
                if (i >= s.length) err("unterminated object")
                if (s[i] == ',') { i++; continue }
                if (s[i] == '}') { i++; return out }
                err("expected , or }")
            }
        }
    }

    fun write(v: Any?, pretty: Boolean = true): String { val sb = StringBuilder(); emit(v, sb, if (pretty) 0 else -1); return sb.toString() }

    private fun emit(v: Any?, sb: StringBuilder, ind: Int) {
        fun nl(n: Int) { if (ind >= 0) { sb.append('\n'); repeat(n) { sb.append("  ") } } }
        when (v) {
            null -> sb.append("null")
            is Boolean -> sb.append(v)
            is Int, is Long -> sb.append(v)
            is Number -> { val d = v.toDouble(); sb.append(if (d == Math.floor(d) && Math.abs(d) < 1e15) d.toLong().toString() else d.toString()) }
            is String -> { sb.append('"'); for (c in v) when (c) { '"' -> sb.append("\\\""); '\\' -> sb.append("\\\\"); '\n' -> sb.append("\\n"); '\r' -> sb.append("\\r"); '\t' -> sb.append("\\t"); else -> if (c < ' ') sb.append(String.format("\\u%04x", c.code)) else sb.append(c) }; sb.append('"') }
            is Map<*, *> -> {
                if (v.isEmpty()) { sb.append("{}"); return }
                sb.append('{'); var first = true
                for ((k, x) in v) { if (!first) sb.append(','); first = false; nl(ind + 1); emit(k.toString(), sb, -1); sb.append(if (ind >= 0) ": " else ":"); emit(x, sb, if (ind >= 0) ind + 1 else -1) }
                nl(ind); sb.append('}')
            }
            is List<*> -> {
                if (v.isEmpty()) { sb.append("[]"); return }
                val simple = v.all { it == null || it is Number || it is Boolean || it is String } && v.size <= 6
                sb.append('[')
                var first = true
                for (x in v) { if (!first) sb.append(if (simple && ind >= 0) ", " else ","); first = false; if (!simple) nl(ind + 1); emit(x, sb, if (simple) -1 else if (ind >= 0) ind + 1 else -1) }
                if (!simple) nl(ind)
                sb.append(']')
            }
            else -> emit(v.toString(), sb, -1)
        }
    }

    // typed accessors that never throw
    @Suppress("UNCHECKED_CAST") fun obj(v: Any?): Map<String, Any?>? = v as? Map<String, Any?>
    @Suppress("UNCHECKED_CAST") fun list(v: Any?): List<Any?>? = v as? List<Any?>
    fun str(v: Any?): String? = v as? String
    fun num(v: Any?): Double? = (v as? Number)?.toDouble()
    fun bool(v: Any?): Boolean? = v as? Boolean
}
