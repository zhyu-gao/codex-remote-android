package com.codex.remote.update

/** Pure semantic version comparison (no Android dependencies, JVM unit-testable). */
object VersionCompare {
    fun isNewerVersion(remoteTag: String, currentVersion: String): Boolean {
        val r = parts(remoteTag)
        val c = parts(currentVersion)
        val n = maxOf(r.size, c.size)
        for (i in 0 until n) {
            val rv = r.getOrElse(i) { 0L }
            val cv = c.getOrElse(i) { 0L }
            if (rv != cv) return rv > cv
        }
        return false
    }

    private fun parts(tag: String): List<Long> {
        val s = tag.trim().removePrefix("v").removePrefix("V")
        val core = s.substringBefore('-').substringBefore('+')
        return core.split('.').map { part -> part.filter { it.isDigit() }.toLongOrNull() ?: 0L }
    }
}
