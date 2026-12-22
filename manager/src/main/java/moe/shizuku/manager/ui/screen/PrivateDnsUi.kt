package moe.shizuku.manager.ui.screen

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import moe.shizuku.manager.R
import moe.shizuku.manager.manage.PrivateDns

/** The current setting in words: the active profile's name when one matches the hostname. */
@Composable
internal fun privateDnsSummary(state: PrivateDns.State?, profiles: List<PrivateDns.Profile>): String {
    return when {
        state == null -> stringResource(R.string.private_dns_unsupported)
        state.mode == PrivateDns.Mode.OFF -> stringResource(R.string.private_dns_current_off)
        state.mode == PrivateDns.Mode.AUTO -> stringResource(R.string.private_dns_current_auto)
        else -> {
            val active = PrivateDns.activeProfile(state, profiles)
            when {
                active != null -> stringResource(
                    R.string.private_dns_current_profile,
                    active.name,
                    active.hostname
                )

                state.hostname.isNotEmpty() -> stringResource(
                    R.string.private_dns_current_custom,
                    state.hostname
                )

                else -> stringResource(R.string.private_dns_current_on)
            }
        }
    }
}
