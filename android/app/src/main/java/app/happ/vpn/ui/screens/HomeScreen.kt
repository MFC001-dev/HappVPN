package app.happ.vpn.ui.screens

import androidx.annotation.StringRes
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.happ.vpn.R
import app.happ.vpn.core.ConfigBuilder
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import app.happ.vpn.core.Node
import app.happ.vpn.core.NodeGroup
import app.happ.vpn.core.Profile
import app.happ.vpn.core.ProfileType
import app.happ.vpn.core.NodeSortOrder
import app.happ.vpn.core.Protocol
import app.happ.vpn.core.delayOfFromRecord
import app.happ.vpn.core.groupNodes
import app.happ.vpn.core.nodeIdentityKey
import app.happ.vpn.core.resolveSelectedNode
import app.happ.vpn.core.selectNodeInGroup
import app.happ.vpn.core.sortNodeGroups
import app.happ.vpn.service.BoxService
import app.happ.vpn.ui.MainViewModel
import app.happ.vpn.ui.Notifications
import app.happ.vpn.ui.components.MonoDivider
import app.happ.vpn.ui.components.MonoPrimaryButton
import app.happ.vpn.ui.icons.ChevronIcon
import app.happ.vpn.ui.icons.ConsoleIcon
import app.happ.vpn.ui.icons.CopyIcon
import app.happ.vpn.ui.icons.GearIcon
import app.happ.vpn.ui.icons.JsonIcon
import app.happ.vpn.ui.icons.PasteIcon
import app.happ.vpn.ui.icons.PlusIcon
import app.happ.vpn.ui.icons.PowerIcon
import app.happ.vpn.ui.icons.QrIcon
import app.happ.vpn.ui.icons.RefreshIcon
import app.happ.vpn.ui.icons.SubscriptionIcon
import app.happ.vpn.ui.icons.TrashIcon
import app.happ.vpn.ui.theme.Mono
import app.happ.vpn.ui.theme.MonoSize
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.delay

/** Three-way sort control for the node lists: стандарт / по имени / по пингу. */
@Composable
private fun SortChips(current: NodeSortOrder, onSelect: (NodeSortOrder) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = stringResource(R.string.sort_label).uppercase(Locale.ROOT),
            color = Mono.Gray,
            fontSize = MonoSize(9),
            letterSpacing = 0.8.sp
        )
        NodeSortOrder.entries.forEach { order ->
            SortChip(
                text = stringResource(sortCaption(order)),
                selected = order == current,
                onClick = { onSelect(order) }
            )
        }
    }
}

