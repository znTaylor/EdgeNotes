package com.nullptr.evernotes.ui.note

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.nullptr.evernotes.data.MemoTags
import com.nullptr.evernotes.data.api.TagSummary

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun TagPickerSheet(
    initialTags: List<String>,
    allTags: List<TagSummary>,
    onConfirm: (List<String>) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var selected by remember(initialTags) { mutableStateOf(MemoTags.normalize(initialTags)) }
    var input by remember { mutableStateOf("") }

    fun addFromInput() {
        val parsed = MemoTags.parseInput(input)
        if (parsed.isNotEmpty()) {
            selected = MemoTags.normalize(selected + parsed)
        }
        input = ""
    }

    val filteredExisting = remember(allTags, input) {
        val q = input.trim().trimStart('#')
        if (q.isEmpty()) allTags else allTags.filter { it.name.contains(q, ignoreCase = true) }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 20.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 4.dp),
            ) {
                Text(
                    "编辑标签 (${selected.size}/${MemoTags.MAX_TAGS_PER_MEMO})",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = {
                    val pending = MemoTags.parseInput(input)
                    val finalTags = MemoTags.normalize(selected + pending)
                    onConfirm(finalTags)
                    onDismiss()
                }) {
                    Text("保存")
                }
            }

            if (selected.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                ) {
                    for (tag in selected) {
                        InputChip(
                            selected = true,
                            onClick = {
                                selected = selected.filterNot { MemoTags.hasExactTag(listOf(it), tag) }
                            },
                            label = { Text("#$tag") },
                            trailingIcon = {
                                Icon(
                                    Icons.Default.Close,
                                    contentDescription = "移除 $tag",
                                    modifier = Modifier.size(16.dp),
                                )
                            },
                        )
                    }
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
            ) {
                OutlinedTextField(
                    value = input,
                    onValueChange = { next ->
                        if (next.endsWith(",") || next.endsWith("，") || next.endsWith("\n")) {
                            input = next
                            addFromInput()
                        } else {
                            input = next
                        }
                    },
                    placeholder = { Text("输入新标签，或筛选已有标签") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { addFromInput() }),
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                IconButton(
                    enabled = input.trim().trimStart('#').isNotEmpty() && selected.size < MemoTags.MAX_TAGS_PER_MEMO,
                    onClick = { addFromInput() },
                ) {
                    Icon(Icons.Default.Add, contentDescription = "添加标签")
                }
            }

            HorizontalDivider()

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 120.dp, max = 340.dp),
            ) {
                items(filteredExisting, key = { it.name }) { tag ->
                    val checked = MemoTags.hasExactTag(selected, tag.name)
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                selected = if (checked) {
                                    selected.filterNot { MemoTags.hasExactTag(listOf(it), tag.name) }
                                } else {
                                    MemoTags.normalize(selected + tag.name)
                                }
                            }
                            .padding(horizontal = 16.dp, vertical = 4.dp),
                    ) {
                        Checkbox(
                            checked = checked,
                            onCheckedChange = { want ->
                                selected = if (!want) {
                                    selected.filterNot { MemoTags.hasExactTag(listOf(it), tag.name) }
                                } else {
                                    MemoTags.normalize(selected + tag.name)
                                }
                            },
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("#${tag.name}", modifier = Modifier.weight(1f))
                        Text(
                            tag.memoCount.toString(),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}
