package dev.glyphifier.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import dev.glyphifier.app.rules.AppInfo
import dev.glyphifier.app.ui.design.DotRule
import dev.glyphifier.app.ui.design.QuietButton
import dev.glyphifier.app.ui.design.GlyphTextField
import dev.glyphifier.app.ui.design.SelectTag
import dev.glyphifier.app.ui.design.StatusDot

/**
 * Multi-select app list.
 *
 * Shared by the rule editor and the default-glyph exclusions, which is why the two labels are
 * parameters: "Any app" is right when picking what a rule covers and actively wrong when picking
 * what to skip.
 *
 * Selected apps are pinned to the top and the rest are searchable — with several hundred
 * launchable apps, a plain scrolling list makes it impossible to see what you have already
 * picked once you have scrolled past it.
 *
 * The two halves are drawn as different things on purpose. What you have picked is a wrapped run of
 * tags, because that is a set you read at a glance and it stays one or two lines. What you have not
 * is a scrolling list of full-width rows, because that is hundreds of items you scan down. Both
 * were tag rows before, and the picked ones disappeared into the unpicked ones.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AppPicker(
    apps: List<AppInfo>,
    selected: List<String>,
    emptyLabel: String = "Any app",
    searchLabel: String = "Search apps",
    // Last so callers keep the trailing-lambda form.
    onChange: (List<String>) -> Unit,
) {
    var query by rememberSaveable(searchLabel) { mutableStateOf("") }

    val chosen = apps.filter { it.packageName in selected }
    val rest = apps.filter { it.packageName !in selected }
        .filter { query.isBlank() || it.label.contains(query, ignoreCase = true) }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                if (selected.isEmpty()) emptyLabel.uppercase() else "${selected.size} SELECTED",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            DotRule(Modifier.weight(1f))
            if (selected.isNotEmpty()) {
                QuietButton("Clear", onClick = { onChange(emptyList()) })
            }
        }

        if (chosen.isNotEmpty()) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                chosen.forEach { app ->
                    SelectTag(
                        label = app.label,
                        selected = true,
                        onClick = { onChange(selected - app.packageName) },
                    )
                }
            }
        }

        GlyphTextField(
            value = query,
            onValueChange = { query = it },
            label = searchLabel,
        )

        // Bounded height is what makes this legal inside the scrolling screens that host it: a lazy
        // list with an infinite maximum cannot measure. It is also what keeps the picker from
        // swallowing the screen when a rule has three hundred apps to choose from.
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 220.dp)
                .clip(MaterialTheme.shapes.small)
                .border(1.dp, MaterialTheme.colorScheme.outline, MaterialTheme.shapes.small)
                .background(MaterialTheme.colorScheme.background),
        ) {
            items(rest, key = { it.packageName }) { app ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable { onChange(selected + app.packageName) }
                        .padding(horizontal = 12.dp, vertical = 11.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    StatusDot(lit = false)
                    Text(
                        app.label,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}