@Composable
private fun SortChip(text: String, selected: Boolean, onClick: () -> Unit) {
    Text(
        text = text,
        modifier = Modifier
            .clip(RoundedCornerShape(3.dp))
            .background(if (selected) Mono.AccentSoft else Mono.Surface)
            .border(1.dp, if (selected) Mono.Accent else Mono.LineSoft, RoundedCornerShape(3.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 7.dp, vertical = 3.dp),
        color = if (selected) Mono.Accent else Mono.Gray,
        fontSize = MonoSize(9),
        maxLines = 1
    )
}

@StringRes
internal fun sortCaption(order: NodeSortOrder): Int = when (order) {
    NodeSortOrder.DEFAULT -> R.string.sort_default
    NodeSortOrder.NAME -> R.string.sort_name
    NodeSortOrder.PING -> R.string.sort_ping
}

/** Entries of the "+" menu in the top bar. */
enum class AddAction { SUBSCRIPTION, CLIPBOARD, QR, MANUAL, JSON_IMPORT, JSON_EXPORT }

@Composable
fun HomeScreen(
    viewModel: MainViewModel,
    onOpenSettings: () -> Unit,
    onOpenLogs: () -> Unit,
    onOpenQr: () -> Unit,
    onToggleConnection: () -> Unit
) {
    val context = LocalContext.current
    val profiles by viewModel.profiles.collectAsStateWithLifecycle()
    val selectedId by viewModel.selectedId.collectAsStateWithLifecycle()
    val connectionStatus by viewModel.connectionStatus.collectAsStateWithLifecycle()
    val traffic by viewModel.traffic.collectAsStateWithLifecycle()
    val groups by viewModel.groups.collectAsStateWithLifecycle()
    val connectedProfileId by viewModel.connectedProfileId.collectAsStateWithLifecycle()
    val connectedSince by viewModel.connectedSince.collectAsStateWithLifecycle()
    val pings by viewModel.pings.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val pingingIds by viewModel.pingingIds.collectAsStateWithLifecycle()
    val pingingNodeKeys by viewModel.pingingNodeKeys.collectAsStateWithLifecycle()
    val selectedNodeTags by viewModel.selectedNodeTags.collectAsStateWithLifecycle()
    val selectedNodeKeys by viewModel.selectedNodeKeys.collectAsStateWithLifecycle()
    val busy = viewModel.busy

    var showSubscription by remember { mutableStateOf(false) }
    var showManual by remember { mutableStateOf(false) }
    var showJson by remember { mutableStateOf(false) }
    var deleteTarget by remember { mutableStateOf<Profile?>(null) }
    var deleteNodeTarget by remember { mutableStateOf<Pair<Profile, Node>?>(null) }
    val expandedIds = remember { mutableStateMapOf<String, Boolean>() }

    val profile = profiles.firstOrNull { it.id == selectedId }
    val group = groups.firstOrNull { it.tag == ConfigBuilder.GROUP_TAG }
    val activeTag = group?.selected.orEmpty()

    Column(Modifier.fillMaxSize()) {
        MainTopBar(
            onSettings = onOpenSettings,
            onLogs = onOpenLogs,
            onAction = { action ->
                when (action) {
                    AddAction.SUBSCRIPTION -> showSubscription = true
                    AddAction.CLIPBOARD -> viewModel.importFromClipboard(context)
                    AddAction.QR -> onOpenQr()
                    AddAction.MANUAL -> showManual = true
                    AddAction.JSON_IMPORT -> showJson = true
                    AddAction.JSON_EXPORT -> viewModel.exportSelectedJson(context)
                }
            }
        )

        val selectedPing = if (profile == null) {
            stringResource(R.string.ping)
        } else {
            pingCaption(profile, pings, profile.id in pingingIds) ?: stringResource(R.string.ping)
        }

        PowerDock(
            status = connectionStatus,
            hasProfile = profile != null && profile.nodes.isNotEmpty(),
            connectedSince = connectedSince,
            pinging = profile != null && profile.id in pingingIds,
            pingText = selectedPing,
            onToggle = onToggleConnection,
            onPing = { profile?.let(viewModel::pingProfile) }
        )

        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            contentPadding = PaddingValues(start = 16.dp, top = 8.dp, end = 16.dp, bottom = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item(key = "connection") {
                ConnectionPanel(
                    connectionStatus = connectionStatus,
                    profile = profile,
                    profiles = profiles,
                    activeProfileId = connectedProfileId,
                    activeTag = activeTag,
                    traffic = traffic
                )
            }

            if (profiles.isEmpty()) {
                item(key = "empty") {
                    EmptyProfiles(onAdd = { showSubscription = true })
                }
            } else {
                item(key = "list-title") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 6.dp, bottom = 2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = stringResource(R.string.profiles_title),
                            color = Mono.Gray,
                            fontSize = MonoSize(11),
                            letterSpacing = 1.2.sp
                        )
                        Spacer(Modifier.weight(1f))
                        Text(
                            text = profiles.size.toString().padStart(2, '0'),
                            color = Mono.Gray,
                            fontSize = MonoSize(11),
                            fontFamily = FontFamily.Monospace
                        )
                        if (profile != null) {
                            Spacer(Modifier.width(8.dp))
                            PingSymbolButton(
                                delayMs = bestPing(profile) { node ->
                                    pings[MainViewModel.pingKey(profile.id, node)]
                                },
                                testing = profile.id in pingingIds,
                                onClick = { viewModel.pingProfile(profile) },
                                contentDescription = stringResource(R.string.ping_all)
                            )
                        }
                    }
                    SortChips(current = settings.nodeSortOrder) { order ->
                        viewModel.updateSettings { it.copy(nodeSortOrder = order) }
                    }
                }

                items(profiles, key = { it.id }) { item ->
                    ProfileCard(
                        profile = item,
                        groups = sortNodeGroups(
                            groupNodes(item.nodes),
                            delayOfFromRecord(pings, item.id),
                            settings.nodeSortOrder
                        ),
                        selected = item.id == selectedId,
                        active = item.id == connectedProfileId && connectionStatus == BoxService.ConnectionStatus.CONNECTED,
                        activeTag = activeTag,
                        onSelect = { viewModel.select(item.id) },
                        onDelete = { deleteTarget = item },
                        onDeleteNode = { node -> deleteNodeTarget = item to node },
                        onRefresh = { viewModel.refreshSubscription(context, item) },
                        onShareNode = { node -> shareNode(context, viewModel, node) },
                        onPing = { viewModel.pingProfile(item) },
                        onPingNode = { node -> viewModel.pingNode(item, node) },
                        nodeTesting = { node -> item.id in pingingIds || MainViewModel.pingKey(item.id, node) in pingingNodeKeys },
                        chosenTag = selectedNodeTags[item.id],
                        chosenKey = selectedNodeKeys[item.id],
                        pinging = item.id in pingingIds,
                        pingOf = { node -> pings[app.happ.vpn.ui.MainViewModel.pingKey(item.id, node)] },
                        expanded = expandedIds[item.id] ?: true,
                        onToggleExpanded = {
                            val open = expandedIds[item.id] ?: true
                            expandedIds[item.id] = !open
                        },
                        onChooseNode = { node ->
                            viewModel.chooseNode(item, node)
                        }
                    )
                }
            }
        }
    }

    if (showSubscription) {
        SubscriptionDialog(
            busy = busy,
            onDismiss = { showSubscription = false },
            onSubmit = { name, url ->
                viewModel.addSubscription(context, name, url)
                showSubscription = false
            }
        )
    }
    if (showManual) {
        ManualNodeDialog(
            onDismiss = { showManual = false },
            onSave = { node ->
                viewModel.addManualNode(node)
                showManual = false
            }
        )
    }
    if (showJson) {
        JsonImportDialog(
            onDismiss = { showJson = false },
            onImport = { raw ->
                viewModel.importJson(context, raw)
                showJson = false
            }
        )
    }
    deleteTarget?.let { target ->
        ConfirmDeleteDialog(
            profileName = target.name,
            onDismiss = { deleteTarget = null },
            onConfirm = {
                viewModel.delete(context, target.id)
                deleteTarget = null
            }
        )
    }
    deleteNodeTarget?.let { (targetProfile, targetNode) ->
        ConfirmDeleteNodeDialog(
            profileName = targetProfile.name,
            nodeName = targetNode.name.ifBlank { targetNode.server },
            onDismiss = { deleteNodeTarget = null },
            onConfirm = {
                viewModel.deleteNode(context, targetProfile.id, targetNode)
                deleteNodeTarget = null
            }
        )
    }
}

