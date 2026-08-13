package dev.glyphifier.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.glyphifier.app.gif.AutoLevels
import dev.glyphifier.app.gif.BrightnessMode
import dev.glyphifier.app.gif.MatrixRenderOptions
import dev.glyphifier.app.gif.PlaybackSpeed
import dev.glyphifier.app.ui.design.Choice
import dev.glyphifier.app.ui.design.ChoiceRow
import dev.glyphifier.app.ui.design.DescribedSetting
import dev.glyphifier.app.ui.design.DotSlider
import dev.glyphifier.app.ui.design.Ink
import dev.glyphifier.app.ui.design.Panel
import dev.glyphifier.app.ui.design.ToggleRow
import kotlin.math.roundToInt

/**
 * Every render control, over whichever [MatrixRenderOptions] it is handed.
 *
 * Media edits one item and Setup edits the shared defaults, and they are the same eleven controls
 * with the same explanations — so they are one composable taking the options and a callback rather
 * than two screens drifting apart. That drift is not hypothetical: the two previews in this app had
 * already grown different corner radii and padding before they were made to share a component.
 *
 * [gainPercent] is what Auto brightness actually settled on. It only means something for a real
 * item with real frames measured, so Setup passes null and the line is omitted rather than shown
 * reading 100% forever.
 */
