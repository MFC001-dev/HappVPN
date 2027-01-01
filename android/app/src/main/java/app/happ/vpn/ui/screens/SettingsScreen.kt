package app.happ.vpn.ui.screens

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.IconButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.happ.vpn.R
import app.happ.vpn.core.DeviceId
import app.happ.vpn.core.GroupMode
import app.happ.vpn.core.LogLevel
import app.happ.vpn.core.NodeSortOrder
import app.happ.vpn.core.RoutingMode
import app.happ.vpn.core.Settings
import app.happ.vpn.net.Lan
import app.happ.vpn.ui.MainViewModel
import app.happ.vpn.ui.components.MonoDivider
import app.happ.vpn.ui.components.MonoField
import app.happ.vpn.ui.components.MonoPrimaryButton
import app.happ.vpn.ui.components.MonoSectionLabel
import app.happ.vpn.ui.components.MonoSecondaryButton
import app.happ.vpn.ui.components.MonochromeSwitchColors
import app.happ.vpn.ui.components.Muted
import app.happ.vpn.ui.icons.ChevronIcon
import app.happ.vpn.ui.theme.Mono
import app.happ.vpn.ui.theme.MonoSize
import java.util.Locale

/**
 * Routing, network, app settings. Every edit writes straight through to [app.happ.vpn.data.AppSettings];
 * only the text fields keep local state so typing does not fight the store.
 */
