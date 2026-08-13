package dev.glyphifier.app

import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.glyphifier.app.glyph.PanelConflict
import dev.glyphifier.app.ui.Destination
import dev.glyphifier.app.ui.MainActions
import dev.glyphifier.app.ui.MainScaffold
import dev.glyphifier.app.ui.MainViewModel
import dev.glyphifier.app.ui.RulesActions
import dev.glyphifier.app.ui.RulesViewModel
import dev.glyphifier.app.ui.design.GlyphifierTheme

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Both bars pinned to the dark treatment rather than following the system. The app is
        // dark-only by design, so letting the system pick would put dark icons on a black bar
        // whenever the phone is in light mode — invisible, and only on some people's phones.
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        setContent {
            GlyphifierTheme {
                val vm: MainViewModel = viewModel()
                val rulesVm: RulesViewModel = viewModel()
                val state by vm.state.collectAsStateWithLifecycle()
                val previewFrame by vm.previewFrame.collectAsStateWithLifecycle()
                val rulesState by rulesVm.state.collectAsStateWithLifecycle()
                val editorFrame by rulesVm.editorFrame.collectAsStateWithLifecycle()

                // Notification access is granted in system settings, so re-check on return.
                //
                // Driven by the lifecycle observer rather than by hooks assigned from here into
                // onResume/onPause: on a cold start the first onResume runs before this composable
                // body ever does, so those hooks were still null and the whole block was skipped.
                // The app then never bound the Glyph service — it showed "not connected" and
                // logged a closeAppMatrix failure on the way out — until you backgrounded the app
                // and came back. Registering here fires on the first resume regardless of ordering.
                LifecycleResumeEffect(vm, rulesVm) {
                    vm.refreshNotificationAccess()
                    vm.refreshConflicts()
                    rulesVm.refresh()
                    vm.setForeground(true)
                    onPauseOrDispose { vm.setForeground(false) }
                }

                val pickGif = rememberLauncherForActivityResult(
                    ActivityResultContracts.PickVisualMedia()
                ) { uri -> uri?.let(vm::importGif) }

                // Saveable, unlike the tab index it replaces: a rotation used to drop you back on
                // Setup from wherever you were.
                var destination by rememberSaveable { mutableStateOf(Destination.MEDIA) }

                // The preview animation runs only where a preview is actually on screen.
                val wantsPreview = destination.showsPreview
                LaunchedEffect(wantsPreview) { vm.setPreviewVisible(wantsPreview) }
                DisposableEffect(Unit) { onDispose { vm.setPreviewVisible(false) } }

                MainScaffold(
                    destination = destination,
                    onDestinationChange = { destination = it },
                    state = state,
                    previewFrame = { previewFrame },
                    actions = MainActions(
                        onPickGif = {
                            pickGif.launch(
                                PickVisualMediaRequest(
                                    ActivityResultContracts.PickVisualMedia.ImageAndVideo
                                )
                            )
                        },
                        onSelectGif = vm::selectGif,
                        onDeleteGif = vm::deleteGif,
                        onSetToyGif = vm::setToyGif,
                        onTogglePlayback = vm::togglePlayback,
                        onItemOptionsChange = vm::setItemOptions,
                        onDefaultOptionsChange = vm::setDefaultOptions,
                        onResetItemOptions = vm::resetItemOptions,
                        onGlyphEnabledChange = vm::setGlyphEnabled,
                        onRulesEnabledChange = vm::setRulesEnabled,
                        onDefaultGlyphScopeChange = vm::setDefaultGlyphScope,
                        onDefaultGlyphSourceChange = vm::setDefaultGlyphSource,
                        onDefaultGlyphsRandomChange = vm::setDefaultGlyphsRandom,
                        onScreenOffOnlyChange = vm::setScreenOffOnly,
                        onPauseInBatterySaverChange = vm::setPauseInBatterySaver,
                        onGrantNotificationAccess = ::openNotificationAccessSettings,
                        onOpenPanelSetting = ::openPanelSetting,
                        onRequestBatteryExemption = ::requestBatteryExemption,
                    ),
                    rulesState = rulesState,
                    editorFrame = { editorFrame },
                    ruleActions = RulesActions(
                        onAdd = rulesVm::startNewRule,
                        onEdit = rulesVm::editRule,
                        onDelete = rulesVm::deleteRule,
                        onToggle = rulesVm::setRuleEnabled,
                        onTest = rulesVm::testRule,
                        onStopTest = rulesVm::stopTest,
                        onEditorChange = rulesVm::updateEditing,
                        onEditorSave = rulesVm::saveEditing,
                        onEditorDismiss = rulesVm::cancelEditing,
                    ),
                )
            }
        }
    }

    private fun openNotificationAccessSettings() {
        startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
    }

    /**
     * Opens the system screen that owns [conflict], so the fix is a tap rather than a treasure hunt.
     *
     * Naming the path in prose was not enough: the notification path in particular is four levels
     * deep, and the copy that described it had been wrong for months without anyone being able to
     * tell — it pointed at the ringtone screen, where nothing you change affects notifications.
     * An intent cannot drift the way a written path can.
     *
     * **Both sound conflicts land on Glyph Interface**, and the copy carries the remaining steps.
     * That is not laziness — it is the only door that opens. Read out of `NothingSettings.apk`'s
     * manifest, with every claim checked on a real Phone (3):
     * - `GlyphsSettingsActivity` (`ACTION_GLYPHS_SETTINGS`) is exported with **no permission**. This
     *   is the one that works.
     * - `GmNotificationSettingsActivity` hosts `GlyphMLNotificationFragment` — the Glyph *Matrix*
     *   notification screen, the one actually carrying "Default sound engine", and exactly where we
     *   want to send people. It is `exported=true` but guarded by
     *   `com.nothing.settings.permission.EXPORT_TO_FRAGMENT` at `protectionLevel=0x12`
     *   (`signature|privileged`), which no third-party app can ever hold. Launching it threw
     *   `SecurityException` and crashed the app in the user's hand. **Do not try it again.**
     * - `GlyphsContactRingtonesSettingsActivity`, the Ringtones screen, is `exported=false`. (Its
     *   filter also reads `ACTION_CONTACT_RINGTONES_LEST`, a typo in Nothing's own manifest —
     *   academic while it is unexported, but it explains why guessing the action gets you nowhere.)
     *
     * Note `cmd package resolve-activity` reports all three as resolvable: it answers "who handles
     * this intent", not "may *you* start it". Resolution is not permission, and the difference here
     * was a crash.
     */
    private fun openPanelSetting(conflict: PanelConflict) {
        if (conflict == PanelConflict.RIVAL_APP) {
            openNotificationAccessSettings()
            return
        }
        // Not a Nothing phone, or an OS that moved this: the generic sound screen exists everywhere.
        if (!start(ACTION_GLYPH_SETTINGS)) start(Settings.ACTION_SOUND_SETTINGS)
    }

    /**
     * Starts [action], reporting whether it actually opened.
     *
     * Catches broadly, and that is the point. `ActivityNotFoundException` is the one everybody
     * remembers, but a `SecurityException` from a permission-guarded OEM activity is thrown from
     * the same call and crashed this app once already. A button that opens the wrong screen is a
     * papercut; a button that kills the app is not.
     */
    private fun start(action: String): Boolean = try {
        startActivity(Intent(action))
        true
    } catch (e: Exception) {
        Log.w("Glyphifier", "could not open $action", e)
        false
    }

    /**
     * Asks for battery-optimisation exemption, falling back to the settings list.
     *
     * The direct dialog is one tap, but it is refused outright on some builds and OEM skins, where
     * `startActivity` throws rather than showing anything. The fallback opens the list the user can
     * pick the app from, which always exists — landing somewhere useful beats crashing on a
     * housekeeping prompt.
     */
    private fun requestBatteryExemption() {
        val direct = Intent(
            Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
            Uri.parse("package:$packageName"),
        )
        try {
            startActivity(direct)
        } catch (e: ActivityNotFoundException) {
            startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        }
    }

    private fun start(intent: Intent): Boolean = try {
        startActivity(intent)
        true
    } catch (e: Exception) {
        Log.w("Glyphifier", "could not open ${intent.data}", e)
        false
    }

    private companion object {
        /**
         * Glyph Interface, the top of the tree — and the only Glyph screen a normal app may open.
         *
         * The deeper ones are either unexported or permission-guarded; see [openPanelSetting].
         */
        private const val ACTION_GLYPH_SETTINGS = "android.settings.ACTION_GLYPHS_SETTINGS"
    }
}
