@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package moe.shizuku.manager.ui.component

import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.FlowRowScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.selection.selectable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.FirstBaseline
import androidx.compose.ui.layout.LastBaseline
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import moe.shizuku.manager.R
import moe.shizuku.manager.manage.FirewallKey
import moe.shizuku.manager.manage.RemovedPackageInfo
import moe.shizuku.manager.manage.firewallKey
import moe.shizuku.manager.ui.theme.LocalAmoledTheme
import moe.shizuku.manager.utils.UserHandleCompat

/**
 * The pictures the two app screens share: a filter chip that carries its own count, the
 * count badge inside it, app icons, the state chip and the centred block the empty states
 * are built from. They live here rather than in either screen because Apps and Manage are
 * the same list about different questions, and they should not drift apart.
 */

/** The label, or the package name when there is no application record to read one from. */
fun appLabel(pm: PackageManager, pi: PackageInfo): String =
    runCatching { pi.applicationInfo?.loadLabel(pm)?.toString() }
        .getOrNull()
        ?.takeIf { it.isNotBlank() }
        ?: pi.packageName

/**
 * One filter, sized to its share of the row rather than to its label, with its label and how
 * many apps it holds centred together. A stock chip sizes to its text, which left the four
 * ragged on the left and hid the counts somewhere else entirely. A translated label or a wide
 * font shrinks inside the chip rather than wrapping into a column of letters.
 */
@Composable
fun AppFilterChip(
    label: String,
    count: Int,
    selected: Boolean,
    modifier: Modifier = Modifier,
    // A row that shares the width evenly wants each chip to fill its slot and fit its label;
    // a wrapped row sizes each chip to its text.
    fill: Boolean = true,
    // False while the list behind these is not being applied: a filter is a way into a list, and a
    // list that cannot be changed is one to look at rather than to work through.
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    Surface(
        modifier = modifier
            .heightIn(min = 34.dp)
            .clip(MaterialTheme.shapes.large)
            .selectable(selected = selected, enabled = enabled, role = Role.Tab, onClick = onClick),
        shape = MaterialTheme.shapes.large,
        color = if (selected) {
            MaterialTheme.colorScheme.secondaryContainer
        } else {
            Color.Transparent
        },
        border = BorderStroke(
            1.dp,
            if (selected) Color.Transparent else MaterialTheme.colorScheme.outlineVariant
        )
    ) {
        Row(
            modifier = if (fill) {
                Modifier.fillMaxWidth().padding(horizontal = 6.dp)
            } else {
                Modifier.padding(horizontal = 12.dp)
            },
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            AutoSizeText(
                text = label,
                modifier = if (fill) Modifier.weight(1f) else Modifier,
                style = MaterialTheme.typography.labelLarge,
                textAlign = TextAlign.Center,
                color = if (selected) {
                    MaterialTheme.colorScheme.onSecondaryContainer
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                maxLines = 1,
                fillWidth = fill
            )
            // Only the filter in force carries its number: the four labels together read
            // as one row of names, and the count for the one you picked is the count you
            // were asking about. It also leaves the label the room it needs to stay whole.
            if (selected) {
                Spacer(modifier = Modifier.width(6.dp))
                CountBadge(count, selected)
            }
        }
    }
}

/**
 * Just the number, in a small rounded chip the same shape family as the filter it sits
 * in, rather than a circle, so a selected filter reads as one object. Enough to read at a
 * glance, not enough to shout.
 */
@Composable
fun CountBadge(count: Int, selected: Boolean) {
    Box(
        modifier = Modifier
            .defaultMinSize(minWidth = 18.dp, minHeight = 18.dp)
            .clip(MaterialTheme.shapes.small)
            // Background before padding, so the tint covers the whole chip and not just
            // the space the digits take up inside it.
            .background(
                if (selected) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.surfaceContainerHighest
                }
            )
            .padding(horizontal = 5.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            count.toString(),
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1,
            color = if (selected) {
                MaterialTheme.colorScheme.onPrimary
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            }
        )
    }
}

