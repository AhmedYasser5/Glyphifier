package dev.glyphifier.app.ui

import dev.glyphifier.app.gif.MatrixRenderOptions
import dev.glyphifier.app.glyph.PanelConflict
import dev.glyphifier.app.rules.DefaultGlyphScope
import dev.glyphifier.app.rules.Rule

/**
 * Callbacks the setup-side screens need, kept separate so the composables stay previewable.
 *
 * One bundle rather than one per screen even though each destination uses only a slice of it:
 * every field is a method reference on the same view model, splitting it would mean several places
 * to keep in step with that view model, and a screen that needs one more callback would mean a new
 * type rather than a new line.
 */
data class MainActions(
    val onRequestBatteryExemption: () -> Unit,
    val onPickGif: () -> Unit,
    val onSelectGif: (String) -> Unit,
    val onDeleteGif: (String) -> Unit,
    /** Nullable: null means the bundled sample, which is a real choice rather than an absence. */
    val onSetToyGif: (String?) -> Unit,
    val onTogglePlayback: () -> Unit,
    /**
     * Edits the selected item's own look, and the shared defaults, respectively.
     *
     * One callback each rather than eight per scope. The screens hold the options they are
     * showing, so they hand back a whole `copy(...)`; the scope is named in the callback instead
     * of being a mode the two screens could disagree about.
     */
    val onItemOptionsChange: (MatrixRenderOptions) -> Unit,
    val onDefaultOptionsChange: (MatrixRenderOptions) -> Unit,
    /** Drops the selected item's own settings so it follows the defaults again. */
    val onResetItemOptions: () -> Unit,
    val onGlyphEnabledChange: (Boolean) -> Unit,
    val onRulesEnabledChange: (Boolean) -> Unit,
    val onDefaultGlyphScopeChange: (DefaultGlyphScope) -> Unit,
    val onDefaultGlyphSourceChange: (String?) -> Unit,
    val onDefaultGlyphsRandomChange: (Boolean) -> Unit,
    val onScreenOffOnlyChange: (Boolean) -> Unit,
    val onPauseInBatterySaverChange: (Boolean) -> Unit,
    val onGrantNotificationAccess: () -> Unit,
    /** Opens the system screen that owns a detected conflict. */
    val onOpenPanelSetting: (PanelConflict) -> Unit,
)

/** The rules half of the same idea, including the three the editor needs. */
data class RulesActions(
    val onAdd: () -> Unit,
    val onEdit: (Rule) -> Unit,
    val onDelete: (String) -> Unit,
    val onToggle: (String, Boolean) -> Unit,
    val onTest: (Rule) -> Unit,
    val onStopTest: () -> Unit,
    val onEditorChange: (Rule) -> Unit,
    val onEditorSave: () -> Unit,
    val onEditorDismiss: () -> Unit,
)
