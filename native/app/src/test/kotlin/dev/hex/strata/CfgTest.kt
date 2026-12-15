package dev.hex.strata

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CfgTest {
    @Test fun roundTripKeepsEverything() {
        val c = Cfg(wall = "/w.jpg", clockStyle = ClockStyle.glass, hour24 = false, seed = 0xFF8E8E8E.toInt())
            .withTheme(UiTheme.mono)
            .withPlace("battery", Frac(0.3, 0.6), home = true)
            .withIconOverride("a.b", "label", "Mail")
        assertEquals(c, Cfg.fromJson(JSONObject(c.toJson().toString())))
    }

    @Test fun readsFlutterJson() {
        // the shape the Flutter build writes: ints for whole doubles, colours as unsigned ARGB
        val raw = """{"wall":null,"seed":4294948738,"clockY":0,"lockStyle":{"clock":{"s":2,"card":false}},
            "theme":"pop","iconTint":0.5,"drawerColumns":5,"pal":{"bg":4280094984,"fg":4294434510,
            "primary":4294948738,"gold":4293313143,"muted":4288843135,"urgent":4294947947}}"""
        val c = Cfg.fromJson(JSONObject(raw))
        assertNull(c.wall)
        assertEquals(0xFFFFB782.toInt(), c.seed)
        assertEquals(0.0, c.clockY, 0.0)
        assertEquals(2.0, c.wScale("clock"), 0.0)
        assertFalse(c.wCard("clock"))
        assertEquals(UiTheme.pop, c.theme)
        assertEquals(IconStyle.tinted, c.iconStyle) // migrated from tint > 0
        assertEquals(Pal.ryoku.bg, c.pal.bg)
    }

    @Test fun badJsonFallsBack() {
        val c = Cfg.fromJson(JSONObject("""{"clockStyle":"nope","parallax":"x","lockWidgets":5}"""))
        assertEquals(Cfg(), c)
    }

    @Test fun clockPlacement() {
        val c = Cfg().withPlace("clock", Frac(0.4, 0.2), home = true)
        assertEquals(Frac(0.4, 0.2), c.placeOf("clock", home = true))
        assertEquals(0.115, c.placeOf("clock")!!.y, 0.0)
        assertNull(c.placeOf("date"))
        assertNull(c.withPlace("date", Frac(0.1, 0.1)).unplaced("date").placeOf("date"))
    }

    @Test fun buriedClockComesForward() {
        val rows = MutableList(401) { 0.0 }.also { it[400] = 0.5 }
        assertFalse(Cfg(subjectRows = rows).clockBuried(0.1, 0.1))
        for (i in 0 until 400) rows[i] = 1.0
        assertTrue(Cfg(subjectRows = rows).clockBuried(0.1, 0.1))
    }
}
