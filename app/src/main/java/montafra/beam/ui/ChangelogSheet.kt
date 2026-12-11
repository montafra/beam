package montafra.beam.ui

import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import montafra.beam.R
import montafra.beam.ui.theme.BeamCard
import montafra.beam.ui.theme.CardGap
import montafra.beam.ui.theme.cardShapeBottom
import montafra.beam.ui.theme.cardShapeMiddle
import montafra.beam.ui.theme.cardShapeSingle
import montafra.beam.ui.theme.cardShapeTop

data class ChangelogEntry(val versionCode: Int, val versionName: String, val body: String)

fun loadChangelogs(context: Context, sinceVersionCode: Int, currentVersionCode: Int): List<ChangelogEntry> {
    val assetMgr = context.assets
    val locale = context.resources.configuration.locales[0].language
    val lang = listOf(locale, "en").firstOrNull { tag ->
        runCatching { assetMgr.list("changelogs/$tag") }.getOrNull()?.isNotEmpty() == true
    } ?: return emptyList()
    val files = assetMgr.list("changelogs/$lang") ?: return emptyList()
    return files
        .mapNotNull { name ->
            val code = name.removeSuffix(".txt").toIntOrNull() ?: return@mapNotNull null
            if (code <= sinceVersionCode || code > currentVersionCode) return@mapNotNull null
            val raw = runCatching {
                assetMgr.open("changelogs/$lang/$name").bufferedReader().use { it.readText() }
            }.getOrNull() ?: return@mapNotNull null
            val lines = raw.lines()
            ChangelogEntry(
                versionCode = code,
                versionName = lines.firstOrNull()?.trim().orEmpty(),
                body = lines.drop(1).joinToString("\n").trim(),
            )
        }
        .sortedByDescending { it.versionCode }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChangelogSheet(entries: List<ChangelogEntry>, onDismiss: () -> Unit) {
    val sheetState = rememberModalBottomSheetState()
    // Which updates are open, by versionCode. Only the latest (entries are newest first) starts
    // open; the rest open and close independently of each other.
    val expanded = remember(entries) {
        mutableStateMapOf<Int, Boolean>().apply {
            entries.firstOrNull()?.let { put(it.versionCode, true) }
        }
    }
    BeamSheet(
        onDismiss = onDismiss,
        sheetState = sheetState,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(
                painter = painterResource(R.drawable.ico_info),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(24.dp),
            )
            Text(
                text = stringResource(R.string.whatsNew),
                style = MaterialTheme.typography.titleLarge,
            )
        }
        Spacer(Modifier.height(8.dp))
        Column(modifier = Modifier.padding(horizontal = 16.dp)) {
            entries.forEachIndexed { index, entry ->
                if (index > 0) CardGap()
                ChangelogCard(
                    entry = entry,
                    isLatest = index == 0,
                    expanded = expanded[entry.versionCode] == true,
                    onToggle = { expanded[entry.versionCode] = expanded[entry.versionCode] != true },
                    shape = when {
                        entries.size == 1 -> cardShapeSingle()
                        index == 0 -> cardShapeTop()
                        index == entries.lastIndex -> cardShapeBottom()
                        else -> cardShapeMiddle()
                    },
                )
            }
        }
        Spacer(Modifier.height(16.dp))
    }
}

/** One update: its version (and a "Latest" tag on the newest) as a header that opens its notes. */
@Composable
private fun ChangelogCard(
    entry: ChangelogEntry,
    isLatest: Boolean,
    expanded: Boolean,
    onToggle: () -> Unit,
    shape: Shape,
) {
    CollapsibleCard(
        expanded = expanded,
        onToggle = onToggle,
        shape = shape,
        header = {
            Text(
                text = stringResource(
                    R.string.changelogVersion,
                    entry.versionName.ifEmpty { entry.versionCode.toString() },
                ),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary,
            )
            if (isLatest) {
                Spacer(Modifier.width(8.dp))
                Box(
                    modifier = Modifier
                        .background(MaterialTheme.colorScheme.primaryContainer, CircleShape)
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                ) {
                    Text(
                        text = stringResource(R.string.changelogLatest),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                }
            }
        },
    ) {
        Text(
            text = entry.body,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
        )
    }
}

/**
 * A card whose [header] opens and closes [content] below it, with a chevron at the end of the
 * header that turns to match. Shared by the What's New and open-source licenses sheets.
 */
@Composable
internal fun CollapsibleCard(
    expanded: Boolean,
    onToggle: () -> Unit,
    shape: Shape,
    header: @Composable RowScope.() -> Unit,
    content: @Composable () -> Unit,
) {
    val haptic = LocalTapHaptics.current
    // ico_chevron_right turned to point down while closed and up while open.
    val chevronRotation by animateFloatAsState(if (expanded) -90f else 90f, label = "collapsibleChevron")
    BeamCard(
        modifier = Modifier.fillMaxWidth(),
        shape = shape,
    ) {
        // The whole card is the toggle, content included, so an open one closes from anywhere on
        // it. Inside the card rather than on it, so the ripple is clipped to the card's shape.
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clickable {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onToggle()
                },
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    content = header,
                )
                Spacer(Modifier.width(8.dp))
                Icon(
                    painter = painterResource(R.drawable.ico_chevron_right),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.rotate(chevronRotation),
                )
            }
            AnimatedVisibility(
                visible = expanded,
                enter = expandVertically(tween(300)) + fadeIn(tween(300)),
                exit = shrinkVertically(tween(220)) + fadeOut(tween(180)),
            ) {
                content()
            }
        }
    }
}