@Composable
fun SettingsScreen(viewModel: MainViewModel, onBack: () -> Unit, onOpenLogs: () -> Unit) {
    val context = LocalContext.current
    val settings by viewModel.settings.collectAsStateWithLifecycle()

    var bootstrapDns by remember { mutableStateOf(settings.bootstrapDns) }
    var remoteDns by remember { mutableStateOf(settings.remoteDns) }
    var mtuText by remember { mutableStateOf(settings.mtu.toString()) }
    var tunAddress4 by remember { mutableStateOf(settings.tunAddress4) }
    var tunAddress6 by remember { mutableStateOf(settings.tunAddress6) }
    var deviceIdText by remember { mutableStateOf(settings.deviceId) }

    Column(Modifier.fillMaxSize().background(Mono.Black)) {
        ScreenHeader(stringResource(R.string.settings_title), onBack)

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            SplitTunnelSection(viewModel, settings)
            MonoSectionLabel(stringResource(R.string.section_routing))
            EnumSetting(
                label = stringResource(R.string.routing_mode),
                selected = settings.effectiveRoutingMode,
                options = RoutingMode.entries,
                labelFor = { routingLabel(context, it) }
            ) { mode -> viewModel.updateSettings { it.copy(routingMode = mode, bypassLan = true) } }
            Muted(stringResource(R.string.routing_mode_hint))
            SettingToggle(
                stringResource(R.string.setting_sniff),
                stringResource(R.string.setting_sniff_hint),
                settings.sniffEnabled
            ) { checked -> viewModel.updateSettings { it.copy(sniffEnabled = checked) } }
            SettingToggle(
                stringResource(R.string.setting_fake_ip),
                stringResource(R.string.setting_fake_ip_hint),
                settings.fakeIpEnabled
            ) { checked -> viewModel.updateSettings { it.copy(fakeIpEnabled = checked) } }
            Muted(stringResource(R.string.ipv4_only_notice))

            MonoSectionLabel(stringResource(R.string.section_network))
            MonoField(
                value = remoteDns,
                onValueChange = { value ->
                    remoteDns = value
                    if (value.isNotBlank()) {
                        viewModel.updateSettings { it.copy(remoteDns = value.trim()) }
                    }
                },
                label = stringResource(R.string.remote_dns)
            )
            Muted("DNS браузера и приложений идёт через Xray и выбранный сервер. По умолчанию используется DoH, чтобы не зависеть от UDP/53 на узле.")
            MonoField(
                value = bootstrapDns,
                onValueChange = { value ->
                    bootstrapDns = value
                    if (app.happ.vpn.core.DnsInput.isIpLiteral(value.trim())) {
                        viewModel.updateSettings { it.copy(bootstrapDns = value.trim()) }
                    }
                },
                label = "Bootstrap DNS (IP-адрес)"
            )
            Text(
                text = "Для разрешения имени DNS-сервера DoH/DoT. Сохранён: ${settings.bootstrapDns}",
                color = Mono.Gray,
                fontSize = MonoSize(11)
            )
            MonoField(
                value = mtuText,
                onValueChange = { value ->
                    val digits = value.filter { it.isDigit() }.take(5)
                    mtuText = digits
                    val mtu = digits.toIntOrNull()
                    if (mtu != null && mtu in 576..65535) {
                        viewModel.updateSettings { it.copy(mtu = mtu) }
                    }
                },
                label = stringResource(R.string.mtu),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
            )
            MonoField(
                value = tunAddress4,
                onValueChange = { value ->
                    tunAddress4 = value
                    if (value.isNotBlank()) {
                        viewModel.updateSettings { it.copy(tunAddress4 = value.trim()) }
                    }
                },
                label = stringResource(R.string.tun_ipv4_address)
            )
            Muted(stringResource(R.string.xray_tun_notice))

            MonoSectionLabel(stringResource(R.string.section_app))
            SettingToggle(
                stringResource(R.string.setting_auto_connect),
                stringResource(R.string.setting_auto_connect_hint),
                settings.autoConnect
            ) { checked -> viewModel.updateSettings { it.copy(autoConnect = checked) } }
            SettingToggle(
                stringResource(R.string.setting_notification_traffic),
                stringResource(R.string.setting_notification_traffic_hint),
                settings.showTrafficInNotification
            ) { checked -> viewModel.updateSettings { it.copy(showTrafficInNotification = checked) } }
            EnumSetting(
                label = stringResource(R.string.log_level),
                selected = settings.logLevel,
                options = LogLevel.entries,
                labelFor = { level ->
                    level.name.lowercase(Locale.ROOT).replaceFirstChar { it.uppercase() }
                }
            ) { level -> viewModel.updateSettings { it.copy(logLevel = level) } }

            MonoSectionLabel(stringResource(R.string.section_share))
            ShareSection(viewModel, settings)
            Muted(stringResource(R.string.share_note))

            MonoSectionLabel(stringResource(R.string.section_group))
            EnumSetting(
                label = stringResource(R.string.group_mode),
                selected = settings.groupMode,
                options = GroupMode.entries,
                labelFor = { groupLabel(context, it) }
            ) { mode -> viewModel.updateSettings { it.copy(groupMode = mode) } }
            if (settings.groupMode == GroupMode.URLTEST) {
                MonoField(
                    value = settings.urlTestUrl,
                    onValueChange = { value ->
                        viewModel.updateSettings { it.copy(urlTestUrl = value.trim()) }
                    },
                    label = stringResource(R.string.url_test_url)
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MonoField(
                        value = settings.urlTestIntervalSeconds.toString(),
                        onValueChange = { value ->
                            val seconds = value.filter { it.isDigit() }.take(4).toIntOrNull()
                            if (seconds != null && seconds > 0) {
                                viewModel.updateSettings { it.copy(urlTestIntervalSeconds = seconds) }
                            }
                        },
                        label = stringResource(R.string.url_test_interval),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f)
                    )
                    MonoField(
                        value = settings.urlTestToleranceMs.toString(),
                        onValueChange = { value ->
                            val ms = value.filter { it.isDigit() }.take(4).toIntOrNull()
                            if (ms != null) {
                                viewModel.updateSettings { it.copy(urlTestToleranceMs = ms) }
                            }
                        },
                        label = stringResource(R.string.url_test_tolerance),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f)
                    )
                }
            }
            EnumSetting(
                label = stringResource(R.string.sort_order),
                selected = settings.nodeSortOrder,
                options = NodeSortOrder.entries,
                labelFor = { sortLabel(context, it) }
            ) { order -> viewModel.updateSettings { it.copy(nodeSortOrder = order) } }

            MonoSectionLabel(stringResource(R.string.section_identity))
            MonoField(
                value = deviceIdText,
                onValueChange = { value ->
                    deviceIdText = value
                    viewModel.updateSettings { it.copy(deviceId = DeviceId.sanitize(value)) }
                },
                label = stringResource(R.string.device_id)
            )
            Muted(stringResource(R.string.device_id_hint))
            Muted(stringResource(R.string.device_id_sent, DeviceId.forRequest(deviceIdText)))
            MonoSecondaryButton(
                text = stringResource(R.string.device_id_reset),
                onClick = {
                    viewModel.updateSettings { it.copy(deviceId = DeviceId.SHARED) }
                    deviceIdText = DeviceId.SHARED
                },
                modifier = Modifier.fillMaxWidth()
            )

            MonoDivider(Modifier.padding(vertical = 8.dp))
            MonoPrimaryButton(
                text = stringResource(R.string.open_logs),
                onClick = onOpenLogs,
                modifier = Modifier.fillMaxWidth()
            )
            Text(
                text = stringResource(R.string.settings_restart_note),
                modifier = Modifier.padding(bottom = 16.dp),
                color = Mono.Gray,
                fontSize = MonoSize(11)
            )
        }
    }
}

