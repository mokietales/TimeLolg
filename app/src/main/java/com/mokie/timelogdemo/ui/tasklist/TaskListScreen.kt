package com.mokie.timelogdemo.ui.tasklist

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Casino
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mokie.timelogdemo.data.TaskCycle
import com.mokie.timelogdemo.data.TaskEntryState
import com.mokie.timelogdemo.data.TaskListChange
import com.mokie.timelogdemo.data.TaskListView
import com.mokie.timelogdemo.data.TaskSlotView
import com.mokie.timelogdemo.data.TimeLogRepository
import com.mokie.timelogdemo.tracking.TrackingSession
import com.mokie.timelogdemo.tracking.TrackingSession.TrackRef
import com.mokie.timelogdemo.ui.components.EmptyState
import com.mokie.timelogdemo.ui.components.InsetGroup
import com.mokie.timelogdemo.ui.components.ListRow
import com.mokie.timelogdemo.ui.components.PageTitle
import com.mokie.timelogdemo.ui.components.RowDivider
import com.mokie.timelogdemo.ui.components.SectionHeader
import com.mokie.timelogdemo.ui.components.TabularNumFeature
import com.mokie.timelogdemo.ui.components.TrackDot
import com.mokie.timelogdemo.ui.components.TrackPickerDialog
import com.mokie.timelogdemo.ui.theme.trackColor
import kotlinx.coroutines.launch

/**
 * The 清单 tab: a playlist of themes that answers "what do I do next".
 *
 * The list on screen and the list in use are separate things. The one in use runs a
 * cycle — what is next, what is done, what went idle — and can be started, skipped
 * and drawn from at random. Any other list can be opened and edited without
 * disturbing it, and only takes over when the user puts it in use.
 *
 * Starting a task only starts the timer. The cycle moves when the session is saved,
 * which the repository picks up for records made anywhere in the app.
 */
