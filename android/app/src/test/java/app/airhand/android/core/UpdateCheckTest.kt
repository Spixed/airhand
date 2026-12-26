package app.airhand.android.core

import app.airhand.android.data.Settings
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 自动更新选版本的规则（和桌面版 client/src-tauri/src/update/mod.rs 的测试是同一套） */
class UpdateCheckTest {
    private val repo = "sqlpxc/airhand"

    private fun v(s: String) = AppVersion.parse(s)!!

    private fun release(tag: String, prerelease: Boolean, withApk: Boolean = true, draft: Boolean = false): JSONObject {
        val ver = tag.removePrefix("v")
        val assets = JSONArray().put(
            JSONObject()
                .put("name", "SHA256SUMS.txt")
                .put("browser_download_url", "https://github.com/$repo/releases/download/$tag/SHA256SUMS.txt"),
        )
        if (withApk) {
            assets.put(
                JSONObject()
                    .put("name", "Airhand_${ver}_android.apk")
                    .put("browser_download_url", "https://github.com/$repo/releases/download/$tag/Airhand_${ver}_android.apk")
                    .put("size", 17_000_000)
                    .put("digest", "sha256:" + "AB".repeat(32)),
            )
        }
        return JSONObject()
            .put("tag_name", tag)
            .put("draft", draft)
            .put("prerelease", prerelease)
            .put("html_url", "https://github.com/$repo/releases/tag/$tag")
            .put("assets", assets)
    }

    private fun list() = JSONArray()
        .put(release("v0.4.1-rc.4", true))
        .put(release("v0.4.1-rc.10", true))
        .put(release("v0.4.0", false))
        .put(release("v0.4.0-rc.5", true))
        .put(release("v0.3.1", false))

    private fun picked(l: JSONArray, c: UpdateChannel, current: String) = UpdateCheck.pick(l, c, v(current), repo)?.version

    @Test
    fun versions() {
        assertTrue(v("0.4.1") > v("0.4.1-rc.10"))
        assertTrue(v("0.4.1-rc.10") > v("0.4.1-rc.9"))
        assertTrue(v("0.4.1-rc.1") > v("0.4.0"))
        assertTrue(v("0.10.0") > v("0.9.9"))
        assertTrue(v("1.0.0-alpha") < v("1.0.0-alpha.1"))
        assertTrue(v("1.0.0-alpha.1") < v("1.0.0-beta"))
        assertTrue(v("1.0.0-2") < v("1.0.0-rc"))
        assertEquals(0, v("v0.4.0").compareTo(v("0.4.0")))
        assertEquals("0.4.1-rc.4", v("0.4.1-rc.4").toString())
        assertTrue(v("0.4.1-rc.4").prerelease)
        assertFalse(v("0.4.1").prerelease)
        assertNull(AppVersion.parse("nightly"))
        assertNull(AppVersion.parse("0.4"))
    }

    @Test
    fun stableChannelOnlyTakesReleases() {
        assertEquals("0.4.0", picked(list(), UpdateChannel.STABLE, "0.3.1"))
        assertNull(picked(list(), UpdateChannel.STABLE, "0.4.0"))
        // 装着预发布版、换回了正式版：不降级
        assertNull(picked(list(), UpdateChannel.STABLE, "0.4.1-rc.4"))
    }

    @Test
    fun prereleaseChannelTakesTheNewest() {
        assertEquals("0.4.1-rc.10", picked(list(), UpdateChannel.PRERELEASE, "0.4.0"))
        assertNull(picked(list(), UpdateChannel.PRERELEASE, "0.4.1-rc.10"))
        assertEquals("0.4.1", picked(list().put(release("v0.4.1", false)), UpdateChannel.PRERELEASE, "0.4.1-rc.10"))
    }

    @Test
    fun skipsDraftsOddTagsAndReleasesWithoutTheApk() {
        val l = JSONArray()
            .put(release("v0.5.0", false, draft = true))
            // 版本号带 -rc 却没标成 Pre-release 的也算预发布
            .put(release("v0.4.2-rc.1", false))
            .put(release("nightly", false))
            .put(release("v0.4.3", false, withApk = false))
            .put(release("v0.4.1", false))
        assertEquals("0.4.1", picked(l, UpdateChannel.STABLE, "0.4.0"))
    }

