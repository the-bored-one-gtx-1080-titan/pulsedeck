package com.pulsedeck.shared

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

data class SharedAudioItem(
    val id: String,
    val title: String,
    val artist: String,
    val category: String,
    val offlineCached: Boolean
)

val DEFAULT_CATEGORIES = listOf("All", "Phonk", "Lo-Fi", "Workout", "Electronic", "Acoustic", "Viral")

@Composable
fun PulseDeckSharedApp(platformLabel: String) {
    var offlineOnly by remember { mutableStateOf(false) }
    var amoledDark by remember { mutableStateOf(true) }
    var selectedCategory by remember { mutableStateOf("All") }
    var searchQuery by remember { mutableStateOf("") }
    val sampleCatalog = remember {
        listOf(
            SharedAudioItem("1", "Neon Drift Loop", "@pulsedeck", "Phonk", true),
            SharedAudioItem("2", "Midnight Espresso", "@lofi_craft", "Lo-Fi", true),
            SharedAudioItem("3", "Sprint Interval 140", "@tempo_lab", "Workout", false)
        )
    }

    val colorScheme = if (amoledDark) {
        darkColorScheme(
            primary = Color(0xFFF4F4F8),
            onPrimary = Color(0xFF000000),
            background = Color(0xFF000000),
            onBackground = Color(0xFFEBEBF0),
            surface = Color(0xFF000000),
            onSurface = Color(0xFFEBEBF0),
            surfaceVariant = Color(0xFF0D0D0F),
            onSurfaceVariant = Color(0xFF9A9AA3),
            outline = Color(0xFF242429)
        )
    } else {
        lightColorScheme(
            primary = Color(0xFF0B0B0F),
            onPrimary = Color(0xFFFFFFFF),
            background = Color(0xFFFFFFFF),
            onBackground = Color(0xFF0B0B0F),
            surface = Color(0xFFFFFFFF),
            onSurface = Color(0xFF0B0B0F),
            surfaceVariant = Color(0xFFF7F7F9),
            onSurfaceVariant = Color(0xFF5C5E66),
            outline = Color(0xFFE2E4EA)
        )
    }

    MaterialTheme(colorScheme = colorScheme) {
        Surface(modifier = Modifier.fillMaxSize()) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text("PulseDeck ($platformLabel)", style = MaterialTheme.typography.headlineSmall)
                        Text(
                            "Synced Search & Categorized Playlists",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        FilterChip(
                            selected = amoledDark,
                            onClick = { amoledDark = !amoledDark },
                            label = { Text(if (amoledDark) "AMOLED" else "White") }
                        )
                        Text("Offline")
                        Switch(checked = offlineOnly, onCheckedChange = { offlineOnly = it })
                    }
                }

                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = { Text("Filter synced library or search history…") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(DEFAULT_CATEGORIES) { cat ->
                        FilterChip(
                            selected = selectedCategory == cat,
                            onClick = { selectedCategory = cat },
                            label = { Text(cat) }
                        )
                    }
                }

                val filtered = sampleCatalog.filter {
                    (selectedCategory == "All" || it.category == selectedCategory) &&
                        (!offlineOnly || it.offlineCached) &&
                        (searchQuery.isBlank() || it.title.contains(searchQuery, ignoreCase = true))
                }

                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(filtered, key = { it.id }) { item ->
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(14.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column {
                                    Text(item.title, style = MaterialTheme.typography.titleMedium)
                                    Spacer(Modifier.height(2.dp))
                                    Text(
                                        "${item.artist} • ${item.category}",
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Text(if (item.offlineCached) "OFFLINE" else "SYNCED")
                            }
                        }
                    }
                }
            }
        }
    }
}
