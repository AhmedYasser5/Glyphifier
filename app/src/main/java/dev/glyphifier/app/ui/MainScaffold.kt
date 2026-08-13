package dev.glyphifier.app.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import dev.glyphifier.app.ui.design.DotGlyph
import dev.glyphifier.app.ui.design.DotGlyphSpec
import dev.glyphifier.app.ui.design.DotGlyphs
import dev.glyphifier.app.ui.design.SweepingDotRule
import dev.glyphifier.app.ui.design.Ink

/**
 * The three places the app can be, split by task rather than by noun.
 *
 * The first attempt at this had four — Panel, Media, Rules, Playback — and it was wrong in a way
 * worth recording, because it is an easy mistake to make again. Picking an item, seeing what it
 * looks like and tuning it is *one* activity, and it had been cut across three screens: the library
 * on Media, the preview on Panel, the controls on Playback. Every adjustment meant leaving the
 * screen to see its effect. "Playback" was also a verb the screen did not do — it was settings.
 *
 * So the loop lives on one screen with the preview pinned above it, and what is left are genuinely
 * separate jobs: [RULES] is about triggers, not media, and [SETUP] is the rarely-visited "is this
 * working" screen. Anything blocking output still raises a banner on [MEDIA], so a missing
 * permission is never hidden behind a tab nobody opens.
 *
 * [showsPreview] drives the animation loop, the app's one ongoing cost, so it runs only where a
 * preview is actually on screen.
 */
internal enum class Destination(
    val label: String,
    val glyph: DotGlyphSpec,
    val showsPreview: Boolean,
) {
    MEDIA("Media", DotGlyphs.MEDIA, showsPreview = true),
    RULES("Rules", DotGlyphs.RULES, showsPreview = false),
    SETUP("Setup", DotGlyphs.SETUP, showsPreview = false),
}

/**
 * The app shell: a destination bar, the current screen, and the rule editor over the top of both.
 *
 * The editor is an overlay gated on `rulesState.editing` rather than a route, because that is what
 * already opens it — the view model's `editing` field is the single source of truth for "a rule is
 * being edited", and introducing a parallel navigation state to say the same thing is how the two
 * end up disagreeing. It covers the bar as well as the content: a half-finished rule is not
 * somewhere you should be able to wander off from by tapping Media.
 */
@Composable
internal fun MainScaffold(
    destination: Destination,
    onDestinationChange: (Destination) -> Unit,
    state: MainUiState,
    previewFrame: () -> IntArray?,
    actions: MainActions,
    rulesState: RulesUiState,
    editorFrame: () -> IntArray?,
    ruleActions: RulesActions,
) {
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = MaterialTheme.colorScheme.background,
            bottomBar = { DestinationBar(destination, onDestinationChange) },
        ) { insets ->
            val screenModifier = Modifier.padding(insets)

            when (destination) {
                Destination.MEDIA -> MediaScreen(
                    state = state,
                    previewFrame = previewFrame,
                    actions = actions,
                    onOpenSetup = { onDestinationChange(Destination.SETUP) },
                    modifier = screenModifier,
                )

                Destination.RULES -> RulesScreen(
                    state = state,
                    rulesState = rulesState,
                    actions = actions,
                    ruleActions = ruleActions,
                    modifier = screenModifier,
                )

                Destination.SETUP -> SetupScreen(
                    state = state,
                    actions = actions,
                    modifier = screenModifier,
                )
            }
        }

        rulesState.editing?.let { editing ->
            RuleEditorScreen(
                rule = editing,
                gifs = rulesState.gifs,
                apps = rulesState.apps,
                previewFrame = editorFrame,
                onChange = ruleActions.onEditorChange,
                onSave = ruleActions.onEditorSave,
                onDismiss = ruleActions.onEditorDismiss,
            )
        }

    }
}

/**
 * Where you are, in the app's own alphabet.
 *
 * Hand-built rather than `NavigationBar` because Material's selected state is a filled pill behind
 * the icon, and a rounded lozenge is the one shape this interface does not otherwise contain. The
 * icons are five-by-five dot matrices — the same primitive as the panel, drawn by the same code —
 * which is also why the app needs no icon dependency at all.
 *
 * Selection is carried by brightness first and the accent second: the glyph and label ramp up, and
 * a short red bar sits under the label. Brightness alone was ambiguous at a glance across four
 * items, and red alone would be the only thing distinguishing them for anyone who cannot see it.
 */