    @Test
    fun apkMustComeFromTheRepo() {
        val r = release("v0.4.1", false)
        r.getJSONArray("assets").getJSONObject(1).put("browser_download_url", "https://example.com/Airhand.apk")
        assertNull(picked(JSONArray().put(r), UpdateChannel.STABLE, "0.4.0"))
    }

    @Test
    fun pickedReleaseDetails() {
        val r = UpdateCheck.pick(JSONArray().put(release("v0.4.1", false)), UpdateChannel.STABLE, v("0.4.0"), repo)!!
        assertFalse(r.prerelease)
        assertEquals("https://github.com/$repo/releases/tag/v0.4.1", r.page)
        assertEquals("Airhand_0.4.1_android.apk", r.assetName)
        assertEquals(17_000_000L, r.size)
        assertEquals("ab".repeat(32), r.sha256)
        assertTrue(r.sums!!.endsWith("/v0.4.1/SHA256SUMS.txt"))
    }

    @Test
    fun checksums() {
        assertEquals("ab".repeat(32), UpdateCheck.digest("sha256:" + "AB".repeat(32)))
        assertNull(UpdateCheck.digest("md5:abc"))
        assertNull(UpdateCheck.digest(null))
        val sums = "${"11".repeat(32)}  Airhand_0.4.1_windows-x64-setup.exe\n${"CD".repeat(32)}  Airhand_0.4.1_android.apk\n"
        assertEquals("cd".repeat(32), UpdateCheck.sumOf(sums, "Airhand_0.4.1_android.apk"))
        assertNull(UpdateCheck.sumOf(sums, "Airhand_0.4.1_ios-unsigned.ipa"))
    }

    @Test
    fun repoNames() {
        assertTrue(UpdateCheck.validRepo("sqlpxc/airhand"))
        for (bad in listOf("", "airhand", "/airhand", "sqlpxc/", "a/b/c", "a b/c")) assertFalse(bad, UpdateCheck.validRepo(bad))
    }

    /** 更新的设置：默认正式版、自动镜像、自动检查，记得住；认不出来的枚举回退默认值 */
    @Test
    fun settings() {
        val def = Settings.parse(JSONObject())
        assertEquals(UpdateChannel.STABLE, def.updateChannel)
        assertEquals(UpdateSource.AUTO, def.updateSource)
        assertEquals("", def.updateMirrorUrl)
        assertTrue(def.checkUpdates)
        val custom = Settings(
            updateChannel = UpdateChannel.PRERELEASE,
            updateSource = UpdateSource.CUSTOM,
            updateMirrorUrl = "https://dl.example.com/airhand",
            checkUpdates = false,
        )
        assertEquals(custom, Settings.parse(custom.toJson()))
        val bad = Settings.parse(
            JSONObject()
                .put("updateChannel", "beta")
                .put("updateSource", "ftp")
                .put("updateMirrorUrl", "https://dl.example.com/airhand/"),
        )
        assertEquals(UpdateChannel.STABLE, bad.updateChannel)
        assertEquals(UpdateSource.AUTO, bad.updateSource)
        assertEquals("https://dl.example.com/airhand", bad.updateMirrorUrl)
    }