@Composable
internal fun ScreenHeader(title: String, onBack: () -> Unit, trailing: (@Composable () -> Unit)? = null) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(58.dp)
            .background(Mono.Black)
            .padding(start = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(onClick = onBack, modifier = Modifier.height(48.dp)) {
            ChevronIcon(Modifier.rotate(180f), Mono.White)
        }
        Text(
            text = title,
            modifier = Modifier.weight(1f),
            color = Mono.White,
            fontSize = MonoSize(17)
        )
        trailing?.invoke()
    }
}

@Composable
private fun SettingToggle(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(Mono.Surface, RoundedCornerShape(3.dp))
            .border(1.dp, Mono.LineSoft, RoundedCornerShape(3.dp))
            .padding(start = 12.dp, top = 8.dp, end = 6.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(
            modifier = Modifier.weight(1f).padding(vertical = 2.dp)
        ) {
            Text(title, color = Mono.White, fontSize = MonoSize(13))
            Text(subtitle, color = Mono.Gray, fontSize = MonoSize(10))
        }
        Spacer(Modifier.width(8.dp))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = MonochromeSwitchColors()
        )
    }
}

@Composable
private fun <T> EnumSetting(
    label: String,
    selected: T,
    options: List<T>,
    labelFor: (T) -> String,
    onSelected: (T) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(Mono.Surface, RoundedCornerShape(3.dp))
            .border(1.dp, Mono.LineSoft, RoundedCornerShape(3.dp))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(label, color = Mono.Gray, fontSize = MonoSize(11))
        Box {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { expanded = !expanded }
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(labelFor(selected), color = Mono.White, fontSize = MonoSize(14))
                Spacer(Modifier.weight(1f))
                Text("⌄", color = Mono.Gray, fontSize = MonoSize(18))
            }
            DropdownMenu(
                expanded = expanded,
                onDismissRequest = { expanded = false },
                modifier = Modifier
                    .background(Mono.Surface)
                    .border(1.dp, Mono.Line)
            ) {
                options.forEach { option ->
                    DropdownMenuItem(
                        text = { Text(labelFor(option), color = Mono.White, fontSize = MonoSize(14)) },
                        onClick = {
                            onSelected(option)
                            expanded = false
                        }
                    )
                }
            }
        }
    }
}



/**
 * HTTP / SOCKS5 sharing (Happ's "provide VPN over proxy"). Ports and credentials write through to
 * [Settings]; the address block below is what you type into the other device.
 */
