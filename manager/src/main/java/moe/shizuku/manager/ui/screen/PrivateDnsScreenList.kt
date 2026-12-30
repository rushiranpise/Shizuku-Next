@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package moe.shizuku.manager.ui.screen

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import moe.shizuku.manager.ui.component.ExpressiveDropdownMenu
import moe.shizuku.manager.ui.component.ExpressiveDropdownMenuItem
import moe.shizuku.manager.ui.component.ExpressiveTopAppBar
import moe.shizuku.manager.ui.component.IconButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import moe.shizuku.manager.R
import moe.shizuku.manager.manage.PrivateDns
import moe.shizuku.manager.ui.component.ChoiceRow
import moe.shizuku.manager.ui.component.PillButton
import moe.shizuku.manager.ui.component.PillButtonQuiet
import moe.shizuku.manager.ui.component.SegmentedColumn
import moe.shizuku.manager.ui.component.SegmentedListItem

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PrivateDnsTopBar(
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onImport: () -> Unit,
    onExport: () -> Unit
) {
    var actionsMenu by remember { mutableStateOf(false) }
    ExpressiveTopAppBar(
        flexible = false,
        title = { Text(stringResource(R.string.tab_private_dns)) },
        windowInsets = watchTopAppBarInsets(),
        navigationIcon = {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null)
            }
        },
        actions = {
            IconButton(onClick = onRefresh) {
                Icon(
                    Icons.Outlined.Refresh,
                    contentDescription = stringResource(R.string.device_refresh)
                )
            }
            Box {
                IconButton(onClick = { actionsMenu = true }) {
                    Icon(
                        Icons.Outlined.MoreVert,
                        contentDescription = stringResource(R.string.private_dns_actions)
                    )
                }
                ExpressiveDropdownMenu(
                    expanded = actionsMenu,
                    onDismissRequest = { actionsMenu = false }
                ) {
                    ExpressiveDropdownMenuItem(
                        text = { Text(stringResource(R.string.private_dns_import)) },
                        onClick = {
                            actionsMenu = false
                            onImport()
                        },
                        index = 0,
                        count = 2
                    )
                    ExpressiveDropdownMenuItem(
                        text = { Text(stringResource(R.string.private_dns_export)) },
                        onClick = {
                            actionsMenu = false
                            onExport()
                        },
                        index = 1,
                        count = 2
                    )
                }
            }
        }
    )
}

