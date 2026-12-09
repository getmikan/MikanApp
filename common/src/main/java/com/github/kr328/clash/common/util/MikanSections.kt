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

    /**
     * Where each section's group stands in the header, and its section; a group named twice, where
     * it first does (getOrPut: Map.putIfAbsent needs API 24, the app runs from 23). The picker
     * asks for every row it builds.
     */
    private val headerPlace: Map<String, IndexedValue<Section>> by lazy {
        buildMap { sections.forEachIndexed { i, s -> s.group?.let { getOrPut(it) { IndexedValue(i, s) } } } }
    }

    /** The section whose group in the profile is [group]; null for any other group. */
    fun sectionOf(group: String): Section? = headerPlace[group]?.value

    /**
     * [items] with the sections' groups among them in the order of the header: each takes a place
     * one of them had, so every other item keeps its own (Kabosu orders them the same way). The
     * items are the groups of the profile, or the choices of a group that holds sections' groups
     * (the main group); [name] is an item's name in the profile.
     */
    fun <T> ordered(items: List<T>, name: (T) -> String): List<T> {
        val places = items.indices.filter { name(items[it]) in headerPlace }
        if (places.size < 2) return items
        val inOrder = places.map { items[it] }.sortedBy { headerPlace.getValue(name(it)).index }
        return items.toMutableList().apply { places.forEachIndexed { k, place -> set(place, inOrder[k]) } }
    }

    /** [groups] in the order of [ordered]. */
    fun ordered(groups: List<String>): List<String> = ordered(groups) { it }

    /**
     * The main group to point at [group] when a server is picked in it: the servers of a section
     * carry traffic only through the main group. Null when [group] is no section's group, the
     * profile has no main group, or [mainMembers] (the names the main group holds; null when the
     * profile has no such group) leave [group] out: then the pick is an ordinary one and the main
     * group is left alone, since a pick it refuses drops its saved choice. [mainMembers] is asked
     * only when the main group could be pointed.
     */
    inline fun mainToPoint(group: String, mainMembers: (main: String) -> Collection<String>?): String? {
        val main = mainFor(group) ?: return null
        return main.takeIf { mainMembers(main)?.contains(group) == true }
    }

    /**
     * The server a section's group is on while its choice is unknown (never picked in, no live
     * state yet): the group is a `select`, which starts on its first member. Null for any other
     * group, whose choice the app does not guess. [members] are asked only for a section's group.
     */
    inline fun startServer(group: String, members: () -> List<String>?): String? {
        if (sectionOf(group) == null) return null
        return members()?.firstOrNull()?.takeIf { it.isNotBlank() }
    }

    @PublishedApi
    internal fun mainFor(group: String): String? = main?.takeIf { it != group && sectionOf(group) != null }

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
