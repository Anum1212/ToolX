package com.toolx.app.tools.general

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.toolx.app.ui.common.Note
import com.toolx.app.ui.common.TextInput
import java.util.Locale

/** A time zone with the country it's in; [codes] are its short names (PK, PAK). */
internal data class ZonePlace(val id: String, val city: String, val country: String, val codes: Set<String>) {
    val label get() = if (country.isEmpty()) city else "$city, $country"
}

private val nicknames = mapOf("uk" to "gb", "uae" to "ae", "america" to "us", "england" to "gb", "scotland" to "gb", "wales" to "gb")

/** Every typed word must start a word of the city or country, or be its short name. Best matches first. */
internal fun searchZones(query: String, places: List<ZonePlace>): List<ZonePlace> {
    val q = query.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }
    if (q.isEmpty()) return places
    return places.filter { p ->
        val words = p.label.lowercase().split(Regex("[^\\p{L}\\p{N}]+"))
        q.all { w -> words.any { it.startsWith(w) } || (nicknames[w] ?: w) in p.codes }
    }
}

internal fun zonePlace(id: String): ZonePlace {
    // "001" means no country (UTC).
    val region = runCatching { android.icu.util.TimeZone.getRegion(id) }.getOrNull()?.takeIf { it.length == 2 }
    val locale = region?.let { Locale("", it) }
    val codes = setOfNotNull(region?.lowercase(), locale?.let { runCatching { it.isO3Country.lowercase() }.getOrNull() })
    return ZonePlace(id, id.substringAfterLast('/').replace('_', ' '), locale?.displayCountry.orEmpty(), codes)
}

/** A field that opens a searchable list of cities and countries. */
@Composable
internal fun ZoneField(label: String, value: String, places: List<ZonePlace>, onPick: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxWidth()) {
        OutlinedTextField(value, {}, readOnly = true, singleLine = true, label = { Text(label) }, trailingIcon = { Icon(Icons.Rounded.Search, null) }, modifier = Modifier.fillMaxWidth())
        // Covers the field so a tap anywhere opens the list (as DateField does).
        Box(Modifier.matchParentSize().clickable(role = Role.Button) { open = true }.semantics { contentDescription = "$label: $value" })
    }
    if (open) {
        var query by remember { mutableStateOf("") }
        val found = remember(query, places) { searchZones(query, places) }
        AlertDialog(
            onDismissRequest = { open = false },
            confirmButton = { TextButton(onClick = { open = false }) { Text("Cancel") } },
            title = { Text(label) },
            text = {
                Column {
                    TextInput(query, { query = it }, "Country or city")
                    if (found.isEmpty()) Note("Nothing found. Try the country, or a big city nearby.")
                    LazyColumn(Modifier.padding(top = 8.dp).height(320.dp)) {
                        items(found, key = { it.id }) { p ->
                            Text(p.label, Modifier.fillMaxWidth().clickable { onPick(p.id); open = false }.padding(vertical = 12.dp), style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                }
            },
        )
    }
}
