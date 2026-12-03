package com.lmalakar.onecr.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private val latestJson = """
    {
      "url": "https://api.github.com/repos/L-Malakar/oneCR/releases/123",
      "html_url": "https://github.com/L-Malakar/oneCR/releases/tag/0.3.4",
      "tag_name": "v0.3.4",
      "name": "oneCR v0.3.4",
      "body": "### Added\r\n- In-app updater\r\n\r\n### Fixed\r\n- About page",
      "draft": false,
      "prerelease": false,
      "published_at": "2026-11-26T09:30:00Z",
      "assets": [
        {
          "name": "SHA256SUMS.txt",
          "browser_download_url": "https://github.com/L-Malakar/oneCR/releases/download/0.3.4/SHA256SUMS.txt"
        },
        {
          "name": "oneCR-v0.3.4.apk",
          "browser_download_url": "https://github.com/L-Malakar/oneCR/releases/download/0.3.4/oneCR-v0.3.4.apk"
        }
      ]
    }
""".trimIndent()

class GithubReleasesTest {

    @Test
    fun `parses the latest release`() {
        val info = GithubReleases.parseLatest(latestJson)
        assertEquals("0.3.4", info!!.versionName)
        assertEquals("https://github.com/L-Malakar/oneCR/releases/download/0.3.4/oneCR-v0.3.4.apk", info.apkUrl)
        assertEquals("https://github.com/L-Malakar/oneCR/releases/tag/0.3.4", info.releaseUrl)
        assertEquals("2026-11-26T09:30:00Z", info.publishedAt)
        assertTrue(info.releaseNotes.contains("In-app updater"))
        assertTrue(info.releaseNotes.contains("\r\n")) // notes stay verbatim
    }

    @Test
    fun `release without apk asset is not installable`() {
        val noApk = latestJson.replace("oneCR-v0.3.4.apk", "oneCR-v0.3.4.zip")
        assertNull(GithubReleases.parseLatest(noApk))
    }

    @Test
    fun `error payloads yield null instead of an update`() {
        assertNull(GithubReleases.parseLatest("""{"message":"Not Found"}"""))
        assertNull(GithubReleases.parseLatest("<html><body>rate limited</body></html>"))
        assertNull(GithubReleases.parseLatest(""))
    }

    @Test
    fun `version comparison is numeric per segment`() {
        assertTrue(GithubReleases.isNewer("0.3.3", "0.3.4"))
        assertTrue(GithubReleases.isNewer("0.3.9", "0.3.10"))
        assertTrue(GithubReleases.isNewer("0.9", "0.10"))
        assertTrue(GithubReleases.isNewer("1.2.3", "2.0.0"))
        assertTrue(GithubReleases.isNewer("0.3", "0.3.1"))
        assertTrue(GithubReleases.isNewer("v0.3.3", "v0.3.4"))
        assertFalse(GithubReleases.isNewer("0.3.4", "0.3.4"))
        assertFalse(GithubReleases.isNewer("0.3.5", "0.3.4"))
        assertFalse(GithubReleases.isNewer("0.4.0", "0.3.99"))
        assertFalse(GithubReleases.isNewer("1.0.0", "1.0.0-beta"))
        assertTrue(GithubReleases.isNewer("1.0.0-beta", "1.0.0"))
    }
}

class UpdateCheckerTest {

    @Test
    fun `newer release becomes Available`() = kotlinx.coroutines.runBlocking {
        val checker = UpdateChecker(fetch = { latestJson })
        val result = checker.check("0.3.3")
        assertTrue(result is UpdateCheck.Available)
        assertEquals("0.3.4", (result as UpdateCheck.Available).info.versionName)
    }

    @Test
    fun `same version is UpToDate`() = kotlinx.coroutines.runBlocking {
        val checker = UpdateChecker(fetch = { latestJson })
        assertTrue(checker.check("0.3.4") is UpdateCheck.UpToDate)
    }

    @Test
    fun `older current version than latest is still UpToDate`() = kotlinx.coroutines.runBlocking {
        val checker = UpdateChecker(fetch = { latestJson })
        assertTrue(checker.check("0.9.9") is UpdateCheck.UpToDate)
    }

