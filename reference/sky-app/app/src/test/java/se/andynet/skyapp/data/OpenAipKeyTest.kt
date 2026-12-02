package se.andynet.skyapp.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OpenAipKeyTest {
    @Test fun readsTheKeyAndSkipsComments() {
        val js = """
            // Be sure to quote your key:
            //   OpenAIPAPIKey = "commented";
            icaoBlacklist = [ "a" ]; OpenAIPAPIKey = "abc123"; atcStreamUrl = "x";
        """.trimIndent()
        assertEquals("abc123", OpenAipKey.parse(js))
    }

    @Test fun noKey() {
        assertNull(OpenAipKey.parse("// OpenAIPAPIKey = \"x\";\nlet a = 1;"))
    }
}
