package montafra.beam.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MultiChoiceSegmentedButtonRow
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import montafra.beam.R
import montafra.beam.settingsName
import montafra.beam.settingsUpdateInd
import montafra.beam.ui.theme.BeamCard
import montafra.beam.ui.theme.CardGap
import montafra.beam.ui.theme.LocalCardSpacing
import montafra.beam.ui.theme.cardShapeBottom
import montafra.beam.ui.theme.cardShapeMiddle
import montafra.beam.ui.theme.cardShapeSingle
import montafra.beam.ui.theme.cardShapeTop

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NotificationSettingsScreen(navController: BeamNavController) {
    val context = LocalContext.current
    val haptic = LocalTapHaptics.current
    val prefs = remember { context.getSharedPreferences(settingsName, Context.MODE_PRIVATE) }

    var indicatorEntries by remember {
        mutableStateOf(prefs.getStringSet("indicatorEntries", null) ?: emptySet())
    }
    var notificationIndicator by remember {
        mutableStateOf(prefs.getString("notificationIndicator", "W") ?: "W")
    }
    var showTimeToFull by remember { mutableStateOf(prefs.getBoolean("showTimeToFull", true)) }
    var showScreenTimeInNotification by remember {
        mutableStateOf(prefs.getBoolean("showScreenTimeInNotification", false))
    }
    val useFahrenheit = remember { prefs.getBoolean("useFahrenheit", false) }

    fun saveIndicatorEntries() {
        prefs.edit().putStringSet("indicatorEntries", indicatorEntries).commit()
        context.sendBroadcast(Intent().setPackage(context.packageName).setAction(settingsUpdateInd))
    }

    fun saveNotificationIndicator() {
        prefs.edit().putString("notificationIndicator", notificationIndicator).commit()
        context.sendBroadcast(Intent().setPackage(context.packageName).setAction(settingsUpdateInd))
    }

    SettingsScaffold(
        title = stringResource(R.string.notification),
        onBack = { navController.popBackStack() },
    ) {
            item { Spacer(Modifier.height(4.dp)) }
            item {
                BeamCard(
                    modifier = Modifier.fillMaxWidth(),
                    shape = cardShapeSingle(),
                ) {
                    ListItem(
                        headlineContent = { Text(stringResource(R.string.alarms)) },
                        supportingContent = { Text(stringResource(R.string.alarmsShortDesc)) },
                        leadingContent = {
                            Icon(
                                painter = painterResource(R.drawable.ico_alarm),
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(24.dp),
                            )
                        },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                        modifier = Modifier.clickable {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            navController.navigate("settings/alarms")
                        },
                    )
                }
            }
            item {
                val metricLabels = remember(useFahrenheit) {
                    listOf("W", "A", "Ah", if (useFahrenheit) "°F" else "°C", "V", "Wh", "%")
                }
                val metricKeys   = remember { listOf("W", "A", "Ah", "C",  "V", "Wh", "%") }
                SubLabel(stringResource(R.string.notificationIcon))
                Spacer(Modifier.height(8.dp))
                SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                    metricKeys.forEachIndexed { i, key ->
                        SegmentedButton(
                            selected = notificationIndicator == key,
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                notificationIndicator = key
                                saveNotificationIndicator()
                                if (key in indicatorEntries) {
                                    indicatorEntries = indicatorEntries - key
                                    saveIndicatorEntries()
                                }
                            },
                            shape = SegmentedButtonDefaults.itemShape(i, metricKeys.size),
                            label = { SegmentedLabel(metricLabels[i]) },
                        )
                    }
                }
                Spacer(Modifier.height(LocalCardSpacing.current.group))
                SubLabel(stringResource(R.string.statusBarIndicator))
                Spacer(Modifier.height(8.dp))
                // The unit taken by the icon is disabled here and always unchecked, but M3's
                // disabled-unchecked label is full onSurface, so it looked selectable; fade it
                // like any other disabled control.
                val entryColors = SegmentedButtonDefaults.colors(
                    disabledInactiveContentColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f),
                )
                MultiChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                    metricKeys.forEachIndexed { i, key ->
                        SegmentedButton(
                            checked = key in indicatorEntries,
                            onCheckedChange = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                indicatorEntries = if (key in indicatorEntries)
                                    indicatorEntries - key
                                else
                                    indicatorEntries + key
                                saveIndicatorEntries()
                            },
                            enabled = notificationIndicator != key,
                            colors = entryColors,
                            shape = SegmentedButtonDefaults.itemShape(i, metricKeys.size),
                            label = { SegmentedLabel(metricLabels[i]) },
                        )
                    }
                }
            }
            item {
                BeamCard(
                    modifier = Modifier.fillMaxWidth(),
                    shape = cardShapeTop(radius = 16.dp),
                ) {
                    ToggleSettingRow(
                        title = stringResource(R.string.showTimeToFull),
                        description = stringResource(R.string.showTimeToFullDesc),
                        checked = showTimeToFull,
                        onCheckedChange = {
                            showTimeToFull = it
                            prefs.edit().putBoolean("showTimeToFull", it).commit()
                            context.sendBroadcast(
                                Intent().setPackage(context.packageName).setAction(settingsUpdateInd)
                            )
                        },
                    )
                }
                CardGap()
                BeamCard(
                    modifier = Modifier.fillMaxWidth(),
                    shape = cardShapeMiddle(),
                ) {
                    ToggleSettingRow(
                        title = stringResource(R.string.screenTime),
                        description = stringResource(R.string.screenTimeShowInNotificationDesc),
                        checked = showScreenTimeInNotification,
                        onCheckedChange = {
                            showScreenTimeInNotification = it
                            prefs.edit().putBoolean("showScreenTimeInNotification", it).commit()
                            context.sendBroadcast(
                                Intent().setPackage(context.packageName).setAction(settingsUpdateInd)
                            )
                        },
                    )
                }
                CardGap()
                BeamCard(
                    modifier = Modifier.fillMaxWidth(),
                    shape = cardShapeBottom(radius = 16.dp),
                ) {
                    ListItem(
                        headlineContent = { Text(stringResource(R.string.systemNotificationSettings)) },
                        supportingContent = { Text(stringResource(R.string.systemNotificationSettingsDesc)) },
                        trailingContent = {
                            Icon(
                                painter = painterResource(R.drawable.ico_open_in_new),
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(24.dp),
                            )
                        },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                        modifier = Modifier.clickable {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            try {
                                context.startActivity(
                                    Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                                        .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                                )
                            } catch (_: Exception) {
                                context.startActivity(
                                    Intent(
                                        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                        Uri.fromParts("package", context.packageName, null),
                                    )
                                )
                            }
                        },
                    )
                }
            }
            item { Spacer(Modifier.height(16.dp)) }
    }
}
