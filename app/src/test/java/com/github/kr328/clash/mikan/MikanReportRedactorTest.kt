package com.github.kr328.clash.mikan

import kotlin.test.Test
import kotlin.test.assertEquals

class MikanReportRedactorTest {
    private val mask = MikanReportRedactor.MASK

    private fun redact(text: String, vararg secrets: String) = MikanReportRedactor.redact(text, secrets.toList())

    @Test
    fun dropsControlCharactersButKeepsLineBreaksAndTabs() {
        assertEquals("a\tb\nc", redact("a\u0000\t\u0007b\r\nc\u001b\u0085"))
    }

    @Test
    fun replacesSecretsAsTheyAreLongestFirst() {
        val token = "AbCdEfGhIjKlMnOpQrStUvWx"
        assertEquals("token $mask, again $mask", redact("token $token, again $token", token))
        assertEquals(mask, redact("AbCdEfGhIjKl", "AbCdEf", "AbCdEfGhIjKl"))
    }

    @Test
    fun leavesSecretsShorterThanSixCharactersAlone() {
        assertEquals("route abc12 and   ok", redact("route abc12 and   ok", "abc12", "  "))
    }

    @Test
    fun replacesPrivateKeyBlocksWhole() {
        val block = "-----BEGIN OPENSSH PRIVATE KEY-----\nb3BlbnNzaC1rZXktdjEAAAAABG5vbmU=\n-----END OPENSSH PRIVATE KEY-----"
        assertEquals("key: $mask done\nnext", redact("key: $block done\nnext"))
    }

    @Test
    fun replacesPrivateKeyBlocksCutAtEitherEnd() {
        assertEquals("first\n$mask", redact("first\n-----BEGIN PRIVATE KEY-----\nMIIEvQIBADANBgkq\nmore lines"))
        assertEquals("$mask\nlast", redact("MIIEvQIBADANBgkq\n-----END RSA PRIVATE KEY-----\nlast"))
    }

    @Test
    fun replacesBearerTokens() {
        assertEquals("header: Bearer $mask\nnext", redact("header: Bearer eyJhbGciOi.x-y_z\nnext"))
        assertEquals("ends with bearer\nnext", redact("ends with bearer\nnext"))
    }

    @Test
    fun replacesWholeLinks() {
        assertEquals(
            "fetch $mask failed: \"$mask\" <$mask>",
            redact("fetch https://vpn.example.com/s/abc?x=1#f failed: \"http://a.b/c\" <HTTPS://x.y/z>"),
        )
    }

    @Test
    fun replacesValuesOfSensitiveKeysInAnyCase() {
        val text = """
            password: hunter2
            Passwd=abc
            "uuid": "not-a-uuid-value"
            {"Token":"a\"b","next":1}
            private-key: 4AbC/def+
            short_id: 0a1b, rest
            obfs-password: 'x y'
            proxy_password=zzz
            Auth-Str: q
            hwid=12345
            psk: "unterminated
        """.trimIndent()
        val expected = """
            password: $mask
            Passwd=$mask
            "uuid": "$mask"
            {"Token":"$mask","next":1}
            private-key: $mask
            short_id: $mask, rest
            obfs-password: '$mask'
            proxy_password=$mask
            Auth-Str: $mask
            hwid=$mask
            psk: $mask
        """.trimIndent()
        assertEquals(expected, redact(text))
    }

    @Test
    fun replacesLongValuesWithoutRunningOutOfStack() {
        val long = "x\\\"y".repeat(50_000)
        assertEquals("\"password\": \"$mask\"\nnext", redact("\"password\": \"$long\"\nnext"))
    }

    @Test
    fun replacesUuidsInAnyCase() {
        assertEquals(
            "node $mask and $mask",
            redact("node 550e8400-e29b-41d4-a716-446655440000 and 550E8400-E29B-41D4-A716-446655440000"),
        )
    }

    @Test
    fun aFailedDialKeepsItsProxyRuleTypeAndErrorButNotWhereItWentNorFromWhichApp() {
        val prefix = "2026-12-03 10:00:00.000 W ClashFest: "
        assertEquals(
            "$prefix[TCP] dial 🇳🇱 NL (match DomainSuffix/$mask) $mask --> $mask error: dial tcp $mask: i/o timeout",
            redact(
                "$prefix[TCP] dial 🇳🇱 NL (match DomainSuffix/telegram.org) " +
                    "172.19.0.1:41234(org.telegram.messenger, uid=10234) --> web.telegram.org:443 error: dial tcp 203.0.113.5:443: i/o timeout",
            ),
        )
        // DIRECT: the error names the destination; the sniffed host goes as well.
        assertEquals(
            "[TCP] dial DIRECT (match ProcessName/$mask) $mask --> $mask error: dial tcp: lookup $mask: no such host",
            redact(
                "[TCP] dial DIRECT (match ProcessName/ru.example.bank) 172.19.0.1:40000(ru.example.bank) " +
                    "--> 194.54.14.131:443 (online.example.ru) error: dial tcp: lookup online.example.ru: no such host",
            ),
        )
        assertEquals(
            "[UDP] dial NL $mask --> $mask error: connect: connection refused",
            redact("[UDP] dial NL [fd00::2]:5353(uid=10111) --> [2001:db8::1]:443 error: connect: connection refused"),
        )
        // A logic rule's payload holds parentheses; a rule without one stays as it is.
        assertEquals(
            "[TCP] dial NL (match AND/$mask) $mask --> $mask error: EOF",
            redact("[TCP] dial NL (match AND/((DomainSuffix,a.example),(Network,TCP))) 10.0.0.2:1234(app.x) --> a.example:443 error: EOF"),
        )
        assertEquals(
            "[TCP] dial DIRECT (match Match/) Mihomo --> $mask error: i/o timeout",
            redact("[TCP] dial DIRECT (match Match/) Mihomo --> 1.1.1.1:443 error: i/o timeout"),
        )
    }

