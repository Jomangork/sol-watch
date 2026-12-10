package local.solwatch.app.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

class OtherLogosTest {
    private val grid4 = "1000" + "0200" + "0030" + "0004" // a 4 x 4 logo

    @Test
    fun every_company_is_listed_and_those_without_a_logo_get_empty_text() {
        val body = "{\"companies\":[" +
            "{\"id\":1,\"name\":\"Orion Industries\",\"logo\":\"$grid4\"}," +
            "{\"id\":2,\"name\":\"Plain Co\"}," +
            "{\"id\":3,\"name\":\"Nulled\",\"logo\":\"null\"}," +
            "{\"id\":4,\"name\":\"\",\"logo\":\"$grid4\"}]}"
        val m = GameLogo.allFrom(body)
        assertEquals(setOf("Orion Industries", "Plain Co", "Nulled"), m.keys)
        assertTrue(m.getValue("Orion Industries").startsWith("GAME:"))
        assertEquals("", m.getValue("Plain Co"))
        assertEquals("", m.getValue("Nulled"))
        assertNotNull(GameLogo.decode(m.getValue("Orion Industries")))
    }

    @Test
    fun a_bad_reply_gives_nothing() {
        assertTrue(GameLogo.allFrom("{ not json").isEmpty())
        assertTrue(GameLogo.allFrom("{\"other\":[]}").isEmpty())
    }

    @Test
    fun a_logo_that_is_not_a_square_is_treated_as_none() {
        val m = GameLogo.allFrom("{\"companies\":[{\"id\":1,\"name\":\"Odd\",\"logo\":\"1234567\"}]}")
        assertEquals("", m.getValue("Odd"))
    }

    @Test
    fun the_company_is_read_from_a_chat_title_and_only_a_chat_title() {
        assertEquals("Orion Industries", GameLogo.chatCompany("Global chat: Orion Industries"))
        assertEquals("Transplanetary Heavy Ind. & LS.", GameLogo.chatCompany("Alliance chat: Transplanetary Heavy Ind. & LS."))
        assertNull(GameLogo.chatCompany("Enriched uranium low for the fission plants at Galileo Regio"))
        assertNull(GameLogo.chatCompany("Global chat: 5 earlier messages".replace("5 earlier messages", "")))
    }

    @Test
    fun the_real_saved_company_list_has_readable_logos() {
        val f = File("../../prototype/samples/companies.json")
        assumeTrue("saved samples not on this PC", f.exists())
        val m = GameLogo.allFrom(f.readText())
        assertTrue(m.size > 50)
        val withLogo = m.values.filter { it.isNotEmpty() }
        assertTrue(withLogo.size >= 10)
        withLogo.forEach { assertNotNull(GameLogo.decode(it)) }
    }
}
