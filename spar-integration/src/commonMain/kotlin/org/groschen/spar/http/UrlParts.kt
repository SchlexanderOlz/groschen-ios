package org.groschen.spar.http

/**
 * The parts of an absolute URL that the HTTPS check, the host allowlist and the request signature look at.
 *
 * This is a small own parser instead of `java.net.URI`, which common code does not have. It follows the grammar of
 * `java.net.URI` (RFC 2396 with the IPv6 extension of RFC 2732) where it matters for these checks and refuses
 * everything that is doubtful:
 *
 * - a URL that `java.net.URI` rejects as malformed (space, backslash, `{`, `|`, `^`, control characters, a lone
 *   `%`, `[` in the path, a missing authority after `//`, an illegal scheme) throws [IllegalArgumentException];
 * - an authority that is not a plain `host[:port]`, so that `java.net.URI` has no host for it (underscore,
 *   percent escape, non-ASCII, `127.1`, a second `@`, ...), gives [host] `null`.
 *
 * [host] is lower-cased, an IPv6 literal keeps its brackets and a trailing dot is kept: `example.com.` is a
 * different host name than `example.com` and never matches an allowlist entry.
 */
internal class UrlParts(
    val scheme: String?,
    val userInfo: String?,
    val host: String?,
    /** `null` when the URL has no port or an empty one (`https://host:/`). */
    val port: Int?,
    /** The path exactly as written, `null` for an opaque URL such as `mailto:a@b.c`. */
    val rawPath: String?,
) {
    companion object {
        private const val UNRESERVED_MARKS = "-_.!~*'()"
        private const val RESERVED = ";/?:@&=+$,[]"

        fun parse(url: String): UrlParts {
            val n = url.length
            var p = 0
            var scheme: String? = null

            // scheme: only if a ':' comes before the first '/', '?' or '#'
            val firstDelimiter = url.indexOfFirst { it == ':' || it == '/' || it == '?' || it == '#' }
            if (firstDelimiter >= 0 && url[firstDelimiter] == ':') {
                require(firstDelimiter > 0) { "Expected scheme name at index 0: $url" }
                val name = url.substring(0, firstDelimiter)
                require(isScheme(name)) { "Illegal character in scheme name: $url" }
                scheme = name.lowercase()
                p = firstDelimiter + 1
                if (p < n && url[p] != '/') {
                    // opaque URI: scheme-specific part up to the fragment
                    val hash = url.indexOf('#', p).let { if (it < 0) n else it }
                    checkChars(url, p, hash, ::isUric, "scheme-specific part")
                    if (hash < n) checkChars(url, hash + 1, n, ::isUric, "fragment")
                    return UrlParts(scheme, null, null, null, null)
                }
                require(p < n) { "Expected scheme-specific part at index $p: $url" }
            }

            var userInfo: String? = null
            var host: String? = null
            var port: Int? = null
            if (url.startsWith("//", p)) {
                p += 2
                var q = p
                while (q < n && url[q] != '/' && url[q] != '?' && url[q] != '#') q++
                if (q > p) {
                    val authority = url.substring(p, q)
                    val server = parseAuthority(authority)
                    // without a host the authority is "registry based" and has no user info for java.net.URI
                    userInfo = if (server.host != null) server.userInfo else null
                    host = server.host
                    port = server.port
                } else {
                    require(q < n) { "Expected authority at index $p: $url" }
                }
                p = q
            }

            var end = p
            while (end < n && url[end] != '?' && url[end] != '#') end++
            val path = url.substring(p, end)
            checkChars(path, 0, path.length, ::isPathChar, "path")
            if (end < n && url[end] == '?') {
                val hash = url.indexOf('#', end).let { if (it < 0) n else it }
                checkChars(url, end + 1, hash, ::isUric, "query")
                end = hash
            }
            if (end < n) checkChars(url, end + 1, n, ::isUric, "fragment")
            return UrlParts(scheme, userInfo, host, port, path)
        }

        private class Server(val userInfo: String?, val host: String?, val port: Int?)

        private fun parseAuthority(authority: String): Server {
            require(authority.all { it.isAsciiAlnum() || it in UNRESERVED_MARKS || it in ";:&=+$,@[]%" || isOther(it) }) {
                "Illegal character in authority: $authority"
            }
            val at = authority.indexOf('@')
            val userInfo = if (at >= 0) authority.substring(0, at) else null
            val hostPort = if (at >= 0) authority.substring(at + 1) else authority
            if (userInfo != null && !userInfo.all { isUserInfoChar(it) || it == '%' }) return Server(userInfo, null, null)
            if (!hasValidEscapes(authority)) throw IllegalArgumentException("Malformed escape pair in authority: $authority")

            val host: String
            var portText: String? = null
            if (hostPort.startsWith("[")) {
                // `[` is not allowed in a registry name, so java.net.URI rejects the whole URL if the literal is bad.
                val close = hostPort.indexOf(']')
                require(close >= 0) { "Expected closing bracket for IPv6 address: $authority" }
                val literal = hostPort.substring(0, close + 1)
                require(isIpv6Literal(literal.substring(1, literal.length - 1))) { "Malformed IPv6 address: $authority" }
                host = literal.lowercase()
                val rest = hostPort.substring(close + 1)
                if (rest.isNotEmpty()) {
                    require(rest[0] == ':' && rest.drop(1).all { it in '0'..'9' }) { "Malformed port in authority: $authority" }
                    portText = rest.substring(1)
                }
            } else {
                val colon = hostPort.indexOf(':')
                val name = if (colon >= 0) hostPort.substring(0, colon) else hostPort
                if (colon >= 0) portText = hostPort.substring(colon + 1)
                if (!isIpv4(name) && !isHostName(name)) return Server(userInfo, null, null)
                host = name.lowercase()
            }
            var port: Int? = null
            if (!portText.isNullOrEmpty()) {
                if (!portText.all { it in '0'..'9' }) return Server(userInfo, null, null)
                // more than 5 digits cannot be a TCP port, and Int overflow must not wrap
                port = portText.toIntOrNull()?.takeIf { it <= 65_535 } ?: return Server(userInfo, null, null)
            }
            return Server(userInfo, host, port)
        }

        private fun isScheme(s: String): Boolean =
            s.isNotEmpty() && s[0].isAsciiLetter() && s.all { it.isAsciiLetter() || it in '0'..'9' || it == '+' || it == '-' || it == '.' }

        private fun Char.isAsciiLetter() = this in 'a'..'z' || this in 'A'..'Z'
        private fun Char.isAsciiAlnum() = isAsciiLetter() || this in '0'..'9'

        private fun isIpv4(s: String): Boolean {
            val parts = s.split('.')
            return parts.size == 4 && parts.all { part ->
                part.isNotEmpty() && part.length <= 3 && part.all { it in '0'..'9' } && part.toInt() <= 255
            }
        }

        /** RFC 2396 hostname: labels of letters, digits and inner hyphens; with several labels the last one starts with a letter. */
        private fun isHostName(s: String): Boolean {
            if (s.isEmpty()) return false
            val labels = s.removeSuffix(".").split('.')
            if (labels.any { it.isEmpty() }) return false
            for (label in labels) {
                if (!label.all { it.isAsciiAlnum() || it == '-' }) return false
                if (label.first() == '-' || label.last() == '-') return false
            }
            // java.net.URI checks the last label only when there are several: a single label such as "2130706433" passes.
            return labels.size == 1 || labels.last().first().isAsciiLetter()
        }

        /** Hex groups with at most one `::`, optionally ending in a dotted IPv4 address. No zone ids. */
        private fun isIpv6Literal(s: String): Boolean {
            if (s.isEmpty() || !s.contains(':')) return false
            var rest = s
            var groupsAllowed = 8
            val dot = rest.lastIndexOf('.')
            if (dot >= 0) {
                val lastColon = rest.lastIndexOf(':')
                if (lastColon < 0 || !isIpv4(rest.substring(lastColon + 1))) return false
                rest = rest.substring(0, lastColon + 1) + "0:0"
            }
            val doubleColon = rest.indexOf("::")
            if (doubleColon >= 0 && rest.indexOf("::", doubleColon + 1) >= 0) return false
            val groups = if (doubleColon >= 0) {
                val head = rest.substring(0, doubleColon).split(':').filter { it.isNotEmpty() }
                val tail = rest.substring(doubleColon + 2).split(':').filter { it.isNotEmpty() }
                if (rest.startsWith(":::") || rest.endsWith(":::")) return false
                groupsAllowed = 7
                head + tail
            } else {
                rest.split(':')
            }
            if (groups.size > groupsAllowed || (doubleColon < 0 && groups.size != 8)) return false
            return groups.all { it.length in 1..4 && it.all { c -> c in '0'..'9' || c in 'a'..'f' || c in 'A'..'F' } }
        }

        private fun hasValidEscapes(s: String): Boolean {
            var i = 0
            while (i < s.length) {
                if (s[i] == '%') {
                    if (i + 2 >= s.length) return false
                    if (!isHex(s[i + 1]) || !isHex(s[i + 2])) return false
                    i += 2
                }
                i++
            }
            return true
        }

        private fun isHex(c: Char) = c in '0'..'9' || c in 'a'..'f' || c in 'A'..'F'

        private fun isUserInfoChar(c: Char) =
            c.isAsciiAlnum() || c in UNRESERVED_MARKS || c in ";:&=+$,"

        /** `other` in RFC 2396 as `java.net.URI` reads it: any non-ASCII character that is no space or control. */
        private fun isOther(c: Char) = c.code >= 0x80 && !isSpaceOrControl(c)

        private fun isSpaceOrControl(c: Char): Boolean =
            c.code in 0x80..0x9F || c.category == CharCategory.SPACE_SEPARATOR ||
                c.category == CharCategory.LINE_SEPARATOR || c.category == CharCategory.PARAGRAPH_SEPARATOR

        private fun isUric(c: Char) = c.isAsciiAlnum() || c in UNRESERVED_MARKS || c in RESERVED || isOther(c)
        private fun isPathChar(c: Char) = c.isAsciiAlnum() || c in UNRESERVED_MARKS || c in ":@&=+$,;/" || isOther(c)

        /** Checks [from, to) of [s]: every character allowed, every `%` followed by two hex digits. */
        private fun checkChars(s: String, from: Int, to: Int, allowed: (Char) -> Boolean, what: String) {
            var i = from
            while (i < to) {
                val c = s[i]
                if (c == '%') {
                    require(i + 2 < to) { "Malformed escape pair in $what: $s" }
                    require(isHex(s[i + 1]) && isHex(s[i + 2])) { "Malformed escape pair in $what: $s" }
                    i += 3
                    continue
                }
                require(allowed(c)) { "Illegal character in $what at index $i: $s" }
                i++
            }
        }
    }
}
