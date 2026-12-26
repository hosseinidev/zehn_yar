package com.example.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AddTask
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.data.db.NoteEntity
import com.example.core.time.JalaliCalendar
import com.example.ui.MainUiState
import com.example.ui.components.CalmEmptyState
import com.example.ui.theme.ClayCard
import com.example.ui.theme.ClayCoral
import com.example.ui.theme.ClayCoralDark
import com.example.ui.theme.ClayDotBadge
import com.example.ui.theme.ClayInsetWell
import com.example.ui.theme.ClayMint
import com.example.ui.theme.ClayMintContainer
import com.example.ui.theme.ClayMintDark
import com.example.ui.theme.ClayMintDarkContainer
import com.example.ui.theme.ClayMintText
import com.example.ui.theme.ClayPeach
import com.example.ui.theme.ClayPeachContainer
import com.example.ui.theme.ClayPeachDark
import com.example.ui.theme.ClayPeachDarkContainer
import com.example.ui.theme.ClayPeachText
import com.example.ui.theme.ClayPill
import com.example.ui.theme.ClayPrimaryButton
import com.example.ui.theme.ClayTonalButton
import com.example.ui.theme.ClayViolet
import com.example.ui.theme.ClayVioletDark
import com.example.ui.theme.ClayVioletDarkHero
import com.example.ui.theme.isClayDarkTheme

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun NotesScreen(
    uiState: MainUiState,
    onOpenAddNote: () -> Unit,
    onEditNote: (NoteEntity) -> Unit = {},
    onConvertToTask: (NoteEntity) -> Unit,
    onSummarizeWithAi: (NoteEntity) -> Unit,
    onDeleteNote: (Long) -> Unit,
    modifier: Modifier = Modifier,
    onDismissAiError: () -> Unit = {}
) {
    val isDark = isClayDarkTheme()
    val activeViolet = if (isDark) ClayVioletDarkHero else ClayViolet
    var searchQuery by remember { mutableStateOf("") }
    var selectedCategory by remember { mutableStateOf("همه") }

    val categories = remember(uiState.notes) {
        listOf("همه") + uiState.notes.map { it.category }.distinct().filter { it.isNotBlank() }
    }

    val filtered = remember(uiState.notes, searchQuery, selectedCategory) {
        val normQuery = com.example.core.ai.PersianTextNormalizer.normalizeForSearch(searchQuery)
        uiState.notes.filter { n ->
            val matchCat = selectedCategory == "همه" || n.category == selectedCategory
            val matchQ = normQuery.isBlank() ||
                com.example.core.ai.PersianTextNormalizer.normalizeForSearch(n.title).contains(normQuery) ||
                com.example.core.ai.PersianTextNormalizer.normalizeForSearch(n.content).contains(normQuery) ||
                com.example.core.ai.PersianTextNormalizer.normalizeForSearch(n.category).contains(normQuery)
            matchCat && matchQ
        }
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .imePadding()
            .testTag("notes_lazy_column"),
        contentPadding = PaddingValues(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item(key = "notes_header") {
            FlowRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 860.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Column(modifier = Modifier.widthIn(min = 180.dp)) {
                    Text(
                        "یادداشت‌ها و ایده‌های لحظه‌ای",
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onBackground,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "افکار پراکنده را سریع ثبت کن تا از دست نروند.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                ClayPrimaryButton(
                    onClick = onOpenAddNote,
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                    modifier = Modifier.testTag("add_note_button")
                ) {
                    Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("ثبت سریع")
                }
            }
        }

        uiState.aiErrorMessage?.takeIf { it.isNotBlank() }?.let { errMsg ->
            item(key = "notes_ai_error") {
                ClayInsetWell(
                    shape = RoundedCornerShape(18.dp),
                    containerColor = MaterialTheme.colorScheme.errorContainer,
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 860.dp)
                        .testTag("notes_ai_error_banner")
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 14.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = errMsg,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(onClick = onDismissAiError) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "بستن خطا",
                                tint = MaterialTheme.colorScheme.onErrorContainer
                            )
                        }
                    }
                }
            }
        }

        item(key = "notes_search") {
            ClayCard(
                shape = RoundedCornerShape(24.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 860.dp)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    ClayInsetWell(
                        shape = RoundedCornerShape(18.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                Icons.Rounded.Search,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp)
                            )
                            Box(modifier = Modifier.weight(1f)) {
                                if (searchQuery.isEmpty()) {
                                    Text(
                                        "جست‌وجوی یادداشت یا ایده...",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                BasicTextField(
                                    value = searchQuery,
                                    onValueChange = { searchQuery = it },
                                    singleLine = true,
                                    textStyle = MaterialTheme.typography.bodyMedium.copy(
                                        color = MaterialTheme.colorScheme.onSurface
                                    ),
                                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        }
                    }
                    if (categories.size > 1) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            categories.forEach { cat ->
                                ClayPill(
                                    selected = selectedCategory == cat,
                                    color = activeViolet,
                                    minHeight = 38.dp,
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                    onClick = { selectedCategory = cat }
                                ) {
                                    Text(cat, style = MaterialTheme.typography.labelMedium)
                                }
                            }
                        }
                    }
                }
            }
        }

        if (filtered.isEmpty()) {
            item {
                CalmEmptyState(
                    title = "هنوز یادداشتی ثبت نشده",
                    subtitle = "هر ایده یا فکری که به سرت زد، اینجا بنویس یا به دستیار بگو «یادداشت کن...».",
                    actionLabel = "ثبت اولین یادداشت",
                    onAction = onOpenAddNote
                )
            }
        } else {
            items(
                items = filtered,
                key = { "note_${it.id}" },
                contentType = { "note" }
            ) { note ->
                NoteCard(
                    note = note,
                    timeZoneId = uiState.prefs.timeZoneId,
                    usePersianDigits = uiState.prefs.usePersianDigits,
                    onEdit = { onEditNote(note) },
                    onConvertToTask = { onConvertToTask(note) },
                    onSummarizeWithAi = { onSummarizeWithAi(note) },
                    onDelete = { onDeleteNote(note.id) }
                )
            }
        }

        item { Spacer(Modifier.height(84.dp)) }
    }
}