    @Test
    fun `fetch failure is Failed, never an update`() = kotlinx.coroutines.runBlocking {
        val checker = UpdateChecker(fetch = { null })
        assertTrue(checker.check("0.3.3") is UpdateCheck.Failed)
    }

    @Test
    fun `garbage body is Failed`() = kotlinx.coroutines.runBlocking {
        val checker = UpdateChecker(fetch = { "502 Bad Gateway" })
        assertTrue(checker.check("0.3.3") is UpdateCheck.Failed)
    }

    // ---- v0.3.7: the web fallback (the "Couldn't reach GitHub" fix) ----

    /** The release page as GitHub serves it: the tag is in every anchor. */
    private val releasePageHtml = """
        <!doctype html><html><head>
        <link rel="canonical" href="https://github.com/L-Malakar/oneCR/releases/tag/v0.3.7">
        <meta property="og:url" content="https://github.com/L-Malakar/oneCR/releases/tag/v0.3.7">
        </head><body><a href="/L-Malakar/oneCR/releases/tag/v0.3.7">oneCR v0.3.7</a></body></html>
    """.trimIndent()

    /** The expanded-assets fragment: the APK asset href (site-relative). */
    private val assetsHtml = """
        <div id="assets">
        <a href="/L-Malakar/oneCR/releases/download/v0.3.7/SHA256SUMS-v0.3.7.txt">SHA256SUMS</a>
        <a href="/L-Malakar/oneCR/releases/download/v0.3.7/oneCR-v0.3.7.apk">oneCR-v0.3.7.apk</a>
        </div>
    """.trimIndent()

    @Test
    fun `parses the tag out of the release page`() {
        assertEquals("v0.3.7", GithubReleases.parseTagFromHtml(releasePageHtml))
        assertNull(GithubReleases.parseTagFromHtml("<html>no tags here</html>"))
        assertNull(GithubReleases.parseTagFromHtml(""))
    }

    @Test
    fun `parses the apk href out of the assets fragment`() {
        assertEquals(
            "https://github.com/L-Malakar/oneCR/releases/download/v0.3.7/oneCR-v0.3.7.apk",
            GithubReleases.parseApkUrlFromAssetsHtml(assetsHtml),
        )
        assertNull(GithubReleases.parseApkUrlFromAssetsHtml("<div>no assets</div>"))
    }

    @Test
    fun `api failure falls back to the releases web page`() = kotlinx.coroutines.runBlocking {
        // Carrier-grade NAT reality: api.github.com is rate-limited (null),
        // github.com pages are not. The web path must still find the update.
        val checker = UpdateChecker(fetch = { url ->
            when {
                url == GithubReleases.LATEST_URL -> null // API rate-limited
                url == GithubReleases.WEB_LATEST_URL -> releasePageHtml
                url.contains("expanded_assets") -> assetsHtml
                else -> null
            }
        })
        val result = checker.check("0.3.6")
        assertTrue(result is UpdateCheck.Available)
        val info = (result as UpdateCheck.Available).info
        assertEquals("0.3.7", info.versionName)
        assertEquals(
            "https://github.com/L-Malakar/oneCR/releases/download/v0.3.7/oneCR-v0.3.7.apk",
            info.apkUrl,
        )
        assertEquals("https://github.com/L-Malakar/oneCR/releases/tag/v0.3.7", info.releaseUrl)
    }

    @Test
    fun `web fallback works without the assets fragment via the canonical name`() =
        kotlinx.coroutines.runBlocking {
            val checker = UpdateChecker(fetch = { url ->
                when {
                    url == GithubReleases.LATEST_URL -> "502 Bad Gateway"
                    url == GithubReleases.WEB_LATEST_URL -> releasePageHtml
                    else -> null // expanded_assets failed
                }
            })
            val result = checker.check("0.3.6")
            assertTrue(result is UpdateCheck.Available)
            val info = (result as UpdateCheck.Available).info
            // The canonical asset name is derived from the tag — this project
            // has always published oneCR-v<version>.apk.
            assertEquals(
                "https://github.com/L-Malakar/oneCR/releases/download/v0.3.7/oneCR-v0.3.7.apk",
                info.apkUrl,
            )
        }

