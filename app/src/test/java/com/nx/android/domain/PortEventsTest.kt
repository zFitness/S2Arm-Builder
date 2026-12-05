package com.nx.android.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The porter's progress events, as the library's cards and the builds page read them */
class PortEventsTest {

    @Test
    fun `a stage event carries the stage and its count`() {
        val ev = PortEvents.parse("""{"ev":"stage","k":3,"n":7,"name":"Vulkan shaders"}""")
        assertEquals("stage", ev!!.kind)
        assertEquals(3, ev.stage)
        assertEquals(7, ev.stages)
        assertEquals("Vulkan shaders", ev.name)
    }

    @Test
    fun `a progress event carries the fraction and the step`() {
        val ev = PortEvents.parse("""{"ev":"progress","frac":0.42,"name":"extract","step":"RomFS"}""")
        assertEquals("progress", ev!!.kind)
        assertEquals(0.42f, ev.frac, 0.001f)
        assertEquals("RomFS", ev.step)
    }

    @Test
    fun `a progress event without a fraction reads as minus one`() {
        val ev = PortEvents.parse("""{"ev":"progress","name":"extract"}""")
        assertEquals(-1f, ev!!.frac, 0.001f)
    }

    @Test
    fun `the two-piece result event is the terminal one`() {
        val ev = PortEvents.parse(
            """{"ev":"result","ok":true,"target":"android","s2arm":"/data/d/Pokemon.s2arm","img":"/data/d/Pokemon.img",""" +
            """"folder":"/data/d","outputBytes":1234,"titleId":"0100A3D008C5C000","name":"Pokemon","packId":"sha256-x"}""")
        assertEquals("result", ev!!.kind)
        assertEquals("/data/d/Pokemon.s2arm", ev.s2arm)
        assertEquals("/data/d/Pokemon.img", ev.img)
        assertEquals("/data/d", ev.folder)
        assertEquals(1234L, ev.outputBytes)
        assertEquals("0100A3D008C5C000", ev.titleId)
        assertEquals("Pokemon", ev.gameName)
        assertEquals("sha256-x", ev.packId)
        assertTrue(ev.isTerminalResult)
    }

    @Test
    fun `the one-click's own result event is intermediate, not terminal`() {
        val ev = PortEvents.parse("""{"ev":"result","ok":true,"program":"/data/out/android-delivery/program","pack":"/data/out/android-delivery/pack"}""")
        assertEquals("result", ev!!.kind)
        assertEquals("", ev.s2arm)
        assertFalse(ev.isTerminalResult)
    }

    @Test
    fun `a say event carries its message`() {
        val ev = PortEvents.parse("""{"ev":"say","msg":"unpacking"}""")
        assertEquals("say", ev!!.kind)
        assertEquals("unpacking", ev.message)
    }

    @Test
    fun `plain log lines are not events`() {
        assertNull(PortEvents.parse("  · extract RomFS"))
        assertNull(PortEvents.parse("[RED] no heap check"))
        assertNull(PortEvents.parse(""))
        assertFalse(PortEvents.parse("{not json").let { it != null })
    }
}
