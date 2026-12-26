package hub

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import java.net.InetAddress
import kotlin.test.*

class RecipesTest {
    private fun page(ld: String) = Recipes.Page("text/html", "<html><script type=\"application/ld+json\">$ld</script></html>".toByteArray())
    private val soup = """{"@type":["Recipe","NewsArticle"],"name":"Soup","image":[{"@type":"ImageObject","url":"/soup.jpg"}],"recipeIngredient":["1 onion"],"recipeInstructions":[{"@type":"HowToStep","text":"Chop."}],"author":{"name":"A"}}"""

    @Test fun `finds the recipe wherever the page puts it`() = runBlocking {
        for (ld in listOf(soup, "[$soup]", """{"@graph":[{"@type":"WebSite"},$soup]}""")) {
            val asked = mutableListOf<String>()
            val r = assertNotNull(Recipes { u, _ -> asked += u; if (u.endsWith(".jpg")) Recipes.Page("image/jpeg", byteArrayOf(1, 2, 3)) else page(ld) }.read("https://food.example/a/b"))
            assertEquals("Soup", r["name"]?.jsonPrimitive?.content)
            assertEquals("data:image/jpeg;base64,AQID", r["image"]?.jsonPrimitive?.content)
            assertEquals("https://food.example/soup.jpg", asked.last())
            assertFalse("author" in r)
        }
    }

    @Test fun `a page without a recipe is not one, and a bad picture is left out`() = runBlocking {
        assertNull(Recipes { _, _ -> page("""{"@type":"Article"}""") }.read("https://food.example/"))
        assertNull(Recipes { _, _ -> page("{ broken") }.read("https://food.example/"))
        val r = assertNotNull(Recipes { u, _ -> if (u.endsWith(".jpg")) Recipes.Page("text/html", ByteArray(3)) else page(soup) }.read("https://food.example/"))
        assertFalse("image" in r)
    }

    @Test fun `only public https addresses are contacted`() {
        fun ok(url: String, vararg ips: String) = Recipes.allowed(url) { ips.map(InetAddress::getByName) }
        assertTrue(ok("https://food.example/x", "93.184.216.34"))
        assertTrue(ok("https://food.example/x", "2606:2800:220:1::1"))
        assertFalse(ok("http://food.example/x", "93.184.216.34"))
        assertFalse(ok("https://food.example:8420/x", "93.184.216.34"))
        assertFalse(ok("https://user@food.example/x", "93.184.216.34"))
        assertFalse(ok("file:///etc/passwd", "93.184.216.34"))
        for (ip in listOf("127.0.0.1", "10.0.0.2", "192.168.1.1", "172.16.0.1", "169.254.169.254", "100.90.1.2", "0.0.0.0", "::1", "fd7a:115c:a1e0::1", "fe80::1", "2002:7f00:1::"))
            assertFalse(ok("https://food.example/x", ip), ip)
        assertFalse(ok("https://food.example/x", "93.184.216.34", "10.0.0.2"))
    }
}