    @Test
    fun `web fallback respects an up-to-date device`() = kotlinx.coroutines.runBlocking {
        val checker = UpdateChecker(fetch = { url ->
            when {
                url == GithubReleases.LATEST_URL -> null
                url == GithubReleases.WEB_LATEST_URL -> releasePageHtml
                else -> assetsHtml
            }
        })
        assertTrue(checker.check("0.3.7") is UpdateCheck.UpToDate)
    }

    @Test
    fun `everything unreachable is still Failed, never an update`() = kotlinx.coroutines.runBlocking {
        val checker = UpdateChecker(fetch = { null })
        assertTrue(checker.check("0.3.6") is UpdateCheck.Failed)
    }

    // ---- v0.3.8: the four-source chain and the honest failure reasons ----

    /** The `releases` LIST payload: a prerelease without an APK, then 0.3.8. */
    private val listJson = """
        [
          {
            "html_url": "https://github.com/L-Malakar/oneCR/releases/tag/v0.3.9-rc1",
            "tag_name": "v0.3.9-rc1",
            "name": "oneCR v0.3.9-rc1",
            "body": "",
            "draft": false,
            "prerelease": true,
            "published_at": "2026-12-01T10:00:00Z",
            "assets": []
          },
          {
            "html_url": "https://github.com/L-Malakar/oneCR/releases/tag/v0.3.8",
            "tag_name": "v0.3.8",
            "name": "oneCR v0.3.8",
            "body": "### Fixed\r\n- the update check",
            "draft": false,
            "prerelease": false,
            "published_at": "2026-12-02T09:00:00Z",
            "assets": [
              {
                "name": "oneCR-v0.3.8.apk",
                "browser_download_url": "https://github.com/L-Malakar/oneCR/releases/download/v0.3.8/oneCR-v0.3.8.apk"
              }
            ]
          }
        ]
    """.trimIndent()

    @Test
    fun `parses the newest installable release out of the list`() {
        val info = GithubReleases.parseList(listJson)
        assertEquals("0.3.8", info!!.versionName) // the apk-less prerelease is skipped
        assertEquals(
            "https://github.com/L-Malakar/oneCR/releases/download/v0.3.8/oneCR-v0.3.8.apk",
            info.apkUrl,
        )
        assertEquals("2026-12-02T09:00:00Z", info.publishedAt)
        assertTrue(info.releaseNotes.contains("update check"))
    }

    @Test
    fun `list endpoint rescues a blind-spotted latest`() = kotlinx.coroutines.runBlocking {
        // /releases/latest 404s when the newest release is a draft/prerelease
        // or right after publishing — the list still answers.
        val checker = UpdateChecker(fetch = { url ->
            when (url) {
                GithubReleases.LATEST_URL -> null
                GithubReleases.LIST_URL -> listJson
                else -> null
            }
        })
        val result = checker.check("0.3.7")
        assertTrue(result is UpdateCheck.Available)
        assertEquals("0.3.8", (result as UpdateCheck.Available).info.versionName)
    }

    @Test
    fun `reachable GitHub without any release is no-release, not network`() =
        kotlinx.coroutines.runBlocking {
            // Every endpoint answers 200 with a "nothing here" page.
            val empty = "<html>There aren't any releases here</html>"
            val checker = UpdateChecker(fetch = { empty })
            val result = checker.check("0.3.7")
            assertTrue(result is UpdateCheck.Failed)
            assertEquals(UpdateCheck.REASON_NO_RELEASE, (result as UpdateCheck.Failed).reason)
        }

    @Test
    fun `unreachable GitHub stays a network failure`() = kotlinx.coroutines.runBlocking {
        val checker = UpdateChecker(fetch = { null })
        val result = checker.check("0.3.7")
        assertEquals(UpdateCheck.REASON_NETWORK, (result as UpdateCheck.Failed).reason)
    }

