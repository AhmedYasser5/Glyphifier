package dev.glyphifier.app.ui

import android.app.Application
import android.net.Uri
import android.os.PowerManager
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.glyphifier.app.gif.AutoLevels
import dev.glyphifier.app.gif.Brightness
import dev.glyphifier.app.gif.BrightnessMode
import dev.glyphifier.app.gif.FrameSchedule
import dev.glyphifier.app.gif.GifEntry
import dev.glyphifier.app.gif.GifLibrary
import dev.glyphifier.app.gif.GifSettings
import dev.glyphifier.app.gif.GlyphAnimation
import dev.glyphifier.app.gif.GlyphVariations
import dev.glyphifier.app.gif.MatrixRenderOptions
import dev.glyphifier.app.gif.PlaybackSpeed
import dev.glyphifier.app.gif.ToneMap
import dev.glyphifier.app.glyph.GlyphDevice
import dev.glyphifier.app.glyph.AmbientLight
import dev.glyphifier.app.glyph.AppMatrixController
import dev.glyphifier.app.glyph.GlyphConnection
import dev.glyphifier.app.glyph.PanelConflict
import dev.glyphifier.app.glyph.PanelConflictReader
import dev.glyphifier.app.rules.AppCatalog
import dev.glyphifier.app.rules.AppInfo
import dev.glyphifier.app.rules.DefaultGlyphScope
import dev.glyphifier.app.rules.GlyphifierSettings
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class MainUiState(
    /**
     * Which Nothing phone this is. Replaced an `isPhone3` boolean, which could only say "yes" or
     * "no" about one model and so had nothing to say about a phone that has a *different* matrix,
     * or Glyph strips and no matrix at all.
     */
    val device: GlyphDevice.Kind = GlyphDevice.Kind.UNSUPPORTED,
    val isConnected: Boolean = false,
    /** Whether the user has granted notification access; without it rules never fire. */
    val notificationAccess: Boolean = false,
    /**
     * Whether the app is exempt from battery optimisation.
     *
     * Not required for the listener to be *bound* — the system does that, and holds the process at
     * bound-foreground-service priority. It matters for the timing: a restricted app can be
     * deferred or frozen while idle, and a glyph that plays a minute after the notification is
     * worse than none.
     */
    val batteryUnrestricted: Boolean = true,
    /**
     * Things on the phone that will take the panel away from us. Empty is the healthy state, and
     * the card is hidden entirely when it is.
     */
    val conflicts: List<PanelConflict> = emptyList(),
    /** Names of the other Glyph apps holding notification access, for [PanelConflict.RIVAL_APP]. */
    val rivalGlyphApps: List<String> = emptyList(),
    /** Whether the app may drive the panel at all — wider than [rulesEnabled]. */
    val glyphEnabled: Boolean = true,
    val rulesEnabled: Boolean = true,
    /** When anything without a rule gets a generated glyph of its own. */
    val defaultGlyphScope: DefaultGlyphScope = DefaultGlyphScope(),
    /** Imported media whose per-app variations replace the synthetic patterns, or null. */
    val defaultGlyphSourceId: String? = null,
    /** When on, generated glyphs are drawn fresh each time instead of one per app. */
    val defaultGlyphsRandom: Boolean = false,
    /** Installed launchable apps, for the exclusion picker. Loaded off the main thread. */
    val apps: List<AppInfo> = emptyList(),
    val screenOffOnly: Boolean = true,
    val pauseInBatterySaver: Boolean = true,
    val gifs: List<GifEntry> = emptyList(),
    val selectedGifId: String? = null,
    val toyGifId: String? = null,
    val isPlayingOnMatrix: Boolean = false,
    val isImporting: Boolean = false,
    val frameCount: Int = 0,
    /** Loop length of the selected GIF with its own speed applied. */
    val durationMs: Int = 0,
    /**
     * The options the Rendering controls are currently editing — the selected GIF's own look when
     * [hasCustomOptions], otherwise the shared defaults.
     */
    val options: MatrixRenderOptions = MatrixRenderOptions(),
    /**
     * The shared defaults, edited on Setup and inherited by anything without its own settings.
     *
     * Held separately from [options] because the two are now edited on different screens and can
     * differ: Media always edits the selected item, Setup always edits these. When an item has no
     * settings of its own the two happen to be equal, and editing the defaults moves both.
     */
    val defaultOptions: MatrixRenderOptions = MatrixRenderOptions(),
    /** Whether the selected GIF has its own look rather than following the shared defaults. */
    val hasCustomOptions: Boolean = false,
    /** Output multiplier the tone map settled on, as a percentage — 100 is untouched. */
    val effectiveGainPercent: Int = 100,
    /** Latest ambient reading in lux, or null when there is no sensor or none arrived. */
    val ambientLux: Float? = null,
    val message: String? = null,
)