private fun shareNode(context: android.content.Context, viewModel: MainViewModel, node: Node) {
    runCatching { viewModel.shareLinkFor(node) }
        .onSuccess { link -> viewModel.copyText(context, link, context.getString(R.string.link_copied)) }
        .onFailure { error -> viewModel.notify(context.getString(R.string.share_link_failed, error.message ?: "")) }
}

@Composable
private fun MainTopBar(
    onSettings: () -> Unit,
    onLogs: () -> Unit,
    onAction: (AddAction) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    var clock by remember { mutableStateOf(clockText()) }

    LaunchedEffect(Unit) {
        while (true) {
            clock = clockText()
            delay(1000L)
        }
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(60.dp)
            .background(Color(0xFF0E0C22))
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Image(
            painter = painterResource(R.drawable.brand_icon),
            contentDescription = null,
            modifier = Modifier
                .size(32.dp)
                .clip(RoundedCornerShape(8.dp))
        )
        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
            Text(
                text = clock,
                modifier = Modifier
                    .background(Mono.Pressed, RoundedCornerShape(8.dp))
                    .border(1.dp, Mono.Line, RoundedCornerShape(8.dp))
                    .padding(horizontal = 14.dp, vertical = 6.dp),
                color = Mono.Gray,
                fontSize = MonoSize(15),
                fontFamily = FontFamily.Monospace,
                letterSpacing = 1.sp
            )
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box {
                HeaderIconButton(onClick = { expanded = true }) {
                    PlusIcon()
                }
                DropdownMenu(
                    expanded = expanded,
                    onDismissRequest = { expanded = false },
                    modifier = Modifier
                        .background(Mono.Surface)
                        .border(1.dp, Mono.Line)
                ) {
                    AddMenuItem(R.string.add_subscription, icon = { SubscriptionIcon() }) {
                        expanded = false
                        onAction(AddAction.SUBSCRIPTION)
                    }
                    AddMenuItem(R.string.paste_clipboard, icon = { PasteIcon() }) {
                        expanded = false
                        onAction(AddAction.CLIPBOARD)
                    }
                    AddMenuItem(R.string.qr_code, icon = { QrIcon() }) {
                        expanded = false
                        onAction(AddAction.QR)
                    }
                    AddMenuItem(R.string.manual_input, icon = { PlusIcon() }) {
                        expanded = false
                        onAction(AddAction.MANUAL)
                    }
                    AddMenuItem(R.string.paste_json, icon = { JsonIcon() }) {
                        expanded = false
                        onAction(AddAction.JSON_IMPORT)
                    }
                    AddMenuItem(R.string.copy_json, icon = { CopyIcon() }) {
                        expanded = false
                        onAction(AddAction.JSON_EXPORT)
                    }
                }
            }
            HeaderIconButton(onClick = onLogs) {
                ConsoleIcon()
            }
            HeaderIconButton(onClick = onSettings) {
                GearIcon()
            }
        }
    }
}

