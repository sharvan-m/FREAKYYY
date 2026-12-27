package com.freaky.assistant.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.freaky.assistant.FreakyConversation
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

@Composable
fun FreakyHistoryScreen(
    conversations: List<FreakyConversation>,
    currentId: Long,
    onOpen: (FreakyConversation) -> Unit,
    onDelete: (FreakyConversation) -> Unit,
    onBack: () -> Unit,
    onTogglePin: (FreakyConversation) -> Unit = {},
    onRename: (FreakyConversation, String) -> Unit = { _, _ -> },
    loading: Boolean = false
) {
    var query by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("") }
    var confirmDeleteId by remember { mutableStateOf<Long?>(null) }

    val filtered = remember(conversations, query) {
        val q = query.trim()
        if (q.isBlank()) conversations
        else conversations.filter { c ->
            c.title.contains(q, true) || c.messages.any { it.text.contains(q, true) }
        }
    }
    var actionsFor by remember { mutableStateOf<Long?>(null) }
    val groups = remember(filtered) {
        val pinned = filtered.filter { it.pinned }
        (if (pinned.isEmpty()) emptyMap() else mapOf("Pinned" to pinned)) +
            filtered.filterNot { it.pinned }.groupBy { dayBucket(it.updatedAt) }
    }

    AuroraBackground(intensity = 0.7f) {
        Column(
            Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .displayCutoutPadding()
                .padding(horizontal = 18.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(
                Modifier.widthIn(max = 760.dp).fillMaxWidth().padding(top = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                GlassIconButton(FreakyIcon.Back, "Back", onClick = onBack)
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text("Chats", color = FreakyColors.TextPrimary, fontSize = 26.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.5).sp)
                    Text(
                        "${conversations.size} conversation${if (conversations.size == 1) "" else "s"}",
                        color = FreakyColors.TextSecondary,
                        fontSize = 12.sp
                    )
                }
            }

            Spacer(Modifier.height(16.dp))
            SearchField(query, { query = it }, "Search chats", Modifier.widthIn(max = 760.dp).fillMaxWidth())
            Spacer(Modifier.height(8.dp))

            AnimatedContent(
                targetState = filtered.isEmpty(),
                transitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(150)) },
                label = "historyEmpty",
                modifier = Modifier.weight(1f).widthIn(max = 760.dp).fillMaxWidth()
            ) { empty ->
                if (empty) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        if (loading) ThinkingDots() else Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            FreakyIconView(FreakyIcon.History, FreakyColors.TextTertiary, 40.dp)
                            Spacer(Modifier.height(12.dp))
                            Text(
                                if (query.isBlank()) "No conversations yet" else "No chats match \"$query\"",
                                color = FreakyColors.TextSecondary,
                                fontSize = 14.sp
                            )
                        }
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize().fadingEdges(),
                        contentPadding = PaddingValues(top = 18.dp, bottom = 28.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        groups.forEach { (bucket, items) ->
                            item(key = "h_$bucket") {
                                SectionLabel(bucket, Modifier.padding(top = 12.dp).animateItem())
                            }
                            items(items, key = { it.id }) { convo ->
                                Box(Modifier.animateItem().morphSource("chat:${convo.id}")) {
                                    AppearAnimated {
                                        ConversationCard(
                                            convo = convo,
                                            isCurrent = convo.id == currentId,
                                            confirmingDelete = confirmDeleteId == convo.id,
                                            onOpen = { onOpen(convo) },
                                            showActions = actionsFor == convo.id,
                                            onLongPress = { actionsFor = if (actionsFor == convo.id) null else convo.id },
                                            onTogglePin = { actionsFor = null; onTogglePin(convo) },
                                            onRename = { t -> actionsFor = null; onRename(convo, t) },
                                            onAskDelete = { confirmDeleteId = convo.id },
                                            onCancelDelete = { confirmDeleteId = null },
                                            onConfirmDelete = {
                                                confirmDeleteId = null
                                                onDelete(convo)
                                            }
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

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun ConversationCard(
    convo: FreakyConversation,
    isCurrent: Boolean,
    confirmingDelete: Boolean,
    onOpen: () -> Unit,
    onAskDelete: () -> Unit,
    onCancelDelete: () -> Unit,
    onConfirmDelete: () -> Unit,
    showActions: Boolean = false,
    onLongPress: () -> Unit = {},
    onTogglePin: () -> Unit = {},
    onRename: (String) -> Unit = {}
) {
    val shape = RoundedCornerShape(20.dp)
    var renaming by remember(showActions) { mutableStateOf(false) }
    var newName by remember(showActions) { mutableStateOf(convo.title) }
    val haptics = androidx.compose.ui.platform.LocalHapticFeedback.current
    val preview = convo.messages.lastOrNull { !it.isUser && !it.isError }?.text
        ?: convo.messages.lastOrNull()?.text.orEmpty()
    Column(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .combinedClickable(
                onClick = onOpen,
                onLongClick = {
                    haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
                    onLongPress()
                }
            )
            // The open chat is just a touch lighter - no outline, no dot.
            .background(if (isCurrent) Color(0x1FFFFFFF) else Color(0x0FFFFFFF))
            .padding(start = 18.dp, end = 12.dp, top = 14.dp, bottom = 14.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        convo.title,
                        color = FreakyColors.TextPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )

                }
                Spacer(Modifier.height(2.dp))
                Text(
                    preview,
                    color = FreakyColors.TextSecondary,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    "${convo.messages.size} messages · ${relativeTime(convo.updatedAt)}",
                    color = FreakyColors.TextTertiary,
                    fontSize = 11.sp
                )
            }
            Spacer(Modifier.width(14.dp))
            AnimatedVisibility(visible = !confirmingDelete) {
                GlassIconButton(FreakyIcon.Trash, "Delete chat", size = 36.dp, tint = FreakyColors.TextSecondary, onClick = onAskDelete)
            }
        }
        AnimatedVisibility(visible = showActions && !confirmingDelete) {
            AnimatedContent(
                renaming,
                transitionSpec = { fadeIn(tween(200)) togetherWith fadeOut(tween(120)) },
                label = "rename"
            ) { editing -> if (editing) {
                Row(Modifier.fillMaxWidth().padding(top = 12.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    SearchField(newName, { newName = it.take(60) }, "Chat name", Modifier.weight(1f))
                    Spacer(Modifier.width(8.dp))
                    FreakyButton("Save", FreakyButtonStyle.Primary) { if (newName.isNotBlank()) onRename(newName.trim()) }
                }
            } else {
                Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FreakyButton(if (convo.pinned) "Unpin" else "Pin", FreakyButtonStyle.Secondary, onClick = onTogglePin)
                    FreakyButton("Rename", FreakyButtonStyle.Secondary) { renaming = true }
                }
            } }
        }
        AnimatedVisibility(visible = confirmingDelete) {
            Row(
                Modifier.fillMaxWidth().padding(top = 12.dp, end = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Delete this chat?", color = FreakyColors.TextSecondary, fontSize = 13.sp, modifier = Modifier.weight(1f))
                FreakyButton("Cancel", FreakyButtonStyle.Secondary, onClick = onCancelDelete)
                FreakyButton("Delete", FreakyButtonStyle.Danger, onClick = onConfirmDelete)
            }
        }
    }
}

@Composable
fun SmallPill(label: String, fg: Color, bg: Color, border: Color, onClick: () -> Unit) {
    Box(
        Modifier
            .pressable(onClick = onClick)
            .clip(RoundedCornerShape(999.dp))
            .background(bg)
            .border(1.dp, border, RoundedCornerShape(999.dp))
            .padding(horizontal = 14.dp, vertical = 7.dp)
    ) {
        Text(label, color = fg, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
fun SearchField(value: String, onChange: (String) -> Unit, placeholder: String, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(16.dp)
    Row(
        modifier
            .clip(shape)
            .background(Color(0xFF111827))
            .border(1.dp, FreakyColors.Stroke, shape)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        FreakyIconView(FreakyIcon.Search, FreakyColors.TextTertiary, 18.dp)
        Spacer(Modifier.width(10.dp))
        Box(Modifier.weight(1f)) {
            if (value.isEmpty()) Text(placeholder, color = FreakyColors.TextTertiary, fontSize = 14.sp)
            BasicTextField(
                value = value,
                onValueChange = onChange,
                singleLine = true,
                textStyle = TextStyle(color = FreakyColors.TextPrimary, fontSize = 14.sp),
                cursorBrush = SolidColor(FreakyColors.Ice),
                modifier = Modifier.fillMaxWidth()
            )
        }
        AnimatedVisibility(visible = value.isNotEmpty()) {
            Box(Modifier.pressable { onChange("") }.padding(start = 6.dp)) {
                FreakyIconView(FreakyIcon.Close, FreakyColors.TextSecondary, 16.dp)
            }
        }
    }
}

private fun dayBucket(millis: Long): String {
    val now = Calendar.getInstance()
    val then = Calendar.getInstance().apply { timeInMillis = millis }
    fun dayIndex(c: Calendar) = c.get(Calendar.YEAR) * 400 + c.get(Calendar.DAY_OF_YEAR)
    val diff = dayIndex(now) - dayIndex(then)
    return when {
        diff <= 0 -> "Today"
        diff == 1 -> "Yesterday"
        diff < 7 -> "This week"
        diff < 31 -> "This month"
        else -> "Earlier"
    }
}

fun relativeTime(millis: Long): String {
    val diff = System.currentTimeMillis() - millis
    val minutes = diff / 60_000
    val hours = minutes / 60
    val days = hours / 24
    return when {
        minutes < 1 -> "just now"
        minutes < 60 -> "${minutes}m ago"
        hours < 24 -> "${hours}h ago"
        days < 7 -> "${days}d ago"
        else -> SimpleDateFormat("d MMM", Locale.US).format(Date(millis))
    }
}
