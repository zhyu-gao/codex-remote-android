package com.codex.remote.update

/** Pure mirror URL planner (no Android dependencies, JVM unit-testable). */
object ApkMirrors {
    const val DOMESTIC_BASE = "https://115.159.41.122:8001/apk-dist"
    const val GH_PROXY_A = "https://gh-proxy.com/"
    const val GH_PROXY_B = "https://gh-proxy.cc/"

    const val MODE_AUTO = "auto"
    const val MODE_GHPROXY = "ghproxy"
    const val MODE_DOMESTIC = "domestic"
    const val MODE_DIRECT = "direct"

    val MODE_LABELS = listOf(
        MODE_AUTO to "自动加速",
        MODE_GHPROXY to "gh-proxy",
        MODE_DOMESTIC to "国内节点",
        MODE_DIRECT to "官方直连",
    )

    fun domesticApkUrl(apkName: String): String = "$DOMESTIC_BASE/$apkName"

    /** Ordered list of (label, url) to try. Manual modes stick to the chosen source. */
    fun downloadPlan(mode: String, apkUrl: String, apkName: String): List<Pair<String, String>> {
        return when (mode) {
            MODE_GHPROXY -> listOf("gh-proxy 加速" to (GH_PROXY_A + apkUrl))
            MODE_DOMESTIC -> listOf("国内服务器节点" to domesticApkUrl(apkName))
            MODE_DIRECT -> listOf("GitHub 官方直连" to apkUrl)
            else -> listOf(
                "gh-proxy 加速" to (GH_PROXY_A + apkUrl),
                "gh-proxy 备用" to (GH_PROXY_B + apkUrl),
                "国内服务器节点" to domesticApkUrl(apkName),
                "GitHub 官方直连" to apkUrl,
            )
        }
    }

    fun shaUrlCandidates(apkUrl: String, officialShaUrl: String?): List<String> {
        val out = mutableListOf("$DOMESTIC_BASE/SHA256SUMS.txt")
        val fallbackSha = if (!officialShaUrl.isNullOrBlank()) officialShaUrl else apkUrl.substringBeforeLast('/') + "/SHA256SUMS.txt"
        out.add(GH_PROXY_A + fallbackSha)
        out.add(fallbackSha)
        return out.distinct()
    }

    fun apiUrlCandidates(): List<String> {
        val official = "https://api.github.com/repos/zhyu-gao/codex-remote-android/releases/latest"
        return listOf(official, GH_PROXY_A + official)
    }
}
