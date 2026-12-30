package moe.shizuku.manager.ui.screen

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import moe.shizuku.manager.ui.component.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import moe.shizuku.manager.R
import moe.shizuku.manager.manage.RingerLock
import moe.shizuku.manager.ui.component.SegmentedCard
import moe.shizuku.manager.ui.component.SegmentedListItem
import moe.shizuku.manager.ui.component.ExpressiveTopAppBar

/**
 * The switch for the sound lock, and what it can and cannot do.
 *
 * One switch, because the feature is one rule: while the keyguard is up, the ringer mode goes
 * back to what it was before the device locked. The screen says the two things a person needs to
 * know before trusting it - it needs a running Shizuku, and it puts a change back a moment after
 * it is made rather than preventing it - because both are the difference between a phone that
 * rings and one that does not.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RingerLockScreen(bottomPadding: Dp, onBack: () -> Unit) {
    val context = LocalContext.current
    var enabled by remember { mutableStateOf(RingerLock.isEnabled()) }

    Column(
        modifier = Modifier
            .fillMaxSize()
    ) {
        ExpressiveTopAppBar(
            flexible = false,
            title = { Text(stringResource(R.string.tab_sound_lock)) },
            windowInsets = watchTopAppBarInsets(),
            navigationIcon = {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null)
                }
            }
        )

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = 16.dp,
                top = 16.dp,
                end = 16.dp,
                bottom = bottomPadding
            ),
            verticalArrangement = Arrangement.spacedBy(13.dp)
        ) {
            item {
                Text(
                    text = stringResource(R.string.ringer_lock_summary),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium
                )
            }

            item {
                SegmentedCard {
                    SegmentedListItem(
                        centerSlots = true,
                        leadingContent = {
                            Icon(Icons.Outlined.Lock, contentDescription = null)
                        },
                        headlineContent = { Text(stringResource(R.string.ringer_lock_switch)) },
                        supportingContent = {
                            Text(
                                stringResource(
                                    if (enabled) R.string.ringer_lock_on_summary
                                    else R.string.ringer_lock_off_summary
                                )
                            )
                        },
                        switchState = enabled,
                        onSwitchChange = { checked ->
                            RingerLock.setEnabled(context, checked)
                            enabled = RingerLock.isEnabled()
                        }
                    )
                }
            }

            item {
                Text(
                    text = stringResource(R.string.ringer_lock_requirements),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }
    }
}
