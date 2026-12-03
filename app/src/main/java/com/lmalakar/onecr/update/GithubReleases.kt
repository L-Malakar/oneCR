package com.lmalakar.onecr.update

import com.lmalakar.onecr.core.designsystem.component.MarkdownParser

/**
 * One GitHub release, reduced to what the updater needs (v0.3.3).
 * Everything here comes from `GET /repos/L-Malakar/oneCR/releases/latest`.
 */
data class UpdateInfo(
    /** Release tag with any leading "v" stripped — "0.3.4", never "v0.3.4". */
    val versionName: String,
    /** The release body (markdown as written on GitHub). */
    val releaseNotes: String,
    /** Direct download URL of the release APK asset. */
    val apkUrl: String,
    /** The release page URL (used by the "open on GitHub" affordances). */
    val releaseUrl: String,
    /** ISO-8601 timestamp of publication, shown as-is in the details. */
    val publishedAt: String,
)

/**
 * Parses the `releases/latest` document and compares versions.
 *
 * Kept free of Android imports so it is unit-testable on the JVM; the only
 * dependency is [MiniJson]. A body that is not a release (rate-limit message,
 * HTML error page, 404 JSON) yields null instead of an exception — the caller
 * treats that as "check failed", never as "no update".
 */
object GithubReleases {

    /** Where oneCR is published — every URL below derives from it. */
    const val REPO = "L-Malakar/oneCR"

    const val LATEST_URL = "https://api.github.com/repos/$REPO/releases/latest"

    /**
     * v0.3.8: the releases LIST endpoint. `/releases/latest` has two blind
     * spots the list does not: a repo whose newest release is a draft or
     * prerelease answers `latest` with 404, and some api.github.com edges
     * serve stale 404s for minutes after a release is published. The list
     * returns every published release, newest first, same quota cost.
     */
    const val LIST_URL = "https://api.github.com/repos/$REPO/releases?per_page=10"

    /**
     * v0.3.11: the full releases list for the Settings rollback sheet. Same
     * endpoint as [LIST_URL] but unpaginated up to GitHub's ceiling of 100 —
     * oneCR has published under twenty releases, so one request carries the
     * whole history the rollback picker needs, newest first.
     */
    const val ALL_LIST_URL = "https://api.github.com/repos/$REPO/releases?per_page=100"

    /** Header GitHub asks for on the REST API. */
    const val ACCEPT_HEADER = "application/vnd.github+json"

    /**
     * v0.3.7 fallback: the releases PAGE instead of the REST API. The
     * unauthenticated api.github.com quota is 60 requests/hour per IP —
     * exhausted within minutes on carrier-grade NAT (thousands of phones
     * behind one address), and some networks throttle or block api.github.com
     * outright. The page is CDN-fronted and rate-limit-free.
     */
    const val WEB_LATEST_URL = "https://github.com/$REPO/releases/latest"

    /**
     * v0.3.8: the plain releases page — the last-ditch web source. When even
     * `releases/latest` misbehaves (empty repo, redirect quirk, cached 404),
     * the list page still renders every published release with its
     * `releases/tag/<tag>` links; the first one is the newest.
     */
    const val WEB_LIST_URL = "https://github.com/$REPO/releases"

    /**
     * v0.3.10: the releases ATOM feed — quota-free like the web pages and
     * richer than both: every entry carries the tag, the publish date and the
     * full rendered release body. When the REST API is rate-limited (the old
     * "Couldn't reach GitHub" era), the tag resolves here AND the notes come
     * along — "What's new" is no longer empty on throttled networks.
     */
    const val ATOM_URL = "https://github.com/$REPO/releases.atom"

    fun expandedAssetsUrl(tag: String): String =
        "https://github.com/$REPO/releases/expanded_assets/$tag"

    /** First "…/releases/tag/&lt;tag&gt;" occurrence in a release page. */
    private val TAG_IN_PAGE = Regex("""releases/tag/(v?\d[\w.+-]*)""")