    @Test
    fun `web list page rescues a tagless latest page`() = kotlinx.coroutines.runBlocking {
        // The releases/latest page serves its tagless "no releases" body; the
        // plain /releases page still lists every published tag.
        val listPageHtml = """
            <html><body>
            <a href="/L-Malakar/oneCR/releases/tag/v0.3.8">oneCR v0.3.8</a>
            <a href="/L-Malakar/oneCR/releases/tag/v0.3.7">oneCR v0.3.7</a>
            </body></html>
        """.trimIndent()
        val assets38Html = """
            <div id="assets">
            <a href="/L-Malakar/oneCR/releases/download/v0.3.8/oneCR-v0.3.8.apk">oneCR-v0.3.8.apk</a>
            </div>
        """.trimIndent()
        val checker = UpdateChecker(fetch = { url ->
            when {
                url.startsWith("https://api.github.com/") -> null // quota spent
                url == GithubReleases.WEB_LATEST_URL -> "<html>no releases here</html>"
                url == GithubReleases.WEB_LIST_URL -> listPageHtml
                url.contains("expanded_assets") -> assets38Html
                else -> null
            }
        })
        val result = checker.check("0.3.7")
        assertTrue(result is UpdateCheck.Available)
        val info = (result as UpdateCheck.Available).info
        assertEquals("0.3.8", info.versionName)
        assertEquals(
            "https://github.com/L-Malakar/oneCR/releases/download/v0.3.8/oneCR-v0.3.8.apk",
            info.apkUrl,
        )
    }

    // ---- v0.3.10: the ATOM feed fallback — notes even when the API is spent ----

    /** A trimmed slice of the real releases.atom shape (escaped HTML body). */
    private val atomXml = """
        <?xml version="1.0" encoding="UTF-8"?>
        <feed xmlns="http://www.w3.org/2005/Atom" xml:lang="en-US">
          <id>tag:github.com,2008:https://github.com/L-Malakar/oneCR/releases</id>
          <link type="text/html" rel="alternate" href="https://github.com/L-Malakar/oneCR/releases"/>
          <title>Release notes from oneCR</title>
          <updated>2026-12-02T13:59:36Z</updated>
          <entry>
            <id>tag:github.com,2008:Repository/1466567204/0.3.10</id>
            <updated>2026-12-02T14:01:33Z</updated>
            <link rel="alternate" type="text/html" href="https://github.com/L-Malakar/oneCR/releases/tag/0.3.10"/>
            <title>oneCR (v-0.3.10)</title>
            <content type="html">&lt;h2&gt;What&amp;#39;s new&lt;/h2&gt;
        &lt;p&gt;&lt;strong&gt;Update page&lt;/strong&gt; now renders &lt;em&gt;markdown&lt;/em&gt;.&lt;br&gt;
        Read more / less on long notes.&lt;/p&gt;
        &lt;ul&gt;&lt;li&gt;one&lt;/li&gt;&lt;li&gt;two&lt;/li&gt;&lt;/ul&gt;
            </content>
          </entry>
          <entry>
            <id>tag:github.com,2008:Repository/1466567204/0.3.9</id>
            <updated>2026-11-30T10:00:00Z</updated>
            <link rel="alternate" type="text/html" href="https://github.com/L-Malakar/oneCR/releases/tag/v0.3.9"/>
            <title>oneCR (v-0.3.9)</title>
            <content type="html">&lt;p&gt;older&lt;/p&gt;</content>
          </entry>
        </feed>
    """.trimIndent()

    @Test
    fun `parses the newest atom entry with tag date and notes`() {
        val entries = GithubReleases.parseAtomFeed(atomXml)
        assertEquals(2, entries.size)
        val newest = entries.first()
        assertEquals("0.3.10", newest.tag)
        assertEquals("oneCR (v-0.3.10)", newest.title)
        assertEquals("2026-12-02T14:01:33Z", newest.updated)
        assertTrue(newest.contentHtml.contains("<h2>"))
        // XML-unescape only: the HTML-level &#39; resolves in htmlToMarkdown.
        assertTrue(newest.contentHtml.contains("What&#39;s new"))
    }