/**
 * A short label in a small rounded chip, the same shape family as the filter chips and the
 * count inside them.
 *
 * A row's state belongs here rather than at the end of the line under the name: that line is
 * the package name, which is long, and a suffix bolted onto it is the first thing a narrow
 * screen cuts off leaving a stray separator and no state at all.
 */
/** How much a chip wants to be noticed. */
enum class ChipEmphasis {
    /** A line that says something else entirely, in the theme's neutral. */
    NONE,

    /** A state worth seeing disabled, suspended without shouting it. */
    SOFT,

    /** Something is wrong: the app is not installed any more. */
    WARN,

    /** Came with the system. */
    SYSTEM,

    /** Installed by somebody. */
    USER,

    /** No launcher entry, so nothing on the home screen opens it. */
    HIDDEN
}

/*
 * Three colours the scheme does not have. It has an error red, which means "something is wrong"
 * rather than "this came with the device", and no green or brown at all - and these three chips
 * are facts about an app, not the app being unhappy, so borrowing the error role for one of them
 * would say the wrong thing.
 *
 * Alpha in the literal rather than a colour faded at the call site, so the tint sits over whatever
 * is behind the chip - a card, a sheet, a pressed row - instead of over its own layer. Five
 * parts in ten of the colour and a near-white label, because the first attempt used a low alpha
 * with the same hue as the text: brown at a quarter over a dark card came out as rgb(75,73,75),
 * which is grey, and the label on it could not be read either. The near-white label only works
 * over a dark card: the same tint over a light page is pale, so the light labels below are the
 * dark shades of each hue and the chip picks them from the page it sits on.
 */
/** The room a chip leaves around its label, on each side. */
private val ChipPadding = 8.dp

/**
 * The labels an app row's chip can carry - everything [appStatusChips] and the app detail screen
 * put in one.
 *
 * "Removed, data kept" is deliberately not here. It is a sentence rather than a label, and
 * measuring it would stretch every chip in the list to fit the row of an app that is already
 * gone; left out, that one chip is simply the wider one.
 */
val AppStatusLabels = listOf(
    R.string.manage_status_system,
    R.string.manage_status_user,
    R.string.manage_status_suspended,
    R.string.manage_status_disabled,
    R.string.manage_status_hidden
)

/** The labels an activity row's chip can carry, which is a different set and a different width. */
val ActivityStatusLabels = listOf(
    R.string.activities_launcher,
    R.string.activities_exported,
    R.string.activities_not_exported
)

/**
 * The width a group of status chips is given, measured from the longest label in it.
 *
 * A chip that sizes to its own word makes a column of them ragged: "User" above "Disabled" in
 * the same list are two widths, and the row under them starts somewhere else again. Measuring the
 * group they belong to lines them up without anybody having to know which label is the longest -
 * and the group rather than the whole app, because the activity rows' longest is "Not exported"
 * and sizing the app rows' chips for a word they can never show would cost the app name that
 * space on every row.
 *
 * Measured, rather than a number of dp worked out from the English: the labels are translated,
 * and the longest of them is a different word in every language.
 */
@Composable
fun statusChipMinWidth(labels: List<Int>): Dp {
    val context = LocalContext.current
    val measurer = rememberTextMeasurer()
    val style = MaterialTheme.typography.labelSmall
    val density = LocalDensity.current

    return remember(measurer, style, density) {
        val widest = labels.maxOf { id ->
            measurer.measure(AnnotatedString(context.getString(id)), style).size.width
        }

        with(density) { widest.toDp() } + ChipPadding * 2
    }
}

private val ChipRedSurface = Color(0x4DFF5252)
private val ChipRedLabel = Color(0xFFFFDAD6)
private val ChipRedLabelLight = Color(0xFF8C1D18)
private val ChipGreenSurface = Color(0x4D2E7D32)
private val ChipGreenLabel = Color(0xFFD7F5D9)
private val ChipGreenLabelLight = Color(0xFF1B5E20)
private val ChipBrownSurface = Color(0x4DD7A87E)
private val ChipBrownLabel = Color(0xFFF2DCC8)
private val ChipBrownLabelLight = Color(0xFF5D4037)

