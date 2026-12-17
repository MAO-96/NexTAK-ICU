package io.github.mao96.pushstreamer.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReleaseInfoTest {
    private val hash = "a".repeat(64)
    private fun release(tag: String = "v0.2.0", draft: Boolean = false, pre: Boolean = false, digest: Boolean = true) = """
        {"tag_name":"$tag","draft":$draft,"prerelease":$pre,"body":"notes",
         "assets":[
           {"name":"NexTAK-ICU-$tag.apk","size":123,"browser_download_url":"https://example.com/a.apk"${if (digest) ",\"digest\":\"sha256:${hash.uppercase()}\"" else ""}},
           {"name":"NexTAK-ICU-$tag.apk.sha256","size":90,"browser_download_url":"https://example.com/a.apk.sha256"}
         ]}
    """.trimIndent()

    @Test fun versionCode() {
        assertEquals(1_002_003L, ReleaseInfo.versionCodeOf("v1.2.3"))
        assertEquals(2_000L, ReleaseInfo.versionCodeOf("0.2.0"))
        assertNull(ReleaseInfo.versionCodeOf("v1.2"))
        assertNull(ReleaseInfo.versionCodeOf("nightly"))
    }

    @Test fun parse() {
        val r = ReleaseInfo.parse(release())!!
        assertEquals("0.2.0", r.versionName)
        assertEquals(2_000L, r.versionCode)
        assertEquals(hash, r.apkSha256)
        assertEquals(123L, r.apkSize)
        assertEquals("https://example.com/a.apk.sha256", r.sha256Url)
    }

    @Test fun noDigestFallsBackToFile() {
        val r = ReleaseInfo.parse(release(digest = false))!!
        assertNull(r.apkSha256)
        assertEquals("https://example.com/a.apk.sha256", r.sha256Url)
    }

    @Test fun ignoresDraftAndPrerelease() {
        assertNull(ReleaseInfo.parse(release(draft = true)))
        assertNull(ReleaseInfo.parse(release(pre = true)))
    }

    @Test fun sha256File() = assertEquals(hash, ReleaseInfo.parseSha256File("${hash.uppercase()}  NexTAK-ICU-v0.2.0.apk\n"))
}