@Composable
internal fun PrivateDnsScreenList(
    state: PrivateDns.State?,
    profiles: List<PrivateDns.Profile>,
    sortedProfiles: List<PrivateDns.Profile>,
    activeHost: String,
    busy: Boolean,
    canWrite: Boolean,
    testingId: String?,
    profileMenuFor: String?,
    bottomPadding: Dp,
    onSelectMode: (PrivateDns.Mode) -> Unit,
    onSaveCurrent: () -> Unit,
    onAdd: () -> Unit,
    onSelectProfile: (PrivateDns.Profile) -> Unit,
    onMenuOpen: (String) -> Unit,
    onMenuDismiss: () -> Unit,
    onEditProfile: (PrivateDns.Profile) -> Unit,
    onTestProfile: (PrivateDns.Profile) -> Unit,
    onDeleteProfile: (PrivateDns.Profile) -> Unit
) {
    val unsavedCurrent = activeHost.isNotEmpty() &&
        PrivateDns.activeProfile(state, profiles) == null
    val listState = rememberLazyListState()
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = 16.dp,
            top = 8.dp,
            end = 16.dp,
            bottom = bottomPadding
        ),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Text(
                text = privateDnsSummary(state, profiles),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(horizontal = 4.dp)
            )
        }

        if (unsavedCurrent) {
            item {
                UnsavedCurrentRow(
                    enabled = !busy,
                    onSaveCurrent = onSaveCurrent
                )
            }
        }

        if (!canWrite) {
            item {
                Text(
                    text = stringResource(R.string.private_dns_needs_permission),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(horizontal = 4.dp)
                )
            }
        }

        item {
            Text(
                text = stringResource(R.string.private_dns_mode_title),
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.padding(horizontal = 4.dp)
            )
        }

        item {
            ModeChoices(
                state = state,
                enabled = !busy,
                onSelectMode = onSelectMode
            )
        }

        item {
            ProfilesHeader(
                enabled = !busy,
                onAdd = onAdd
            )
        }

        if (sortedProfiles.isEmpty()) {
            item {
                Text(
                    text = stringResource(R.string.private_dns_profiles_empty),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 4.dp)
                )
            }
        } else {
            item {
                SegmentedColumn {
                    sortedProfiles.forEach { profile ->
                        item {
                            ProfileRow(
                                profile = profile,
                                active = PrivateDns.isActive(state, profile),
                                busy = busy,
                                testing = testingId == profile.id,
                                testEnabled = testingId == null,
                                menuOpen = profileMenuFor == profile.id,
                                onSelect = { onSelectProfile(profile) },
                                onMenuOpen = { onMenuOpen(profile.id) },
                                onMenuDismiss = onMenuDismiss,
                                onEdit = { onEditProfile(profile) },
                                onTest = { onTestProfile(profile) },
                                onDelete = { onDeleteProfile(profile) }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun UnsavedCurrentRow(
    enabled: Boolean,
    onSaveCurrent: () -> Unit
) {
    // The button sits on its own line under the note: beside it, the note was squeezed into a
    // narrow column and wrapped to several short lines around the pill.
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = stringResource(R.string.private_dns_current_unsaved),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 4.dp)
        )
        PillButtonQuiet(
            onClick = onSaveCurrent,
            enabled = enabled
        ) {
            Text(stringResource(R.string.private_dns_save_current))
        }
    }
}

@Composable
private fun ModeChoices(
    state: PrivateDns.State?,
    enabled: Boolean,
    onSelectMode: (PrivateDns.Mode) -> Unit
) {
    SegmentedColumn {
        item {
            ChoiceRow(
                selected = state?.mode == PrivateDns.Mode.OFF,
                label = stringResource(R.string.private_dns_off),
                supporting = stringResource(R.string.private_dns_off_summary),
                enabled = enabled,
                onClick = { onSelectMode(PrivateDns.Mode.OFF) }
            )
        }
        item {
            ChoiceRow(
                selected = state?.mode == PrivateDns.Mode.AUTO,
                label = stringResource(R.string.private_dns_auto),
                supporting = stringResource(R.string.private_dns_auto_summary),
                enabled = enabled,
                onClick = { onSelectMode(PrivateDns.Mode.AUTO) }
            )
        }
    }
}

@Composable
private fun ProfilesHeader(
    enabled: Boolean,
    onAdd: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 4.dp)
        ) {
            Text(
                text = stringResource(R.string.private_dns_profiles),
                style = MaterialTheme.typography.titleSmall
            )
            Text(
                text = stringResource(R.string.private_dns_profiles_summary),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        PillButton(
            onClick = onAdd,
            enabled = enabled
        ) {
            Text(stringResource(R.string.private_dns_add))
        }
    }
}

/** One saved profile: tapping the row switches to it, and its menu edits or deletes it. */
@Composable
private fun ProfileRow(
    profile: PrivateDns.Profile,
    active: Boolean,
    busy: Boolean,
    testing: Boolean,
    testEnabled: Boolean,
    menuOpen: Boolean,
    onSelect: () -> Unit,
    onMenuOpen: () -> Unit,
    onMenuDismiss: () -> Unit,
    onEdit: () -> Unit,
    onTest: () -> Unit,
    onDelete: () -> Unit
) {
    SegmentedListItem(
        leadingContent = {
            RadioButton(selected = active, onClick = null, enabled = !busy)
        },
        headlineContent = { Text(profile.name) },
        supportingContent = { Text(profile.hostname) },
        trailingContent = {
            if (testing) {
                Box(
                    modifier = Modifier.size(48.dp),
                    contentAlignment = Alignment.Center
                ) {
                    LoadingIndicator(modifier = Modifier.size(24.dp))
                }
            } else {
                Box {
                    IconButton(
                        onClick = onMenuOpen,
                        enabled = !busy
                    ) {
                        Icon(
                            Icons.Outlined.MoreVert,
                            contentDescription = stringResource(
                                R.string.private_dns_profile_actions,
                                profile.name
                            )
                        )
                    }
                    ExpressiveDropdownMenu(expanded = menuOpen, onDismissRequest = onMenuDismiss) {
                        ExpressiveDropdownMenuItem(
                            text = { Text(stringResource(R.string.private_dns_edit)) },
                            onClick = onEdit,
                            index = 0,
                            count = 3
                        )
                        ExpressiveDropdownMenuItem(
                            text = { Text(stringResource(R.string.private_dns_test)) },
                            enabled = testEnabled,
                            onClick = onTest,
                            index = 1,
                            count = 3
                        )
                        ExpressiveDropdownMenuItem(
                            text = { Text(stringResource(R.string.private_dns_delete)) },
                            onClick = onDelete,
                            index = 2,
                            count = 3
                        )
                    }
                }
            }
        },
        enabled = !busy,
        onClick = if (testing) null else onSelect
    )
}
