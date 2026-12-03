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
            "-----BEGIN EC PRIVATE KEY-----\nMHcCAQEE\n-----END EC PRIVATE KEY-----\nПривет"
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
}
