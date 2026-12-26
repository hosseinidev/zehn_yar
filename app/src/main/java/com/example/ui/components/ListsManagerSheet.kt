package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.core.data.db.CustomTaskListEntity
import com.example.core.data.db.TaskCategoryEntity
import com.example.core.time.JalaliCalendar
import com.example.ui.theme.ClayCard
import com.example.ui.theme.ClayPrimaryButton
import com.example.ui.theme.ClaySheetContainerColor

val ZehnYarPaletteColors = listOf(
    0xFF2563EBL, // Blue
    0xFF0D9488L, // Teal
    0xFF8B5CF6L, // Violet
    0xFFEC4899L, // Pink
    0xFFF59E0BL, // Amber
    0xFFEF4444L, // Red
    0xFF10B981L, // Emerald
    0xFF06B6D4L  // Cyan
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ListsAndCategoriesManagerSheet(
    customLists: List<CustomTaskListEntity>,
    categories: List<TaskCategoryEntity>,
    onCreateList: (title: String, subtitle: String, colorHex: Long) -> Unit,
    onUpdateList: (CustomTaskListEntity) -> Unit,
    onMoveListOrder: (listId: Long, delta: Int) -> Unit,
    onDeleteList: (CustomTaskListEntity) -> Unit,
    onCreateCategory: (name: String, colorHex: Long) -> Unit,
    onUpdateCategory: (TaskCategoryEntity, newName: String, newColorHex: Long) -> Unit,
    onMoveCategoryOrder: (categoryId: Long, delta: Int) -> Unit,
    onDeleteCategory: (TaskCategoryEntity) -> Unit,
    onDismiss: () -> Unit,
    usePersianDigits: Boolean = true
) {
    var modeTab by remember { mutableIntStateOf(0) } // 0 = Lists, 1 = Categories

    var editingList by remember { mutableStateOf<CustomTaskListEntity?>(null) }
    var listTitleInput by remember { mutableStateOf("") }
    var listSubInput by remember { mutableStateOf("") }
    var listColorHex by remember { mutableLongStateOf(ZehnYarPaletteColors.first()) }
    var listValidationError by remember { mutableStateOf<String?>(null) }

    var editingCategory by remember { mutableStateOf<TaskCategoryEntity?>(null) }
    var catNameInput by remember { mutableStateOf("") }
    var catColorHex by remember { mutableLongStateOf(ZehnYarPaletteColors[1]) }
    var categoryValidationError by remember { mutableStateOf<String?>(null) }

    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scrollState = rememberScrollState()

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = ClaySheetContainerColor(),
        contentColor = MaterialTheme.colorScheme.onSurface,
        contentWindowInsets = { WindowInsets(0) }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
        ) {
            // Sticky Header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "مدیریت فهرست‌ها و دسته‌بندی‌ها",
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Rounded.Close, contentDescription = "بستن", tint = MaterialTheme.colorScheme.onSurface)
                }
            }
            Spacer(Modifier.height(4.dp))

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .verticalScroll(scrollState)
                    .padding(horizontal = 20.dp, vertical = 12.dp)
                    .testTag("lists_manager_scroll_container"),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                    val listCountStr = if (usePersianDigits) {
                        JalaliCalendar.toPersianDigits(customLists.size.toString())
                    } else {
                        customLists.size.toString()
                    }
                    val catCountStr = if (usePersianDigits) {
                        JalaliCalendar.toPersianDigits(categories.size.toString())
                    } else {
                        categories.size.toString()
                    }
                    SegmentedButton(
                        selected = modeTab == 0,
                        onClick = {
                            modeTab = 0
                            categoryValidationError = null
                        },
                        shape = SegmentedButtonDefaults.itemShape(0, 2),
                        modifier = Modifier.testTag("manager_tab_lists")
                    ) { Text("فهرست‌ها ($listCountStr)") }
                    SegmentedButton(
                        selected = modeTab == 1,
                        onClick = {
                            modeTab = 1
                            listValidationError = null
                        },
                        shape = SegmentedButtonDefaults.itemShape(1, 2),
                        modifier = Modifier.testTag("manager_tab_categories")
                    ) { Text("دسته‌بندی‌ها ($catCountStr)") }
                }

                if (modeTab == 0) {
                    OutlinedTextField(
                        value = listTitleInput,
                        onValueChange = {
                            listTitleInput = it
                            listValidationError = null
                        },
                        label = { Text(if (editingList == null) "نام فهرست جدید" else "ویرایش نام فهرست") },
                        isError = listValidationError != null,
                        supportingText = listValidationError?.let { err -> { Text(err) } },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("new_list_title_input")
                    )
                    OutlinedTextField(
                        value = listSubInput,
                        onValueChange = { listSubInput = it },
                        label = { Text("توضیح کوتاه (اختیاری)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    ColorSwatchPicker(selectedHex = listColorHex, onSelect = { listColorHex = it })

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ClayPrimaryButton(
                            onClick = {
                                val target = editingList
                                val cleanTitle = listTitleInput.trim()
                                if (cleanTitle.isBlank()) {
                                    listValidationError = "نام فهرست نمی‌تواند خالی باشد."
                                    return@ClayPrimaryButton
                                }
                                val isDup = customLists.any {
                                    it.id != target?.id && it.title.equals(cleanTitle, ignoreCase = true)
                                }
                                if (isDup) {
                                    listValidationError = "فهرستی با نام «$cleanTitle» از قبل وجود دارد."
                                    return@ClayPrimaryButton
                                }
                                listValidationError = null
                                if (target == null) {
                                    onCreateList(cleanTitle, listSubInput.trim(), listColorHex)
                                } else {
                                    onUpdateList(
                                        target.copy(
                                            title = cleanTitle,
                                            subtitle = listSubInput.trim(),
                                            colorHex = listColorHex
                                        )
                                    )
                                    editingList = null
                                }
                                listTitleInput = ""
                                listSubInput = ""
                            },
                            enabled = listTitleInput.isNotBlank(),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("save_custom_list_button")
                        ) {
                            Text(if (editingList == null) "ساخت فهرست" else "ذخیره تغییرات")
                        }
                        if (editingList != null) {
                            TextButton(onClick = {
                                editingList = null
                                listTitleInput = ""
                                listSubInput = ""
                                listValidationError = null
                            }) { Text("انصراف") }
                        }
                    }

                    Spacer(Modifier.height(4.dp))
                    customLists.forEachIndexed { idx, item ->
                        ClayCard(shape = RoundedCornerShape(18.dp)) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(14.dp)
                                        .clip(CircleShape)
                                        .background(Color(item.colorHex))
                                )
                                Spacer(Modifier.width(10.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        item.title,
                                        style = MaterialTheme.typography.titleSmall,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    if (item.subtitle.isNotBlank()) {
                                        Text(item.subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                                IconButton(
                                    onClick = { onMoveListOrder(item.id, -1) },
                                    enabled = idx > 0
                                ) { Icon(Icons.Rounded.ArrowUpward, contentDescription = "بالا") }
                                IconButton(
                                    onClick = { onMoveListOrder(item.id, 1) },
                                    enabled = idx < customLists.lastIndex
                                ) { Icon(Icons.Rounded.ArrowDownward, contentDescription = "پایین") }
                                IconButton(onClick = {
                                    editingList = item
                                    listTitleInput = item.title
                                    listSubInput = item.subtitle
                                    listColorHex = item.colorHex
                                    listValidationError = null
                                }) { Icon(Icons.Rounded.Edit, contentDescription = "ویرایش فهرست") }
                                if (!item.isDefault) {
                                    IconButton(onClick = { onDeleteList(item) }) {
                                        Icon(
                                            Icons.Rounded.DeleteOutline,
                                            contentDescription = "حذف فهرست",
                                            tint = MaterialTheme.colorScheme.error
                                        )
                                    }
                                }
                            }
                        }
                    }
                } else {
                    OutlinedTextField(
                        value = catNameInput,
                        onValueChange = {
                            catNameInput = it
                            categoryValidationError = null
                        },
                        label = { Text(if (editingCategory == null) "نام دسته‌بندی جدید" else "ویرایش دسته‌بندی") },
                        isError = categoryValidationError != null,
                        supportingText = categoryValidationError?.let { err -> { Text(err) } },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("new_category_name_input")
                    )
                    ColorSwatchPicker(selectedHex = catColorHex, onSelect = { catColorHex = it })

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ClayPrimaryButton(
                            onClick = {
                                val target = editingCategory
                                val cleanCat = catNameInput.trim()
                                if (cleanCat.isBlank()) {
                                    categoryValidationError = "نام دسته‌بندی نمی‌تواند خالی باشد."
                                    return@ClayPrimaryButton
                                }
                                val isDuplicate = categories.any {
                                    it.id != target?.id && it.name.equals(cleanCat, ignoreCase = true)
                                }
                                if (isDuplicate) {
                                    categoryValidationError = "دسته‌بندی «$cleanCat» از قبل وجود دارد."
                                    return@ClayPrimaryButton
                                }
                                categoryValidationError = null
                                if (target == null) {
                                    onCreateCategory(cleanCat, catColorHex)
                                } else {
                                    onUpdateCategory(target, cleanCat, catColorHex)
                                    editingCategory = null
                                }
                                catNameInput = ""
                            },
                            enabled = catNameInput.isNotBlank(),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("save_category_button")
                        ) {
                            Text(if (editingCategory == null) "افزودن دسته‌بندی" else "ذخیره تغییرات")
                        }
                        if (editingCategory != null) {
                            TextButton(onClick = {
                                editingCategory = null
                                catNameInput = ""
                                categoryValidationError = null
                            }) { Text("انصراف") }
                        }
                    }

                    Spacer(Modifier.height(4.dp))
                    categories.forEachIndexed { idx, cat ->
                        ClayCard(shape = RoundedCornerShape(18.dp)) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(14.dp)
                                        .clip(CircleShape)
                                        .background(Color(cat.colorHex))
                                )
                                Spacer(Modifier.width(10.dp))
                                Text(
                                    cat.name,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.weight(1f)
                                )
                                IconButton(
                                    onClick = { onMoveCategoryOrder(cat.id, -1) },
                                    enabled = idx > 0
                                ) { Icon(Icons.Rounded.ArrowUpward, contentDescription = "بالا") }
                                IconButton(
                                    onClick = { onMoveCategoryOrder(cat.id, 1) },
                                    enabled = idx < categories.lastIndex
                                ) { Icon(Icons.Rounded.ArrowDownward, contentDescription = "پایین") }
                                IconButton(onClick = {
                                    editingCategory = cat
                                    catNameInput = cat.name
                                    catColorHex = cat.colorHex
                                }) { Icon(Icons.Rounded.Edit, contentDescription = "ویرایش دسته‌بندی") }
                                if (cat.name != "عمومی") {
                                    IconButton(onClick = { onDeleteCategory(cat) }) {
                                        Icon(
                                            Icons.Rounded.DeleteOutline,
                                            contentDescription = "حذف دسته‌بندی",
                                            tint = MaterialTheme.colorScheme.error
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ColorSwatchPicker(
    selectedHex: Long,
    onSelect: (Long) -> Unit
) {
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        ZehnYarPaletteColors.forEach { hex ->
            val selected = selectedHex == hex
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(Color(hex))
                    .then(
                        if (selected) Modifier.border(3.dp, MaterialTheme.colorScheme.onSurface, CircleShape) else Modifier
                    )
                    .clickable { onSelect(hex) },
                contentAlignment = Alignment.Center
            ) {
                if (selected) {
                    Icon(Icons.Rounded.Check, contentDescription = "رنگ انتخاب‌شده", tint = Color.White, modifier = Modifier.size(18.dp))
                }
            }
        }
    }
}