    @Test
    fun `malformed atom yields an empty list instead of throwing`() {
        assertTrue(GithubReleases.parseAtomFeed("").isEmpty())
        assertTrue(GithubReleases.parseAtomFeed("<feed><entry><link href=\"broken").isEmpty())
    }

    @Test
    fun `atom rescues the whole check when the api quota is spent`() =
        kotlinx.coroutines.runBlocking {
            // The carrier-grade NAT case from v0.3.7-v0.3.9: both REST calls
            // rate-limited. The quota-free feed still finds 0.3.10 AND carries
            // the rendered notes — What's new is no longer empty.
            val checker = UpdateChecker(fetch = { url ->
                when {
                    url.startsWith("https://api.github.com/") -> null // 403 quota
                    url == GithubReleases.ATOM_URL -> atomXml
                    url.contains("expanded_assets") ->
                        "<a href=\"/L-Malakar/oneCR/releases/download/0.3.10/oneCR-v0.3.10.apk\">apk</a>"
                    else -> null
                }
            })
            val result = checker.check("0.3.9")
            assertTrue(result is UpdateCheck.Available)
            val info = (result as UpdateCheck.Available).info
            assertEquals("0.3.10", info.versionName)
            assertEquals(
                "https://github.com/L-Malakar/oneCR/releases/download/0.3.10/oneCR-v0.3.10.apk",
                info.apkUrl,
            )
            assertEquals("2026-12-02T14:01:33Z", info.publishedAt)
            // Notes arrived and were converted to markdown for the renderer.
            assertTrue(info.releaseNotes.contains("## What's new"))
            assertTrue(info.releaseNotes.contains("**Update page**"))
            assertTrue(info.releaseNotes.contains("- one"))
        }

    @Test
    fun `atom feed respects an up-to-date device`() = kotlinx.coroutines.runBlocking {
        val checker = UpdateChecker(fetch = { url ->
            when {
                url.startsWith("https://api.github.com/") -> null
                url == GithubReleases.ATOM_URL -> atomXml
                else -> null
            }
        })
        assertTrue(checker.check("0.3.10") is UpdateCheck.UpToDate)
    }

    // ---- v0.3.11: the rollback catalog (parseAll + allViaWeb) ----

    /**
     * The full `/releases?per_page=100` body, newest first — three releases,
     * one of them (0.3.8) deliberately asset-less so the parser must skip it.
     */
    private val allReleasesJson = """
        [
          {
            "html_url": "https://github.com/L-Malakar/oneCR/releases/tag/0.3.11",
            "tag_name": "v0.3.11",
            "body": "Rollback note",
            "published_at": "2026-12-03T10:00:00Z",
            "assets": [
              {"name": "oneCR-v0.3.11.apk",
               "browser_download_url": "https://github.com/L-Malakar/oneCR/releases/download/0.3.11/oneCR-v0.3.11.apk"}
            ]
          },
          {
            "html_url": "https://github.com/L-Malakar/oneCR/releases/tag/0.3.10",
            "tag_name": "v0.3.10",
            "body": "Older note",
            "published_at": "2026-12-02T10:00:00Z",
            "assets": [
              {"name": "oneCR-v0.3.10.apk",
               "browser_download_url": "https://github.com/L-Malakar/oneCR/releases/download/0.3.10/oneCR-v0.3.10.apk"}
            ]
          },
          {
            "html_url": "https://github.com/L-Malakar/oneCR/releases/tag/0.3.8",
            "tag_name": "v0.3.8",
            "body": "No apk attached",
            "published_at": "2026-11-30T10:00:00Z",
            "assets": [
              {"name": "SHA256SUMS-v0.3.8.txt",
               "browser_download_url": "https://github.com/L-Malakar/oneCR/releases/download/0.3.8/SHA256SUMS-v0.3.8.txt"}
            ]
          }
        ]
    """.trimIndent()