@Composable
private fun ShareSection(viewModel: MainViewModel, settings: Settings) {
    val context = LocalContext.current
    var user by remember { mutableStateOf(settings.shareUser) }
    var password by remember { mutableStateOf(settings.sharePassword) }
    val sharing = settings.httpShareEnabled || settings.socksShareEnabled
    val endpoints = remember(sharing, settings.httpShareEnabled, settings.socksShareEnabled, settings.httpSharePort, settings.socksSharePort, settings.shareBindAllInterfaces) {
        Lan.endpoints(settings)
    }

    SettingToggle(
        stringResource(R.string.setting_share_http),
        stringResource(R.string.setting_share_http_hint, settings.httpSharePort),
        settings.httpShareEnabled
    ) { checked -> viewModel.updateSettings { it.copy(httpShareEnabled = checked) } }
    SettingToggle(
        stringResource(R.string.setting_share_socks),
        stringResource(R.string.setting_share_socks_hint, settings.socksSharePort),
        settings.socksShareEnabled
    ) { checked -> viewModel.updateSettings { it.copy(socksShareEnabled = checked) } }

    if (sharing) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MonoField(
                value = settings.httpSharePort.toString(),
                onValueChange = { value ->
                    val port = value.filter { it.isDigit() }.take(5).toIntOrNull()
                    if (port != null && port in 1..65535) {
                        viewModel.updateSettings { it.copy(httpSharePort = port) }
                    }
                },
                label = stringResource(R.string.share_http_port),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.weight(1f)
            )
            MonoField(
                value = settings.socksSharePort.toString(),
                onValueChange = { value ->
                    val port = value.filter { it.isDigit() }.take(5).toIntOrNull()
                    if (port != null && port in 1..65535) {
                        viewModel.updateSettings { it.copy(socksSharePort = port) }
                    }
                },
                label = stringResource(R.string.share_socks_port),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.weight(1f)
            )
        }
        MonoField(
            value = user,
            onValueChange = { value ->
                user = value
                viewModel.updateSettings { it.copy(shareUser = value.trim()) }
            },
            label = stringResource(R.string.share_user)
        )
        MonoField(
            value = password,
            onValueChange = { value ->
                password = value
                viewModel.updateSettings { it.copy(sharePassword = value) }
            },
            label = stringResource(R.string.share_password)
        )
        SettingToggle(
            stringResource(R.string.share_bind_all),
            stringResource(R.string.share_bind_all_hint),
            settings.shareBindAllInterfaces
        ) { checked -> viewModel.updateSettings { it.copy(shareBindAllInterfaces = checked) } }

        if (endpoints.isEmpty()) {
            Muted(stringResource(R.string.share_no_endpoint))
        } else {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Mono.Surface, RoundedCornerShape(4.dp))
                    .border(1.dp, Mono.LineSoft, RoundedCornerShape(4.dp))
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = stringResource(R.string.share_endpoints),
                    color = Mono.Gray,
                    fontSize = MonoSize(10),
                    letterSpacing = 1.sp
                )
                endpoints.forEach { endpoint ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { viewModel.copyText(context, endpoint.value, context.getString(R.string.share_copied)) }
                            .padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = endpoint.label,
                            modifier = Modifier.weight(1f),
                            color = Mono.White,
                            fontSize = MonoSize(11),
                            fontFamily = FontFamily.Monospace,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = stringResource(R.string.share_copy),
                            color = Mono.Accent,
                            fontSize = MonoSize(10)
                        )
                    }
                }
            }
        }
    }
}

internal fun routingLabel(context: Context, mode: RoutingMode): String = context.getString(
    when (mode) {
        RoutingMode.GLOBAL -> R.string.routing_mode_global
        RoutingMode.BYPASS_PRIVATE -> R.string.routing_mode_private
        RoutingMode.BYPASS_LAN -> R.string.routing_mode_lan
        RoutingMode.BYPASS_CN -> R.string.routing_mode_cn
    }
)

internal fun groupLabel(context: Context, mode: GroupMode): String = context.getString(
    when (mode) {
        GroupMode.URLTEST -> R.string.group_mode_urltest
        GroupMode.SELECTOR -> R.string.group_mode_selector
    }
)

internal fun sortLabel(context: Context, order: NodeSortOrder): String = context.getString(
    when (order) {
        NodeSortOrder.DEFAULT -> R.string.sort_default
        NodeSortOrder.NAME -> R.string.sort_name
        NodeSortOrder.PING -> R.string.sort_ping
    }
)
