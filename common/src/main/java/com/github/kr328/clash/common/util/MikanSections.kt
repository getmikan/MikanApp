package com.github.kr328.clash.common.util

import kotlinx.serialization.Serializable

/**
 * Server sections, as a mikan panel sends them in `X-Mikan-Sections` to an app that asks with
 * `X-Mikan-Features: sections` ([MikanRequestHeaders]). A section the subscriber has servers in
 * is a `select` group of the profile, and the main group holds that group instead of its
 * servers. The value is `base64:` and a JSON object, version 1:
 *
 *     {"v":1,"main":"VPN","sections":[{"id":3,"name":"Быстрые","group":"Быстрые",
 *      "proxies":["🇳🇱 Vision","🇳🇱 XHTTP"]}]}
 *
 * Whatever this parser cannot read with certainty (another major version, a broken value)
 * gives null: the picker shows the profile as it is rather than in a wrong order.
 */
data class MikanSections(
    /** The profile's main group, which holds the sections' groups; null: the profile has none. */
    val main: String?,
    /** In the panel's order. */
    val sections: List<Section>,
) {
    data class Section(
        val id: Long,
        /** What the app calls the section's group: the group has another name when this one was taken. */
        val name: String,
        /** The section's group in the profile; null: the profile has none. */
        val group: String?,
        /** Names of the section's servers in the profile; null when the panel left them out (too many). */
        val proxies: List<String>?,
    )

    /** The section whose group in the profile is [group]; null for any other group. */
    fun sectionOf(group: String): Section? = sections.firstOrNull { it.group == group }

    /**
     * [groups] with the sections' groups in the order of the header, together where the first of
     * them stands; the other groups keep their places.
     */
    fun ordered(groups: List<String>): List<String> {
        val own = sections.mapNotNullTo(LinkedHashSet()) { it.group }
        val first = groups.indexOfFirst { it in own }
        if (first < 0) return groups
        val present = groups.toSet()
        return groups.subList(0, first) + own.filter { it in present } + groups.subList(first, groups.size).filterNot { it in own }
    }

    /**
     * The main group that a server picked in [group] needs pointed at [group], or the traffic would
     * not go there; null when [group] is no section's group or the profile has no main group.
     * Whether the profile's main group holds [group] is for the caller to check.
     */
    fun mainFor(group: String): String? = main?.takeIf { it != group && sectionOf(group) != null }

    companion object {
        /** The response header, lowercased as `fetch-headers.json` keeps its keys. */
        const val HEADER = "x-mikan-sections"

        private const val VERSION = 1
        private const val MAX_SECTIONS = 64
        private const val MAX_PROXIES = 4096

        fun parse(raw: String?): MikanSections? {
            val text = MikanHeaderValue.decode(raw) ?: return null
            val wire = runCatching { MikanHeaderValue.json.decodeFromString(Wire.serializer(), text) }.getOrNull() ?: return null
            if (wire.v != VERSION) return null
            val sections = wire.sections.orEmpty().take(MAX_SECTIONS).mapNotNull { it.toSection() }
            return MikanSections(main = groupName(wire.main), sections = sections)
        }

        private fun WireSection.toSection(): Section? {
            val title = MikanHeaderValue.name(name) ?: return null
            return Section(
                id = id,
                name = title,
                group = groupName(group),
                proxies = proxies?.asSequence()?.filter { it.isNotBlank() }?.take(MAX_PROXIES)?.toList(),
            )
        }

        /** A group's name in the profile, kept as it is to match the profile: a blank one is none. */
        private fun groupName(raw: String?): String? = raw?.takeIf { it.isNotBlank() }
    }

    @Serializable
    private data class Wire(
        val v: Int = 0,
        val main: String? = null,
        val sections: List<WireSection>? = null,
    )

    @Serializable
    private data class WireSection(
        val id: Long = 0,
        val name: String = "",
        val group: String? = null,
        val proxies: List<String>? = null,
    )
}