@Composable
fun StatusChip(
    text: String,
    modifier: Modifier = Modifier,
    emphasis: ChipEmphasis = ChipEmphasis.NONE,
    /**
     * The width to make this chip at least, from [statusChipMinWidth] for the group it is in.
     *
     * Left null by the chips that are not part of such a group - a count on its own, say - which
     * then size to what they hold.
     */
    minWidth: Dp? = null
) {
    val container = when (emphasis) {
        ChipEmphasis.NONE -> MaterialTheme.colorScheme.surfaceContainerHighest
        ChipEmphasis.SOFT -> MaterialTheme.colorScheme.secondaryContainer
        ChipEmphasis.WARN -> MaterialTheme.colorScheme.errorContainer
        ChipEmphasis.SYSTEM -> ChipRedSurface
        ChipEmphasis.USER -> ChipGreenSurface
        ChipEmphasis.HIDDEN -> ChipBrownSurface
    }
    // On the pure black theme the neutral fill is black too, so the chip blends into the card.
    // It gets the hairline outline the quiet buttons and cards wear instead.
    val outlined = emphasis == ChipEmphasis.NONE && LocalAmoledTheme.current &&
        container == Color.Black
    // The page the chip sits on decides the label, not the system setting: the app's own
    // night mode can differ from it. A light page makes the translucent tint pale, so the
    // near-white label disappears into it and the dark shade of the same hue is used instead.
    val lightTheme = MaterialTheme.colorScheme.surface.luminance() > 0.5f
    val content = when (emphasis) {
        ChipEmphasis.NONE -> MaterialTheme.colorScheme.onSurfaceVariant
        ChipEmphasis.SOFT -> MaterialTheme.colorScheme.onSecondaryContainer
        ChipEmphasis.WARN -> MaterialTheme.colorScheme.onErrorContainer
        ChipEmphasis.SYSTEM -> if (lightTheme) ChipRedLabelLight else ChipRedLabel
        ChipEmphasis.USER -> if (lightTheme) ChipGreenLabelLight else ChipGreenLabel
        ChipEmphasis.HIDDEN -> if (lightTheme) ChipBrownLabelLight else ChipBrownLabel
    }
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall,
        maxLines = 1,
        // Centred in the width the chip was given rather than left where its own text ends, which
        // is the other half of making a column of them line up.
        textAlign = TextAlign.Center,
        color = content,
        modifier = modifier
            .then(if (minWidth != null) Modifier.widthIn(min = minWidth) else Modifier)
            .clip(MaterialTheme.shapes.small)
            .background(container)
            .then(
                if (outlined) {
                    Modifier.border(
                        1.dp,
                        MaterialTheme.colorScheme.outlineVariant,
                        MaterialTheme.shapes.small
                    )
                } else {
                    Modifier
                }
            )
            .padding(horizontal = ChipPadding, vertical = 3.dp)
    )
}

/**
 * The process count on an app's supporting line. It toggles the process rows below the app,
 * so no chevron has to be added beside the switch and shift the row's layout.
 */
@Composable
fun ProcessCountChip(
    count: Int,
    expanded: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .clip(MaterialTheme.shapes.small)
            .background(MaterialTheme.colorScheme.secondaryContainer)
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 3.dp)
    ) {
        Text(
            text = if (expanded) stringResource(R.string.apps_processes_hide_short)
            else pluralStringResource(R.plurals.apps_processes_count, count, count),
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1,
            color = MaterialTheme.colorScheme.onSecondaryContainer
        )
    }
}

/**
 * The key a row in an app list is identified by.
 *
 * The package name on its own is not one. Every list here is built from the packages of *all*
 * users - a work profile, a Secure Folder, an app like Island - so the same name can arrive
 * twice, and a LazyColumn handed two equal keys throws before it draws a single row. That is
 * what a phone with a work profile did to the Apps tab, with the crash naming one of its own
 * packages.
 *
 * The uid is the platform's own answer to "which app, for which user": one application id under
 * one user id, and different for every copy of an app on the device.
 */
fun appRowKey(packageName: String, uid: Int): String = "$packageName#$uid"

/** The key for a row, taken from the package record itself. */
fun PackageInfo.rowKey(): String =
    // A removed package has no uid, so the user it was removed from is the part that keeps two
    // copies from sharing a row key.
    if (this is RemovedPackageInfo) "removed:${firewallKey()}"
    else appRowKey(packageName, applicationInfo?.uid ?: 0)

