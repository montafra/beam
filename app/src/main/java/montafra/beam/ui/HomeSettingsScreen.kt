package montafra.beam.ui

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import montafra.beam.R
import montafra.beam.historyClearReq
import montafra.beam.historyDayOptions
import montafra.beam.settingsName
import montafra.beam.settingsUpdateInd
import montafra.beam.ui.theme.BeamCard
import montafra.beam.ui.theme.CardGap
import montafra.beam.ui.theme.LocalCardSpacing
import montafra.beam.ui.theme.cardShapeBottom
import montafra.beam.ui.theme.cardShapeMiddle
import montafra.beam.ui.theme.cardShapeSingle
import montafra.beam.ui.theme.cardShapeTop

/** Height of one row in the card-order list; fixed, so a drag can work out the slot it is over. */
private val OrderRowHeight = 64.dp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeSettingsScreen(navController: BeamNavController) {
    val context = LocalContext.current
    val haptic = LocalTapHaptics.current
    val prefs = remember { context.getSharedPreferences(settingsName, Context.MODE_PRIVATE) }

    var heroUnit by remember { mutableStateOf(prefs.heroUnit()) }
    // Read once: it is set on the Workarounds page, so it can't change while this one is open.
    val fahrenheit = remember { prefs.getBoolean("useFahrenheit", false) }
    var heroBacklight by remember { mutableStateOf(prefs.getBoolean("heroBacklight", true)) }
    var showChargeLevel by remember { mutableStateOf(prefs.getBoolean("showChargeLevel", true)) }
    var keepScreenOn by remember { mutableStateOf(prefs.getBoolean("keepScreenOn", false)) }
    var layout by remember { mutableStateOf(prefs.statsLayout()) }
    var historyDays by remember { mutableIntStateOf(prefs.historyDays()) }
    var confirmClear by rememberSaveable { mutableStateOf(false) }

    SettingsScaffold(
        title = stringResource(R.string.home),
        onBack = { navController.popBackStack() },
    ) {
        item { Spacer(Modifier.height(4.dp)) }
        item {
            SubLabel(stringResource(R.string.customization))
            Spacer(Modifier.height(8.dp))
            BeamCard(modifier = Modifier.fillMaxWidth(), shape = cardShapeTop()) {
                var unitMenuExpanded by remember { mutableStateOf(false) }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            unitMenuExpanded = true
                        }
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.heroUnit), style = MaterialTheme.typography.bodyLarge)
                        Text(
                            stringResource(R.string.heroUnitDesc),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Box(modifier = Modifier.padding(start = 16.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                heroUnit.symbol(fahrenheit),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                            )
                            Icon(
                                painter = painterResource(R.drawable.ico_arrow_drop_down),
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        DropdownMenu(
                            expanded = unitMenuExpanded,
                            onDismissRequest = { unitMenuExpanded = false },
                        ) {
                            HeroUnit.entries.forEach { unit ->
                                DropdownMenuItem(
                                    text = { Text(stringResource(unit.labelRes)) },
                                    // Energy is listed twice (Wh and Ah): the unit tells them apart.
                                    trailingIcon = { Text(unit.symbol(fahrenheit)) },
                                    onClick = {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        heroUnit = unit
                                        // No broadcast: home listens for the change, and the hero
                                        // widget picks it up with the next battery broadcast.
                                        prefs.edit().putString("heroUnit", unit.key).commit()
                                        unitMenuExpanded = false
                                    },
                                )
                            }
                        }
                    }
                }
            }
            CardGap()
            BeamCard(modifier = Modifier.fillMaxWidth(), shape = cardShapeMiddle()) {
                ToggleSettingRow(
                    title = stringResource(R.string.heroBacklight),
                    description = stringResource(R.string.heroBacklightDesc),
                    checked = heroBacklight,
                    onCheckedChange = {
                        heroBacklight = it
                        prefs.edit().putBoolean("heroBacklight", it).commit()
                    },
                )
            }
            CardGap()
            BeamCard(modifier = Modifier.fillMaxWidth(), shape = cardShapeMiddle()) {
                ToggleSettingRow(
                    title = stringResource(R.string.chargeLevel),
                    description = stringResource(R.string.heroChargeLevelDesc),
                    checked = showChargeLevel,
                    onCheckedChange = {
                        showChargeLevel = it
                        prefs.edit().putBoolean("showChargeLevel", it).commit()
                    },
                )
            }
            CardGap()
            BeamCard(modifier = Modifier.fillMaxWidth(), shape = cardShapeBottom()) {
                ToggleSettingRow(
                    title = stringResource(R.string.keepScreenOn),
                    description = stringResource(R.string.keepScreenOnDesc),
                    checked = keepScreenOn,
                    onCheckedChange = {
                        keepScreenOn = it
                        prefs.edit().putBoolean("keepScreenOn", it).commit()
                    },
                )
            }
        }
        item {
            SubLabel(stringResource(R.string.statsCards))
            Spacer(Modifier.height(8.dp))
            StatsCardOrderList(
                layout = layout,
                onChange = {
                    layout = it
                    prefs.saveStatsLayout(it)
                },
            )
        }
        item {
            SubLabel(stringResource(R.string.statsHistory))
            Spacer(Modifier.height(8.dp))
            BeamCard(modifier = Modifier.fillMaxWidth(), shape = cardShapeTop()) {
                // Too many choices for a segmented row: a menu, like the font picker in Theme.
                var lengthMenuExpanded by remember { mutableStateOf(false) }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            lengthMenuExpanded = true
                        }
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.historyLength), style = MaterialTheme.typography.bodyLarge)
                        Text(
                            stringResource(R.string.historyLengthDesc),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Box(modifier = Modifier.padding(start = 16.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                pluralStringResource(R.plurals.historyDaysCount, historyDays, historyDays),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                            )
                            Icon(
                                painter = painterResource(R.drawable.ico_arrow_drop_down),
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        DropdownMenu(
                            expanded = lengthMenuExpanded,
                            onDismissRequest = { lengthMenuExpanded = false },
                        ) {
                            historyDayOptions.forEach { days ->
                                DropdownMenuItem(
                                    text = { Text(pluralStringResource(R.plurals.historyDaysCount, days, days)) },
                                    onClick = {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        historyDays = days
                                        prefs.edit().putInt("historyDays", days).commit()
                                        // The service owns the file and trims it to the new length.
                                        context.sendBroadcast(
                                            Intent(settingsUpdateInd).setPackage(context.packageName)
                                        )
                                        lengthMenuExpanded = false
                                    },
                                )
                            }
                        }
                    }
                }
            }
            CardGap()
            BeamCard(modifier = Modifier.fillMaxWidth(), shape = cardShapeBottom()) {
                ListItem(
                    headlineContent = { Text(stringResource(R.string.clearHistory)) },
                    supportingContent = { Text(stringResource(R.string.clearHistoryDesc)) },
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    modifier = Modifier.clickable {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        confirmClear = true
                    },
                )
            }
            Spacer(Modifier.height(8.dp))
            Text(
                stringResource(R.string.historyNote),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
        }
        item { Spacer(Modifier.height(16.dp)) }
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text(stringResource(R.string.clearHistory)) },
            text = { Text(stringResource(R.string.clearHistoryConfirm)) },
            confirmButton = {
                TextButton(onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    // The service is the file's only writer, so it does the deleting.
                    context.sendBroadcast(Intent(historyClearReq).setPackage(context.packageName))
                    confirmClear = false
                }) { Text(stringResource(R.string.delete)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmClear = false }) {
                    Text(stringResource(android.R.string.cancel))
                }
            },
        )
    }
}

