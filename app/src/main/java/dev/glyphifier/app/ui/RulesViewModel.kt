package dev.glyphifier.app.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.glyphifier.app.gif.FrameSchedule
import dev.glyphifier.app.gif.GifEntry
import dev.glyphifier.app.gif.GifLibrary
import dev.glyphifier.app.gif.GifSettings
import dev.glyphifier.app.notify.PlaybackCoordinator
import dev.glyphifier.app.rules.AppCatalog
import dev.glyphifier.app.rules.AppInfo
import dev.glyphifier.app.rules.GlyphifierSettings
import dev.glyphifier.app.rules.PlaybackDuration
import dev.glyphifier.app.rules.Rule
import dev.glyphifier.app.rules.RuleStore
import dev.glyphifier.app.rules.Trigger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class RulesUiState(
    val rules: List<Rule> = emptyList(),
    val gifs: List<GifEntry> = emptyList(),
    val apps: List<AppInfo> = emptyList(),
    /** Non-null while the editor sheet is open. */
    val editing: Rule? = null,
    /** Id of the rule currently being previewed on the matrix, if any. */
    val testingRuleId: String? = null,
    val message: String? = null,
)

class RulesViewModel(app: Application) : AndroidViewModel(app) {

    private val store = RuleStore(app)
    private val library = GifLibrary(app)
    private val gifSettings = GifSettings(app)
    private val settings = GlyphifierSettings(app)
    // No connect() here: the coordinator binds the Glyph service per playback, so the rule
    // editor does not hold it open while you are just reading the list.
    private val coordinator = PlaybackCoordinator(app, viewModelScope)

    private val _state = MutableStateFlow(RulesUiState())
    val state: StateFlow<RulesUiState> = _state.asStateFlow()

    /**
     * The editor preview's current frame, deliberately kept out of [RulesUiState].
     *
     * Same reason the Setup tab's preview has its own flow: emitting a frame inside the screen's
     * state object recomposes every chip, text field and app row in the sheet on every frame.
     */
    private val _editorFrame = MutableStateFlow<IntArray?>(null)
    val editorFrame: StateFlow<IntArray?> = _editorFrame.asStateFlow()

    private var previewJob: Job? = null

    /** What [previewJob] is currently animating, so typing a name does not restart it. */
    private var previewGifId: String? = null

    init {
        refresh()
        viewModelScope.launch {
            val apps = withContext(Dispatchers.IO) { AppCatalog.launchableApps(getApplication()) }
            _state.update { it.copy(apps = apps) }
        }
    }

    fun refresh() {
        viewModelScope.launch {
            val rules = withContext(Dispatchers.IO) { store.load() }
            val gifs = withContext(Dispatchers.IO) { library.list() }
            _state.update { it.copy(rules = rules, gifs = gifs) }
        }
    }

    /** Opens the editor on a blank rule. Defaults to a call rule — the common first one. */
    fun startNewRule() {
        // A rule needs something to play. Without this the editor opened on a rule whose gifId was
        // blank, every preview fell back to the bundled sample, and `saveEditing` refused at the
        // very end — after the whole form had been filled in. Refusing at the button says the same
        // thing before any work is wasted.
        if (_state.value.gifs.isEmpty()) {
            _state.update {
                it.copy(message = "Import an image or video on the Media screen first — a rule " +
                    "needs something to play.")
            }
            return
        }
        val firstGif = _state.value.gifs.firstOrNull()
        val blank = Rule(
            id = RuleStore.newId(),
            name = "",
            trigger = Trigger.IncomingCall(),
            gifId = firstGif?.id.orEmpty(),
            // "While it lasts" is the right default for a call rule — it is what makes the
            // panel behave like a ringtone.
            duration = PlaybackDuration.WhileOngoing,
        )
        _state.update { it.copy(editing = blank, message = null) }
        previewSelected(blank)
    }

    fun editRule(rule: Rule) {
        _state.update { it.copy(editing = rule, message = null) }
        previewSelected(rule)
    }

    fun updateEditing(rule: Rule) {
        _state.update { it.copy(editing = rule) }
        previewSelected(rule)
    }

