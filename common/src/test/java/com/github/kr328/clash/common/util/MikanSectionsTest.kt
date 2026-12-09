package com.github.kr328.clash.common.util

import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

@OptIn(ExperimentalEncodingApi::class)
class MikanSectionsTest {
    private fun header(json: String) = "base64:" + Base64.Default.encode(json.encodeToByteArray())

    private fun section(group: String?, name: String = group ?: "Без группы") = MikanSections.Section(0, name, group, null)

    @Test
    fun readsWhatThePanelSends() {
        // The example of the panel's contract, byte for byte.
        val raw = """{"v":1,"main":"VPN","sections":[{"id":3,"name":"Быстрые","group":"Быстрые","proxies":["🇳🇱 Vision","🇳🇱 XHTTP"]}]}"""
        val expected = MikanSections("VPN", listOf(MikanSections.Section(3, "Быстрые", "Быстрые", listOf("🇳🇱 Vision", "🇳🇱 XHTTP"))))
        assertEquals(expected, MikanSections.parse(header(raw)))
        assertEquals(expected, MikanSections.parse(raw), "plain JSON is read too")
    }

    @Test
    fun aMissingMainGroupOrServersComeAsNull() {
        val s = MikanSections.parse(
            header("""{"v":1,"main":null,"sections":[{"id":1,"name":"Игры","group":null,"proxies":null},{"id":2,"name":"Быстрые","group":"Быстрые 2"},{"id":4,"name":"Медленные","group":" "}]}"""),
        )!!
        assertNull(s.main)
        assertEquals(listOf(null, "Быстрые 2", null), s.sections.map { it.group })
        assertEquals(listOf<List<String>?>(null, null, null), s.sections.map { it.proxies })
        assertNull(MikanSections.parse(header("""{"v":1,"main":"  ","sections":[]}"""))!!.main, "a blank main group is none")
    }

    @Test
    fun whatItCannotReadItIgnores() {
        assertNull(MikanSections.parse(null))
        assertNull(MikanSections.parse(""))
        assertNull(MikanSections.parse("base64:%%%"))
        assertNull(MikanSections.parse("base64:" + Base64.Default.encode("not json".encodeToByteArray())))
        assertNull(MikanSections.parse(header("""{"v":2,"main":"VPN","sections":[]}""")), "another major version")
        assertNull(MikanSections.parse(header("""{"main":"VPN","sections":[]}""")), "no version")
        assertNull(MikanSections.parse("plain text"))
        val huge = """{"v":1,"main":"VPN","sections":[{"id":1,"name":"${"x".repeat(70_000)}","group":"A"}]}"""
        assertNull(MikanSections.parse(huge), "past 64 KiB")
    }

    @Test
    fun fieldsItDoesNotKnowAreSkipped() {
        val s = MikanSections.parse(
            header("""{"v":1,"main":"VPN","color":"red","sections":[{"id":1,"name":"A","group":"A","icon":"⚡","proxies":["x"],"later":{"k":[1]}}]}"""),
        )!!
        assertEquals(listOf(MikanSections.Section(1, "A", "A", listOf("x"))), s.sections)
    }

    @Test
    fun namesAreCleanedAndCutAndAnEmptyOneDropsItsSection() {
        val long = "Раздел".repeat(20)
        val rockets = "🚀".repeat(70)
        val s = MikanSections.parse(
            header(
                """{"v":1,"main":"VPN","sections":[{"id":1,"name":"A\u0007B","group":"AB"},{"id":2,"name":"$long","group":"L"},
                {"id":3,"name":"  ","group":"Blank"},{"id":4,"name":"\u0001\t","group":"Control"},{"id":5,"name":"$rockets","group":"R"}]}""",
            ),
        )!!
        assertEquals(listOf("AB", "L", "R"), s.sections.map { it.group })
        assertEquals("AB", s.sections[0].name)
        assertEquals(64, s.sections[1].name.length)
        // Cut by characters as people count them: a surrogate pair is never split.
        val cut = s.sections[2].name
        assertEquals(64, cut.codePointCount(0, cut.length))
        assertEquals("🚀".repeat(64), cut)
    }

    @Test
    fun emptyServerNamesAreDroppedAndTheirNumberIsCapped() {
        val many = (1..5000).joinToString(",") { "\"s$it\"" }
        val s = MikanSections.parse(
            header("""{"v":1,"main":"VPN","sections":[{"id":1,"name":"A","group":"A","proxies":["a",""," ","b"]},{"id":2,"name":"B","group":"B","proxies":[$many]}]}"""),
        )!!
        assertEquals(listOf("a", "b"), s.sections[0].proxies)
        assertEquals(4096, s.sections[1].proxies!!.size)
        assertEquals("s4096", s.sections[1].proxies!!.last())
    }

    @Test
    fun atMostSixtyFourSectionsAreRead() {
        val sections = (1..70).joinToString(",") { """{"id":$it,"name":"S$it","group":"S$it"}""" }
        val s = MikanSections.parse(header("""{"v":1,"main":"VPN","sections":[$sections]}"""))!!
        assertEquals(64, s.sections.size)
        assertEquals("S64", s.sections.last().name)
    }

    @Test
    fun theSectionsGroupsFollowTheHeaderTogether() {
        val s = MikanSections("VPN", listOf(section("Медленные"), section("Быстрые")))
        // The profile has them apart and the other way round.
        assertEquals(
            listOf("VPN", "Авто", "Медленные", "Быстрые", "🇳🇱 Нидерланды", "🎬 Стриминг"),
            s.ordered(listOf("VPN", "Авто", "Быстрые", "🇳🇱 Нидерланды", "Медленные", "🎬 Стриминг")),
        )
    }

    @Test
    fun otherGroupsKeepTheirOrder() {
        val s = MikanSections("VPN", listOf(section(null), section("Нет в профиле"), section("Быстрые")))
        val groups = listOf("VPN", "Авто", "Быстрые", "PROXY")
        assertEquals(groups, s.ordered(groups))
        assertEquals(listOf("VPN", "Авто"), s.ordered(listOf("VPN", "Авто")))
        assertEquals(emptyList(), s.ordered(emptyList()))
    }

    @Test
    fun aSectionsGroupGoesByTheSectionsName() {
        // The panel names the group otherwise when the section's name was taken.
        val s = MikanSections("VPN", listOf(section("🇳🇱 Нидерланды 2", name = "🇳🇱 Нидерланды"), section(null, name = "Игры")))
        assertEquals("🇳🇱 Нидерланды", s.sectionOf("🇳🇱 Нидерланды 2")?.name)
        assertNull(s.sectionOf("🇳🇱 Нидерланды"))
        assertNull(s.sectionOf("VPN"))
    }

    @Test
    fun aServerPickedInASectionsGroupPointsTheMainGroupThere() {
        val s = MikanSections("VPN", listOf(section("Быстрые"), section(null, name = "Игры")))
        assertEquals("VPN", s.mainFor("Быстрые"))
        assertNull(s.mainFor("Авто"), "no section's group")
        assertNull(s.mainFor("VPN"))
        assertNull(s.copy(main = null).mainFor("Быстрые"), "no main group")
        assertNull(MikanSections("Быстрые", listOf(section("Быстрые"))).mainFor("Быстрые"), "not at itself")
    }
}
