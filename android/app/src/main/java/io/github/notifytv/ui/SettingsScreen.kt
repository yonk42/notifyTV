package io.github.notifytv.ui

import android.text.format.DateUtils
import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.tv.material3.Button
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Icon
import androidx.tv.material3.ListItem
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Switch
import androidx.tv.material3.Text
import io.github.notifytv.BuildConfig
import io.github.notifytv.R
import io.github.notifytv.model.OverlayPosition
import io.github.notifytv.model.OverlaySize
import io.github.notifytv.model.PairedClient

const val PROJECT_URL = "https://github.com/yonk42/notifyTV"

/** Callbacks the settings screen can trigger. */
data class SettingsActions(
    val onCycleDuration: () -> Unit = {},
    val onCyclePosition: () -> Unit = {},
    val onCycleSize: () -> Unit = {},
    val onSendTest: () -> Unit = {},
    val onAllowPairingChange: (Boolean) -> Unit = {},
    val onRevoke: (String) -> Unit = {},
    val onGrantOverlay: () -> Unit = {},
)

/** Two panes: status on the left, settings list on the right. D-pad friendly, dark. */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun SettingsScreen(state: SettingsUiState, actions: SettingsActions, modifier: Modifier = Modifier) {
    var revokeTarget by remember { mutableStateOf<PairedClient?>(null) }
    val initialFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { initialFocus.requestFocusWhenReady() }

    CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onBackground) {
    Row(
        modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(horizontal = 48.dp, vertical = 27.dp),
        horizontalArrangement = Arrangement.spacedBy(40.dp),
    ) {
        StatusPane(state, actions, initialFocus.takeUnless { state.overlayGranted }, Modifier.weight(0.4f).fillMaxSize())
        LazyColumn(
            Modifier.weight(0.6f).fillMaxSize(),
            contentPadding = PaddingValues(vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            item { SectionTitle(stringResource(R.string.section_display)) }
            item {
                val s = state.settings
                SettingRow(
                    stringResource(R.string.setting_duration),
                    stringResource(R.string.setting_duration_value, s.defaultDurationSeconds),
                    actions.onCycleDuration,
                    Modifier.focusRequesterIf(state.overlayGranted, initialFocus),
                )
            }
            item { SettingRow(stringResource(R.string.setting_position), label(state.settings.position), actions.onCyclePosition) }
            item { SettingRow(stringResource(R.string.setting_size), label(state.settings.size), actions.onCycleSize) }
            item {
                Button(onClick = actions.onSendTest, modifier = Modifier.padding(top = 8.dp)) {
                    Text(stringResource(R.string.action_test))
                }
            }

            item { SectionTitle(stringResource(R.string.section_pairing), Modifier.padding(top = 20.dp)) }
            item {
                ListItem(
                    selected = false,
                    onClick = { actions.onAllowPairingChange(!state.settings.allowPairing) },
                    headlineContent = { Text(stringResource(R.string.setting_allow_pairing)) },
                    supportingContent = { Text(stringResource(R.string.pairing_help)) },
                    trailingContent = { Switch(checked = state.settings.allowPairing, onCheckedChange = null) },
                )
            }
            if (state.clients.isEmpty()) {
                item {
                    Text(
                        stringResource(R.string.paired_none),
                        Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                items(state.clients, key = { it.id }) { client ->
                    ListItem(
                        selected = false,
                        onClick = { revokeTarget = client },
                        headlineContent = { Text(client.name) },
                        supportingContent = { Text(clientDetails(client)) },
                    )
                }
            }

            item { SectionTitle(stringResource(R.string.section_about), Modifier.padding(top = 20.dp)) }
            item {
                ListItem(
                    selected = false,
                    onClick = {},
                    headlineContent = { Text(stringResource(R.string.about_version, BuildConfig.VERSION_NAME)) },
                    supportingContent = { Text(PROJECT_URL) },
                )
            }
        }
    }
    }

    revokeTarget?.let { client ->
        ConfirmRevokeDialog(
            client = client,
            onConfirm = { actions.onRevoke(client.id); revokeTarget = null },
            onDismiss = { revokeTarget = null },
        )
    }
}

@Composable
private fun label(position: OverlayPosition): String = stringResource(
    when (position) {
        OverlayPosition.TOP_END -> R.string.position_top_end
        OverlayPosition.TOP_START -> R.string.position_top_start
        OverlayPosition.BOTTOM_END -> R.string.position_bottom_end
        OverlayPosition.BOTTOM_START -> R.string.position_bottom_start
    },
)

@Composable
private fun label(size: OverlaySize): String = stringResource(
    when (size) {
        OverlaySize.SMALL -> R.string.size_small
        OverlaySize.MEDIUM -> R.string.size_medium
        OverlaySize.LARGE -> R.string.size_large
    },
)

/** Focus can only be requested once the target is attached, which may take a frame or two. */
private suspend fun FocusRequester.requestFocusWhenReady() {
    repeat(5) {
        if (runCatching { requestFocus() }.isSuccess) return
        withFrameNanos { }
    }
}

private fun Modifier.focusRequesterIf(enabled: Boolean, requester: FocusRequester) =
    if (enabled) focusRequester(requester) else this

@Composable
private fun clientDetails(client: PairedClient): String {
    val flags = DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH
    val context = androidx.compose.ui.platform.LocalContext.current
    val paired = DateUtils.formatDateTime(context, client.createdAtMillis, flags or DateUtils.FORMAT_SHOW_YEAR)
    val lastUsed = client.lastSeenMillis?.let { DateUtils.formatDateTime(context, it, flags or DateUtils.FORMAT_SHOW_TIME) }
        ?: stringResource(R.string.paired_never_used)
    return stringResource(R.string.paired_details, paired, lastUsed)
}

@Composable
private fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        modifier.padding(start = 16.dp, top = 4.dp, bottom = 4.dp),
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
    )
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun SettingRow(title: String, value: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    ListItem(
        selected = false,
        onClick = onClick,
        modifier = modifier,
        headlineContent = { Text(title) },
        trailingContent = { Text(value, style = MaterialTheme.typography.bodyLarge) },
    )
}

@Composable
private fun StatusPane(state: SettingsUiState, actions: SettingsActions, grantFocus: FocusRequester?, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    Column(modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Box(Modifier.size(48.dp).background(colors.primary, RoundedCornerShape(50)), contentAlignment = Alignment.Center) {
                Icon(painterResource(R.drawable.ic_notif_default), null, Modifier.size(28.dp), tint = colors.onPrimary)
            }
            Text(
                stringResource(R.string.app_name),
                style = MaterialTheme.typography.displaySmall,
                fontWeight = FontWeight.Medium,
            )
        }
        if (state.deviceName.isNotBlank()) {
            Text(state.deviceName, style = MaterialTheme.typography.titleMedium, color = colors.onSurfaceVariant)
        }

        Column(Modifier.padding(top = 20.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            val server = state.server
            when {
                server.error != null ->
                    Text(stringResource(R.string.status_error, server.error), color = colors.error, style = MaterialTheme.typography.bodyLarge)
                !server.running || server.addresses.isEmpty() ->
                    Text(stringResource(R.string.status_starting), color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge)
                else -> {
                    Text(stringResource(R.string.status_listening), color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                    server.addresses.forEach {
                        Text(
                            stringResource(R.string.status_listening_url, it, server.port),
                            style = MaterialTheme.typography.titleMedium,
                            fontFamily = FontFamily.Monospace,
                        )
                    }
                }
            }
        }

        Column(Modifier.padding(top = 20.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            val ok = state.overlayGranted
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(Modifier.size(10.dp).background(if (ok) Color(0xFF81C995) else Color(0xFFF28B82), RoundedCornerShape(50)))
                Text(
                    stringResource(if (ok) R.string.status_overlay_granted else R.string.status_overlay_missing),
                    style = MaterialTheme.typography.titleSmall,
                )
            }
            if (!ok) {
                Text(
                    stringResource(R.string.status_overlay_missing_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
                Button(
                    onClick = actions.onGrantOverlay,
                    modifier = Modifier.padding(top = 6.dp).let { if (grantFocus != null) it.focusRequester(grantFocus) else it },
                ) { Text(stringResource(R.string.status_overlay_button)) }
                if (state.showAdbHint) {
                    Text(stringResource(R.string.status_overlay_adb), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                    Text(
                        stringResource(R.string.status_overlay_adb_command),
                        Modifier.background(colors.surfaceVariant, RoundedCornerShape(8.dp)).padding(10.dp).fillMaxWidth(),
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.sp,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun ConfirmRevokeDialog(client: PairedClient, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    val cancelFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { cancelFocus.requestFocusWhenReady() }
    Dialog(onDismissRequest = onDismiss) {
        Surface(shape = RoundedCornerShape(24.dp), colors = androidx.tv.material3.SurfaceDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
            Column(Modifier.padding(28.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.revoke_title, client.name), style = MaterialTheme.typography.headlineSmall)
                Text(stringResource(R.string.revoke_message), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Button(onClick = onDismiss, modifier = Modifier.focusRequester(cancelFocus)) { Text(stringResource(R.string.revoke_cancel)) }
                    Button(onClick = onConfirm) { Text(stringResource(R.string.revoke_confirm)) }
                }
            }
        }
    }
}
