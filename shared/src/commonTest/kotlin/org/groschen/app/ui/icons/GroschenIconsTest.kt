package org.groschen.app.ui.icons

import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.VectorGroup
import androidx.compose.ui.graphics.vector.VectorPath
import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class GroschenIconsTest {

    private fun pathCount(group: VectorGroup): Int =
        group.sumOf { node ->
            when (node) {
                is VectorPath -> if (node.pathData.isNotEmpty()) 1 else 0
                is VectorGroup -> pathCount(node)
            }
        }

    @Test
    fun theAppUses27Icons() {
        assertEquals(27, GroschenIcons.all.size)
        assertEquals(27, GroschenIcons.all.map { it.first }.toSet().size)
    }

    @Test
    fun everyIconIs24DpOnA24ViewportWithAtLeastOnePath() {
        GroschenIcons.all.forEach { (name, icon) ->
            assertEquals(24.dp, icon.defaultWidth, "$name width")
            assertEquals(24.dp, icon.defaultHeight, "$name height")
            assertEquals(24f, icon.viewportWidth, "$name viewport width")
            assertEquals(24f, icon.viewportHeight, "$name viewport height")
            assertTrue(pathCount(icon.root) >= 1, "$name has no path")
        }
    }

    @Test
    fun onlyTheDirectionalIconsMirrorInRightToLeft() {
        val mirrored = GroschenIcons.all.filter { (_, icon) -> icon.autoMirror }.map { it.first }.toSet()
        assertEquals(setOf("ArrowBack", "Logout", "ReceiptLong"), mirrored)
    }

    @Test
    fun anIconIsBuiltOnceAndReused() {
        val first: ImageVector = GroschenIcons.Home
        assertTrue(first === GroschenIcons.Home)
    }
}
