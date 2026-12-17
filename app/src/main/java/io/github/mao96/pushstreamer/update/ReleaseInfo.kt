package io.github.mao96.pushstreamer.update

import org.json.JSONObject

/** The parts of a GitHub release that the updater needs. Pure Kotlin for unit tests. */
data class ReleaseInfo(
    val versionName: String,
    val versionCode: Long,
    val notes: String,
    val apkUrl: String,
    val apkName: String,
    val apkSize: Long,
    /** Lowercase hex; from the asset "digest" field if GitHub gave one. */
    val apkSha256: String?,
    /** URL of a "<apk>.sha256" asset, used when [apkSha256] is missing. */
    val sha256Url: String?,
) {
    companion object {
        /** "v1.2.3" or "1.2.3" → 1_002_003. Returns null for anything else. */
        fun versionCodeOf(tag: String): Long? {
            val m = Regex("""^v?(\d{1,3})\.(\d{1,3})\.(\d{1,3})$""").matchEntire(tag.trim()) ?: return null
            val (a, b, c) = m.destructured
            return a.toLong() * 1_000_000 + b.toLong() * 1_000 + c.toLong()
        }

        /** Parses GET /repos/{o}/{r}/releases/latest. Null if not a usable stable release. */
        fun parse(json: String): ReleaseInfo? {
            val o = JSONObject(json)
            if (o.optBoolean("draft") || o.optBoolean("prerelease")) return null
            val tag = o.optString("tag_name")
            val code = versionCodeOf(tag) ?: return null
            val assets = o.optJSONArray("assets") ?: return null
            val list = (0 until assets.length()).map { assets.getJSONObject(it) }
            val apk = list.firstOrNull { it.optString("name").endsWith(".apk") } ?: return null
            val apkName = apk.getString("name")
            val digest = apk.optString("digest").takeIf { it.startsWith("sha256:") }?.removePrefix("sha256:")?.lowercase()
            val shaAsset = list.firstOrNull { it.optString("name") == "$apkName.sha256" }
            return ReleaseInfo(
                versionName = tag.removePrefix("v"),
                versionCode = code,
                notes = o.optString("body"),
                apkUrl = apk.getString("browser_download_url"),
                apkName = apkName,
                apkSize = apk.optLong("size", -1),
                apkSha256 = digest,
                sha256Url = shaAsset?.optString("browser_download_url"),
            )
        }

        /** First 64-hex token of a .sha256 file ("<hash>  <file>"). */
        fun parseSha256File(text: String): String? =
            Regex("""\b([0-9a-fA-F]{64})\b""").find(text)?.groupValues?.get(1)?.lowercase()
    }
}