    @Test
    fun `parseAll returns every installable release in order`() {
        val all = GithubReleases.parseAll(allReleasesJson)
        assertEquals(listOf("0.3.11", "0.3.10"), all.map { it.versionName })
        assertEquals(
            "https://github.com/L-Malakar/oneCR/releases/download/0.3.11/oneCR-v0.3.11.apk",
            all.first().apkUrl,
        )
        assertEquals("Rollback note", all.first().releaseNotes)
        assertEquals("2026-12-03T10:00:00Z", all.first().publishedAt)
    }

    @Test
    fun `parseAll tolerates malformed bodies`() {
        assertTrue(GithubReleases.parseAll("").isEmpty())
        assertTrue(GithubReleases.parseAll("<html>rate limited</html>").isEmpty())
        assertTrue(GithubReleases.parseAll("""{"message":"Not Found"}""").isEmpty())
    }

    @Test
    fun `allViaWeb catalog comes from the atom feed`() = kotlinx.coroutines.runBlocking {
        val fetched = GithubReleases.allViaWeb { url ->
            if (url == GithubReleases.ATOM_URL) atomXml else null
        }
        // The feed carries the two newest releases (0.3.10, 0.3.9) — newest
        // first, canonical APK URLs derived from the tags.
        assertTrue(fetched.map { it.versionName }.contains("0.3.10"))
        assertTrue(fetched.first().apkUrl.contains("releases/download/"))
    }

    @Test
    fun `allViaWeb falls through to the releases page tags`() = kotlinx.coroutines.runBlocking {
        val listPage = """
            <html><body>
            <a href="/L-Malakar/oneCR/releases/tag/v0.3.11">0.3.11</a>
            <a href="/L-Malakar/oneCR/releases/tag/v0.3.10">0.3.10</a>
            <a href="/L-Malakar/oneCR/releases/tag/v0.3.9">0.3.9</a>
            </body></html>
        """.trimIndent()
        val fetched = GithubReleases.allViaWeb { url ->
            if (url == GithubReleases.WEB_LIST_URL) listPage else null
        }
        assertEquals(listOf("0.3.11", "0.3.10", "0.3.9"), fetched.map { it.versionName })
        assertEquals("", fetched.first().releaseNotes) // never fabricated
        assertEquals(
            "https://github.com/L-Malakar/oneCR/releases/download/v0.3.11/oneCR-v0.3.11.apk",
            fetched.first().apkUrl,
        )
    }

    @Test
    fun `allViaWeb returns nothing when every source is dark`() = kotlinx.coroutines.runBlocking {
        assertTrue(GithubReleases.allViaWeb { null }.isEmpty())
    }
}

class MiniJsonTest {

    @Test
    fun `parses scalars and containers`() {
        assertEquals("hi", MiniJson.parse("\"hi\""))
        assertEquals(1.5, MiniJson.parse("1.5"))
        assertEquals(true, MiniJson.parse("true"))
        assertEquals(null, MiniJson.parse("null"))
        assertEquals(listOf(1.0, 2.0, 3.0), MiniJson.parse("[1, 2, 3]"))
        @Suppress("UNCHECKED_CAST")
        val obj = MiniJson.parse("""{"a": 1, "b": [true, null], "c": {"d": "e"}}""") as Map<String, Any?>
        assertEquals(1.0, obj["a"])
        assertEquals(listOf(true, null), obj["b"])
        assertEquals(mapOf("d" to "e"), obj["c"])
    }

    @Test
    fun `resolves every string escape`() {
        assertEquals(
            "a\"b\\c/d\be\u000Cf\ng\rh\tiě",
            MiniJson.parse(""""a\"b\\c\/d\be\ff\ng\rh\ti\u011B""""),
        )
    }

    @Test
    fun `rejects malformed documents`() {
        listOf(
            "{\"a\":}",
            "[1, 2",
            "\"unterminated",
            "{\"a\" 1}",
            "tru",
            "{}extra",
        ).forEach { text ->
            assertTrue("expected failure for: $text", runCatching { MiniJson.parse(text) }.isFailure)
        }
    }
}