/** True for the apps in the profile of the person holding the phone, not a work profile. */
fun PackageInfo.isPersonalProfile(): Boolean =
    FirewallKey.userIdOf(firewallKey()) == UserHandleCompat.myUserId()

/**
 * The user a row belongs to, when it is not the one holding the phone, and null when it is.
 *
 * Two rows of the same app are two different grants - one for the app in the work profile and
 * one for the app outside it - so a list that spans users has to say which is which, or it is
 * two identical rows with switches that mean different things.
 */
fun otherUserId(uid: Int, myUserId: Int): Int? =
    UserHandleCompat.getUserId(uid).takeIf { it != myUserId }

/** The package name, with the user it belongs to when that is not the reader's own. */
@Composable
fun PackageInfo.packageLine(): String {
    val other = FirewallKey.userIdOf(firewallKey())
        .takeIf { it != UserHandleCompat.myUserId() }
    return if (other == null) packageName else "$packageName  \u00b7  " +
        stringResource(R.string.app_row_user, other)
}

/** The same line for a row that carries the uid itself rather than a package record. */
@Composable
fun packageLine(packageName: String, uid: Int): String {
    val other = UserHandleCompat.getUserId(uid)
        .takeIf { it != UserHandleCompat.myUserId() }
    return if (other == null) packageName else "$packageName  \u00b7  " +
        stringResource(R.string.app_row_user, other)
}

/**
 * What a row says about the app beside its name.
 *
 * What kind of app it is - system or user, which is a fact about the app that nothing else in the
 * list shows - and what is worth knowing about its state, most actionable first: gone from this
 * user, suspended, disabled, or with no launcher entry. A one-time grant is added last, because it
 * is about the access a row is using rather than about the app itself. Always at least the kind, so
 * a row that says nothing else still says what it is.
 */
fun appStatusChips(
    pi: PackageInfo,
    hidden: Boolean,
    removed: Boolean = false,
    oneTime: Boolean = false
): List<Pair<Int, ChipEmphasis>> {
    if (removed) {
        return listOf(R.string.manage_status_removed to ChipEmphasis.WARN)
    }
    return appStatusChips(pi.applicationInfo, hidden, oneTime)
}

/**
 * The same chips, read from the application record alone. For lists whose rows carry a service
 * or activity record rather than a package record. A missing record is still shown as removed.
 */
fun appStatusChips(
    ai: ApplicationInfo?,
    hidden: Boolean,
    oneTime: Boolean = false
): List<Pair<Int, ChipEmphasis>> {
    if (ai == null) {
        return listOf(R.string.manage_status_removed to ChipEmphasis.WARN)
    }

    val system = ai.flags and ApplicationInfo.FLAG_SYSTEM != 0
    val chips = mutableListOf(
        (if (system) R.string.manage_status_system else R.string.manage_status_user) to
            if (system) ChipEmphasis.SYSTEM else ChipEmphasis.USER
    )
    val flags = ai.flags
    when {
        flags and ApplicationInfo.FLAG_SUSPENDED != 0 ->
            chips += R.string.manage_status_suspended to ChipEmphasis.SOFT

        !ai.enabled -> chips += R.string.manage_status_disabled to ChipEmphasis.SOFT

        hidden -> chips += R.string.manage_status_hidden to ChipEmphasis.HIDDEN
    }
    if (oneTime) chips += R.string.apps_status_one_time to ChipEmphasis.SOFT
    return chips
}

/**
 * The chips of [appStatusChips], side by side on one line under an app's package name.
 *
 * They used to share the package line, and before that sat stacked in a row's trailing slot where
 * they took the width the name needed. Now they get a line of their own, starting from the left
 * under the package name, sized to their own words.
 */
@Composable
fun AppStatusChips(
    pi: PackageInfo,
    hidden: Boolean,
    removed: Boolean = false,
    oneTime: Boolean = false,
    modifier: Modifier = Modifier
) {
    AppStatusChipRow(appStatusChips(pi, hidden, removed, oneTime), modifier)
}