@Composable
fun TaskListScreen(
    repository: TimeLogRepository,
    session: TrackingSession,
    onStartTrack: (TrackRef) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val lists by repository.taskLists.collectAsState(initial = null)
    val allTracks by repository.tracks.collectAsState(initial = emptyList())

    var viewingId by rememberSaveable { mutableStateOf<Long?>(null) }
    var editing by rememberSaveable { mutableStateOf(false) }
    var managerVisible by remember { mutableStateOf(false) }
    var naming by remember { mutableStateOf<NameTarget?>(null) }
    var deleting by remember { mutableStateOf<TaskListView?>(null) }
    var pickerVisible by remember { mutableStateOf(false) }
    var weightsVisible by remember { mutableStateOf(false) }
    var confirmReset by remember { mutableStateOf(false) }
    var confirmDeactivate by remember { mutableStateOf(false) }
    var idleNotice by remember { mutableStateOf(emptyList<String>()) }
    var drawnEntryId by remember { mutableStateOf<Long?>(null) }

    val loaded = lists
    if (loaded == null) {
        Spacer(Modifier.fillMaxSize())
        return
    }
    val inUse = loaded.firstOrNull { it.isActive }
    // On screen: the list opened from the manager, falling back to the one in use.
    val list = loaded.firstOrNull { it.id == viewingId } ?: inUse ?: loaded.firstOrNull()

    fun announce(change: TaskListChange) {
        if (change.newlyIdle.isNotEmpty()) idleNotice = change.newlyIdle
        change.startedRound?.let {
            Toast.makeText(context, "这一轮走完了，开始第 $it 轮", Toast.LENGTH_SHORT).show()
        }
    }

    // What can still be drawn at random this cycle: slots not yet reached or marked.
    val running = list?.takeIf { it.isActive }
    val drawable = running?.slots.orEmpty().filter { it.state == TaskEntryState.Pending && !it.idle }
    val next = running?.next
    val drawn = drawable.firstOrNull { it.entryId == drawnEntryId && it.entryId != next?.entryId }
    val shown = drawn ?: next
    val drawPool = drawable.filter { it.entryId != shown?.entryId }

    LazyColumn(modifier = Modifier.fillMaxSize()) {
        item(key = "title") {
            PageTitle(
                eyebrow = when {
                    list == null -> "清单"
                    list.isActive -> "清单 · 第 ${list.round} 轮"
                    else -> "清单 · 未启用"
                },
                title = list?.name ?: "清单"
            )
        }

        if (list == null) {
            item(key = "no-list") {
                Column {
                    EmptyState(
                        title = "还没有清单",
                        subtitle = "把要做的事排成一个清单，做完一件再看下一件。"
                    )
                    PillButton(
                        label = "新建清单",
                        icon = Icons.Outlined.Add,
                        primary = true,
                        onClick = { naming = NameTarget.Create },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 24.dp)
                    )
                }
            }
            return@LazyColumn
        }

        item(key = "actions") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                HeaderAction(label = "全部清单", onClick = { managerVisible = true })
                HeaderAction(
                    label = if (editing) "完成" else "编辑",
                    highlighted = editing,
                    onClick = { editing = !editing }
                )
                if (list.isActive && !editing) {
                    if (list.slots.isNotEmpty()) {
                        HeaderAction(label = "重置本轮", onClick = { confirmReset = true })
                    }
                    HeaderAction(label = "停用", onClick = { confirmDeactivate = true })
                }
            }
        }

        // Activate card shows even when the list is empty, so "启用" is never hidden
        // behind "先加任务". The next-card / all-idle states need at least one slot.
        if (!editing && !list.isActive) {
            item(key = "not-in-use") {
                NotInUseCard(
                    replaces = inUse?.name,
                    onActivate = {
                        drawnEntryId = null
                        scope.launch { repository.activateTaskList(list.id) }
                    }
                )
            }
        } else if (!editing && list.slots.isNotEmpty()) {
            item(key = "head-card") {
                if (shown == null) {
                    AllIdleCard()
                } else {
                    NextCard(
                        slot = shown,
                        drawn = drawn != null,
                        timing = session.isActive && session.tracks.any { it.id == shown.track.id },
                        canDraw = drawPool.isNotEmpty(),
                        onStart = {
                            onStartTrack(shown.track)
                            drawnEntryId = null
                        },
                        onSkip = {
                            scope.launch { announce(repository.skipNextTask(list.id)) }
                        },
                        onDraw = { drawnEntryId = drawPool.randomOrNull()?.entryId },
                        onCancelDraw = { drawnEntryId = null }
                    )
                }
            }
        }

        if (list.slots.isEmpty() && !editing) {
            item(key = "empty-list") {
                Column {
                    EmptyState(
                        title = "清单是空的",
                        subtitle = if (list.isActive) {
                            "加几个要做的任务进来。同一件事可以加多次。"
                        } else {
                            "可以先启用，再慢慢往里加任务；同一件事可以加多次。"
                        }
                    )
                    PillButton(
                        label = "添加任务",
                        icon = Icons.Outlined.Add,
                        primary = list.isActive,
                        onClick = { pickerVisible = true },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 24.dp)
                    )
                }
            }
        }

        if (list.slots.isNotEmpty()) {
            item(key = "queue-header") {
                val cycleShown = list.isActive && !editing
                SectionHeader(
                    title = if (cycleShown) "本轮队列" else "任务顺序",
                    trailing = {
                        Text(
                            text = if (cycleShown) {
                                "${list.slots.count { !it.state.isOpen }} / ${list.slots.size}"
                            } else {
                                "${list.slots.size} 项"
                            },
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontFeatureSettings = TabularNumFeature
                            ),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                )
            }
            itemsIndexed(list.slots, key = { _, slot -> slot.entryId }) { index, slot ->
                // Rounded as one group: only the first and last rows carry the corners.
                QueueRowFrame(first = index == 0, last = index == list.slots.lastIndex) {
                    if (editing) {
                        EditRow(
                            index = index,
                            slot = slot,
                            canMoveUp = index > 0,
                            canMoveDown = index < list.slots.lastIndex,
                            onMoveUp = { scope.launch { repository.moveTask(slot.entryId, earlier = true) } },
                            onMoveDown = { scope.launch { repository.moveTask(slot.entryId, earlier = false) } },
                            onRemove = { scope.launch { repository.removeTask(slot.entryId) } }
                        )
                    } else {
                        SlotRow(index = index, slot = slot, isNext = slot.entryId == list.nextEntryId)
                    }
                    if (index != list.slots.lastIndex) RowDivider(insetStart = 52.dp)
                }
            }
        }

        if (editing) {
            item(key = "edit-actions") {
                InsetGroup(modifier = Modifier.padding(top = if (list.slots.isEmpty()) 0.dp else 12.dp)) {
                    ActionRow(
                        icon = Icons.Outlined.Add,
                        label = "添加任务",
                        hint = "同一件事可以加多次",
                        onClick = { pickerVisible = true }
                    )
                    if (list.slots.isNotEmpty()) {
                        RowDivider(insetStart = 52.dp)
                        ActionRow(
                            icon = Icons.Outlined.Tune,
                            label = "按权重均分排列",
                            hint = "设好每件事的次数，系统把它们均匀排开",
                            onClick = { weightsVisible = true }
                        )
                    }
                }
            }
        }

        if (!editing && list.idleTracks.isNotEmpty()) {
            item(key = "idle-header") { SectionHeader(title = "闲置区") }
            item(key = "idle") {
                InsetGroup {
                    list.idleTracks.forEachIndexed { index, track ->
                        ListRow(
                            leading = { TrackDot(color = trackColor(track.id)) },
                            primary = track.name,
                            secondary = "连续跳过 ${TaskCycle.IDLE_AFTER_SKIPS} 次 · 有新记录就会回到队列",
                            trailing = {
                                Text(
                                    text = "开始",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable { onStartTrack(track) }
                                        .padding(horizontal = 10.dp, vertical = 6.dp)
                                )
                            }
                        )
                        if (index != list.idleTracks.lastIndex) RowDivider(insetStart = 36.dp)
                    }
                }
            }
        }

        item(key = "bottom") { Spacer(Modifier.height(32.dp)) }
    }

    if (managerVisible) {
        ListManagerDialog(
            lists = loaded,
            viewingId = list?.id,
            onDismiss = { managerVisible = false },
            onOpen = { opened ->
                managerVisible = false
                editing = false
                drawnEntryId = null
                viewingId = opened.id
            },
            onCreate = { naming = NameTarget.Create },
            onRename = { naming = NameTarget.Rename(it) },
            onDuplicate = { scope.launch { repository.duplicateTaskList(it.id) } },
            onDelete = { deleting = it }
        )
    }

    naming?.let { target ->
        NameDialog(
            title = if (target is NameTarget.Rename) "重命名清单" else "新建清单",
            initial = (target as? NameTarget.Rename)?.list?.name.orEmpty(),
            onDismiss = { naming = null },
            onSubmit = { name ->
                naming = null
                scope.launch {
                    when (target) {
                        is NameTarget.Rename -> repository.renameTaskList(target.list.id, name)
                        NameTarget.Create -> {
                            // Open the new list ready for tasks. The list in use is left alone.
                            repository.createTaskList(name)?.let { id ->
                                managerVisible = false
                                drawnEntryId = null
                                viewingId = id
                                editing = true
                            }
                        }
                    }
                }
            }
        )
    }

    deleting?.let { target ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("删除清单「${target.name}」？") },
            text = {
                Text(
                    if (target.isActive) {
                        "这是正在用的清单。删除后不会自动启用别的清单。主题和时间记录不受影响。"
                    } else {
                        "清单会被删除。主题和时间记录不受影响。"
                    }
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        deleting = null
                        scope.launch { repository.deleteTaskList(target.id) }
                    }
                ) { Text("删除", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("取消") } }
        )
    }

    if (pickerVisible && list != null) {
        TrackPickerDialog(
            title = "添加到「${list.name}」",
            available = allTracks,
            initiallySelected = emptySet(),
            onDismiss = { pickerVisible = false },
            onConfirm = { refs ->
                pickerVisible = false
                scope.launch { repository.addTasks(list.id, refs.map { it.id }) }
            },
            onCreate = { name, onCreated ->
                scope.launch { repository.ensureTrack(name)?.let { onCreated(it.id, it.name) } }
            }
        )
    }

    if (weightsVisible && list != null) {
        WeightsDialog(
            tracks = list.slots.map { it.track }.distinct().map { track ->
                track to list.slots.count { it.track.id == track.id }
            },
            restartsCycle = list.isActive,
            onDismiss = { weightsVisible = false },
            onConfirm = { weights ->
                weightsVisible = false
                drawnEntryId = null
                scope.launch { repository.arrangeTasksByWeight(list.id, weights) }
            }
        )
    }

    if (confirmReset && list != null) {
        AlertDialog(
            onDismissRequest = { confirmReset = false },
            title = { Text("重置本轮？") },
            text = {
                Text(
                    "本轮进度清空，从第一项重新开始。\n\n" +
                        "本轮一次都没做的任务各记 1 次跳过，之前跳过的照算；提前做过的不记。" +
                        "连续跳过 ${TaskCycle.IDLE_AFTER_SKIPS} 次的任务会进入闲置区。"
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmReset = false
                        drawnEntryId = null
                        scope.launch { announce(repository.resetTaskList(list.id)) }
                    }
                ) { Text("重置") }
            },
            dismissButton = { TextButton(onClick = { confirmReset = false }) { Text("取消") } }
        )
    }

    if (confirmDeactivate && list != null) {
        AlertDialog(
            onDismissRequest = { confirmDeactivate = false },
            title = { Text("停用「${list.name}」？") },
            text = {
                Text(
                    "停用后没有清单在用，新的记录不再推进任何清单。\n\n" +
                        "这个清单的本轮进度会清空，再启用时从第一项开始；跳过次数和闲置区保留。"
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmDeactivate = false
                        drawnEntryId = null
                        scope.launch { repository.deactivateTaskList(list.id) }
                    }
                ) { Text("停用") }
            },
            dismissButton = { TextButton(onClick = { confirmDeactivate = false }) { Text("取消") } }
        )
    }

    if (idleNotice.isNotEmpty()) {
        AlertDialog(
            onDismissRequest = { idleNotice = emptyList() },
            title = { Text("移入闲置区") },
            text = {
                Text(
                    idleNotice.joinToString("") { "「$it」" } +
                        "已经连续 ${TaskCycle.IDLE_AFTER_SKIPS} 次被跳过，暂时放进闲置区。\n\n" +
                        "它还留在清单里，但轮到时会自动跳过。只要它有了新的记录，就会回到正常队列。"
                )
            },
            confirmButton = {
                TextButton(onClick = { idleNotice = emptyList() }) { Text("知道了") }
            }
        )
    }
}

