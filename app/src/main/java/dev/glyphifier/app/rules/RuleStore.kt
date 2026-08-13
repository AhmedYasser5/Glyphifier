package dev.glyphifier.app.rules

import android.content.Context
import android.util.Log
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

/**
 * Persists rules as a JSON file in internal storage.
 *
 * A file rather than SharedPreferences because both the Activity and the notification listener
 * read this, and it keeps rule import/export a copy away.
 */
class RuleStore(context: Context) {

    private val file = File(context.filesDir, FILE_NAME)

    private val json = Json {
        prettyPrint = true
        // Tolerate rules written by a newer build rather than throwing the whole list away.
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    /**
     * Parsed rules, cached against the file's modification time.
     *
     * [load] runs for every notification that passes the gate, so re-reading and re-parsing JSON
     * each time is pure waste on a phone that notifies often. Keying on `lastModified` means an
     * edit from the UI — or a file swapped in over adb — is still picked up.
     */
    fun load(): List<Rule> {
        if (!file.exists()) {
            cached = null
            return emptyList()
        }
        val stamp = file.lastModified() to file.length()
        synchronized(this) {
            cached?.let { (cachedStamp, rules) -> if (cachedStamp == stamp) return rules }
        }

        val rules = try {
            json.decodeFromString<List<Rule>>(file.readText()).map(::migrate)
        } catch (e: Exception) {
            Log.e(TAG, "Rules file unreadable; starting empty", e)
            emptyList()
        }
        synchronized(this) { cached = stamp to rules }
        return rules
    }

    private var cached: Pair<Pair<Long, Long>, List<Rule>>? = null

    /**
     * Rewrites triggers dropped from the UI into their replacements.
     *
     * [Trigger.App] was merged into [Trigger.Keyword] with no text. The old type stays
     * deserializable rather than being deleted: an unknown `"type"` would throw and take the
     * *entire* rules list with it, so a user who had app rules would silently lose everything.
     */
    private fun migrate(rule: Rule): Rule = when (val trigger = rule.trigger) {
        is Trigger.App ->
            rule.copy(trigger = Trigger.Keyword(packageNames = listOf(trigger.packageName)))

        // Single-app and single-keyword rules both predate their list forms; fold the old fields
        // in so the rule keeps matching exactly what it always did. Written back as lists so the
        // legacy fields disappear from disk on the next save, while staying deserializable — a
        // removed field is dropped silently by ignoreUnknownKeys, which is how "one app" would
        // quietly widen to "every app".
        is Trigger.Keyword -> {
            val needsApps = trigger.packageName != null && trigger.packageNames.isEmpty()
            val needsTexts = trigger.text.isNotBlank() && trigger.texts.isEmpty()
            if (needsApps || needsTexts) {
                rule.copy(
                    trigger = trigger.copy(
                        packageNames = if (needsApps) {
                            listOf(trigger.packageName!!)
                        } else {
                            trigger.packageNames
                        },
                        texts = if (needsTexts) listOf(trigger.text.trim()) else trigger.texts,
                        packageName = null,
                        text = "",
                    )
                )
            } else {
                rule
            }
        }

        // Same fold, third time: a rule written when a call could name only one caller. Guarded on
        // "legacy set and the list still empty" so an already-migrated rule is returned unchanged
        // — returning a copy would touch the file's mtime and drop the load cache for nothing.
        is Trigger.IncomingCall -> {
            if (trigger.caller != null && trigger.names.isEmpty()) {
                rule.copy(
                    trigger = trigger.copy(
                        names = listOfNotNull(trigger.caller.trim().takeIf { it.isNotEmpty() }),
                        caller = null,
                    )
                )
            } else {
                rule
            }
        }

        else -> rule
    }

    fun save(rules: List<Rule>) {
        try {
            file.writeText(json.encodeToString(rules))
            // Drop the cache rather than seeding it: the file's stamp after writing is what
            // matters, and reading it back is cheaper than getting this subtly wrong.
            synchronized(this) { cached = null }
        } catch (e: Exception) {
            Log.e(TAG, "Could not save rules", e)
        }
    }

    fun upsert(rule: Rule) {
        val rules = load().toMutableList()
        val index = rules.indexOfFirst { it.id == rule.id }
        if (index >= 0) rules[index] = rule else rules += rule
        save(rules)
    }

    fun delete(id: String) = save(load().filterNot { it.id == id })

    fun setEnabled(id: String, enabled: Boolean) =
        save(load().map { if (it.id == id) it.copy(enabled = enabled) else it })

    companion object {
        private const val TAG = "Glyphifier"
        private const val FILE_NAME = "rules.json"

        fun newId(): String = UUID.randomUUID().toString()
    }
}
