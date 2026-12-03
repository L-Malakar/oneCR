package com.lmalakar.onecr.update

import com.lmalakar.onecr.BuildConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL

/** Outcome of one update check. */
sealed interface UpdateCheck {
    data object UpToDate : UpdateCheck

    /** A newer release exists on GitHub. */
    data class Available(val info: UpdateInfo) : UpdateCheck

    /**
     * The check itself failed. [reason] is one of the [REASON_NETWORK] /
     * [REASON_NO_RELEASE] constants — v0.3.8 splits them so the About row
     * can tell "GitHub never answered" from "GitHub answered but had no
     * installable release"; v0.3.7 called both "couldn't reach GitHub".
     */
    data class Failed(val reason: String) : UpdateCheck

    companion object {
        /** GitHub never answered — offline, blocked or throttled. */
        const val REASON_NETWORK = "network"

        /** GitHub answered, but the answer held no installable release. */
        const val REASON_NO_RELEASE = "no-release"
    }
}

/**
 * Talks to GitHub's `releases/latest` endpoint (v0.3.3), with a v0.3.8
 * four-source chain so one flaky endpoint can no longer fail the check:
 *
 *  1. REST `releases/latest` — the rich payload (notes, date, asset list);
 *  2. REST `releases` list — immune to `latest`'s 404 blind spots (the
 *     newest release being a draft/prerelease, stale CDN 404s);
 *  3. the `releases/latest` web page — no API quota, CDN-fronted (v0.3.7);
 *  4. the plain `/releases` list page — last-ditch web source (v0.3.8).
 *
 * The HTTP fetch is injected as a suspend `(String) -> String?` so unit tests
 * can serve canned responses without a network stack; the production default
 * is [httpGet] — a plain [HttpURLConnection] with short timeouts. This is a
 * background nicety, never worth blocking the UI or the battery for.
 */
class UpdateChecker(
    private val fetch: suspend (url: String) -> String? = ::httpGet,
) {

    suspend fun check(currentVersion: String): UpdateCheck = withContext(Dispatchers.IO) {
        var sawAnswer = false
        // v0.3.10: the whole chain runs against one deadline. The old four
        // (now five) sources each waited their full connect+read timeout, so
        // a blackholed network held the About row's "Talking to GitHub…" for
        // ~100 s with no way out; past the budget the remaining sources are
        // skipped and the check fails fast with honest advice.
        val deadline = System.currentTimeMillis() + CHECK_BUDGET_MS
        val tracked: suspend (String) -> String? = { url ->
            if (System.currentTimeMillis() > deadline) {
                null
            } else {
                // Cancellation is not a network answer — rethrow so a cancelled
                // scope stops marching through the sources (v0.3.9).
                runCatching { fetch(url) }
                    .onFailure { if (it is CancellationException) throw it }
                    .getOrNull()
                    ?.also { sawAnswer = true }
            }
        }

        // 1) REST API latest — the rich payload (release notes, date, assets).
        tracked(GithubReleases.LATEST_URL)
            ?.let { body -> GithubReleases.parseLatest(body) }
            ?.let { info -> return@withContext decide(currentVersion, info) }

        // 2) REST API list (v0.3.8) — `/releases/latest` has two blind spots
        //    the list does not: a 404 when the newest release is a draft or
        //    prerelease, and stale 404s served for minutes right after a
        //    release is published. The list also answers the spent-quota 403
        //    question the same way — by falling through to the web sources.
        tracked(GithubReleases.LIST_URL)
            ?.let { body -> GithubReleases.parseList(body) }
            ?.let { info -> return@withContext decide(currentVersion, info) }

        // 3) Quota-free web sources (v0.3.7, redesigned v0.3.10): the ATOM
        //    feed first — tag + date AND the rendered release notes in one
        //    request, so "What's new" works even with the API rate-limited —
        //    then the releases/latest page and the plain /releases page (tag
        //    only) when the feed misbehaves.
        runCatching { GithubReleases.latestViaWeb(tracked) }
            .onFailure { if (it is CancellationException) throw it }
            .getOrNull()
            ?.let { info -> return@withContext decide(currentVersion, info) }

        // Nothing installable anywhere. Distinguish the two real cases —
        // GitHub answered with no usable release vs. GitHub never answered —
        // so the user gets honest advice instead of one blanket message
        // (v0.3.7 called both "Couldn't reach GitHub").
        UpdateCheck.Failed(
            if (sawAnswer) UpdateCheck.REASON_NO_RELEASE else UpdateCheck.REASON_NETWORK,
        )
    }

    private fun decide(currentVersion: String, info: UpdateInfo): UpdateCheck =
        if (GithubReleases.isNewer(currentVersion, info.versionName)) {
            UpdateCheck.Available(info)
        } else {
            UpdateCheck.UpToDate
        }
}

private const val CONNECT_TIMEOUT_MS = 8_000
private const val READ_TIMEOUT_MS = 12_000

/** Whole-chain budget (v0.3.10) — see [UpdateChecker.check]. */
private const val CHECK_BUDGET_MS = 30_000

/** Plain JVM HTTP GET; returns null for any non-2xx or IO error. */
internal suspend fun httpGet(url: String): String? = withContext(Dispatchers.IO) {
    runCatching {
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = CONNECT_TIMEOUT_MS
            conn.readTimeout = READ_TIMEOUT_MS
            conn.instanceFollowRedirects = true
            if (url.startsWith("https://api.github.com/")) {
                // The versioned Accept header is for the REST API; github.com
                // pages just want the default HTML negotiation.
                conn.setRequestProperty("Accept", GithubReleases.ACCEPT_HEADER)
            }
            // GitHub rejects requests without a User-Agent, and some carriers
            // strip the platform default — always send an explicit one.
            conn.setRequestProperty("User-Agent", "oneCR/${BuildConfig.VERSION_NAME} (in-app updater)")
            if (conn.responseCode !in 200..299) return@runCatching null
            conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }.onFailure { if (it is CancellationException) throw it }.getOrNull()
}
