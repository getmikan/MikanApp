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
    fun theSectionsGroupsTakeTheirOwnPlacesInTheHeadersOrder() {
        val s = MikanSections("VPN", listOf(section("Медленные"), section("Быстрые")))
        // The profile has them apart and the other way round: each takes a place one of them
        // had, and the groups between them stay where they are.
        assertEquals(
            listOf("VPN", "Авто", "Медленные", "🇳🇱 Нидерланды", "Быстрые", "🎬 Стриминг"),
            s.ordered(listOf("VPN", "Авто", "Быстрые", "🇳🇱 Нидерланды", "Медленные", "🎬 Стриминг")),
        )
        // In a row, as the panel writes them, they stay in a row.
        assertEquals(
            listOf("VPN", "Авто", "Медленные", "Быстрые", "PROXY"),
            s.ordered(listOf("VPN", "Авто", "Быстрые", "Медленные", "PROXY")),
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
    fun theServersOfAGroupFollowTheSameRule() {
        // The main group holds the sections' groups among its other choices: they take the
        // header's order in their own places too.
        val s = MikanSections("VPN", listOf(section("Медленные"), section("Быстрые")))
        val members = listOf("Авто" to 0, "Быстрые" to 1, "🇳🇱 Vision" to 2, "Медленные" to 3)
        assertEquals(
            listOf("Авто" to 0, "Медленные" to 3, "🇳🇱 Vision" to 2, "Быстрые" to 1),
            s.ordered(members) { it.first },
        )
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
        val profile = mapOf("VPN" to listOf("Авто", "🇳🇱 Vision", "Быстрые"), "Быстрые" to listOf("🇳🇱 XHTTP"))
        assertEquals("VPN", s.mainToPoint("Быстрые") { profile[it] })
    }

    @Test
    fun aPickIsAnOrdinaryOneWhenTheMainGroupCannotPointThere() {
        val s = MikanSections("VPN", listOf(section("Быстрые"), section("Медленные")))
        // The main group does not hold the section's group: pointing it there would fail, and a
        // failed pick drops the main group's saved choice.
        assertNull(s.mainToPoint("Медленные") { listOf("Авто", "Быстрые") }, "the main group does not hold it")
        assertNull(s.mainToPoint("Быстрые") { null }, "the profile has no such main group")
        assertNull(s.copy(main = null).mainToPoint("Быстрые") { listOf("Быстрые") }, "no main group")
        assertNull(s.mainToPoint("Авто") { listOf("Авто") }, "no section's group")
        assertNull(MikanSections("Быстрые", listOf(section("Быстрые"))).mainToPoint("Быстрые") { listOf("Быстрые") }, "not at itself")
    }

    @Test
    fun theEngineIsAskedAboutTheMainGroupOnlyWhenItCouldBePointed() {
        val s = MikanSections("VPN", listOf(section("Быстрые")))
        var asked = 0
        s.mainToPoint("Авто") { asked++; listOf("Авто") }
        assertEquals(0, asked, "a group of no section does not ask the engine about the main group")
    }

    @Test
    fun aSectionsGroupStartsOnItsFirstServer() {
        val s = MikanSections("VPN", listOf(section("Быстрые")))
        // A select group of no saved choice: the engine starts it on its first member.
        assertEquals("🇳🇱 Vision", s.startServer("Быстрые") { listOf("🇳🇱 Vision", "🇳🇱 XHTTP") })
        assertNull(s.startServer("Быстрые") { emptyList() })
        assertNull(s.startServer("Быстрые") { null }, "the group is not known")
        assertNull(s.startServer("Быстрые") { listOf(" ") })
        assertNull(s.startServer("Авто") { listOf("🇳🇱 Vision") }, "another group names its own choice")
    }

    @Test
    fun theProfileOfThePanelWithSections() {
        // A mikan panel's own profile of a client with servers in two sections (its golden
        // multi-sections_all.clash.yaml) and the header it sends with it.
        val s = MikanSections.parse(
            header(
                """{"v":1,"main":"VPN","sections":[{"id":5,"name":"Быстрые","group":"Быстрые","proxies":["🇳🇱 VLESS Vision","Особый"]},""" +
                    """{"id":3,"name":"Резерв","group":"Резерв","proxies":["🇳🇱 Hysteria2","🇺🇸 TUIC"]}]}""",
            ),
        )!!
        val groups = listOf("VPN", "Auto", "🇳🇱 Нидерланды", "🇺🇸 США", "Быстрые", "Резерв", "🤖 ChatGPT · Claude · Gemini", "PROXY")
        val vpn = listOf("Auto", "🇳🇱 Нидерланды", "🇺🇸 США", "🇳🇱 VLESS XHTTP", "🇺🇸 VLESS Vision", "Быстрые", "Резерв")
        assertEquals(groups, s.ordered(groups))
        assertEquals(vpn, s.ordered(vpn) { it })
        assertEquals("VPN", s.mainToPoint("Резерв") { if (it == "VPN") vpn else null })
        assertNull(s.mainToPoint("🇳🇱 Нидерланды") { vpn })
        assertEquals("🇳🇱 Hysteria2", s.startServer("Резерв") { listOf("🇳🇱 Hysteria2", "🇺🇸 TUIC") })
    }
}