@Composable
private fun NoteCard(
    note: NoteEntity,
    timeZoneId: String,
    usePersianDigits: Boolean,
    onEdit: () -> Unit,
    onConvertToTask: () -> Unit,
    onSummarizeWithAi: () -> Unit,
    onDelete: () -> Unit
) {
    val isDark = isClayDarkTheme()
    val accentDot = when (note.category) {
        "ایده" -> if (isDark) ClayVioletDark else ClayViolet
        "خرید" -> if (isDark) ClayPeachDark else ClayPeach
        "شخصی" -> if (isDark) ClayCoralDark else ClayCoral
        else -> if (isDark) ClayMintDark else ClayMint
    }
    ClayCard(
        accentColor = accentDot,
        shape = RoundedCornerShape(24.dp),
        modifier = Modifier
            .fillMaxWidth()
            .widthIn(max = 860.dp)
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                    ClayDotBadge(color = accentDot, size = 14.dp)
                    Spacer(Modifier.width(8.dp))
                    Surface(
                        color = if (isDark) ClayPeachDarkContainer else ClayPeachContainer,
                        shape = RoundedCornerShape(50)
                    ) {
                        Text(
                            text = note.category,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (isDark) ClayPeachDark else ClayPeachText,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = note.title,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Row {
                    IconButton(
                        onClick = onEdit,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("edit_note_${note.id}")
                    ) {
                        Icon(Icons.Rounded.Edit, contentDescription = "ویرایش یادداشت", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
                    }
                    IconButton(
                        onClick = onDelete,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("delete_note_${note.id}")
                    ) {
                        Icon(Icons.Rounded.DeleteOutline, contentDescription = "حذف یادداشت", tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(20.dp))
                    }
                }
            }

            Text(
                text = note.content,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface
            )

            if (note.summary.isNotBlank()) {
                Surface(
                    color = if (isDark) ClayMintDarkContainer else ClayMintContainer,
                    contentColor = if (isDark) ClayMintDark else ClayMintText,
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Text(
                        text = "خلاصه هوشمند: ${note.summary}",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            }

            Text(
                text = JalaliCalendar.formatRelativeDateTimeFa(note.updatedAtUtc, timeZoneId = timeZoneId, usePersianDigits = usePersianDigits),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ClayTonalButton(
                    onClick = onConvertToTask,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Rounded.AddTask, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(
                        "تبدیل به کار",
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center
                    )
                }
                ClayTonalButton(
                    onClick = onSummarizeWithAi,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Rounded.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(
                        "خلاصه AI",
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center
                    )
                }
            }
        }
    }
}
