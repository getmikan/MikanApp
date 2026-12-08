package com.github.kr328.clash.common.util

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SubscriptionMetadataParserTest {
    @Test
    fun zeroExpiryIsDifferentFromAnAbsentExpiry() {
        assertEquals(0L, SubscriptionUsage.parse("expire=0")?.expireAt)
        assertNull(SubscriptionUsage.parse("total=100")?.expireAt)
        assertNull(SubscriptionUsage.parse("expire=-1")?.expireAt)
    }

    private fun parse(vararg headers: Pair<String, String>): SubscriptionMetadata {
        val map = headers.associate { (k, v) -> k.lowercase() to v }
        return SubscriptionMetadataFetcher.parseHeaders { key -> map[key.lowercase()] }
    }

    @Test
    fun announce_turns_literal_backslash_n_into_line_breaks() {
        // Header values are single-line; panels write the two characters `\n` to ask for a break.
        val meta = parse("announce" to "Maintenance tonight\\nBack at 06:00")
        assertEquals("Maintenance tonight\nBack at 06:00", meta.announcement)
    }

    @Test
    fun announce_without_escapes_is_untouched() {
        assertEquals("Plain text", parse("announce" to "Plain text").announcement)
    }

    private fun base64(text: String) =
        "base64:" + java.util.Base64.getEncoder().encodeToString(text.toByteArray(Charsets.UTF_8))

    @Test
    fun base64_announce_keeps_its_lines_blank_lines_and_indents() {
        // A mikan panel sends the Mikan app its announcement with real line breaks.
        val text = "тариф: 💻 Премиум\nосталось дней: 28\n\n    продлить: в боте"
        assertEquals(text, parse("announce" to base64(text)).announcement)
    }

    @Test
    fun announce_keeps_the_indent_of_its_first_line() {
        val text = "   ⚡ акция\nтариф: Премиум"
        assertEquals(text, parse("announce" to base64(text)).announcement)
    }

    @Test
    fun announce_drops_the_blank_lines_around_it() {
        assertEquals("  Back at 06:00", parse("announce" to base64("\n \n  Back at 06:00 \n\n")).announcement)
        assertEquals("Back at 06:00", parse("announce" to "\\nBack at 06:00\\n").announcement)
    }

    @Test
    fun base64_announce_of_one_line_decodes() {
        assertEquals("Работы ночью", parse("announce" to base64("Работы ночью")).announcement)
    }

    @Test
    fun stored_announcement_decodes_to_itself() {
        // The Home card decodes the stored text once more, for values stored while still encoded.
        val text = "   ⚡ акция\n\nтариф: Премиум"
        assertEquals(text, MaybeBase64.decode(text))
        assertEquals(text, MaybeBase64.decode(base64(text)))
    }

    @Test
    fun policy_headers_and_web_page_url_parse() {
        val meta = parse(
            "x-network-stack" to "gvisor",
            "x-bypass-preset" to "ru",
            "profile-web-page-url" to "https://panel.example/account",
        )
        assertEquals("gvisor", meta.networkStack)
        assertEquals("ru", meta.bypassPreset)
        assertEquals("https://panel.example/account", meta.profileWebPageUrl)
    }

    @Test
    fun network_stack_accepts_mips_and_rejects_unknown() {
        assertEquals("mips", parse("x-network-stack" to "MIPS").networkStack)
        assertNull(parse("x-network-stack" to "lwip-fast").networkStack)
    }

    @Test
    fun empty_headers_give_empty_metadata() {
        val meta = parse()
        assertEquals(true, meta.isEmpty())
        assertNull(meta.announcement)
    }
}