@Composable
private fun HeaderIconButton(onClick: () -> Unit, content: @Composable () -> Unit) {
    Box(
        modifier = Modifier
            .size(38.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(Mono.Surface)
            .border(1.dp, Mono.Line, RoundedCornerShape(8.dp))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        content()
    }
}

/**
 * Ping control from Windows 1.0.6: the Happ circular mark, no fill and no frame.
 * A thin status ring (green / amber / red) appears after a measurement.
 */
@Composable
fun PingSymbolButton(
    delayMs: Int?,
    testing: Boolean,
    onClick: () -> Unit,
    contentDescription: String,
    modifier: Modifier = Modifier,
    size: Dp = 36.dp
) {
    val ring = pingRingColor(delayMs)
    val spin = rememberInfiniteTransition(label = "ping-symbol")
    val rotation by spin.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(900, easing = LinearEasing)),
        label = "ping-spin"
    )
    Box(
        modifier = modifier
            .size(size)
            .then(
                if (ring != Color.Transparent) {
                    Modifier.border(2.dp, ring, CircleShape)
                } else {
                    Modifier
                }
            )
            .clip(CircleShape)
            .clickable(enabled = !testing, onClick = onClick)
            .semantics { this.contentDescription = contentDescription },
        contentAlignment = Alignment.Center
    ) {
        Image(
            painter = painterResource(R.drawable.ping_symbol),
            contentDescription = null,
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    rotationZ = if (testing) rotation else 0f
                    alpha = if (testing) 0.45f else 1f
                }
        )
    }
}

private fun pingRingColor(delayMs: Int?): Color = when {
    delayMs == null -> Color.Transparent
    delayMs < 0 -> Color(0xFFFF5C5C)
    delayMs < 100 -> Color(0xFF3DD68C)
    delayMs < 250 -> Color(0xFFFFB84C)
    else -> Color(0xFFFF5C5C)
}

private fun pingTone(delayMs: Int?): Color = when {
    delayMs == null -> Mono.Gray
    delayMs < 0 -> Color(0xFFFF5C5C)
    delayMs < 100 -> Color(0xFF3DD68C)
    delayMs < 250 -> Color(0xFFFFB84C)
    else -> Color(0xFFFF5C5C)
}

private fun bestPing(profile: Profile, pingOf: (Node) -> Int?): Int? {
    val values = profile.nodes.mapNotNull(pingOf)
    if (values.isEmpty()) return null
    val ok = values.filter { it >= 0 }
    return if (ok.isNotEmpty()) ok.minOrNull() else -1
}