/**
 * The statistics cards as a stacked group, one row each: a switch to show or hide the card, and a
 * handle to drag it into place (or a long press anywhere on the row). The order changes live as
 * the dragged row passes the middle of its neighbour; accessibility gets move up/down actions.
 */
@Composable
private fun StatsCardOrderList(layout: StatsLayout, onChange: (StatsLayout) -> Unit) {
    val haptic = LocalSilentHaptics.current
    val tapHaptic = LocalTapHaptics.current
    val density = LocalDensity.current
    val slotPx = with(density) { (OrderRowHeight + LocalCardSpacing.current.stack).toPx() }
    val current by rememberUpdatedState(layout)
    val currentOnChange by rememberUpdatedState(onChange)
    var dragging by remember { mutableStateOf<StatsCard?>(null) }
    var dragOffset by remember { mutableFloatStateOf(0f) }
    val moveUp = stringResource(R.string.moveUp)
    val moveDown = stringResource(R.string.moveDown)

    fun move(card: StatsCard, by: Int): Boolean {
        val from = current.order.indexOf(card)
        val to = from + by
        if (from < 0 || to !in current.order.indices) return false
        currentOnChange(current.moved(from, to))
        return true
    }

    // Shared by the handle (drags at once) and the row (drags after a long press).
    fun onDragStart(card: StatsCard) {
        dragging = card
        dragOffset = 0f
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
    }
    fun onDragBy(card: StatsCard, dy: Float) {
        dragOffset += dy
        // Swap with a neighbour once the row is more than halfway over it, then carry on from
        // the new slot so the row stays under the finger.
        if (dragOffset > slotPx / 2f && move(card, 1)) {
            dragOffset -= slotPx
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        } else if (dragOffset < -slotPx / 2f && move(card, -1)) {
            dragOffset += slotPx
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        }
    }
    fun onDragEnd() {
        dragging = null
        dragOffset = 0f
    }

    Column {
        layout.order.forEachIndexed { i, card ->
            if (i > 0) CardGap()
            // Keyed by card, so a swap moves the dragged row's node (and its running gesture)
            // along with it instead of handing its slot to the neighbour.
            key(card) {
                val shape = when {
                    layout.order.size == 1 -> cardShapeSingle()
                    i == 0 -> cardShapeTop()
                    i == layout.order.lastIndex -> cardShapeBottom()
                    else -> cardShapeMiddle()
                }
                val isDragged = dragging == card
                val visible = card !in layout.hidden
                BeamCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .zIndex(if (isDragged) 1f else 0f)
                        .graphicsLayer {
                            if (isDragged) {
                                translationY = dragOffset
                                scaleX = 1.02f
                                scaleY = 1.02f
                                shadowElevation = 8.dp.toPx()
                                this.shape = shape
                            }
                        }
                        .pointerInput(card) {
                            detectDragGesturesAfterLongPress(
                                onDragStart = { onDragStart(card) },
                                onDragEnd = { onDragEnd() },
                                onDragCancel = { onDragEnd() },
                            ) { change, amount ->
                                change.consume()
                                onDragBy(card, amount.y)
                            }
                        }
                        .semantics {
                            customActions = listOf(
                                CustomAccessibilityAction(moveUp) { move(card, -1) },
                                CustomAccessibilityAction(moveDown) { move(card, 1) },
                            )
                        },
                    shape = shape,
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(OrderRowHeight)
                            .toggleable(value = visible, role = Role.Switch) {
                                // A long press that started a drag (even one that never moved) ends
                                // in a release this sees before the drag does; that is not a tap.
                                if (dragging != null) return@toggleable
                                tapHaptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                currentOnChange(current.withVisible(card, it))
                            }
                            .padding(end = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(OrderRowHeight)
                                .pointerInput(card) {
                                    detectDragGestures(
                                        onDragStart = { onDragStart(card) },
                                        onDragEnd = { onDragEnd() },
                                        onDragCancel = { onDragEnd() },
                                    ) { change, amount ->
                                        change.consume()
                                        onDragBy(card, amount.y)
                                    }
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ico_drag_handle),
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Text(
                            stringResource(card.titleRes),
                            style = MaterialTheme.typography.bodyLarge,
                            modifier = Modifier.weight(1f),
                        )
                        Switch(
                            checked = visible,
                            onCheckedChange = null,
                        )
                    }
                }
            }
        }
    }
}