class MainViewModel(app: Application) : AndroidViewModel(app) {

    private val library = GifLibrary(app)
    private val gifSettings = GifSettings(app)
    private val settings = GlyphifierSettings(app)
    private val controller = AppMatrixController(app, viewModelScope)
    private val conflictReader = PanelConflictReader(app)

    private var animation: GlyphAnimation = GlyphAnimation.EMPTY

    /** The preview's own tone map — a [ToneMap] caches per frame, so it must not be shared. */
    private var toneMap: ToneMap = MatrixRenderOptions().toneMapFor(GlyphAnimation.EMPTY)

    /** Latest ambient dimming factor, so the preview matches what a playback would render. */
    private var ambientScale: Float = 1f

    private val _state = MutableStateFlow(
        MainUiState(
            device = GlyphDevice.kind,
            options = gifSettings.options,
            defaultOptions = gifSettings.options,
            glyphEnabled = settings.glyphEnabled,
            rulesEnabled = settings.rulesEnabled,
            defaultGlyphScope = settings.defaultGlyphScope,
            defaultGlyphSourceId = settings.defaultGlyphSourceId,
            defaultGlyphsRandom = settings.defaultGlyphsRandom,
            screenOffOnly = settings.screenOffOnly,
            pauseInBatterySaver = settings.pauseInBatterySaver,
            toyGifId = gifSettings.toyGifId,
        )
    )
    val state: StateFlow<MainUiState> = _state.asStateFlow()

    /**
     * The animating frame, deliberately kept out of [MainUiState].
     *
     * Emitting it inside the screen's state object recomposed every card, slider and list row
     * on every GIF frame — over 20% CPU with the preview on screen. Its own flow means only the
     * preview reacts.
     */
    private val _previewFrame = MutableStateFlow<IntArray?>(null)
    val previewFrame: StateFlow<IntArray?> = _previewFrame.asStateFlow()

    private var previewJob: Job? = null

    /** Debounced write of the selected GIF's own options; see [persistOptions]. */
    private var persistJob: Job? = null

    /** The write [persistJob] has not committed yet, so it can be flushed early. */
    private var pending: Pair<String, MatrixRenderOptions?>? = null

    init {
        _state.update { it.copy(options = gifSettings.options, defaultOptions = gifSettings.options) }
        // GlyphConnection is a process-wide object that starts out enabled, so a process created
        // fresh with the switch turned off would happily bind until something said otherwise.
        GlyphConnection.setEnabled(settings.glyphEnabled)
        refreshLibrary()
        refreshNotificationAccess()
        // Off the main thread: PackageManager queries every launchable app, which is slow enough
        // to be visible on a cold start. Same shape as RulesViewModel.
        viewModelScope.launch {
            val apps = withContext(Dispatchers.IO) { AppCatalog.launchableApps(getApplication()) }
            _state.update { it.copy(apps = apps) }
        }
        refreshConflicts()
    }

    private var foreground = false