@Composable
fun AddMenuItem(text: Int, icon: @Composable () -> Unit, onClick: () -> Unit) {
    DropdownMenuItem(
        text = {
            Text(
                text = stringResource(text),
                color = Mono.White,
                fontSize = MonoSize(14)
            )
        },
        onClick = onClick,
        modifier = Modifier.height(48.dp),
        leadingIcon = icon
    )
}

fun clockText(): String = LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm:ss", Locale.ROOT))

@Composable
fun ConnectionPanel(
    connectionStatus: BoxService.ConnectionStatus,
    profile: Profile?,
    profiles: List<Profile>,
    activeProfileId: String?,
    activeTag: String,
    traffic: BoxService.Traffic
) {
    val context = LocalContext.current
    val connected = connectionStatus == BoxService.ConnectionStatus.CONNECTED
    val activeProfile = profiles.firstOrNull { it.id == activeProfileId } ?: profile
    val node = activeProfile?.nodes?.firstOrNull { it.tag == activeTag }
    val title = node?.name ?: profile?.name ?: context.getString(R.string.no_active_server)
    val subtitle = node?.let { "${it.server}:${it.serverPort} · ${protocolLabel(it.type)}" }
        ?: context.getString(R.string.select_or_add_profile)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(Mono.Surface, RoundedCornerShape(4.dp))
            .border(1.dp, if (connected) Mono.Accent else Mono.Line, RoundedCornerShape(4.dp))
            .padding(16.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(if (connected) Mono.Accent else Mono.Gray)
            )
            Spacer(Modifier.width(10.dp))
            Text(
                text = statusLabel(context, connectionStatus).uppercase(Locale.ROOT),
                color = if (connected) Mono.Accent else Mono.Gray,
                fontSize = MonoSize(11),
                fontWeight = FontWeight.Medium,
                letterSpacing = 1.4.sp
            )
            Spacer(Modifier.weight(1f))
            if (connected) {
                Text(
                    text = "↑ ${Notifications.formatSpeed(traffic.uplink)}  ↓ ${Notifications.formatSpeed(traffic.downlink)}",
                    color = Mono.Gray,
                    fontSize = MonoSize(10),
                    fontFamily = FontFamily.Monospace
                )
            }
        }
        Spacer(Modifier.height(12.dp))
        Text(
            text = title,
            color = Mono.White,
            fontSize = MonoSize(19),
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = subtitle,
            color = Mono.Gray,
            fontSize = MonoSize(11),
            fontFamily = FontFamily.Monospace,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
fun EmptyProfiles(onAdd: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 28.dp, bottom = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = "HAPP",
            color = Mono.White,
            fontSize = MonoSize(24),
            letterSpacing = 5.sp
        )
        Text(
            text = stringResource(R.string.empty_profiles_hint),
            color = Mono.Gray,
            fontSize = MonoSize(13)
        )
        MonoPrimaryButton(stringResource(R.string.add_subscription), onAdd)
    }
}