    /**
     * Closes the editor, discarding anything it was refusing to save.
     *
     * Clearing the message is the point as much as clearing `editing`. It is a one-shot event held
     * in persistent state, and nothing in the UI calls `dismissMessage`, so a refusal from a failed
     * Save outlived the editor and reappeared in the rules list after Cancel — telling the user off
     * for a rule they had just abandoned.
     */
    fun cancelEditing() {
        stopPreview()
        _state.update { it.copy(editing = null, message = null) }
    }

    /**
     * Animates whatever the rule currently points at, so you can see what you picked.
     *
     * Called from every editor change — including each keystroke in the name field — so it must
     * be a no-op unless the chosen item actually changed. Restarting the loop per keystroke would
     * make the preview stutter back to frame zero as you type.
     */
    private fun previewSelected(rule: Rule) {
        val gifId = rule.gifId.takeIf { it.isNotBlank() } ?: return stopPreview()
        if (previewJob?.isActive == true && previewGifId == gifId) return

        previewJob?.cancel()
        previewGifId = gifId
        _editorFrame.value = null

        previewJob = viewModelScope.launch {
            // The same chain the listener uses, so the preview is what the panel will do.
            val options = withContext(Dispatchers.IO) {
                rule.options ?: library.optionsFor(gifId) ?: gifSettings.options
            }
            val animation = withContext(Dispatchers.IO) { library.animation(gifId) }
            if (animation.isEmpty) return@launch

            val toneMap = options.toneMapFor(animation)
            // Same pacing the panel uses, at a preview's lower frame ceiling: fewer frames than
            // the hardware shows, over the same wall-clock time. Flooring each delay instead would
            // silently undo the speed setting for anything faster than the floor.
            val schedule =
                FrameSchedule.of(animation.delaysMs, options.speedPercent, MIN_PREVIEW_FRAME_MS)
            if (schedule.isEmpty) return@launch
            var step = 0
            while (isActive) {
                if (step >= schedule.size) step = 0
                _editorFrame.value = animation.frame(schedule.frames[step], toneMap)
                delay(schedule.holdsMs[step].toLong())
                step++
            }
        }
    }

    private fun stopPreview() {
        previewJob?.cancel()
        previewJob = null
        previewGifId = null
        _editorFrame.value = null
    }

    fun saveEditing() {
        val rule = _state.value.editing ?: return
        if (rule.gifId.isBlank()) {
            _state.update { it.copy(message = "Import something first, then pick it for this rule.") }
            return
        }
        // A keyword rule with neither text nor apps matches nothing; saying so beats saving a
        // rule that silently never fires.
        //
        // Asks the trigger rather than re-deriving it. The re-derivation is what broke: it tested
        // the legacy `text` field, which this editor never sets, so a rule with keywords and no
        // apps was refused with "Enter some text" the moment some text had been entered.
        // Both number fields start empty rather than pre-filled, so both can arrive unset. A zero
        // would otherwise be coerced up to one by millisFor and quietly become a length nobody
        // chose.
        val duration = rule.duration
        val unset = when (duration) {
            is PlaybackDuration.Seconds -> "seconds".takeIf { duration.value < 1 }
            is PlaybackDuration.Loops -> "loops".takeIf { duration.count < 1 }
            is PlaybackDuration.WhileOngoing -> null
        }
        if (unset != null) {
            _state.update { it.copy(message = "Enter how many $unset this should play for.") }
            return
        }
        val trigger = rule.trigger
        if (trigger is Trigger.Keyword && trigger.matchesNothing) {
            _state.update { it.copy(message = "Enter some text or pick at least one app.") }
            return
        }
        val named = if (rule.name.isBlank()) rule.copy(name = defaultName(rule)) else rule
        viewModelScope.launch {
            withContext(Dispatchers.IO) { store.upsert(named) }
            stopPreview()
            _state.update { it.copy(editing = null, message = null) }
            refresh()
        }
    }


