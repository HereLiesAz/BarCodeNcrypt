package com.hereliesaz.barcodencrypt.overlay

/**
 * Where an assist-structure node is on the screen. Pure arithmetic, so it is tested on the JVM.
 *
 * A node's `left` and `top` are relative to its parent's own content, and a parent that is scrolled
 * moves its children the other way by its scroll offset. The origin handed down is therefore the
 * parent's screen position minus the parent's scroll.
 */
object AssistGeometry {
    /** The origin the children of a node are measured from. */
    class Origin(val x: Int, val y: Int) {
        /** The screen rectangle of a child at [left], [top] with [width] and [height] under this origin. */
        fun child(left: Int, top: Int, width: Int, height: Int): Bounds =
            Bounds(x + left, y + top, x + left + maxOf(width, 0), y + top + maxOf(height, 0))

        /** The origin for the children of a node that sits at [self] and is scrolled by [scrollX], [scrollY]. */
        fun below(self: Bounds, scrollX: Int, scrollY: Int): Origin = Origin(self.left - scrollX, self.top - scrollY)
    }

    /** The window's own top-left is where its root nodes are measured from. */
    fun window(left: Int, top: Int): Origin = Origin(left, top)
}