@Composable
fun ProfileCard(
    profile: Profile,
    /** Already ordered by [sortNodeGroups] — the card must not re-order it, or the two views disagree. */
    groups: List<NodeGroup>,
    selected: Boolean,
    active: Boolean,
    activeTag: String,
    onSelect: () -> Unit,
    onDelete: () -> Unit,
    onDeleteNode: (Node) -> Unit,
    onRefresh: () -> Unit,
    onShareNode: (Node) -> Unit,
    onPing: () -> Unit,
    onPingNode: (Node) -> Unit,
    nodeTesting: (Node) -> Boolean,
    chosenTag: String?,
    chosenKey: String?,
    pinging: Boolean,
    pingOf: (Node) -> Int?,
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
    onChooseNode: (Node) -> Unit
) {
    val context = LocalContext.current
    val pingSummary = pingCaption(profile, pingOf, pinging)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(4.dp))
            .background(Mono.Surface)
            .border(1.dp, if (selected) Mono.Accent else Mono.Line, RoundedCornerShape(4.dp))
            .clickable { onSelect() }
            .padding(horizontal = 14.dp, vertical = 12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onToggleExpanded, modifier = Modifier.size(36.dp)) {
                ChevronIcon(
                    modifier = Modifier.rotate(if (expanded) -90f else 90f),
                    tint = Mono.White
                )
            }
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = profile.name,
                        modifier = Modifier.weight(1f, fill = false),
                        color = Mono.White,
                        fontSize = MonoSize(15),
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (active) {
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = stringResource(R.string.active_label),
                            modifier = Modifier
                                .background(Mono.Accent, RoundedCornerShape(3.dp))
                                .padding(horizontal = 5.dp, vertical = 3.dp),
                            color = Mono.OnAccent,
                            fontSize = MonoSize(9),
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.8.sp
                        )
                    }
                }
                Text(
                    text = profileMeta(context, profile),
                    color = Mono.Gray,
                    fontSize = MonoSize(11),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (pingSummary != null) {
                Text(
                    text = pingSummary,
                    color = Mono.White,
                    fontSize = MonoSize(11),
                    fontFamily = FontFamily.Monospace
                )
            }
            IconButton(onClick = onRefresh, modifier = Modifier.size(36.dp)) {
                RefreshIcon()
            }
            PingSymbolButton(
                delayMs = bestPing(profile, pingOf),
                testing = pinging,
                onClick = onPing,
                contentDescription = "Проверить задержку подписки ${profile.name}",
                size = 32.dp
            )
            IconButton(onClick = onDelete, modifier = Modifier.size(36.dp)) {
                TrashIcon()
            }
        }
        if (expanded) {
            Spacer(Modifier.height(10.dp))
            MonoDivider()
            groups.forEach { group ->
                // Only the group holding the saved selection resolves by its
                // stored tag/key; every other group shows its min-ping address
                // so the displayed ping matches the address the list is sorted by.
                val inChosenGroup = group.nodes.any {
                    it.tag == chosenTag || nodeIdentityKey(it) == chosenKey
                }
                val chosen = if (inChosenGroup) {
                    resolveSelectedNode(group.nodes, chosenTag, chosenKey, pingOf)
                        ?: group.nodes.first()
                } else {
                    selectNodeInGroup(group, pingOf)
                }
                GroupRow(
                    group = group,
                    chosen = chosen,
                    selected = if (active) {
                        (chosen.tag == activeTag || profile.nodes.size == 1)
                    } else {
                        chosen.tag == chosenTag || nodeIdentityKey(chosen) == chosenKey
                    },
                    active = active && (chosen.tag == activeTag || profile.nodes.size == 1),
                    delayMs = pingOf(chosen),
                    testing = nodeTesting(chosen),
                    onPing = { onPingNode(chosen) },
                    onChooseNode = { onChooseNode(chosen) },
                    onShare = { onShareNode(chosen) },
                    onDelete = { onDeleteNode(chosen) }
                )
            }
        }
    }
}

@Composable
fun GroupRow(
    group: NodeGroup,
    chosen: Node,
    selected: Boolean,
    delayMs: Int?,
    active: Boolean,
    testing: Boolean,
    onPing: () -> Unit,
    onChooseNode: () -> Unit,
    onShare: () -> Unit,
    onDelete: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onChooseNode() }
            .padding(vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(if (selected) Mono.Accent else Mono.Line)
        )
        Spacer(Modifier.width(9.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = group.label,
                    modifier = Modifier.weight(1f, fill = false),
                    color = if (selected) Mono.Accent else Mono.White,
                    fontSize = MonoSize(12),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (group.isMultiAddress) {
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "×${group.nodes.size}",
                        color = Mono.Gray,
                        fontSize = MonoSize(10),
                        fontFamily = FontFamily.Monospace
                    )
                }
            }
            Text(
                text = "${chosen.server}:${chosen.serverPort} · ${protocolLabel(chosen.type)}",
                color = Mono.Gray,
                fontSize = MonoSize(10),
                fontFamily = FontFamily.Monospace,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        val pingLabel = when {
            testing -> stringResource(R.string.ping_running)
            delayMs == null -> ""
            delayMs < 0 -> stringResource(R.string.ping_na)
            else -> stringResource(R.string.ping_ms, delayMs)
        }
        if (pingLabel.isNotEmpty()) {
            Text(
                text = pingLabel,
                color = pingTone(delayMs),
                fontSize = MonoSize(11),
                fontFamily = FontFamily.Monospace
            )
            Spacer(Modifier.width(4.dp))
        }
        if (selected) {
            Text(
                text = if (active) stringResource(R.string.active_server_short) else "ВЫБРАН",
                color = Mono.Accent,
                fontSize = MonoSize(9),
                letterSpacing = 0.4.sp
            )
        }
        PingSymbolButton(
            delayMs = delayMs,
            testing = testing,
            onClick = onPing,
            contentDescription = "Проверить задержку сервера ${group.label}",
            size = 32.dp
        )
        IconButton(onClick = onShare, modifier = Modifier.size(40.dp).semantics { contentDescription = "Поделиться сервером ${group.label}" }) {
            CopyIcon()
        }
        IconButton(onClick = onDelete, modifier = Modifier.size(40.dp).semantics { contentDescription = "Удалить сервер ${group.label}" }) {
            TrashIcon()
        }
    }
}

