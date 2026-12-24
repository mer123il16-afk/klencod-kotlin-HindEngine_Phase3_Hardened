package com.hindstudio.hindengine.importer

/** Static checks of Lua scripts against the HIND script API (syntax through the real Lua parser, API names through patterns). */
object LuaScan {
    val OBJECT_METHODS = setOf("getName", "getTag", "isActive", "exists", "setActive", "getPosition", "setPosition", "translate", "getRotation", "setRotation",
        "getScale", "setScale", "lookAt", "distanceTo", "getVelocity", "setVelocity", "destroy", "moveTo", "stopAgent", "resumeAgent", "hasArrived", "setText", "getText", "setFill", "setColor")
    private val TABLE_FIELDS = mapOf("Time" to setOf("delta", "time"), "Input" to setOf("moveX", "moveY", "jump"),
        "Camera" to setOf("setPosition", "getPosition", "setSize"), "Player" to setOf("getPosition"))
    private val BLOCKED = listOf(Regex("""\bos\s*\."""), Regex("""\bio\s*\."""), Regex("""\brequire\s*[\(\"']"""), Regex("""\bloadstring\s*\("""), Regex("""\bload\s*\("""),
        Regex("""\bdofile\s*\("""), Regex("""\bloadfile\s*\("""), Regex("""\bdebug\s*\."""), Regex("""\bcollectgarbage\s*\("""))
    private val OTHER_ENGINE = listOf(Regex("""\btransform\.position\b""") to "Unity", Regex("""\bVector3\s*[\.\(]""") to "Unity/Godot", Regex("""\bGetComponent\b""") to "Unity",
        Regex("""\bgameObject\b""") to "Unity", Regex("""\blove\.\w+""") to "LÖVE", Regex("""\bInput\.(GetKey|GetAxis|GetButton)""") to "Unity",
        Regex("""\bgetNode\s*\(""") to "Godot", Regex("""\bMonoBehaviour\b""") to "Unity", Regex("""\bcc\.\w+""") to "Cocos2d", Regex("""\bgideros\b""") to "Gideros")

    class Result(val issues: List<Issue>, val findCalls: Set<String>, val instantiateCalls: Set<String>, val loadSceneCalls: Set<String>)

    fun analyze(source: String, name: String, luaCheck: (String, String) -> String?): Result {
        val issues = ArrayList<Issue>()
        val err = luaCheck(source, name)
        if (!err.isNullOrBlank()) issues.add(Issue(Level.ERROR, "script.syntax", "syntax error: $err", name))
        val code = stripCommentsAndStrings(source)
        for (r in BLOCKED) r.find(code)?.let { issues.add(Issue(Level.WARNING, "script.blocked", "uses '${it.value.trim()}' which the script sandbox does not provide", name)) }
        for ((r, eng) in OTHER_ENGINE) if (r.containsMatchIn(code)) { issues.add(Issue(Level.ERROR, "script.foreignApi", "uses the $eng API (${r.find(code)!!.value.trim()}): this script was written for another engine and will not work here", name)); break }
        for (m in Regex("""\bself\s*:\s*(\w+)\s*\(""").findAll(code)) if (m.groupValues[1] !in OBJECT_METHODS)
            issues.add(Issue(Level.WARNING, "script.unknownMethod", "self:${m.groupValues[1]}() does not exist in the HIND script API", name))
        for ((table, fields) in TABLE_FIELDS) for (m in Regex("""\b$table\s*[\.:]\s*(\w+)""").findAll(code)) if (m.groupValues[1] !in fields)
            issues.add(Issue(Level.WARNING, "script.unknownField", "$table.${m.groupValues[1]} does not exist in the HIND script API", name))
        fun calls(fn: String) = Regex("""\b$fn\s*\(\s*(["'])(.*?)\1""").findAll(source).map { it.groupValues[2] }.toSet()
        return Result(issues.distinctBy { it.message }, calls("find") + calls("findWithTag"), calls("instantiate"), calls("loadScene"))
    }

    /** Blanks out comments and string contents so patterns don't match inside them (line structure is kept). */
    fun stripCommentsAndStrings(src: String): String {
        val sb = StringBuilder(src.length)
        var i = 0
        while (i < src.length) {
            val c = src[i]
            if (c == '-' && src.startsWith("--", i)) {
                val long = Regex("""^--\[(=*)\[""").find(src.substring(i, minOf(src.length, i + 20)))
                if (long != null) { val close = "]" + long.groupValues[1] + "]"; val e = src.indexOf(close, i); val end = if (e < 0) src.length else e + close.length; for (k in i until end) sb.append(if (src[k] == '\n') '\n' else ' '); i = end; continue }
                while (i < src.length && src[i] != '\n') { sb.append(' '); i++ }
                continue
            }
            if (c == '"' || c == '\'') {
                sb.append(c); i++
                while (i < src.length && src[i] != c && src[i] != '\n') { if (src[i] == '\\') { sb.append(' '); i++ }; if (i < src.length) { sb.append(' '); i++ } }
                if (i < src.length && src[i] == c) { sb.append(c); i++ }
                continue
            }
            sb.append(c); i++
        }
        return sb.toString()
    }
}
