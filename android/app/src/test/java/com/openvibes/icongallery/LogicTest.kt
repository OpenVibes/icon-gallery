package com.openvibes.icongallery

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class LogicTest {
    @Test fun addresses() {
        assertEquals("http://gallery:8870", tidyServer(" gallery/ "))
        assertEquals("http://192.0.2.1:9000", tidyServer("192.0.2.1:9000"))
        assertEquals("http://192.0.2.1:8870", tidyServer("http://192.0.2.1/app/"))
        assertEquals("https://pictures.example.com", tidyServer("HTTPS://pictures.example.com/app/#/kind/icon".replace("HTTPS", "https")))
        assertEquals("http://[fd7a::1]:8870", tidyServer("[fd7a::1]"))
    }

    @Test fun rowsFillTheWallAndKeepEveryPicture() {
        val ratios = listOf(1.78f, .56f, 1f, 1.33f, .75f, 1f, 1.78f, 1.5f, .5f, 2.2f, 1f)
        val rows = justify(ratios, 360f, 170f, 8f)
        assertEquals(ratios.indices.toList(), rows.flatMap { it.start until it.start + it.count })
        for (r in rows.dropLast(1)) {
            val w = (r.start until r.start + r.count).sumOf { (ratios[it] * r.height).toDouble() } + 8 * (r.count - 1)
            assertEquals(360.0, w, .5)
        }
        for (r in rows) assertTrue(r.height <= 170f * 1.6f)
    }

    @Test fun oneTallPictureDoesNotFillTheScreen() {
        val r = justify(listOf(.5f), 360f, 170f, 8f).single()
        assertTrue(r.height <= 272.1f)
        assertTrue(justify(emptyList(), 360f, 170f, 8f).isEmpty())
    }

    @Test fun namesAreSafeToSave() {
        assertEquals("passwd", safeName("../../etc/passwd", "x.png"))
        assertEquals("evil.png", safeName("..\\evil.png", "x.png"))
        assertEquals("x.png", safeName("...", "x.png"))
        assertEquals("Sunset ridge.jpg", safeName("Sunset ridge.jpg", "x"))
    }

    @Test fun tags() = assertEquals(listOf("gold", "wide frame"), tagsOf("#Gold, wide frame ,, gold"))

    @Test fun sizes() {
        assertEquals("999 B", bytes(999))
        assertEquals("8.7 KB", bytes(8_700))
        assertEquals("1 picture", pictures(1))
    }

    @Test fun readsTheServer() {
        val item = """{"id":"a1","title":"Moon","kind":"icon","platform":"","note":"","source":"","filename":"moon.png","ext":"png","mime":"image/png",
            "size":7,"width":512,"height":256,"via":"web","created":1.5,"updated":1.5,"deleted":null,"alpha":false,"animated":false,"favorite":true,
            "palette":[["#00aaaa",0.8],["#ffffff",0.2]],"colors":["teal"],"tags":["flat"],"collections":["c1"],"v":"abc"}"""
        val i = pageOf(JSONObject("""{"items":[$item],"total":1}""")).items.single()
        assertEquals(2f, i.ratio)
        assertEquals(listOf("#00aaaa", "#ffffff"), i.palette)
        assertFalse(i.trashed)
        val s = summaryOf(JSONObject("""{"total":1,"favorites":1,"trash":0,"bytes":7,"kinds":[{"key":"icon","name":"Icons","layout":"icons","pos":0,"count":1}],
            "collections":[{"id":"c1","name":"Night","note":"","created":1,"count":1,"covers":[{"id":"a1","v":"abc","kind":"icon"}]}],
            "colors":[{"name":"teal","count":1}],"tags":[]}"""))
        assertEquals("icons", s.kinds.single().layout)
        assertEquals("a1" to "abc", s.rooms.single().covers.single())
    }
}