internal sealed interface NameTarget {
    data object Create : NameTarget
    data class Rename(val list: TaskListView) : NameTarget
}

@Composable
private fun CardFrame(content: @Composable () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .clip(RoundedCornerShape(22.dp))
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .padding(20.dp)
    ) {
        content()
    }
}

/** Heads a list that is open on screen but not the one in use. */
@Composable
private fun NotInUseCard(replaces: String?, onActivate: () -> Unit) {
    CardFrame {
        Text(
            text = "这个清单还没启用",
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurface
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = if (replaces != null) {
                "现在正在用的是「$replaces」。启用这个清单会从第一项开始，「$replaces」的本轮进度不保留。"
            } else {
                "启用后从第一项开始循环。"
            },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(18.dp))
        PillButton(
            label = "启用这个清单",
            primary = true,
            onClick = onActivate,
            modifier = Modifier.fillMaxWidth()
        )
    }
}

/** Shown in place of [NextCard] when every task in the list is idle. */
@Composable
private fun AllIdleCard() {
    CardFrame {
        Text(
            text = "都在闲置区了",
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurface
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = "这份清单里的任务全部进了闲置区。给下面任意一个记一笔，它就会回到队列。",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/** The "now playing" card: the task to do next, or one drawn at random. */
@Composable
private fun NextCard(
    slot: TaskSlotView,
    drawn: Boolean,
    timing: Boolean,
    canDraw: Boolean,
    onStart: () -> Unit,
    onSkip: () -> Unit,
    onDraw: () -> Unit,
    onCancelDraw: () -> Unit
) {
    CardFrame {
        val doneEarly = slot.state == TaskEntryState.DoneEarly
        Text(
            text = if (drawn) "随机抽到" else "下一个",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.primary
        )
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            TrackDot(color = trackColor(slot.track.id), size = 12.dp)
            Spacer(Modifier.width(12.dp))
            Text(
                text = slot.track.name,
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (doneEarly) {
            Spacer(Modifier.height(10.dp))
            Text(
                text = "这一项你已经提前做过了。可以直接跳过，不算跳过次数；也可以现在再做一次。",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        Spacer(Modifier.height(18.dp))
        PillButton(
            label = when {
                timing -> "正在计时"
                doneEarly -> "再做一次"
                else -> "开始计时"
            },
            icon = Icons.Outlined.PlayArrow.takeUnless { timing },
            primary = true,
            enabled = !timing,
            onClick = onStart,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (drawn) {
                PillButton(
                    label = "再抽一次",
                    icon = Icons.Outlined.Casino,
                    enabled = canDraw,
                    onClick = onDraw,
                    modifier = Modifier.weight(1f)
                )
                PillButton(label = "回到下一个", onClick = onCancelDraw, modifier = Modifier.weight(1f))
            } else {
                PillButton(
                    label = if (doneEarly) "无损跳过" else "跳过",
                    onClick = onSkip,
                    modifier = Modifier.weight(1f)
                )
                PillButton(
                    label = "随机抽一个",
                    icon = Icons.Outlined.Casino,
                    enabled = canDraw,
                    onClick = onDraw,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

/** Gives a run of lazy rows the look of one [InsetGroup]. */
@Composable
private fun QueueRowFrame(first: Boolean, last: Boolean, content: @Composable () -> Unit) {
    val top = if (first) 18.dp else 0.dp
    val bottom = if (last) 18.dp else 0.dp
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .clip(RoundedCornerShape(topStart = top, topEnd = top, bottomStart = bottom, bottomEnd = bottom))
            .background(MaterialTheme.colorScheme.surfaceContainer)
    ) {
        content()
    }
}

@Composable
private fun SlotRow(index: Int, slot: TaskSlotView, isNext: Boolean) {
    val scheme = MaterialTheme.colorScheme
    val waiting = slot.state.isOpen && !slot.idle
    val (status, statusColor) = when {
        isNext && slot.state == TaskEntryState.DoneEarly -> "下一个 · 提前做过" to scheme.primary
        isNext -> "下一个" to scheme.primary
        slot.state == TaskEntryState.DoneEarly -> "提前做过" to scheme.tertiary
        slot.state == TaskEntryState.Done -> "已完成" to scheme.onSurfaceVariant
        slot.state == TaskEntryState.Passed -> "提前做过 · 已跳过" to scheme.onSurfaceVariant
        slot.state == TaskEntryState.Skipped -> "已跳过" to scheme.onSurfaceVariant
        slot.state == TaskEntryState.IdleSkipped -> "闲置 · 自动跳过" to scheme.onSurfaceVariant
        slot.idle -> "闲置" to scheme.onSurfaceVariant
        else -> "" to scheme.onSurfaceVariant
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        SlotLead(index = index, trackId = slot.track.id, dimmed = !waiting)
        Text(
            text = slot.track.name,
            style = MaterialTheme.typography.bodyLarge.copy(
                fontWeight = if (isNext) FontWeight.SemiBold else FontWeight.Normal
            ),
            color = if (waiting) scheme.onSurface else scheme.onSurfaceVariant.copy(alpha = 0.7f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        if (status.isNotEmpty()) {
            Spacer(Modifier.width(12.dp))
            Text(
                text = status,
                style = MaterialTheme.typography.labelMedium.copy(
                    fontWeight = if (isNext) FontWeight.SemiBold else FontWeight.Normal
                ),
                color = statusColor
            )
        }
    }
}

@Composable
private fun EditRow(
    index: Int,
    slot: TaskSlotView,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onRemove: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .padding(start = 16.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        SlotLead(index = index, trackId = slot.track.id, dimmed = false)
        Text(
            text = slot.track.name,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        RowIcon(Icons.Outlined.KeyboardArrowUp, "上移", enabled = canMoveUp, onClick = onMoveUp)
        RowIcon(Icons.Outlined.KeyboardArrowDown, "下移", enabled = canMoveDown, onClick = onMoveDown)
        RowIcon(Icons.Outlined.Close, "移出清单", onClick = onRemove)
    }
}

/** Position number and colour dot at the start of a queue row. */
@Composable
private fun SlotLead(index: Int, trackId: Long, dimmed: Boolean) {
    Text(
        text = "${index + 1}",
        style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = TabularNumFeature),
        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = if (dimmed) 0.6f else 1f),
        modifier = Modifier.width(22.dp)
    )
    TrackDot(color = trackColor(trackId).copy(alpha = if (dimmed) 0.4f else 1f))
    Spacer(Modifier.width(12.dp))
}

@Composable
internal fun RowIcon(
    icon: ImageVector,
    description: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
    tint: Color = MaterialTheme.colorScheme.onSurfaceVariant
) {
    Icon(
        imageVector = icon,
        contentDescription = description,
        tint = if (enabled) tint else tint.copy(alpha = 0.3f),
        modifier = Modifier
            .clip(CircleShape)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(8.dp)
            .size(20.dp)
    )
}

@Composable
private fun ActionRow(icon: ImageVector, label: String, hint: String, onClick: () -> Unit) {
    ListRow(
        onClick = onClick,
        leading = {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp)
            )
        },
        primary = label,
        secondary = hint
    )
}

@Composable
private fun HeaderAction(
    label: String,
    onClick: () -> Unit,
    highlighted: Boolean = false
) {
    val scheme = MaterialTheme.colorScheme
    Text(
        text = label,
        style = MaterialTheme.typography.labelLarge,
        color = if (highlighted) scheme.onPrimary else scheme.onSurface,
        modifier = Modifier
            .clip(RoundedCornerShape(percent = 50))
            .background(if (highlighted) scheme.primary else scheme.surfaceContainerHigh)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp)
    )
}

@Composable
internal fun PillButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    primary: Boolean = false
) {
    val scheme = MaterialTheme.colorScheme
    val content = when {
        !enabled -> scheme.onSurfaceVariant.copy(alpha = 0.5f)
        primary -> scheme.onPrimary
        else -> scheme.onSurface
    }
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(if (primary && enabled) scheme.primary else scheme.surfaceContainerHighest)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (icon != null) {
            Icon(imageVector = icon, contentDescription = null, tint = content, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
        }
        Text(
            text = label,
            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
            color = content,
            maxLines = 1
        )
    }
}
