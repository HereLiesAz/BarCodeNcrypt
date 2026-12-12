package com.hereliesaz.barcodencrypt.overlay

import android.app.assist.AssistStructure
import android.text.InputType
import android.view.View

/**
 * Turns the system's [AssistStructure] into [ScreenNode]s. Reads only what is on screen right now:
 *
 * - invisible nodes (and everything under them) are skipped;
 * - nodes the app marked as blocked from assist ([AssistStructure.ViewNode.isAssistBlocked]) are skipped;
 * - password fields are never read;
 * - text and content description, nothing else (no ids, no urls, no web domains).
 *
 * The result is cut down to what could hold a token ([ScreenTokens.relevant]) before it leaves
 * here, so the rest of the screen is gone as soon as the walk ends.
 */
object AssistReader {
    private const val MAX_TEXT = 100_000
    private const val MAX_NODES = 20_000

    fun read(structure: AssistStructure): List<ScreenNode> {
        val out = ArrayList<ScreenNode>()
        var seen = 0
        for (w in 0 until structure.windowNodeCount) {
            val window = structure.getWindowNodeAt(w)
            val root = AssistGeometry.window(window.left, window.top)
            val stack = ArrayDeque<Pair<AssistStructure.ViewNode, AssistGeometry.Origin>>()
            stack.add(window.rootViewNode to root)
            while (stack.isNotEmpty() && seen < MAX_NODES) {
                val (node, origin) = stack.removeLast()
                seen++
                if (node.visibility != View.VISIBLE || node.isAssistBlocked) continue
                val box = origin.child(node.left, node.top, node.width, node.height)
                val editable = node.inputType != 0
                if (!isPassword(node.inputType)) {
                    node.text?.let { add(out, it, box, editable) }
                    node.contentDescription?.let { add(out, it, box, editable) }
                }
                val inner = origin.below(box, node.scrollX, node.scrollY)
                for (c in node.childCount - 1 downTo 0) stack.add(node.getChildAt(c) to inner)
            }
        }
        return ScreenTokens.relevant(out)
    }

    private fun add(out: MutableList<ScreenNode>, text: CharSequence, box: Bounds, editable: Boolean) {
        if (text.isEmpty() || text.length > MAX_TEXT) return
        out += ScreenNode(text.toString(), box, editable)
    }

    private fun isPassword(inputType: Int): Boolean {
        val cls = inputType and InputType.TYPE_MASK_CLASS
        val variation = inputType and InputType.TYPE_MASK_VARIATION
        return when (cls) {
            InputType.TYPE_CLASS_TEXT ->
                variation == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
                    variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD ||
                    variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
            InputType.TYPE_CLASS_NUMBER -> variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD
            else -> false
        }
    }
}