    @Test
    fun aConnectionKeepsItsRuleTypeAndProxyButNotWhereItWentNorFromWhichApp() {
        assertEquals(
            "I Core: [TCP] $mask --> $mask match DomainSuffix($mask) using 🇳🇱 NL[Auto]",
            redact(
                "I Core: [TCP] 172.19.0.1:41234(org.telegram.messenger, uid=10234) --> web.telegram.org:443 " +
                    "match DomainSuffix(telegram.org) using 🇳🇱 NL[Auto]",
            ),
        )
        assertEquals(
            "[UDP] $mask --> $mask sniffed as quic, match RuleSet($mask) using REJECT, dropped",
            redact(
                "[UDP] 172.19.0.1:5000(com.google.android.youtube, uid=10150) --> 142.250.1.1:443 " +
                    "sniffed as quic, match RuleSet(youtube) using REJECT, dropped",
            ),
        )
        assertEquals(
            "[TCP] $mask --> $mask doesn't match any rule using DIRECT",
            redact("[TCP] 172.19.0.1:41234 --> example.org:80 doesn't match any rule using DIRECT"),
        )
        assertEquals(
            "W ClashFest: [UDP] Resolve Ip error: lookup $mask: no such host\n[ICMP] failed to connect to $mask",
            redact("W ClashFest: [UDP] Resolve Ip error: lookup www.example.com: no such host\n[ICMP] failed to connect to 8.8.4.4"),
        )
    }

    @Test
    fun aDumpedConnectionLosesItsHostAndApp() {
        assertEquals(
            "[Metadata] not valid: &constant.Metadata{NetWork:0x0, Host:\"$mask\", Process:\"$mask\", " +
                "ProcessPath:\"$mask\", SniffHost:\"$mask\"}",
            redact(
                "[Metadata] not valid: &constant.Metadata{NetWork:0x0, Host:\"web.telegram.org\", " +
                    "Process:\"org.telegram.messenger\", ProcessPath:\"/data/app/x\", SniffHost:\"a.example\"}",
            ),
        )
    }

    @Test
    fun linesOtherThanConnectionsKeepTheirAddresses() {
        val text = "I Core: [APP] Citrus v1.19.32 started\nW ClashFest: mikan: app/state failed: SocketTimeoutException\n" +
            "E Core: [DNS] DNSCrypt 9.9.9.9:443: handshake failed"
        assertEquals(text, redact(text))
    }

    @Test
    fun leavesPlainWordsAlone() {
        val text = "passing: the test\nauthorize=yes\nbypass: on\ncompassion=1\nkeys: 3\ntokens: 2\nauth required"
        assertEquals(text, redact(text))
    }

    @Test
    fun keepsCyrillicTextAndLineBreaks() {
        val text = "Не работает YouTube после обновления\n\tпароль не вводил\n\nвторая строка"
        assertEquals(text, redact(text))
    }

    @Test
    fun isIdempotent() {
        val token = "AbCdEfGhIjKlMnOpQrStUvWx"
        val text = "a\u0007 $token https://h.example/$token?x=1 Authorization: Bearer abc.def\n" +
            "password=\"p w\" uuid: 550e8400-e29b-41d4-a716-446655440000 secret: ''\n" +
            "-----BEGIN EC PRIVATE KEY-----\nMHcCAQEE\n-----END EC PRIVATE KEY-----\nПривет\n" +
            "[TCP] dial NL (match AND/((DomainSuffix,a.example))) 10.0.0.2:1234(app.x, uid=1) --> a.example:443 (b.example) " +
            "error: lookup b.example\n" +
            "[TCP] 10.0.0.2:1234(app.x) --> [2001:db8::1]:443 match GeoIP(ru) using NL Host:\"a.example\""
        val once = redact(text, token)
        assertEquals(once, redact(once, token))
    }

    @Test
    fun aLinkGivesItselfItsBareFormAndItsToken() {
        assertEquals(
            listOf(
                "https://vpn.example.com/sub/AbCdEfGhIjKlMnOpQrStUvWx?format=clash#x",
                "https://vpn.example.com/sub/AbCdEfGhIjKlMnOpQrStUvWx",
                "AbCdEfGhIjKlMnOpQrStUvWx",
            ),
            MikanReportRedactor.linkSecrets(" https://vpn.example.com/sub/AbCdEfGhIjKlMnOpQrStUvWx?format=clash#x "),
        )
        assertEquals(listOf("https://vpn.example.com/a/short"), MikanReportRedactor.linkSecrets("https://vpn.example.com/a/short"))
        assertEquals(emptyList(), MikanReportRedactor.linkSecrets(" "))
    }

    @Test
    fun anImportedPanelsLinkGivesItsTokenBeforeTheClientType() {
        // Marzban's /sub/<token>/clash: the app endpoints work under it, so its reports go too.
        val link = "https://old.example.com/sub/dXNlcjEsMTc5NjI1NjAwMAZ8Y2xKa0FhQmJDYw/clash"
        assertEquals(listOf(link, "dXNlcjEsMTc5NjI1NjAwMAZ8Y2xKa0FhQmJDYw"), MikanReportRedactor.linkSecrets(link))
        val logs = "sub dXNlcjEsMTc5NjI1NjAwMAZ8Y2xKa0FhQmJDYw refreshed"
        assertEquals("sub ${MikanReportRedactor.MASK} refreshed", MikanReportRedactor.redact(logs, MikanReportRedactor.linkSecrets(link)))
    }
}
