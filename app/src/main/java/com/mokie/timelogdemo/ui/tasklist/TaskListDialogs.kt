package com.mokie.timelogdemo.ui.tasklist

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mokie.timelogdemo.data.TaskListView
import com.mokie.timelogdemo.tracking.TrackingSession.TrackRef
import com.mokie.timelogdemo.ui.components.TabularNumFeature
import com.mokie.timelogdemo.ui.components.TrackDot
import com.mokie.timelogdemo.ui.theme.trackColor

/**
 * Every list: open one to look at or edit it, and create, rename, copy or delete.
 * Opening a list does not put it in use; that is done from the list itself.
 */
@Composable
internal fun ListManagerDialog(
    lists: List<TaskListView>,
    viewingId: Long?,
    onDismiss: () -> Unit,
    onOpen: (TaskListView) -> Unit,
    onCreate: () -> Unit,
    onRename: (TaskListView) -> Unit,
    onDuplicate: (TaskListView) -> Unit,
    onDelete: (TaskListView) -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text("完成") } },
        title = { Text("我的清单") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 440.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                lists.forEach { list ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { onOpen(list) }
                            .padding(start = 8.dp, top = 6.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(
                                    if (list.isActive) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.outline
                                )
                        )
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = list.name,
                                style = MaterialTheme.typography.bodyLarge.copy(
                                    fontWeight = if (list.id == viewingId) FontWeight.SemiBold else FontWeight.Normal
                                ),
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "${list.slots.size} 项" + if (list.isActive) " · 正在用" else "",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        RowIcon(Icons.Outlined.Edit, "重命名", onClick = { onRename(list) })
                        RowIcon(Icons.Outlined.ContentCopy, "复制", onClick = { onDuplicate(list) })
                        RowIcon(
                            Icons.Outlined.DeleteOutline,
                            "删除",
                            onClick = { onDelete(list) },
                            tint = MaterialTheme.colorScheme.error
                        )
                    }
                }

                Spacer(Modifier.height(8.dp))
                Text(
                    text = "+ 新建清单",
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(onClick = onCreate)
                        .padding(horizontal = 8.dp, vertical = 8.dp)
                )
                if (lists.size > 1) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = "点一个清单可以查看和编辑，不会打断正在用的那个。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 8.dp)
                    )
                }
            }
        }
    )
}

/** Name a new list or rename an existing one. */
@Composable
internal fun NameDialog(
    title: String,
    initial: String,
    onDismiss: () -> Unit,
    onSubmit: (String) -> Unit
) {
    var name by remember { mutableStateOf(initial) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }

    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(
                onClick = { onSubmit(name.trim()) },
                enabled = name.trim().isNotEmpty()
            ) { Text("保存") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
        title = { Text(title) },
        text = {
            BasicTextField(
                value = name,
                onValueChange = { name = it },
                singleLine = true,
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                textStyle = LocalTextStyle.current.copy(
                    color = MaterialTheme.colorScheme.onSurface,
                    fontSize = MaterialTheme.typography.bodyLarge.fontSize
                ),
                decorationBox = { inner ->
                    Box(modifier = Modifier.fillMaxWidth()) {
                        if (name.isEmpty()) {
                            Text(
                                text = "清单名称，比如「工作日」",
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        inner()
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(focus)
            )
        }
    )
}

private const val MAX_WEIGHT = 12

/**
 * Set how many slots each task gets per cycle. Confirming rebuilds the list with those
 * counts spread evenly, so the weight of a task is simply how often it comes round.
 */
@Composable
internal fun WeightsDialog(
    tracks: List<Pair<TrackRef, Int>>,
    /** The list is in use, so rebuilding it starts its cycle over. */
    restartsCycle: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (List<Pair<Long, Int>>) -> Unit
) {
    var weights by remember {
        mutableStateOf(tracks.associate { (track, count) -> track.id to count.coerceIn(1, MAX_WEIGHT) })
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(
                onClick = { onConfirm(tracks.map { (track, _) -> track.id to (weights[track.id] ?: 1) }) }
            ) { Text("排列") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
        title = { Text("按权重均分排列") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 440.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                Text(
                    text = "权重是每一轮里出现的次数，系统会把同一件事均匀错开。" +
                        if (restartsCycle) "重新排列后本轮从头开始。" else "",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(12.dp))
                tracks.forEach { (track, _) ->
                    val weight = weights[track.id] ?: 1
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TrackDot(color = trackColor(track.id))
                        Spacer(Modifier.width(12.dp))
                        Text(
                            text = track.name,
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        RowIcon(
                            Icons.Outlined.Remove,
                            "减少",
                            enabled = weight > 1,
                            onClick = { weights = weights + (track.id to weight - 1) }
                        )
                        Text(
                            text = "$weight",
                            style = MaterialTheme.typography.titleMedium.copy(
                                fontFeatureSettings = TabularNumFeature
                            ),
                            color = MaterialTheme.colorScheme.onSurface,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.width(28.dp)
                        )
                        RowIcon(
                            Icons.Outlined.Add,
                            "增加",
                            enabled = weight < MAX_WEIGHT,
                            onClick = { weights = weights + (track.id to weight + 1) }
                        )
                    }
                }
            }
        }
    )
}