/** The chips of [appStatusChips], for a row that carries an application record instead. */
@Composable
fun AppStatusChips(
    ai: ApplicationInfo?,
    hidden: Boolean,
    oneTime: Boolean = false,
    modifier: Modifier = Modifier
) {
    AppStatusChipRow(appStatusChips(ai, hidden, oneTime), modifier)
}

@Composable
private fun AppStatusChipRow(
    chips: List<Pair<Int, ChipEmphasis>>,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(ChipGap),
        verticalAlignment = Alignment.CenterVertically
    ) {
        chips.forEach { (label, emphasis) ->
            StatusChip(stringResource(label), emphasis = emphasis)
        }
    }
}

/** The gap between two chips on the line under the package name. */
private val ChipGap = 4.dp

/**
 * Everything under an app's name in a list row: the package name on its own line with whatever
 * the row does beside it, and the chips that say what kind of app it is on a line below, from the
 * left.
 *
 * The name used to share its line with the package, chips and control, and a long one wrapped onto
 * a second line to make room - "Root My Galaxy Next" beside a chip and a switch did exactly that.
 * The name is what somebody is looking for, so it has the first line alone. The package and the
 * control share the next line, the package giving way with an ellipsis, and the chips sit under
 * them at the left edge instead of squeezing the package from the right.
 *
 * The package line is capped at 24dp so it stays as short as one holding only a chip. A switch or
 * an icon button is 48dp tall and would otherwise set the line's height and open a wide gap under
 * the name and under the package name; it is centred over the line instead, with its touch area
 * kept.
 */
@Composable
fun AppRowLine(
    text: String,
    modifier: Modifier = Modifier,
    chips: @Composable () -> Unit = {},
    actions: @Composable () -> Unit = {}
) {
    // Equal baselines on purpose: Material's ListItem gives a supporting row whose first and last
    // baseline differ its tall three-line variant (88dp minimum, 12dp padding). Keeping them equal
    // keeps the tighter two-line padding; the row still grows to fit the chips line.
    Layout(
        modifier = modifier.fillMaxWidth(),
        content = {
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = text,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Box(
                        modifier = Modifier
                            .height(AppRowLineMaxHeight)
                            .wrapContentHeight(align = Alignment.CenterVertically, unbounded = true)
                    ) {
                        // Tight: a row can carry two icon buttons and a switch, and each
                        // button already leaves 8dp of air around its own glyph.
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            actions()
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(ChipGap)
                ) {
                    chips()
                }
            }
        }
    ) { measurables, constraints ->
        val placeable = measurables.first().measure(constraints)
        layout(
            width = placeable.width,
            height = placeable.height,
            alignmentLines = mapOf(FirstBaseline to 0, LastBaseline to 0)
        ) {
            placeable.place(0, 0)
        }
    }
}

/** The height the line under an app's name keeps, whatever control sits on it. */
private val AppRowLineMaxHeight = 24.dp

/** The inset every app list gives its cards. */
fun appListPadding(bottom: Dp, extraBottom: Dp = 0.dp): PaddingValues =
    PaddingValues(start = 16.dp, top = 4.dp, end = 16.dp, bottom = bottom + extraBottom)

/** The gap every app list keeps between its cards. */
val AppListSpacing = 8.dp

/**
 * One row of an app list: a card with the app icon, the name, and under it the package line
 * with its control beside it and the status chips on a line below, from the left.
 *
 * Every app list draws its rows here, so the card, the padding, the chip line and the control's
 * place on the package line stay the same from one list to the next. The slots are the
 * differences the lists are allowed to have: [headlineContent] for the name, [chips] for the
 * status chips, the trailing lambda for the control on the package line, [trailingContent] for
 * a widget at the end of the row, and [footer] for extra content inside the card under the row.
 *
 * [modifier] goes on the row itself, which is where a list puts its click handling.
 */
