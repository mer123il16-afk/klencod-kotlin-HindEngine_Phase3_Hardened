package com.hindstudio.hindengine.importer

import java.io.File
import java.util.zip.ZipFile

/** Safe, random-access view of a ZIP file: names are normalised, dangerous / junk entries are filtered and reported. */
class ZipSource(file: File, private val maxEntries: Int = 20000, private val maxEntryBytes: Long = 128L * 1024 * 1024,
                private val maxTotalBytes: Long = 2L * 1024 * 1024 * 1024) : AutoCloseable {
    class Entry(val name: String, val size: Long)

    private val zip = ZipFile(file)
    private val byName = LinkedHashMap<String, java.util.zip.ZipEntry>()
    /** Entries that were refused, with the reason (zip-slip paths, bombs...). */
    val rejected = ArrayList<Pair<String, String>>()
    /** Common top-level folder that was stripped (e.g. "MyGame/"), or "". */
    var rootPrefix = ""
        private set

    init {
        var total = 0L
        var count = 0
        val raw = ArrayList<Pair<String, java.util.zip.ZipEntry>>()
        val e = zip.entries()
        while (e.hasMoreElements()) {
            val ze = e.nextElement()
            if (ze.isDirectory) continue
            if (++count > maxEntries) { rejected.add(ze.name to "too many files (limit $maxEntries)"); break }
            val name = normalize(ze.name)
            if (name == null) { rejected.add(ze.name to "unsafe path (would escape the project folder)"); continue }
            if (isJunk(name)) continue
            if (ze.size > maxEntryBytes) { rejected.add(ze.name to "file is larger than ${maxEntryBytes / 1048576} MB"); continue }
            if (ze.size > 10L * 1024 * 1024 && ze.compressedSize > 0 && ze.size / ze.compressedSize > 200) { rejected.add(ze.name to "suspicious compression ratio (zip bomb)"); continue }
            total += maxOf(0L, ze.size)
            if (total > maxTotalBytes) { rejected.add(ze.name to "archive is larger than ${maxTotalBytes / 1048576} MB when unpacked"); break }
            raw.add(name to ze)
        }
        // strip a single common root folder: "Game/scenes/a.hscene" -> "scenes/a.hscene"
        val firsts = raw.map { it.first.substringBefore('/', "") }.toSet()
        if (raw.isNotEmpty() && firsts.size == 1 && firsts.first().isNotEmpty() && raw.all { it.first.contains('/') }) rootPrefix = firsts.first() + "/"
        for ((n, ze) in raw) byName[n.removePrefix(rootPrefix)] = ze
    }

    val entries: List<Entry> get() = byName.map { Entry(it.key, maxOf(0L, it.value.size)) }
    fun has(name: String) = byName.containsKey(name)
    fun size(name: String): Long = maxOf(0L, byName[name]?.size ?: 0L)

    fun read(name: String): ByteArray {
        val ze = byName[name] ?: throw java.io.FileNotFoundException(name)
        zip.getInputStream(ze).use { i ->
            val out = java.io.ByteArrayOutputStream(maxOf(32, minOf(ze.size, 1L shl 20).toInt()))
            val buf = ByteArray(65536)
            var total = 0L
            while (true) {
                val n = i.read(buf); if (n < 0) break
                total += n
                if (total > maxEntryBytes) throw java.io.IOException("entry too large: $name")
                out.write(buf, 0, n)
            }
            return out.toByteArray()
        }
    }

    fun readText(name: String): String = String(read(name), Charsets.UTF_8).removePrefix("\uFEFF")
    override fun close() { zip.close() }

    companion object {
        /** null = unsafe. */
        fun normalize(raw: String): String? {
            var n = raw.replace('\\', '/')
            while (n.startsWith("./")) n = n.substring(2)
            if (n.isEmpty() || n.startsWith("/") || (n.length > 1 && n[1] == ':') || n.contains('\u0000')) return null
            val parts = n.split('/')
            if (parts.any { it == ".." }) return null
            return parts.filter { it.isNotEmpty() && it != "." }.joinToString("/")
        }
        fun isJunk(n: String): Boolean =
            n.startsWith("__MACOSX/") || n.endsWith(".DS_Store") || n.endsWith("Thumbs.db") || n.contains("/.git/") || n.startsWith(".git/")
    }
}