    @Test
    fun abiPriorityAndFallback() {
        val ver = "0.6.0"
        val tag = "v$ver"
        fun multiRelease(abis: List<String>, includeUniversal: Boolean): JSONObject {
            val assets = JSONArray()
            for (abi in abis) {
                assets.put(
                    JSONObject()
                        .put("name", "Airhand_${ver}_android-$abi.apk")
                        .put("browser_download_url", "https://github.com/$repo/releases/download/$tag/Airhand_${ver}_android-$abi.apk")
                        .put("size", 10_000_000)
                        .put("digest", "sha256:" + "11".repeat(32)),
                )
            }
            if (includeUniversal) {
                assets.put(
                    JSONObject()
                        .put("name", "Airhand_${ver}_android.apk")
                        .put("browser_download_url", "https://github.com/$repo/releases/download/$tag/Airhand_${ver}_android.apk")
                        .put("size", 25_000_000)
                        .put("digest", "sha256:" + "22".repeat(32)),
                )
            }
            return JSONObject()
                .put("tag_name", tag)
                .put("draft", false)
                .put("prerelease", false)
                .put("html_url", "https://github.com/$repo/releases/tag/$tag")
                .put("assets", assets)
        }

        // 1. 优先匹配 arm64-v8a
        val full = JSONArray().put(multiRelease(listOf("arm64-v8a", "armeabi-v7a", "x86_64"), includeUniversal = true))
        val arm64 = UpdateCheck.pick(full, UpdateChannel.STABLE, v("0.5.0"), repo, abis = listOf("arm64-v8a", "armeabi-v7a"))!!
        assertEquals("Airhand_0.6.0_android-arm64-v8a.apk", arm64.assetName)
        assertEquals(10_000_000L, arm64.size)

        // 2. 无匹配 ABI 时回退通用包 android.apk
        val noMatch = UpdateCheck.pick(full, UpdateChannel.STABLE, v("0.5.0"), repo, abis = listOf("mips64"))!!
        assertEquals("Airhand_0.6.0_android.apk", noMatch.assetName)
        assertEquals(25_000_000L, noMatch.size)

        // 3. 老 Release 仅有 android.apk
        val legacy = JSONArray().put(multiRelease(emptyList(), includeUniversal = true))
        val fallback = UpdateCheck.pick(legacy, UpdateChannel.STABLE, v("0.5.0"), repo, abis = listOf("arm64-v8a"))!!
        assertEquals("Airhand_0.6.0_android.apk", fallback.assetName)
    }

    @Test
    fun manifestAndMirrorHelpers() {
        val manifest = JSONObject()
            .put("schema", 1)
            .put("repo", repo)
            .put(
                "releases",
                JSONArray().put(
                    JSONObject()
                        .put("tag", "v0.6.0")
                        .put("version", "0.6.0")
                        .put("prerelease", false)
                        .put("html_url", "https://github.com/$repo/releases/tag/v0.6.0")
                        .put(
                            "assets",
                            JSONArray()
                                .put(
                                    JSONObject()
                                        .put("name", "Airhand_0.6.0_android-arm64-v8a.apk")
                                        .put("size", 11_000_000)
                                        .put("sha256", "AA".repeat(32))
                                        .put("path", "v0.6.0/Airhand_0.6.0_android-arm64-v8a.apk"),
                                )
                                .put(
                                    JSONObject()
                                        .put("name", "SHA256SUMS.txt")
                                        .put("size", 200)
                                        .put("sha256", "BB".repeat(32))
                                        .put("path", "v0.6.0/SHA256SUMS.txt"),
                                ),
                        ),
                ),
            )
        val picked = UpdateCheck.pickFromManifest(
            manifest,
            mirrorBase = "https://dl.example.com/airhand/",
            channel = UpdateChannel.STABLE,
            current = v("0.5.0"),
            repo = repo,
            abis = listOf("arm64-v8a"),
            fallbackToGithub = true,
        )!!
        assertEquals("https://dl.example.com/airhand/v0.6.0/Airhand_0.6.0_android-arm64-v8a.apk", picked.url)
        assertEquals("https://dl.example.com/airhand/v0.6.0/SHA256SUMS.txt", picked.sums)
        assertEquals("aa".repeat(32), picked.sha256)
        assertEquals("https://github.com/$repo/releases/download/v0.6.0/Airhand_0.6.0_android-arm64-v8a.apk", picked.fallbackUrl)

        assertNull(UpdateCheck.pickFromManifest(JSONObject().put("schema", 2).put("releases", JSONArray()), "https://dl.example.com", UpdateChannel.STABLE, v("0.5.0"), repo))
        assertEquals("https://dl.example.com/airhand", UpdateCheck.normalizeMirrorUrl("https://dl.example.com/airhand///"))
        assertNull(UpdateCheck.normalizeMirrorUrl("http://dl.example.com/airhand", allowHttp = false))
        assertEquals("http://localhost:8080/airhand", UpdateCheck.normalizeMirrorUrl("http://localhost:8080/airhand/", allowHttp = true))
        assertEquals("https://gh-proxy.org/https://github.com/a/b/c.apk", UpdateCheck.rewriteProxyUrl("https://gh-proxy.org/", "https://github.com/a/b/c.apk"))
        assertTrue(UpdateCheck.isHtmlContentType("text/html; charset=utf-8"))
        assertFalse(UpdateCheck.isHtmlContentType("application/vnd.android.package-archive"))
    }
}