    /** First APK download href in an expanded-assets fragment. */
    private val APK_HREF = Regex("""href="([^"]*releases/download/[^"]+\.apk)"""")

    /**
     * Extracts the release tag from the `releases/latest` page HTML (it shows
     * up in the canonical link, og:url and every in-page anchor).
     */
    fun parseTagFromHtml(html: String): String? =
        TAG_IN_PAGE.find(html)?.groupValues?.get(1)

    /**
     * Extracts the APK download URL from the expanded-assets fragment
     * (hrefs are site-relative — "/owner/repo/releases/download/…" — so an
     * absolute URL is built when needed).
     */
    fun parseApkUrlFromAssetsHtml(html: String): String? =
        APK_HREF.find(html)?.groupValues?.get(1)?.let { href ->
            if (href.startsWith("http")) href else "https://github.com$href"
        }

    /**
     * v0.3.7 fallback, redesigned in v0.3.10: resolve the latest release
     * through quota-free web sources — the ATOM feed first (tag + date +
     * rendered notes in one request), then the `releases/latest` page and the
     * plain `/releases` list page (tag only). The expanded-assets fragment
     * yields the APK asset; when even that fails, the canonical asset name
     * this project has always published (`oneCR-v<version>.apk`) is derived
     * from the tag. On the page-only paths notes and date stay empty — never
     * fabricated.
     */
    suspend fun latestViaWeb(fetch: suspend (url: String) -> String?): UpdateInfo? {
        // 1) the ATOM feed — one request for tag, date and rendered notes.
        val atomXml = fetch(ATOM_URL)
        val newestEntry = atomXml?.let(::parseAtomFeed)?.firstOrNull { it.tag != null }
        if (newestEntry != null) {
            val tag = newestEntry.tag.orEmpty()
            val version = tag.trim().removePrefix("v").removePrefix("V")
            val apkUrl = fetch(expandedAssetsUrl(tag))
                ?.let { parseApkUrlFromAssetsHtml(it) }
                ?: "https://github.com/$REPO/releases/download/$tag/oneCR-v$version.apk"
            return UpdateInfo(
                versionName = version,
                releaseNotes = MarkdownParser.htmlToMarkdown(newestEntry.contentHtml),
                apkUrl = apkUrl,
                releaseUrl = "https://github.com/$REPO/releases/tag/$tag",
                publishedAt = newestEntry.updated,
            )
        }

        // 2+3) the release pages — tag only (notes unavailable, stay empty).
        val tag = parseTagFromHtml(fetch(WEB_LATEST_URL).orEmpty())
            ?: parseTagFromHtml(fetch(WEB_LIST_URL).orEmpty())
            ?: return null
        val version = tag.trim().removePrefix("v").removePrefix("V")
        val apkUrl = fetch(expandedAssetsUrl(tag))
            ?.let { parseApkUrlFromAssetsHtml(it) }
            ?: "https://github.com/$REPO/releases/download/$tag/oneCR-v$version.apk"
        return UpdateInfo(
            versionName = version,
            releaseNotes = "",
            apkUrl = apkUrl,
            releaseUrl = "https://github.com/$REPO/releases/tag/$tag",
            publishedAt = "",
        )
    }

    /**
     * v0.3.11: the rollback catalog's quota-free fallback, mirroring
     * [latestViaWeb]'s design. The ATOM feed supplies every entry (tag, date,
     * rendered notes) when the REST list is rate-limited; the plain /releases
     * page adds every `releases/tag/<tag>` anchor as a last resort (notes and
     * dates stay empty there — never fabricated). Newest-first throughout;
     * duplicates are removed keeping the first (richest) occurrence.
     */
    suspend fun allViaWeb(fetch: suspend (url: String) -> String?): List<UpdateInfo> {
        val releases = mutableListOf<UpdateInfo>()
        val seen = mutableSetOf<String>()

        fun register(info: UpdateInfo) {
            if (seen.add(info.versionName)) releases.add(info)
        }

        // 1) the ATOM feed — tag, date and rendered notes per entry.
        val atomXml = fetch(ATOM_URL)
        atomXml?.let(::parseAtomFeed)?.forEach { entry ->
            val tag = entry.tag ?: return@forEach
            val version = tag.trim().removePrefix("v").removePrefix("V")
            register(
                UpdateInfo(
                    versionName = version,
                    releaseNotes = MarkdownParser.htmlToMarkdown(entry.contentHtml),
                    apkUrl = "https://github.com/$REPO/releases/download/$tag/oneCR-v$version.apk",
                    releaseUrl = "https://github.com/$REPO/releases/tag/$tag",
                    publishedAt = entry.updated,
                ),
            )
        }

        // 2) the plain /releases page — every tag anchor on it, notes-less.
        val pageHtml = fetch(WEB_LIST_URL)
        if (pageHtml != null && releases.isEmpty()) {
            TAG_IN_PAGE.findAll(pageHtml)
                .map { it.groupValues[1] }
                .forEach { rawTag ->
                    val tag = rawTag.trim()
                    val version = tag.removePrefix("v").removePrefix("V")
                    register(
                        UpdateInfo(
                            versionName = version,
                            releaseNotes = "",
                            apkUrl = "https://github.com/$REPO/releases/download/$tag/oneCR-v$version.apk",
                            releaseUrl = "https://github.com/$REPO/releases/tag/$tag",
                            publishedAt = "",
                        ),
                    )
                }
        }

        return releases
    }

    /**
     * One `<entry>` of the releases ATOM feed (v0.3.10). [tag] is stripped of
     * any leading "v"; [contentHtml] is entity-escaped rendered HTML.
     */
    data class AtomEntry(
        val tag: String?,
        val title: String,
        val updated: String,
        val contentHtml: String,
    )

    /**
     * Parses the releases ATOM feed without an XML dependency — the feed is
     * regular enough for boundary scanning, and anything malformed yields an
     * empty list instead of an exception (a failed fallback must not crash).
     */
    fun parseAtomFeed(xml: String): List<AtomEntry> = runCatching {
        ENTRY_REGEX.findAll(xml).mapNotNull { match ->
            val body = match.groupValues[1]
            val href = LINK_HREF_REGEX.find(body)?.groupValues?.get(1) ?: return@mapNotNull null
            val tag = href.substringAfter("releases/tag/", "").takeIf { it.isNotEmpty() }
                ?: return@mapNotNull null
            AtomEntry(
                tag = tag.trim().removePrefix("v").removePrefix("V"),
                title = unescapeXml(entryText(body, "title")),
                updated = entryText(body, "updated"),
                contentHtml = unescapeXml(CONTENT_REGEX.find(body)?.groupValues?.get(1).orEmpty()),
            )
        }.toList()
    }.getOrDefault(emptyList())

    private val ENTRY_REGEX = Regex("<entry>(.*?)</entry>", RegexOption.DOT_MATCHES_ALL)
    private val LINK_HREF_REGEX = Regex("""<link[^>]*href="([^"]+)"""")
    private val TEXT_TAG_REGEX = Regex("<(\\w+)[^>]*>([^<]*)</\\1>")
    private val CONTENT_REGEX = Regex("<content[^>]*>(.*)</content>", RegexOption.DOT_MATCHES_ALL)

    /** Inner text of the first `<name>…</name>` element in an entry body. */
    private fun entryText(body: String, name: String): String =
        TEXT_TAG_REGEX.findAll(body)
            .firstOrNull { it.groupValues[1] == name }
            ?.groupValues?.get(2)
            .orEmpty()

    /** Reverses the entity escaping the feed applies to its text content. */
    fun unescapeXml(text: String): String = text
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&apos;", "'")
        .replace("&#39;", "'")
        .replace("&nbsp;", " ")
        .replace("&amp;", "&")

    /**
     * Extracts [UpdateInfo] from a `releases/latest` JSON body.
     * Returns null when any required field is missing or no `.apk` asset
     * exists — both mean "this release cannot be installed", not "no update".
     */
    fun parseLatest(json: String): UpdateInfo? = runCatching {
        val root = MiniJson.parse(json) as? Map<*, *> ?: return null
        releaseFrom(root)
    }.getOrNull()

    /**
     * v0.3.8: extracts the newest installable release from a `releases`
     * LIST JSON body. GitHub orders the array newest-first and includes
     * drafts/prereleases, so the first entry carrying an `.apk` asset wins.
     */
    fun parseList(json: String): UpdateInfo? = runCatching {
        val list = MiniJson.parse(json) as? List<*> ?: return null
        list.firstNotNullOfOrNull { entry ->
            (entry as? Map<*, *>)?.let { releaseFrom(it) }
        }
    }.getOrNull()

    /**
     * v0.3.11: parse a `releases` LIST JSON body into EVERY installable
     * release, preserving GitHub's newest-first order. Entries without an
     * `.apk` asset are skipped — a release that cannot be installed has no
     * business in the rollback picker. Never throws: a malformed body yields
     * an empty list and the caller falls through to the web sources.
     */
    fun parseAll(json: String): List<UpdateInfo> = runCatching {
        val list = MiniJson.parse(json) as? List<*> ?: return emptyList()
        list.mapNotNull { entry ->
            (entry as? Map<*, *>)?.let { releaseFrom(it) }
        }
    }.getOrDefault(emptyList())

    /** Shared field extraction for both the `latest` object and list items. */
    private fun releaseFrom(root: Map<*, *>): UpdateInfo? {
        val tag = root["tag_name"] as? String ?: return null
        val htmlUrl = root["html_url"] as? String ?: return null
        val assets = root["assets"] as? List<*> ?: return null
        val apkUrl = assets.firstNotNullOfOrNull { asset ->
            val m = asset as? Map<*, *> ?: return@firstNotNullOfOrNull null
            val name = m["name"] as? String ?: return@firstNotNullOfOrNull null
            if (name.endsWith(".apk", ignoreCase = true)) {
                m["browser_download_url"] as? String
            } else {
                null
            }
        } ?: return null
        return UpdateInfo(
            versionName = tag.trim().removePrefix("v").removePrefix("V"),
            releaseNotes = (root["body"] as? String).orEmpty().trim(),
            apkUrl = apkUrl,
            releaseUrl = htmlUrl,
            publishedAt = (root["published_at"] as? String).orEmpty(),
        )
    }

    /**
     * True when [candidate] sorts after [current]. Segments compare
     * numerically when both are numeric ("0.3.10" > "0.3.4"), lexically
     * otherwise; a missing trailing segment counts as 0 ("0.3" < "0.3.1").
     * Prerelease suffixes ("4-beta") lose to the plain release ("4").
     */
    fun isNewer(current: String, candidate: String): Boolean {
        val a = segments(current)
        val b = segments(candidate)
        val n = maxOf(a.size, b.size)
        for (i in 0 until n) {
            val sa = a.getOrElse(i) { Segment(0, "") }
            val sb = b.getOrElse(i) { Segment(0, "") }
            val numCmp = sa.number.compareTo(sb.number)
            if (numCmp != 0) return numCmp < 0
            val sfxCmp = sa.suffix.compareTo(sb.suffix, ignoreCase = true)
            if (sfxCmp != 0) {
                // A suffix means prerelease: "4" beats "4-beta" whichever
                // side it is on; between suffixes alphabetical decides.
                return when {
                    sa.suffix.isEmpty() -> false // candidate carries a suffix → prerelease
                    sb.suffix.isEmpty() -> true  // current carries a suffix, candidate is the release
                    else -> sfxCmp < 0
                }
            }
        }
        return false
    }

    private fun segments(version: String): List<Segment> =
        version.trim().removePrefix("v").removePrefix("V")
            .split('.', '-', '_')
            .filter { it.isNotEmpty() }
            .map { raw ->
                Segment(
                    number = raw.takeWhile { it.isDigit() }.toIntOrNull() ?: 0,
                    suffix = raw.dropWhile { it.isDigit() },
                )
            }

    private data class Segment(val number: Int, val suffix: String)
}