@Composable
private fun PowerDock(
    status: BoxService.ConnectionStatus,
    hasProfile: Boolean,
    connectedSince: Long?,
    pinging: Boolean,
    pingText: String,
    onToggle: () -> Unit,
    onPing: () -> Unit
) {
    val connected = status == BoxService.ConnectionStatus.CONNECTED
    val transitioning = status == BoxService.ConnectionStatus.STARTING ||
        status == BoxService.ConnectionStatus.STOPPING
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(connected, connectedSince) {
        if (!connected) return@LaunchedEffect
        while (true) {
            now = System.currentTimeMillis()
            delay(1000L)
        }
    }
    val elapsed = if (connected && connectedSince != null) formatSession(now - connectedSince) else null
    val label = when {
        connected -> stringResource(R.string.power_connected)
        transitioning -> stringResource(R.string.connecting)
        hasProfile -> stringResource(R.string.connect)
        else -> stringResource(R.string.add_profile_first)
    }
    val ring = if (connected) Mono.Accent else Mono.Line

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp, bottom = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.size(148.dp)) {
            Box(
                Modifier
                    .size(148.dp)
                    .border(1.dp, ring, CircleShape)
            )
            Box(
                Modifier
                    .size(108.dp)
                    .clip(CircleShape)
                    .background(if (connected) Mono.Accent else Mono.Surface)
                    .border(1.dp, if (connected) Mono.Accent else if (hasProfile) Mono.Line else Mono.LineSoft, CircleShape)
                    .clickable(enabled = hasProfile && !transitioning, onClick = onToggle),
                contentAlignment = Alignment.Center
            ) {
                if (transitioning) {
                    Text(
                        text = "···",
                        color = Mono.White,
                        fontSize = MonoSize(22),
                        fontFamily = FontFamily.Monospace
                    )
                } else {
                    PowerIcon(
                        modifier = Modifier.size(34.dp),
                        tint = if (connected) Mono.OnAccent else Mono.White,
                        strokeWidth = 2.4f
                    )
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            text = label.uppercase(Locale.ROOT),
            color = if (connected) Mono.Accent else Mono.Gray,
            fontSize = MonoSize(11),
            fontWeight = FontWeight.Medium,
            letterSpacing = 1.6.sp
        )
        if (elapsed != null) {
            Spacer(Modifier.height(2.dp))
            Text(
                text = elapsed,
                color = Mono.Accent2,
                fontSize = MonoSize(28),
                fontFamily = FontFamily.Monospace,
                letterSpacing = 1.sp
            )
        }
        Spacer(Modifier.height(12.dp))
        Row(
            modifier = Modifier
                .clickable(enabled = hasProfile && !pinging, onClick = onPing)
                .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            PingSymbolButton(
                delayMs = null,
                testing = pinging,
                onClick = onPing,
                contentDescription = stringResource(R.string.ping_all),
                size = 36.dp
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = if (pinging) stringResource(R.string.ping_running) else pingText,
                color = Mono.White,
                fontSize = MonoSize(13),
                fontFamily = FontFamily.Monospace
            )
        }
    }
}

/** Happ-style session clock: `0:02:55`. */
fun formatSession(elapsedMs: Long): String {
    val total = (elapsedMs.coerceAtLeast(0L) / 1000L).toInt()
    val hours = total / 3600
    val minutes = (total % 3600) / 60
    val seconds = total % 60
    return "%d:%02d:%02d".format(hours, minutes, seconds)
}