    fun deleteRule(id: String) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { store.delete(id) }
            refresh()
        }
    }

    fun setRuleEnabled(id: String, enabled: Boolean) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { store.setEnabled(id, enabled) }
            refresh()
        }
    }

    /**
     * Plays a rule's GIF right now, ignoring the screen-off gate.
     *
     * Without this a rule can only be checked by arranging a real notification, which makes
     * tuning a GIF for the panel needlessly painful.
     */
    fun testRule(rule: Rule) {
        // Say why rather than letting the button flash and nothing happen.
        if (!settings.glyphEnabled) {
            _state.update {
                // Names the switch exactly as the row is labelled, and the screen it is on. The
                // previous wording quoted a label that did not exist ("Use the Glyph Matrix") and
                // sent the user to a tab that no longer does.
                it.copy(message = "Glyph output is off — turn \"Glyph Matrix\" back on in Setup.")
            }
            return
        }
        // Flip to "Stop" before decoding, not after: a large GIF takes long enough to decode
        // that the button would otherwise sit unresponsive after being tapped.
        _state.update { it.copy(testingRuleId = rule.id) }
        viewModelScope.launch {
            // Same chain the listener uses, so a test looks exactly like the real thing.
            val options = withContext(Dispatchers.IO) {
                rule.options ?: library.optionsFor(rule.gifId) ?: gifSettings.options
            }
            val animation = withContext(Dispatchers.IO) { library.animation(rule.gifId) }
            // The resolved speed, so a test looks exactly like the real thing will.
            val millis = testDurationMs(rule, animation.totalDurationMs(options.speedPercent))
            coordinator.playTest(animation, options, millis) {
                _state.update { s -> if (s.testingRuleId == rule.id) s.copy(testingRuleId = null) else s }
            }
        }
    }

    fun stopTest() {
        coordinator.stop()
        _state.update { it.copy(testingRuleId = null) }
    }

    /**
     * Tests run for the rule's own duration so the preview is representative — except
     * "while it lasts", which has no natural end without a real notification.
     */
    private fun testDurationMs(rule: Rule, loopMs: Int): Long = when (rule.duration) {
        // "While it lasts" has no natural end without a real notification, so a test gets a fixed
        // sample instead. Everything else shares the one definition the listener uses.
        is PlaybackDuration.WhileOngoing -> TEST_PLAY_MS
        else -> PlaybackDuration.millisFor(rule.duration, loopMs)
    }

    fun dismissMessage() = _state.update { it.copy(message = null) }


    private fun defaultName(rule: Rule): String = when (val t = rule.trigger) {
        // First name plus a count, like the keyword branch below: this is a row in a list, not a
        // description of the rule.
        is Trigger.IncomingCall -> when (t.callers.size) {
            0 -> "Incoming call"
            1 -> "Call from ${t.callers.single()}"
            else -> "Call from ${t.callers.first()} and ${t.callers.size - 1} more"
        }

        is Trigger.App -> AppCatalog.labelFor(getApplication(), t.packageName)

        // `keywords`, not the legacy `text`, for the same reason as the save guard above: `text` is
        // always blank on a rule from this editor, so every keyword rule fell through to
        // "Untitled rule". Named after the first keyword, with a count rather than the whole list —
        // this is a row in a list, not a description of the rule.
        is Trigger.Keyword -> when {
            t.keywords.size == 1 -> "Contains \"${t.keywords.single()}\""
            t.keywords.size > 1 ->
                "Contains \"${t.keywords.first()}\" and ${t.keywords.size - 1} more"
            t.packageNames.size == 1 ->
                AppCatalog.labelFor(getApplication(), t.packageNames.single())
            t.packageNames.isNotEmpty() -> "${t.packageNames.size} apps"
            else -> "Untitled rule"
        }

        is Trigger.Any -> "Everything else"
    }

    override fun onCleared() {
        stopPreview()
        coordinator.release()
        super.onCleared()
    }

    private companion object {
        private const val TEST_PLAY_MS = 5_000L

        /** ~15fps ceiling for the editor preview; a 25x25 thumbnail gains nothing above that. */
        private const val MIN_PREVIEW_FRAME_MS = 66
    }
}
