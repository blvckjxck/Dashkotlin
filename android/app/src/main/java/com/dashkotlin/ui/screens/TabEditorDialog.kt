package com.dashkotlin.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.dashkotlin.data.AppTabId
import com.dashkotlin.data.LocalAppStrings
import com.dashkotlin.data.TabConfig
import com.dashkotlin.data.TabIconOption
import com.dashkotlin.data.displayTitle
import com.dashkotlin.data.isDefaultTitle
import com.dashkotlin.data.labelFor
import com.dashkotlin.data.titleFor

@Composable
fun TabEditorDialog(
    initialTabs: List<TabConfig>,
    onDismiss: () -> Unit,
    onSave: (List<TabConfig>) -> Unit,
    onReset: () -> Unit
) {
    val s = LocalAppStrings.current
    var draftTabs by remember(initialTabs) {
        mutableStateOf(TabConfig.normalize(initialTabs))
    }
    var editingTabId by remember { mutableStateOf<AppTabId?>(null) }

    val visibleCount = draftTabs.count { it.visible }

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                imageVector = Icons.Default.Tune,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary
            )
        },
        title = {
            Text(
                text = s.editTabsTitle,
                fontWeight = FontWeight.Bold,
                style = MaterialTheme.typography.titleLarge
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = s.editTabsHint,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f)
                )

                draftTabs.forEachIndexed { index, tab ->
                    val isExpanded = editingTabId == tab.id
                    val canHide = !tab.visible || visibleCount > 1

                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = if (tab.visible) {
                            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
                        } else {
                            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.22f)
                        },
                        border = if (isExpanded) {
                            BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.6f))
                        } else null,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(10.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                // Icon preview
                                Box(
                                    modifier = Modifier
                                        .size(34.dp)
                                        .clip(CircleShape)
                                        .background(
                                            if (tab.visible) MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
                                            else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)
                                        ),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = tab.icon.toImageVector(),
                                        contentDescription = null,
                                        tint = if (tab.visible) MaterialTheme.colorScheme.primary
                                        else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.4f),
                                        modifier = Modifier.size(18.dp)
                                    )
                                }

                                Spacer(Modifier.width(10.dp))

                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = tab.displayTitle(s.language),
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = if (tab.visible) MaterialTheme.colorScheme.onSurface
                                        else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.45f),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    if (!tab.isDefaultTitle()) {
                                        Text(
                                            text = s.fmt(s.defaultTabTitle, tab.id.titleFor(s.language)),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.45f)
                                        )
                                    }
                                }

                                // Move Up / Down
                                IconButton(
                                    onClick = {
                                        if (index > 0) {
                                            val mutable = draftTabs.toMutableList()
                                            val item = mutable.removeAt(index)
                                            mutable.add(index - 1, item)
                                            draftTabs = mutable
                                        }
                                    },
                                    enabled = index > 0,
                                    modifier = Modifier.size(30.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.KeyboardArrowUp,
                                        contentDescription = s.moveUp,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }

                                IconButton(
                                    onClick = {
                                        if (index < draftTabs.lastIndex) {
                                            val mutable = draftTabs.toMutableList()
                                            val item = mutable.removeAt(index)
                                            mutable.add(index + 1, item)
                                            draftTabs = mutable
                                        }
                                    },
                                    enabled = index < draftTabs.lastIndex,
                                    modifier = Modifier.size(30.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.KeyboardArrowDown,
                                        contentDescription = s.moveDown,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }

                                // Edit name / icon toggle
                                IconButton(
                                    onClick = {
                                        editingTabId = if (isExpanded) null else tab.id
                                    },
                                    modifier = Modifier.size(30.dp)
                                ) {
                                    Icon(
                                        imageVector = if (isExpanded) Icons.Default.ExpandLess else Icons.Default.Edit,
                                        contentDescription = s.editTabDesc,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }

                                // Visibility switch
                                Switch(
                                    checked = tab.visible,
                                    onCheckedChange = { checked ->
                                        if (checked || canHide) {
                                            draftTabs = draftTabs.map {
                                                if (it.id == tab.id) it.copy(visible = checked) else it
                                            }
                                        }
                                    },
                                    enabled = canHide,
                                    modifier = Modifier.padding(start = 4.dp)
                                )
                            }

                            AnimatedVisibility(visible = isExpanded) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = 10.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    OutlinedTextField(
                                        value = tab.title,
                                        onValueChange = { newTitle ->
                                            draftTabs = draftTabs.map {
                                                if (it.id == tab.id) it.copy(title = newTitle.take(18)) else it
                                            }
                                        },
                                        label = { Text(s.tabNameLabel) },
                                        placeholder = { Text(tab.id.titleFor(s.language)) },
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth()
                                    )

                                    Text(
                                        text = s.iconLabel,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
                                    )

                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .horizontalScroll(rememberScrollState()),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        TabIconOption.entries.forEach { iconOpt ->
                                            val chosen = tab.icon == iconOpt
                                            Surface(
                                                onClick = {
                                                    draftTabs = draftTabs.map {
                                                        if (it.id == tab.id) it.copy(icon = iconOpt) else it
                                                    }
                                                },
                                                shape = CircleShape,
                                                color = if (chosen) {
                                                    MaterialTheme.colorScheme.primary.copy(alpha = 0.2f)
                                                } else {
                                                    MaterialTheme.colorScheme.surface.copy(alpha = 0.5f)
                                                },
                                                border = if (chosen) {
                                                    BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary)
                                                } else null,
                                                modifier = Modifier.size(36.dp)
                                            ) {
                                                Box(contentAlignment = Alignment.Center) {
                                                    Icon(
                                                        imageVector = iconOpt.toImageVector(),
                                                        contentDescription = iconOpt.labelFor(s.language),
                                                        tint = if (chosen) MaterialTheme.colorScheme.primary
                                                        else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f),
                                                        modifier = Modifier.size(18.dp)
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

                if (visibleCount <= 1) {
                    Text(
                        text = s.minOneTabHint,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.8f)
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onSave(TabConfig.normalize(draftTabs))
                }
            ) {
                Text(s.save)
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(
                    onClick = {
                        draftTabs = TabConfig.defaults()
                        editingTabId = null
                        onReset()
                    }
                ) {
                    Text(s.reset)
                }
                TextButton(onClick = onDismiss) {
                    Text(s.cancel)
                }
            }
        }
    )
}