    /**
     * Holds the Glyph binding only while the screen is actually in front of the user.
     *
     * The Setup tab shows live connection status and offers manual playback, so it needs the
     * binding — but keeping it for the ViewModel's whole lifetime meant a backgrounded app went
     * on holding Nothing's system service bound indefinitely.
     */
    fun setForeground(value: Boolean) {
        if (value == foreground) return
        foreground = value
        if (value) {
            controller.connect {
                _state.update { it.copy(isConnected = controller.isConnected) }
            }
            // The room may have changed since you last had the app open.
            refreshAmbient()
        } else {
            flushPendingOptions()
            controller.release()
            _state.update { it.copy(isConnected = false, isPlayingOnMatrix = false) }
        }
    }

    /**
     * Starts and stops the preview animation.
     *
     * Driven by the UI so it only runs while the Setup tab is actually on screen — it used to
     * run for the ViewModel's whole lifetime, animating for nobody.
     */
    fun setPreviewVisible(visible: Boolean) {
        if (!visible) {
            previewJob?.cancel()
            previewJob = null
            return
        }
        if (previewJob?.isActive == true) return
        previewJob = viewModelScope.launch {
            // Rebuilt whenever the speed changes, so dragging the slider retimes the preview
            // without restarting the loop — which would visibly jump it back to frame 0.
            var schedule: FrameSchedule? = null
            var scheduledFor = GlyphAnimation.EMPTY
            var scheduledSpeed = 0
            var step = 0

            while (isActive) {
                val current = animation
                if (current.isEmpty) {
                    delay(200)
                    continue
                }
                val speed = _state.value.options.speedPercent
                if (schedule == null || current !== scheduledFor || speed != scheduledSpeed) {
                    // Same pacing the panel uses, at a preview's lower frame ceiling: fewer frames
                    // than the hardware shows, over the same wall-clock time.
                    schedule = FrameSchedule.of(current.delaysMs, speed, MIN_PREVIEW_FRAME_MS)
                    scheduledFor = current
                    scheduledSpeed = speed
                    if (step >= schedule.size) step = 0
                }
                if (schedule.isEmpty) {
                    delay(200)
                    continue
                }
                if (step >= schedule.size) step = 0
                _previewFrame.value = current.frame(schedule.frames[step], toneMap)
                delay(schedule.holdsMs[step].toLong())
                step++
            }
        }
    }

    /** Re-checked on resume, since access is granted in system settings outside the app. */
    fun refreshNotificationAccess() {
        val app = getApplication<Application>()
        val granted = NotificationManagerCompat.getEnabledListenerPackages(app)
            .contains(app.packageName)
        _state.update { it.copy(notificationAccess = granted) }
        refreshBatteryExemption()
    }

    /**
     * Re-read on resume, because the user grants it in a system dialog we do not own and there is
     * no callback when they come back.
     */
    private fun refreshBatteryExemption() {
        val app = getApplication<Application>()
        val power = app.getSystemService(PowerManager::class.java)
        val exempt = power?.isIgnoringBatteryOptimizations(app.packageName) ?: true
        _state.update { it.copy(batteryUnrestricted = exempt) }
    }

    /**
     * Re-checked on resume for the same reason as notification access: every one of these lives in
     * system Settings, so the user fixes them by leaving the app and coming back.
     */
    fun refreshConflicts() {
        val rivals = conflictReader.rivalGlyphListeners()
            .map { AppCatalog.labelFor(getApplication(), it) }
        _state.update { it.copy(conflicts = conflictReader.detect(), rivalGlyphApps = rivals) }
    }

    private fun refreshLibrary() {
        viewModelScope.launch {
            val gifs = withContext(Dispatchers.IO) { library.list() }
            val selected = _state.value.selectedGifId?.takeIf { id -> gifs.any { it.id == id } }
                ?: gifs.firstOrNull()?.id
            _state.update { it.copy(gifs = gifs, selectedGifId = selected) }
            reload()
        }
    }

