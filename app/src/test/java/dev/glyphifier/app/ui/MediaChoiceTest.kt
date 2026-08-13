package dev.glyphifier.app.ui

import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dev.glyphifier.app.gif.GifEntry
import dev.glyphifier.app.ui.design.GlyphifierTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The picker that replaced "Use as toy" and "Use as source".
 *
 * The behaviour worth pinning is that **none is a choice**, not the absence of one. Both settings
 * this serves have a meaningful empty value — the bundled sample, and the built-in patterns — and
 * the old design could only express those by tapping the current selection again to clear it, which
 * is undiscoverable and unrepresentable in the UI's own state.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MediaChoiceTest {

    @get:Rule
    val compose = createComposeRule()

    private val gifs = listOf(
        GifEntry(id = "a", name = "first.gif"),
        GifEntry(id = "b", name = "second.gif"),
    )

    private var chosen: String? = "unset"
    private var called = false

    private fun show(selectedId: String?) {
        compose.setContent {
            GlyphifierTheme {
                MediaChoice(
                    gifs = gifs,
                    selectedId = selectedId,
                    noneLabel = "Patterns",
                    onSelect = { chosen = it; called = true },
                )
            }
        }
    }

    @Test
    fun `the none option is offered alongside the items`() {
        show(selectedId = null)

        compose.onNodeWithText("Patterns").assertExists()
        compose.onNodeWithText("first.gif").assertExists()
        compose.onNodeWithText("second.gif").assertExists()
    }

    @Test
    fun `none reads as selected when nothing is chosen`() {
        show(selectedId = null)

        compose.onNodeWithText("Patterns").assertIsSelected()
        compose.onNodeWithText("first.gif").assertIsNotSelected()
    }

    @Test
    fun `the chosen item reads as selected and none does not`() {
        show(selectedId = "b")

        compose.onNodeWithText("second.gif").assertIsSelected()
        compose.onNodeWithText("Patterns").assertIsNotSelected()
        compose.onNodeWithText("first.gif").assertIsNotSelected()
    }

    @Test
    fun `picking an item reports its id, not its name`() {
        show(selectedId = null)

        compose.onNodeWithText("second.gif").performClick()

        assertEquals("b", chosen)
    }

    @Test
    fun `picking none reports null rather than doing nothing`() {
        show(selectedId = "a")

        compose.onNodeWithText("Patterns").performClick()

        assertTrue("none must report a choice, not be ignored", called)
        assertNull(chosen)
    }
}
