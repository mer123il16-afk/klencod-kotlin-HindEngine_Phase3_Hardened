package com.hindstudio.hindengine.importer

/** Rewrites asset references inside scene / prefab text (used to re-link renamed or flattened assets). */
object SceneRewrite {
    val REF_KEYS = mapOf("ModelRenderer" to ("asset" to "model"), "SpriteRenderer" to ("image" to "sprite"), "AudioSource" to ("clip" to "audio"), "Script" to ("file" to "script"))

    /** [mapper] gets (kind, currentName) and returns the replacement name, or null to keep it. Returns the new text and how many references changed. */
    fun mapRefs(text: String, mapper: (String, String) -> String?): Pair<String, Int> {
        var changed = 0
        val out = text.lineSequence().joinToString("\n") { line ->
            val f = line.split('\t')
            if (f[0] == "C" && f.size >= 4 && REF_KEYS.containsKey(f[2])) {
                val (key, kind) = REF_KEYS[f[2]]!!
                val parts = f.toMutableList()
                for (i in 3 until parts.size) if (parts[i].startsWith("$key=")) {
                    val cur = Schema.unesc(parts[i].substring(key.length + 1))
                    val nn = mapper(kind, cur)
                    if (nn != null && nn != cur) { parts[i] = "$key=" + Schema.esc(nn); changed++ }
                }
                parts.joinToString("\t")
            } else line
        }
        return out to changed
    }

    /** Appends a component line for the object with the given 1-based id (used by auto-binding). */
    fun addComponent(text: String, objectId: Int, type: String, props: Map<String, String>): String {
        val lines = text.lines().toMutableList()
        var last = -1
        for ((i, l) in lines.withIndex()) { val f = l.split('\t'); if ((f[0] == "G" || f[0] == "C") && f.getOrNull(1) == objectId.toString()) last = i }
        if (last < 0) return text
        lines.add(last + 1, "C\t$objectId\t$type" + props.entries.joinToString("") { "\t${it.key}=${Schema.esc(it.value)}" })
        return lines.joinToString("\n")
    }
}