    fun importGif(uri: Uri) {
        _state.update { it.copy(isImporting = true, message = null) }
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) { library.import(uri) }
            result
                .onSuccess { entry ->
                    _state.update { it.copy(isImporting = false, selectedGifId = entry.id) }
                    refreshLibrary()
                }
                .onFailure { error ->
                    _state.update {
                        it.copy(isImporting = false, message = error.message ?: "Import failed.")
                    }
                }
        }
    }

    fun deleteGif(id: String) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { library.delete(id) }
            if (gifSettings.toyGifId == id) {
                gifSettings.toyGifId = null
                _state.update { it.copy(toyGifId = null) }
            }
            // Otherwise the Setup tab keeps naming a source that no longer exists, and the
            // listener falls back to the bundled sample without saying why.
            if (settings.defaultGlyphSourceId == id) setDefaultGlyphSource(null)
            refreshLibrary()
        }
    }

    fun selectGif(id: String) {
        _state.update { it.copy(selectedGifId = id) }
        reload()
    }

    fun setToyGif(id: String?) {
        gifSettings.toyGifId = id
        _state.update { it.copy(toyGifId = id) }
    }

    /**
     * Turns Glyph output on or off everywhere: rules, the Test button, manual playback, the toy.
     *
     * The persisted setting is written first, because it is what the notification listener and the
     * toy actually consult — the in-process teardown that follows only makes the change immediate
     * for anything already bound.
     */
    fun setGlyphEnabled(enabled: Boolean) {
        settings.glyphEnabled = enabled
        // Stop this screen's own playback, and *before* the teardown below. The manual preview
        // runs an unbounded loop in GlyphPlayer, which is a sibling coroutine rather than a child
        // of anything cancelled here — setting isPlayingOnMatrix false only relabels the button.
        // Order matters: setEnabled drops the binding and nulls the manager, after which
        // closeAppMatrix has nothing to call and the last frame stays lit on the panel.
        if (!enabled) controller.stop()
        GlyphConnection.setEnabled(enabled)
        _state.update {
            it.copy(
                glyphEnabled = enabled,
                isConnected = enabled && controller.isConnected,
                isPlayingOnMatrix = false,
            )
        }
        // Re-bind straight away if the screen is still in front of the user, so the status line
        // does not sit on "not connected" until they navigate away and back.
        if (enabled && foreground) {
            controller.connect {
                _state.update { it.copy(isConnected = controller.isConnected) }
            }
        }
    }

    fun setDefaultGlyphScope(scope: DefaultGlyphScope) {
        settings.defaultGlyphScope = scope
        _state.update { it.copy(defaultGlyphScope = scope) }
    }

    /**
     * Picks the media whose variations replace the synthetic patterns, or clears it.
     *
     * Drops the variant cache: the same key against a new source must not return the animation
     * built from the old one, and the cache is keyed by source id *and* key so a stale entry
     * would otherwise sit there until the process died.
     */
    fun setDefaultGlyphSource(id: String?) {
        settings.defaultGlyphSourceId = id
        GlyphVariations.clearCache()
        _state.update { it.copy(defaultGlyphSourceId = id) }
    }

    fun setDefaultGlyphsRandom(enabled: Boolean) {
        settings.defaultGlyphsRandom = enabled
        _state.update { it.copy(defaultGlyphsRandom = enabled) }
    }

    fun setRulesEnabled(enabled: Boolean) {
        settings.rulesEnabled = enabled
        _state.update { it.copy(rulesEnabled = enabled) }
    }

    fun setScreenOffOnly(enabled: Boolean) {
        settings.screenOffOnly = enabled
        _state.update { it.copy(screenOffOnly = enabled) }
    }

    fun setPauseInBatterySaver(enabled: Boolean) {
        settings.pauseInBatterySaver = enabled
        _state.update { it.copy(pauseInBatterySaver = enabled) }
    }

    /** Loads baked frames. Cheap — the GIF was decoded once, at import. */
    private fun reload() {
        viewModelScope.launch {
            val id = _state.value.selectedGifId
            val decoded = withContext(Dispatchers.IO) { library.animation(id) }
            // Whatever the newly selected GIF is rendered with becomes what the controls edit.
            val own = withContext(Dispatchers.IO) { library.optionsFor(id) }
            val effective = own ?: gifSettings.options
            animation = decoded
            // Auto-levels measures the animation, so the tone map is rebuilt per GIF, not once.
            toneMap = effective.toneMapFor(decoded, ambientScale)
            _state.update {
                it.copy(
                    frameCount = decoded.frameCount,
                    durationMs = decoded.totalDurationMs(effective.speedPercent),
                    options = effective,
                    hasCustomOptions = own != null,
                    defaultOptions = gifSettings.options,
                    effectiveGainPercent = gainPercent(),
                )
            }
            if (controller.isPlaying) {
                controller.play(decoded, effective, ambientScale = ambientScale)
            }
        }
    }

    /**
     * Edits the selected item's own look. One entry point rather than a setter per control.
     *
     * Eight granular setters became two bulk ones when the controls split across two screens: with
     * an item scope and a defaults scope, per-control setters would have meant sixteen. The screen
     * already holds the options it is showing, so handing back a whole `copy(...)` costs it nothing
     * and keeps the scope in the function name where it cannot be got wrong.
     */
    fun setItemOptions(value: MatrixRenderOptions) {
        val clamped = value.copy(speedPercent = PlaybackSpeed.clamp(value.speedPercent))
        val wasAuto = _state.value.options.brightnessMode == BrightnessMode.AUTO
        applyItemOptions(clamped)
        // Selecting Auto with no reading yet would show the content term alone and then jump.
        if (!wasAuto && clamped.brightnessMode == BrightnessMode.AUTO) refreshAmbient()
    }

    /**
     * Edits the shared defaults.
     *
     * Anything without settings of its own renders with these, including whatever is selected right
     * now — so when the selection is inheriting, the preview has to move with them. Not doing that
     * made the Setup controls look inert: they were working, the picture just never changed.
     */
    fun setDefaultOptions(value: MatrixRenderOptions) {
        val clamped = value.copy(speedPercent = PlaybackSpeed.clamp(value.speedPercent))
        val wasAuto = _state.value.defaultOptions.brightnessMode == BrightnessMode.AUTO
        gifSettings.options = clamped
        _state.update { it.copy(defaultOptions = clamped) }

        if (!_state.value.hasCustomOptions) {
            applyToPreview(clamped)
        }
        if (!wasAuto && clamped.brightnessMode == BrightnessMode.AUTO) refreshAmbient()
    }

    /**
     * Drops the selected item's own settings so it follows the defaults again.
     *
     * This is what the "Per-item settings" switch used to do when turned off. The switch went
     * because Media is now unambiguously the per-item screen — but the way *back* still has to
     * exist, or the first slider you touch forks an item from the defaults for good.
     */
    fun resetItemOptions() {
        val id = _state.value.selectedGifId ?: return
        val defaults = gifSettings.options
        _state.update { it.copy(hasCustomOptions = false) }
        applyToPreview(defaults)
        persistOptions(id, null, immediate = true)
    }

    /**
     * Takes an ambient reading so the preview shows what the panel would actually do.
     *
     * Only while the Setup screen is in front of you, and only in [BrightnessMode.AUTO] — the
     * notification path takes its own reading at the moment it fires.
     */
    private fun refreshAmbient() {
        if (_state.value.options.brightnessMode != BrightnessMode.AUTO) return
        viewModelScope.launch {
            val lux = AmbientLight.read(getApplication())
            ambientScale = Brightness.ambientScale(lux)
            toneMap = _state.value.options.toneMapFor(animation, ambientScale)
            _state.update { it.copy(ambientLux = lux, effectiveGainPercent = gainPercent()) }
        }
    }

    /** The current tone map's output multiplier, as a percentage for display. */
    private fun gainPercent(): Int = (toneMap.gain * 100f).roundToInt()

    /**
     * Writes the item's options through, giving it its own copy the first time it is touched.
     *
     * Media edits the item and only the item, so the first slider move forks it from the defaults
     * rather than quietly rewriting them for everything else — which is what the old shared path
     * did whenever the per-item switch happened to be off. [resetItemOptions] is the way back.
     *
     * With nothing selected there is no item to fork, and the defaults are the only thing these
     * controls could be editing, so they are what gets written.
     */
    private fun applyItemOptions(updated: MatrixRenderOptions) {
        val id = _state.value.selectedGifId
        applyToPreview(updated)

        // Persisted so the listener and the Toy render the same way this preview does.
        if (id != null) {
            _state.update { it.copy(hasCustomOptions = true) }
            persistOptions(id, updated, immediate = false)
        } else {
            gifSettings.options = updated
            _state.update { it.copy(defaultOptions = updated) }
        }
    }

    /**
     * Retones the preview and whatever is playing, without re-decoding.
     *
     * Render options are a lookup table, not a re-decode. This used to call `reload()`, which
     * decoded the entire GIF again on every slider tick — a 157-frame decode per frame of drag.
     */
    private fun applyToPreview(updated: MatrixRenderOptions) {
        toneMap = updated.toneMapFor(animation, ambientScale)
        _state.update {
            it.copy(
                options = updated,
                effectiveGainPercent = gainPercent(),
                // Speed lives in the options now, so the loop length can change from here.
                durationMs = animation.totalDurationMs(updated.speedPercent),
            )
        }
        if (controller.isPlaying) {
            controller.play(animation, updated, ambientScale = ambientScale)
        }
    }

    /**
     * Writes a GIF's own options to `index.json`, debounced.
     *
     * The global path is a SharedPreferences `apply()`, which is cheap enough to do on every
     * slider tick. This one rewrites the whole index, so dragging a slider would otherwise mean
     * hundreds of full JSON serialisations. State and the preview update immediately regardless —
     * only the write waits.
     */
    private fun persistOptions(id: String, options: MatrixRenderOptions?, immediate: Boolean) {
        persistJob?.cancel()
        pending = id to options
        persistJob = viewModelScope.launch {
            if (!immediate) delay(PERSIST_DEBOUNCE_MS)
            withContext(Dispatchers.IO) { library.setOptions(id, options) }
            pending = null
            _state.update { it.copy(gifs = withContext(Dispatchers.IO) { library.list() }) }
        }
    }

    /**
     * Commits a debounced write early.
     *
     * Called when the screen goes away, because otherwise letting go of a slider and immediately
     * backgrounding the app inside the debounce window would silently discard the change.
     */
    private fun flushPendingOptions() {
        val (id, options) = pending ?: return
        persistJob?.cancel()
        pending = null
        library.setOptions(id, options)
    }

    fun togglePlayback() {
        if (controller.isPlaying) controller.stop()
        else controller.play(
            animation,
            _state.value.options,
            ambientScale = ambientScale,
        )
        _state.update { it.copy(isPlayingOnMatrix = controller.isPlaying) }
    }

    fun dismissMessage() = _state.update { it.copy(message = null) }

    override fun onCleared() {
        previewJob?.cancel()
        // Also flushes any debounced options write — viewModelScope is cancelled from here on,
        // so a pending job would never run.
        setForeground(false)
        flushPendingOptions()
        super.onCleared()
    }

    private companion object {
        /**
         * ~15fps ceiling for the on-screen preview — a floor on the delay, so it only bites for
         * GIFs that declare very short frames. Most GIFs are already slower than this.
         */
        private const val MIN_PREVIEW_FRAME_MS = 66

        /** Quiet period before a GIF's own options are written; long enough to cover a drag. */
        private const val PERSIST_DEBOUNCE_MS = 400L
    }
}