@Composable
private fun pingCaption(profile: Profile, pings: Map<String, Int>, testing: Boolean): String? =
    pingCaption(profile, { pings[app.happ.vpn.ui.MainViewModel.pingKey(profile.id, it)] }, testing)

@Composable
private fun pingCaption(profile: Profile, pingOf: (Node) -> Int?, testing: Boolean): String? {
    val values = profile.nodes.mapNotNull(pingOf)
    val best = values.filter { it >= 0 }.minOrNull()
    return when {
        testing && values.isEmpty() -> stringResource(R.string.ping_running)
        best != null -> stringResource(R.string.ping_ms, best)
        values.isNotEmpty() -> stringResource(R.string.ping_na)
        else -> null
    }
}

// --------------------------------------------------------------------------- helpers

private fun statusLabel(context: android.content.Context, status: BoxService.ConnectionStatus): String =
    context.getString(
        when (status) {
            BoxService.ConnectionStatus.STOPPED -> R.string.status_disconnected
            BoxService.ConnectionStatus.STARTING -> R.string.status_starting
            BoxService.ConnectionStatus.CONNECTED -> R.string.status_connected
            BoxService.ConnectionStatus.STOPPING -> R.string.status_stopping
            BoxService.ConnectionStatus.FAILED -> R.string.status_failed
        }
    )

private fun profileMeta(context: android.content.Context, profile: Profile): String {
    val bits = ArrayList<String>()
    bits.add(profileSubtitle(context, profile))
    if (profile.lastUpdated > 0L) bits.add(formatEpochMillis(profile.lastUpdated, withTime = true))
    val quota = if (profile.uploadBytes + profile.downloadBytes + profile.totalBytes + profile.expireAt > 0L) {
        app.happ.vpn.core.SubscriptionParser.Quota(
            profile.uploadBytes, profile.downloadBytes, profile.totalBytes, profile.expireAt
        )
    } else if (profile.rawContent.isNotBlank()) {
        app.happ.vpn.core.SubscriptionParser.quota(emptyMap(), profile.rawContent)
    } else {
        app.happ.vpn.core.SubscriptionParser.Quota()
    }
    val used = quota.used
    when {
        quota.total > 0L -> bits.add(
            context.getString(R.string.traffic_of, formatBytes(used), formatBytes(quota.total))
        )
        used > 0L -> bits.add(context.getString(R.string.traffic_used, formatBytes(used)))
    }
    if (quota.expire > 0L) {
        bits.add(context.getString(R.string.expires_on, formatEpochMillis(quota.expire * 1000L, withTime = false)))
    }
    return bits.joinToString(" · ")
}

private fun formatBytes(bytes: Long): String {
    if (bytes <= 0L) return "0 Б"
    val units = arrayOf("Б", "КБ", "МБ", "ГБ", "ТБ")
    var value = bytes.toDouble()
    var index = 0
    while (value >= 1024 && index < units.lastIndex) {
        value /= 1024.0
        index++
    }
    val text = if (index == 0 || value >= 100) "%.0f".format(value) else "%.1f".format(value)
    return "$text ${units[index]}"
}

private fun formatEpochMillis(millis: Long, withTime: Boolean): String {
    val pattern = if (withTime) "dd.MM.yyyy HH:mm" else "dd.MM.yyyy"
    return Instant.ofEpochMilli(millis)
        .atZone(ZoneId.systemDefault())
        .format(DateTimeFormatter.ofPattern(pattern))
}

private fun profileSubtitle(context: android.content.Context, profile: Profile): String {
    val type = context.getString(
        if (profile.type == ProfileType.SUBSCRIPTION) R.string.subscription_profile else R.string.local_profile
    )
    val count = context.resources.getQuantityString(
        R.plurals.node_count,
        profile.nodeCount,
        profile.nodeCount
    )
    return "$type · $count"
}

private fun protocolLabel(protocol: Protocol): String = when (protocol) {
    Protocol.VLESS -> "VLESS"
    Protocol.VMESS -> "VMess"
    Protocol.TROJAN -> "Trojan"
    Protocol.SHADOWSOCKS -> "Shadowsocks"
    Protocol.HYSTERIA2 -> "Hysteria2"
    Protocol.HTTP -> "HTTP(S)"
    Protocol.SOCKS -> "SOCKS5"
}
