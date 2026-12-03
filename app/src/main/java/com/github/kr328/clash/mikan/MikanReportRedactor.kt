package com.github.kr328.clash.mikan

import android.content.Context
import com.github.kr328.clash.common.util.SubscriptionDeviceHeaders
import com.github.kr328.clash.service.store.ServiceStore
import com.github.kr328.clash.util.withProfile
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * What a problem report's logs lose before they leave the device (mikan #303 item 4): the
 * subscriptions' links and tokens, keys, passwords and identifiers, and the addresses and apps of
 * the device's connections. The panel cleans a report again when it comes (contract §5.2), but not
 * of the last two; this keeps all of them off the network in the first place.
 */
object MikanReportRedactor {
    const val MASK = "•••"

    /** A shorter secret would match ordinary words. */
    private const val MIN_SECRET = 6

    /** A link's path segment this long is a token. */
    private const val MIN_TOKEN = 16

    private const val PEM_MARK = "PRIVATE KEY-----"
    private val pemBegin = Regex("(?i)-----BEGIN [A-Z0-9 ]*$PEM_MARK")
    private val pemEnd = Regex("(?i)-----END [A-Z0-9 ]*$PEM_MARK")

    private val bearer = Regex("(?i)\\b(bearer)[ \\t]+[^\\s\"'<>]+")
    private val link = Regex("(?i)https?://[^\\s\"'<>]+")
    private val uuid = Regex("(?i)\\b[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\\b")

    private val keys = listOf(
        "obfs-password", "pre-shared-key", "authorization", "private-key", "private_key", "privatekey",
        "password", "auth-str", "short-id", "short_id", "passwd", "secret", "token", "uuid", "hwid",
        "pass", "psk", "auth",
    )

    // `key: value`, `key=value` and `"key": "value"`. The value is a quoted string, an unclosed
    // quote (to the line's end), or a bare word; never past the line. The quoted string's loops
    // are possessive: nothing in it is matched twice, and a long one cannot overflow the stack.
    private val keyValue = Regex(
        "(?i)(?<![a-z0-9])(\"?)(${keys.joinToString("|")})\\1([ \\t]*[:=][ \\t]*)" +
            "(\"[^\"\\\\\\n]*+(?:\\\\.[^\"\\\\\\n]*+)*+\"|'[^'\\n]*'|[\"'][^\\n]*|[^\\s,;&\"'<>{}\\[\\]]+)",
    )

    /**
     * [text] with these replaced by [MASK], in this order: control characters other than line
     * breaks and tabs dropped; each of [secrets] (6 characters or more) as it is, the longest
     * first; private key blocks; `Bearer` tokens; links; the values of password, key, token and
     * identifier fields; UUIDs; the addresses and apps of the core's connection lines
     * ([MikanReportConnections]). Pure, and the same when applied again.
     */
    fun redact(text: String, secrets: Collection<String>): String {
        var s = dropControls(text)
        secrets.filter { it.isNotBlank() && it.length >= MIN_SECRET }
            .distinct()
            .sortedByDescending { it.length }
            .forEach { s = s.replace(it, MASK) }
        s = maskPrivateKeys(s)
        s = bearer.replace(s) { "${it.groupValues[1]} $MASK" }
        s = link.replace(s, MASK)
        s = keyValue.replace(s) { m ->
            val (quote, key, separator, value) = m.destructured
            quote + key + quote + separator + maskValue(value)
        }
        s = uuid.replace(s, MASK)
        return MikanReportConnections.mask(s, MASK)
    }

    /**
     * What the logs of this device may hold that is nobody else's: every profile's link, bare and
     * as it is, and its token; the profiles' age keys; the X-Hwid; the local proxy's credential.
     * Blocking: call it on an IO dispatcher.
     */
    suspend fun secretsOf(context: Context): List<String> {
        val profiles = withProfile { queryAll() }
        val hwid = SubscriptionDeviceHeaders.headerMap(context)[SubscriptionDeviceHeaders.HEADER_HWID]
        val credential = ServiceStore(context).localProxyCredential.takeIf { it.isNotBlank() }
        return buildList {
            profiles.forEach { profile ->
                addAll(linkSecrets(profile.source))
                profile.ageSecretKey?.let(::add)
            }
            hwid?.let(::add)
            // "user:pass": the password alone is just as private.
            credential?.let { add(it); addAll(it.split(':')) }
        }
    }

    /**
     * [source] as it is, without its query and fragment, and each path segment long enough to be
     * its token: not always the last one, as a link of an imported panel puts a client type after
     * it (`/sub/<token>/clash`), and the app endpoints work under such a link too.
     */
    internal fun linkSecrets(source: String): List<String> {
        val whole = source.trim().takeIf { it.isNotEmpty() } ?: return emptyList()
        val bare = whole.substringBefore('#').substringBefore('?')
        val tokens = bare.toHttpUrlOrNull()?.encodedPathSegments.orEmpty().filter { it.length >= MIN_TOKEN }
        return (listOf(whole, bare) + tokens).distinct()
    }

    /**
     * Private key blocks, BEGIN to END. A block the logs were cut in goes too: a BEGIN without an
     * END to the text's end, an END without a BEGIN from where the text (or the last block) ends.
     * Scanned by hand: a regex spanning the block would backtrack over the whole logs.
     */
    private fun maskPrivateKeys(text: String): String {
        if (!text.contains(PEM_MARK, ignoreCase = true)) return text
        val out = StringBuilder(text.length)
        var from = 0
        while (from < text.length) {
            val begin = pemBegin.find(text, from)
            val end = pemEnd.find(text, from)
            if (end != null && (begin == null || end.range.first < begin.range.first)) {
                out.append(MASK)
                from = end.range.last + 1
            } else if (begin != null) {
                out.append(text, from, begin.range.first).append(MASK)
                from = pemEnd.find(text, begin.range.last + 1)?.let { it.range.last + 1 } ?: text.length
            } else {
                out.append(text, from, text.length)
                from = text.length
            }
        }
        return out.toString()
    }

    private fun dropControls(text: String): String {
        fun kept(c: Char) = !c.isISOControl() || c == '\n' || c == '\t'
        if (text.all(::kept)) return text
        return buildString(text.length) { text.forEach { if (kept(it)) append(it) } }
    }

    private fun maskValue(value: String): String {
        val first = value.first()
        val closed = value.length >= 2 && (first == '"' || first == '\'') && value.last() == first
        return if (closed) "$first$MASK$first" else MASK
    }
}
