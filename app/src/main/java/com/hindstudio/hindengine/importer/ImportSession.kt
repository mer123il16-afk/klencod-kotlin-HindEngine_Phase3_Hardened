package com.hindstudio.hindengine.importer

import java.io.File

/** Owns the open ZIP and the analysis of it; the plan's lazy conversions read from the ZIP, so keep the session open until the import is done. */
class ImportSession private constructor(val zip: ZipSource?, val plan: ImportPlan) : AutoCloseable {
    fun import(target: File): ImportResult = ProjectImporter.apply(plan, target)
    override fun close() { zip?.close() }

    companion object {
        fun open(file: File, displayName: String, luaCheck: (String, String) -> String?): ImportSession {
            val zip = try { ZipSource(file) } catch (e: Exception) {
                val plan = ImportPlan(ProjectKind.UNKNOWN, displayName)
                plan.issue(Level.ERROR, "zip.invalid", "this is not a readable ZIP archive (${e.javaClass.simpleName}: ${e.message})", fatal = true)
                return ImportSession(null, plan)
            }
            return ImportSession(zip, ProjectAnalyzer(luaCheck).analyze(zip, displayName))
        }
    }
}
