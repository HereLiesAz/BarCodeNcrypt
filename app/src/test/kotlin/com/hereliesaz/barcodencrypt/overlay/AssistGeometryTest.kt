package com.hereliesaz.barcodencrypt.overlay

import org.junit.Assert.assertEquals
import org.junit.Test

class AssistGeometryTest {
    @Test
    fun `a root node is measured from its window`() {
        val box = AssistGeometry.window(0, 80).child(left = 0, top = 0, width = 1080, height = 2000)
        assertEquals(Bounds(0, 80, 1080, 2080), box)
    }

    @Test
    fun `a child is measured from its parent`() {
        val parent = AssistGeometry.window(0, 80).child(10, 20, 500, 500)
        val child = AssistGeometry.window(0, 80).below(parent, 0, 0).child(5, 7, 100, 40)
        assertEquals(Bounds(15, 107, 115, 147), child)
    }

    @Test
    fun `a scrolled parent moves its children the other way`() {
        val parent = AssistGeometry.window(0, 0).child(0, 100, 1000, 1000)
        val child = AssistGeometry.window(0, 0).below(parent, scrollX = 0, scrollY = 300).child(0, 450, 1000, 60)
        // 100 (parent) + 450 (child) - 300 (scrolled away).
        assertEquals(Bounds(0, 250, 1000, 310), child)
    }

    @Test
    fun `a negative size is an empty box, not an inverted one`() {
        val box = AssistGeometry.window(0, 0).child(10, 10, -5, -5)
        assertEquals(Bounds(10, 10, 10, 10), box)
    }
}