@Composable
internal fun RenderControls(
    options: MatrixRenderOptions,
    onChange: (MatrixRenderOptions) -> Unit,
    modifier: Modifier = Modifier,
    timingTitle: String = "Timing",
    gainPercent: Int? = null,
    ambientLux: Float? = null,
) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Panel(title = timingTitle) {
            SliderSetting(
                label = "Speed",
                valueText = String.format("%.2fx", options.speedPercent / 100f),
                value = options.speedPercent.toFloat(),
                range = PlaybackSpeed.MIN.toFloat()..PlaybackSpeed.MAX.toFloat(),
                description =
                    "The original timing is left untouched — this is applied as it plays.",
                onValueChange = { onChange(options.copy(speedPercent = it.roundToInt())) },
            )
        }

        Panel(title = "Tone") {
            DescribedSetting(
                label = "Auto contrast",
                labelStyle = MaterialTheme.typography.bodyMedium,
                // Describes the *selected* mode rather than the setting as a whole: with three
                // modes, "what does this do" is only answerable once you know which is on.
                description = when (options.autoLevels) {
                    AutoLevels.OFF -> "The original levels, unchanged."
                    AutoLevels.GLOBAL ->
                        "Measures every frame together and stretches them to fill the panel's " +
                            "range. Every frame is mapped the same way, so fades and flashes " +
                            "survive."
                    AutoLevels.ADAPTIVE ->
                        "Re-measures every frame, so something whose brightness swings mid-loop " +
                            "keeps its contrast throughout — but a deliberate fade will not fade. " +
                            "Smoothed across frames so it does not flicker."
                },
                content = {
                    ChoiceRow {
                        Choice("Off", options.autoLevels == AutoLevels.OFF) {
                            onChange(options.copy(autoLevels = AutoLevels.OFF))
                        }
                        Choice("All frames", options.autoLevels == AutoLevels.GLOBAL) {
                            onChange(options.copy(autoLevels = AutoLevels.GLOBAL))
                        }
                        Choice("Per frame", options.autoLevels == AutoLevels.ADAPTIVE) {
                            onChange(options.copy(autoLevels = AutoLevels.ADAPTIVE))
                        }
                    }
                },
            )

            DescribedSetting(
                label = "Brightness",
                labelStyle = MaterialTheme.typography.bodyMedium,
                description = when (options.brightnessMode) {
                    BrightnessMode.SYSTEM ->
                        "Sends the full range and lets your system Glyph brightness decide. No " +
                            "dimming from this app."
                    BrightnessMode.AUTO ->
                        "Evens out how intense each item looks, then dims for a dark room. " +
                            ambientDescription(ambientLux)
                    BrightnessMode.FIXED ->
                        "A level you pick. Your system Glyph brightness still scales it — no app " +
                            "can drive the panel brighter than that."
                },
                content = {
                    ChoiceRow {
                        Choice("System", options.brightnessMode == BrightnessMode.SYSTEM) {
                            onChange(options.copy(brightnessMode = BrightnessMode.SYSTEM))
                        }
                        Choice("Auto", options.brightnessMode == BrightnessMode.AUTO) {
                            onChange(options.copy(brightnessMode = BrightnessMode.AUTO))
                        }
                        Choice("Fixed", options.brightnessMode == BrightnessMode.FIXED) {
                            onChange(options.copy(brightnessMode = BrightnessMode.FIXED))
                        }
                    }
                },
            )

            when (options.brightnessMode) {
                BrightnessMode.FIXED -> SliderSetting(
                    label = "Level",
                    valueText = options.brightness.toString(),
                    value = options.brightness.toFloat(),
                    range = 0f..255f,
                    onValueChange = { onChange(options.copy(brightness = it.roundToInt())) },
                )

                BrightnessMode.AUTO -> if (gainPercent != null) {
                    Text(
                        "Currently at $gainPercent% — " + when {
                            gainPercent > 110 -> "lifting this item."
                            gainPercent < 90 -> "holding this item back."
                            else -> "leaving this item as it is."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                BrightnessMode.SYSTEM -> Unit
            }

            SliderSetting(
                label = "Gamma",
                valueText = String.format("%.2f", options.gamma),
                value = options.gamma,
                range = 0.2f..3.0f,
                onValueChange = { onChange(options.copy(gamma = it)) },
            )

            ToggleRow("Invert", options.invert) { onChange(options.copy(invert = it)) }
        }

        Panel(title = "Threshold") {
            ToggleRow("Cut to black and white", options.threshold != null) {
                onChange(options.copy(threshold = if (it) 128 else null))
            }

            options.threshold?.let { threshold ->
                SliderSetting(
                    label = "Cut point",
                    valueText = threshold.toString(),
                    value = threshold.toFloat(),
                    range = 0f..255f,
                    onValueChange = { onChange(options.copy(threshold = it.roundToInt())) },
                )

                // Only offered with a threshold on: each cell is already 8-bit, so grayscale has
                // nothing to gain from dithering.
                ToggleRow(
                    "Dither",
                    "Breaks the hard on/off cut across a 4x4 pattern, so shading survives 1-bit " +
                        "output instead of collapsing into blobs.",
                    options.dither,
                ) { onChange(options.copy(dither = it)) }
            }
        }
    }
}

/**
 * A slider with its value read out beside the label.
 *
 * Two shapes: with an explanation it goes through [DescribedSetting] so the "i" lands in the same
 * column as every other row, and without one it is a plain label/value pair. The value is set in
 * the monospace face so it counts in place while you drag instead of shuffling sideways.
 */
@Composable
private fun SliderSetting(
    label: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    description: String? = null,
) {
    val readOut: @Composable () -> Unit = {
        Text(valueText, style = MaterialTheme.typography.labelSmall, color = Ink.ramp[7])
    }

    if (description == null) {
        Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    label,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f),
                )
                readOut()
                // Keeps this row's right edge aligned with the described rows around it.
                Box(Modifier.size(24.dp))
            }
            DotSlider(
                value = value,
                onValueChange = onValueChange,
                valueRange = range,
                modifier = Modifier.semantics { contentDescription = label },
            )
        }
        return
    }

    DescribedSetting(
        label = label,
        description = description,
        modifier = modifier,
        labelStyle = MaterialTheme.typography.bodyMedium,
        trailing = readOut,
        content = {
            DotSlider(
                value = value,
                onValueChange = onValueChange,
                valueRange = range,
                modifier = Modifier.semantics { contentDescription = label },
            )
        },
    )
}

/**
 * Says what the ambient half of Auto is doing, including when it is doing nothing.
 *
 * A phone with no light sensor silently gets the content term only, and "auto brightness that
 * quietly ignores the room" is exactly the kind of thing worth stating rather than leaving the
 * user to wonder about.
 */
private fun ambientDescription(lux: Float?): String {
    if (lux == null) return "No light sensor reading, so only the per-item levelling applies."
    // Was "the light sensor faces forward while the matrix faces back, so it will not dim much
    // when the phone is face down" — which described a bug that no longer exists. AmbientLight
    // prefers the Phone (3)'s rear sensor (qti.sensor.light_back) for exactly this reason, and
    // only falls back to the front one where there is no rear sensor to ask.
    return "Room is around ${lux.roundToInt()} lux, read from the back of the phone — the same " +
        "side as the matrix, so a phone lying face down still reports the room rather than the desk."
}