@Composable
fun AppListRow(
    text: String,
    headlineContent: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    leadingContent: (@Composable () -> Unit)? = null,
    chips: @Composable () -> Unit = {},
    trailingContent: (@Composable () -> Unit)? = null,
    cardColor: Color = MaterialTheme.colorScheme.surfaceContainerHigh,
    footer: (@Composable () -> Unit)? = null,
    actions: @Composable () -> Unit = {}
) {
    SegmentedCard(color = cardColor) {
        Column {
            ListItem(
                modifier = modifier,
                leadingContent = leadingContent,
                supportingContent = {
                    AppRowLine(text = text, chips = chips, actions = actions)
                },
                trailingContent = trailingContent,
                shapes = ListItemDefaults.shapes(),
                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                content = headlineContent
            )
            footer?.invoke()
        }
    }
}

/** The size of an icon button on an app row's package line. */
val AppRowActionButtonSize = 40.dp

/**
 * One icon button on an app row's package line. 40dp keeps the glyphs close together
 * and leaves more room for the package name; the touch area still grows to the
 * platform minimum.
 */
@Composable
fun AppRowActionButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable () -> Unit
) {
    IconButton(
        onClick = onClick,
        modifier = modifier.size(AppRowActionButtonSize),
        enabled = enabled,
        content = content
    )
}

/**
 * The search box every app list uses: fully rounded, a magnifier at the start and a clear
 * button once there is something to clear. The caller passes only the query, the hint and
 * whatever modifier its list puts around the box, such as the dim alpha while its gate is off.
 */
@Composable
fun AppSearchField(
    query: String,
    onQuery: (String) -> Unit,
    hint: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    OutlinedTextField(
        value = query,
        onValueChange = onQuery,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .televisionTextInput(MaterialTheme.shapes.extraLarge),
        enabled = enabled,
        placeholder = { Text(hint) },
        leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
        trailingIcon = {
            if (query.isNotEmpty()) {
                IconButton(onClick = { onQuery("") }) {
                    Icon(
                        Icons.Filled.Close,
                        contentDescription = stringResource(android.R.string.cancel)
                    )
                }
            }
        },
        singleLine = true,
        shape = MaterialTheme.shapes.extraLarge,
        colors = OutlinedTextFieldDefaults.colors(
            unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
            focusedBorderColor = MaterialTheme.colorScheme.primary
        )
    )
}

/**
 * One row of filter chips: the same edge inset and gap between chips on every app list.
 * The chips share the width evenly, so every filter stays inside the screen and a long
 * label shrinks inside its own chip rather than clipping at the edge.
 */
@Composable
fun AppFilterRow(
    modifier: Modifier = Modifier,
    content: @Composable RowScope.() -> Unit
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
        content = content
    )
}

/**
 * The same chips when there are more filters than one row can hold: each keeps its own width
 * and the row wraps whole chips onto the next line, so every chip still stays inside the
 * screen.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AppFilterFlowRow(
    modifier: Modifier = Modifier,
    content: @Composable FlowRowScope.() -> Unit
) {
    FlowRow(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        content = content
    )
}

/** Centred content for the states that aren't a list. */
@Composable
fun CenteredMessage(content: @Composable ColumnScope.() -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(32.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, content = content)
    }
}

@Composable
fun AppIcon(pi: PackageInfo) {
    val context = LocalContext.current
    val icon = remember(pi.packageName) {
        runCatching { pi.applicationInfo!!.loadIcon(context.packageManager) }.getOrNull()
    }
    AppIcon(icon)
}

/**
 * The icon for a package that has no [PackageInfo] to hand an app that is only listed by
 * name, or one whose application record is gone because it is no longer installed.
 */
@Composable
fun AppIcon(packageName: String) {
    val context = LocalContext.current
    val icon = remember(packageName) {
        runCatching { context.packageManager.getApplicationIcon(packageName) }.getOrNull()
    }
    AppIcon(icon)
}

@Composable
private fun AppIcon(drawable: android.graphics.drawable.Drawable?) {
    val bitmap by produceState<ImageBitmap?>(null, drawable) {
        value = withContext(Dispatchers.IO) {
            runCatching { drawable?.toBitmap(96, 96)?.asImageBitmap() }.getOrNull()
        }
    }
    if (bitmap != null) {
        Image(bitmap = bitmap!!, contentDescription = null, modifier = Modifier.size(40.dp))
    } else {
        Spacer(modifier = Modifier.size(40.dp))
    }
}
