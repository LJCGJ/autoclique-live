package com.autoclique.live.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PickedColorTest {
    private val red = 0xFFFF0000.toInt()
    private val blue = 0xFF0000FF.toInt()

    @Test
    fun startsEmpty() {
        assertNull(PickedColor().color)
    }

    @Test
    fun touchOnTheSamePixelKeepsTheColor() {
        val picked = PickedColor()
        picked.set(red, 100, 200)
        picked.movedTo(100, 200)
        assertEquals(red, picked.color)
    }

    @Test
    fun movingDropsAnInheritedColor() {
        val picked = PickedColor()
        picked.set(red, 100, 200)
        picked.movedTo(101, 200)
        assertNull(picked.color)
    }

    @Test
    fun movingDropsAFreshlySampledColorToo() {
        val picked = PickedColor()
        picked.set(red, 100, 200)
        picked.movedTo(300, 400)
        picked.set(blue, 300, 400)
        assertEquals(blue, picked.color)

        picked.movedTo(300, 401)
        assertNull(picked.color)
    }

    @Test
    fun movingWithoutAColorStaysEmpty() {
        val picked = PickedColor()
        picked.movedTo(10, 10)
        assertNull(picked.color)
    }

    @Test
    fun comingBackToTheOldPixelDoesNotRestoreTheColor() {
        val picked = PickedColor()
        picked.set(red, 100, 200)
        picked.movedTo(150, 250)
        picked.movedTo(100, 200)
        assertNull(picked.color)
    }

    @Test
    fun clearForgetsAValidColor() {
        val picked = PickedColor()
        picked.set(red, 100, 200)
        picked.clear()
        assertNull(picked.color)
    }

    @Test
    fun aNewSampleAfterClearIsKept() {
        val picked = PickedColor()
        picked.set(red, 100, 200)
        picked.clear()
        picked.set(blue, 5, 6)
        picked.movedTo(5, 6)
        assertEquals(blue, picked.color)
    }
}
