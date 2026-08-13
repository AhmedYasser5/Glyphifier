package dev.glyphifier.app.ui

import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import dev.glyphifier.app.gif.AutoLevels
import dev.glyphifier.app.gif.BrightnessMode
import dev.glyphifier.app.gif.MatrixRenderOptions
import dev.glyphifier.app.ui.design.GlyphifierTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The render controls, which Media and Setup both render over different option scopes.
 *
 * These pin the *conditional* controls in particular. Threshold's cut point and dither, and
 * brightness's level slider, only exist for one value of another control — that is exactly the kind
 * of wiring that breaks silently, because the control does not vanish loudly, it simply never
 * appears and nobody notices until they go looking for it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class RenderControlsTest {

    @get:Rule
    val compose = createComposeRule()

    /**
     * Invokes a switch's own click action rather than simulating a finger.
     *
     * `performClick` synthesises pointer events, and under Robolectric's headless display those do
     * not reliably reach a Material `Switch` — the assertion sees the right node in the right state
     * and the callback never fires. Driving the semantics action tests the wiring, which is what
     * these are for; whether the touch target is reachable is a question for a real device.
     */
    private fun SemanticsNodeInteraction.toggle() =
        performSemanticsAction(SemanticsActions.OnClick)

    private fun show(
        options: MatrixRenderOptions = MatrixRenderOptions(),
        gainPercent: Int? = null,
        onChange: (MatrixRenderOptions) -> Unit = {},
    ) {
        compose.setContent {
            GlyphifierTheme {
                RenderControls(
                    options = options,
                    onChange = onChange,
                    gainPercent = gainPercent,
                )
            }
        }
    }

    @Test
    fun `threshold controls stay hidden until the cut is switched on`() {
        show(MatrixRenderOptions(threshold = null))

        compose.onNodeWithText("Cut point").assertDoesNotExist()
        compose.onNodeWithText("Dither").assertDoesNotExist()
    }

    @Test
    fun `threshold controls appear once a cut point exists`() {
        show(MatrixRenderOptions(threshold = 128))

        compose.onNodeWithText("Cut point").assertExists()
        compose.onNodeWithText("Dither").assertExists()
    }

    @Test
    fun `switching the cut on proposes a mid-range threshold rather than zero`() {
        var latest: MatrixRenderOptions? = null
        show(MatrixRenderOptions(threshold = null)) { latest = it }

        compose.onNodeWithContentDescription("Cut to black and white").toggle()

        // Zero would cut every cell to white and look like a bug the moment it is enabled.
        assertEquals(128, latest?.threshold)
    }

    @Test
    fun `switching the cut off clears the threshold entirely`() {
        var latest: MatrixRenderOptions? = null
        show(MatrixRenderOptions(threshold = 128)) { latest = it }

        compose.onNodeWithContentDescription("Cut to black and white").toggle()

        assertNull(latest?.threshold)
    }

    // One `setContent` per test: the rule hosts a single activity and refuses a second call.
    @Test
    fun `there is no level slider unless brightness is fixed`() {
        show(MatrixRenderOptions(brightnessMode = BrightnessMode.SYSTEM))
        compose.onNodeWithText("Level").assertDoesNotExist()
    }

    @Test
    fun `fixed brightness brings its level slider`() {
        show(MatrixRenderOptions(brightnessMode = BrightnessMode.FIXED))
        compose.onNodeWithText("Level").assertExists()
    }

    @Test
    fun `auto brightness reports the gain it settled on, and omits it when unmeasured`() {
        show(MatrixRenderOptions(brightnessMode = BrightnessMode.AUTO), gainPercent = 140)
        compose.onNodeWithText("Currently at 140% — lifting this item.").assertExists()
    }

    @Test
    fun `auto brightness says nothing about gain when there is nothing measured`() {
        // Setup edits the defaults, where no animation has been measured, so a gain read-out there
        // would be a number invented for the occasion.
        show(MatrixRenderOptions(brightnessMode = BrightnessMode.AUTO), gainPercent = null)
        compose.onNodeWithText("Currently at 100% — leaving this item as it is.")
            .assertDoesNotExist()
    }

    @Test
    fun `the selected mode is the one reported as selected`() {
        show(MatrixRenderOptions(autoLevels = AutoLevels.ADAPTIVE))
        compose.onNodeWithText("PER FRAME").assertIsSelected()
    }

    @Test
    fun `choosing a mode reports that mode and not its neighbour`() {
        var latest: MatrixRenderOptions? = null
        show(MatrixRenderOptions(autoLevels = AutoLevels.OFF)) { latest = it }

        compose.onNodeWithText("ALL FRAMES").performClick()

        assertEquals(AutoLevels.GLOBAL, latest?.autoLevels)
    }

    @Test
    fun `invert reflects and toggles the option it is bound to`() {
        var latest: MatrixRenderOptions? = null
        show(MatrixRenderOptions(invert = true)) { latest = it }

        compose.onNodeWithContentDescription("Invert").assertIsOn().toggle()

        assertEquals(false, latest?.invert)
    }

    @Test
    fun `dither is only reachable with the cut on, and toggles from there`() {
        var latest: MatrixRenderOptions? = null
        show(MatrixRenderOptions(threshold = 128, dither = false)) { latest = it }

        compose.onNodeWithContentDescription("Dither").assertIsOff().toggle()

        assertEquals(true, latest?.dither)
    }
}