@Composable
private fun DestinationBar(
    current: Destination,
    onSelect: (Destination) -> Unit,
    modifier: Modifier = Modifier,
) {
    /*
     * The rule above the bar carries the feedback for a destination change.
     *
     * `snapTo(0f)` before each run matters: tapping again mid-sweep must restart the pulse from the
     * new origin, not resume the old one travelling from the previous tab.
     */
    val sweep = remember { Animatable(0f) }
    val origin = (Destination.entries.indexOf(current) + 0.5f) / Destination.entries.size
    LaunchedEffect(current) {
        sweep.snapTo(0f)
        sweep.animateTo(1f, tween(durationMillis = 900, easing = FastOutSlowInEasing))
    }

    Column(
        modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.background)
    ) {
        SweepingDotRule(progress = { sweep.value }, originFraction = { origin })
        Row(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(top = 10.dp, bottom = 6.dp)
                .selectableGroup(),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.Top,
        ) {
            Destination.entries.forEach { entry ->
                DestinationItem(
                    entry = entry,
                    selected = entry == current,
                    onClick = { onSelect(entry) },
                )
            }
        }
    }
}

@Composable
private fun DestinationItem(
    entry: Destination,
    selected: Boolean,
    onClick: () -> Unit,
) {
    /*
     * Two drivers, deliberately out of step.
     *
     * `selection` is instant and owns the red underline: that is the answer to "which tab am I on",
     * and delaying it to suit an animation would make the bar feel unresponsive.
     *
     * `emphasis` owns the glyph and label, and it waits for the trace to finish. The first version
     * brightened the icon the moment it was tapped, which meant the travelling light arrived on a
     * glyph that was already fully lit — there was nothing left for it to light, so the motion read
     * as a faint shimmer rather than as light moving. Holding the glyph dim until the trace has run
     * gives the light something to travel *against*, and the whole icon then comes up as the
     * resolution.
     */
    val selection by animateFloatAsState(
        targetValue = if (selected) 1f else 0f,
        label = "selection-${entry.name}",
    )
    val emphasis = remember { Animatable(0f) }
    val dim = MaterialTheme.colorScheme.onSurfaceVariant
    /*
     * The glyph runs on its own, dimmer scale than the label.
     *
     * Dimming both together hits a floor fast: `onSurfaceVariant` is already a fairly bright bone,
     * so pulling the *selected* colour much below it makes a chosen destination darker than an
     * unchosen one and inverts the whole bar. Splitting them means the glyph can sit low — where it
     * reads as a mark rather than competing with the screen above — while the label stays legible,
     * which is the part that has to survive a contrast check.
     *
     * It also buys the animation room: a trace flashing at ramp[7] against a glyph resting at
     * ramp[3] is unmistakable, which is the whole reason the trace was hard to see before.
     */
    val labelTint = lerp(dim, Ink.ramp[5], emphasis.value)
    val glyphTint = lerp(Ink.ramp[2], Ink.ramp[4], emphasis.value)

    /*
     * Light traces through the glyph when its destination is chosen, then the glyph lights.
     *
     * The trace is picked per activation rather than fixed, which is why Rules takes a different
     * branch each time: a fork that always lights the same arm is a picture of a fork, not a fork.
     * `snapTo` first so tapping again mid-trace restarts rather than resuming.
     */
    val trace = remember { Animatable(0f) }
    var traceIndex by remember { mutableIntStateOf(0) }
    LaunchedEffect(selected) {
        if (!selected) {
            emphasis.animateTo(0f, tween(durationMillis = 200))
            return@LaunchedEffect
        }
        traceIndex = entry.glyph.traces.indices.random()
        emphasis.snapTo(0f)
        trace.snapTo(0f)
        trace.animateTo(1f, tween(durationMillis = 620, easing = LinearEasing))
        emphasis.animateTo(1f, tween(durationMillis = 260))
    }

    Column(
        modifier = Modifier
            .clip(MaterialTheme.shapes.small)
            .selectable(selected = selected, role = Role.Tab, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        DotGlyph(
            pattern = entry.glyph.pattern,
            modifier = Modifier.size(20.dp),
            color = glyphTint,
            trace = entry.glyph.traces.getOrNull(traceIndex),
            progress = { trace.value },
        )
        Text(
            entry.label.uppercase(),
            style = MaterialTheme.typography.labelSmall,
            color = labelTint,
        )
        Box(
            Modifier
                .width(14.dp)
                .height(2.dp)
                .clip(MaterialTheme.shapes.extraSmall)
                .background(
                    lerp(Color.Transparent, MaterialTheme.colorScheme.primary, selection)
                )
        )
    }
}
