package app.happ.vpn.ui.screens

import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.happ.vpn.R
import app.happ.vpn.core.Node
import app.happ.vpn.core.Protocol
import app.happ.vpn.core.RealityConfig
import app.happ.vpn.core.TlsConfig
import app.happ.vpn.ui.components.MonoDialogFrame
import app.happ.vpn.ui.components.MonoField
import app.happ.vpn.ui.components.MonoPrimaryButton
import app.happ.vpn.ui.components.MonoSecondaryButton
import app.happ.vpn.ui.components.Muted
import app.happ.vpn.ui.theme.Mono
import app.happ.vpn.ui.theme.MonoSize

/** Subscription import: name (optional) + url. */
@Composable
fun SubscriptionDialog(
    busy: Boolean,
    onDismiss: () -> Unit,
    onSubmit: (name: String, url: String) -> Unit
) {
    val context = LocalContext.current
    var name by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }

    MonoDialogFrame(
        title = context.getString(R.string.add_subscription),
        onDismissRequest = onDismiss,
        actions = {
            MonoSecondaryButton(context.getString(R.string.cancel), onDismiss)
            MonoPrimaryButton(
                context.getString(if (busy) R.string.loading else R.string.download),
                onClick = { onSubmit(name.trim(), url.trim()) },
                enabled = !busy && url.isNotBlank()
            )
        },
        content = {
            MonoField(
                value = name,
                onValueChange = { name = it },
                label = context.getString(R.string.profile_name_optional)
            )
            MonoField(
                value = url,
                onValueChange = { url = it },
                label = context.getString(R.string.subscription_url),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri)
            )
            Muted(context.getString(R.string.subscription_help))
        }
    )
}

/** Paste a whole v2ray-style JSON profile. */
@Composable
fun JsonImportDialog(
    onDismiss: () -> Unit,
    onImport: (String) -> Unit
) {
    val context = LocalContext.current
    var json by remember { mutableStateOf("") }

    MonoDialogFrame(
        title = context.getString(R.string.paste_json),
        onDismissRequest = onDismiss,
        actions = {
            MonoSecondaryButton(context.getString(R.string.cancel), onDismiss)
            MonoPrimaryButton(
                context.getString(R.string.import_action),
                onClick = { onImport(json) },
                enabled = json.isNotBlank()
            )
        },
        content = {
            MonoSecondaryButton(
                text = context.getString(R.string.paste_from_clipboard),
                onClick = { json = readClipboard(context).orEmpty() },
                modifier = Modifier.align(Alignment.End)
            )
            MonoField(
                value = json,
                onValueChange = { json = it },
                label = context.getString(R.string.json_content),
                singleLine = false,
                minLines = 9,
                maxLines = 18,
                textStyle = TextStyle(
                    color = Mono.White,
                    fontSize = MonoSize(11),
                    fontFamily = FontFamily.Monospace
                )
            )
            Muted(context.getString(R.string.json_import_help))
        }
    )
}

/** Manual node editor: protocol dependent fields with a minimal validation. */
@Composable
fun ManualNodeDialog(
    onDismiss: () -> Unit,
    onSave: (Node) -> Unit
) {
    val context = LocalContext.current

    var protocol by remember { mutableStateOf(Protocol.VLESS) }
    var protocolMenuExpanded by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    var server by remember { mutableStateOf("") }
    var port by remember { mutableStateOf("443") }
    var secret by remember { mutableStateOf("") }
    var username by remember { mutableStateOf("") }
    var method by remember { mutableStateOf("aes-128-gcm") }
    var vmessSecurity by remember { mutableStateOf("auto") }
    var useTls by remember { mutableStateOf(false) }
    var useReality by remember { mutableStateOf(false) }
    var sni by remember { mutableStateOf("") }
    var realityKey by remember { mutableStateOf("") }
    var shortId by remember { mutableStateOf("") }
    var validationError by remember { mutableStateOf<String?>(null) }

    MonoDialogFrame(
        title = context.getString(R.string.manual_input),
        onDismissRequest = onDismiss,
        actions = {
            MonoSecondaryButton(context.getString(R.string.cancel), onDismiss)
            MonoPrimaryButton(
                text = context.getString(R.string.save_profile),
                onClick = {
                    saveNode(
                        context = context,
                        onSave = onSave,
                        name = name,
                        server = server,
                        port = port,
                        secret = secret,
                        username = username,
                        method = method,
                        vmessSecurity = vmessSecurity,
                        useTls = useTls,
                        useReality = useReality,
                        sni = sni,
                        realityKey = realityKey,
                        shortId = shortId,
                        protocol = protocol,
                        onError = { validationError = it }
                    )
                }
            )
        },
        content = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 410.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(9.dp)
            ) {
                MonoField(
                    value = name,
                    onValueChange = { name = it },
                    label = context.getString(R.string.profile_name_optional)
                )

                Box(Modifier.fillMaxWidth()) {
                    MonoSecondaryButton(
                        text = context.getString(R.string.protocol) + ": " + protocolName(protocol),
                        onClick = { protocolMenuExpanded = true },
                        modifier = Modifier.fillMaxWidth()
                    )
                    DropdownMenu(
                        expanded = protocolMenuExpanded,
                        onDismissRequest = { protocolMenuExpanded = false },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp)
                    ) {
                        Protocol.entries.forEach { item ->
                            DropdownMenuItem(
                                text = { Text(protocolName(item)) },
                                onClick = {
                                    protocol = item
                                    useReality = false
                                    if (item == Protocol.HYSTERIA2) useTls = true
                                    protocolMenuExpanded = false
                                }
                            )
                        }
                    }
                }

                MonoField(
                    value = server,
                    onValueChange = { server = it },
                    label = context.getString(R.string.server_host)
                )
                MonoField(
                    value = port,
                    onValueChange = { port = it },
                    label = context.getString(R.string.server_port),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                )
                if (protocol == Protocol.HTTP || protocol == Protocol.SOCKS) {
                    MonoField(value = username, onValueChange = { username = it }, label = context.getString(R.string.proxy_username))
                }
                MonoField(
                    value = secret,
                    onValueChange = { secret = it },
                    label = context.getString(
                        if (protocol == Protocol.VLESS || protocol == Protocol.VMESS) {
                            R.string.uuid
                        } else {
                            R.string.password
                        }
                    )
                )

                if (protocol == Protocol.SHADOWSOCKS) {
                    MonoField(
                        value = method,
                        onValueChange = { method = it },
                        label = context.getString(R.string.encryption_method)
                    )
                }
                if (protocol == Protocol.VMESS) {
                    MonoField(
                        value = vmessSecurity,
                        onValueChange = { vmessSecurity = it },
                        label = context.getString(R.string.vmess_security)
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Checkbox(
                        checked = (useTls && protocol != Protocol.SOCKS) || protocol == Protocol.HYSTERIA2,
                        enabled = protocol !in setOf(Protocol.HYSTERIA2, Protocol.SOCKS),
                        onCheckedChange = { useTls = it },
                        colors = CheckboxDefaults.colors(
                            checkedColor = Mono.White,
                            uncheckedColor = Mono.Gray,
                            checkmarkColor = Mono.Black
                        )
                    )
                    Text(
                        text = context.getString(R.string.use_tls),
                        color = Mono.White,
                        fontSize = MonoSize(13)
                    )
                }

                MonoField(
                    value = sni,
                    onValueChange = { sni = it },
                    label = context.getString(R.string.sni_optional),
                    enabled = (useTls && protocol != Protocol.SOCKS) || useReality || protocol == Protocol.HYSTERIA2
                )

                if (protocol == Protocol.VLESS) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(
                            checked = useReality,
                            onCheckedChange = { useReality = it },
                            colors = CheckboxDefaults.colors(
                                checkedColor = Mono.White,
                                uncheckedColor = Mono.Gray,
                                checkmarkColor = Mono.Black
                            )
                        )
                        Text(
                            text = context.getString(R.string.use_reality),
                            color = Mono.White,
                            fontSize = MonoSize(13)
                        )
                    }

                    if (useReality) {
                        MonoField(
                            value = realityKey,
                            onValueChange = { realityKey = it },
                            label = context.getString(R.string.reality_public_key)
                        )
                        MonoField(
                            value = shortId,
                            onValueChange = { shortId = it },
                            label = context.getString(R.string.reality_short_id_optional)
                        )
                    }
                }

                validationError?.let { error ->
                    Text(
                        text = error,
                        color = Mono.White,
                        fontSize = MonoSize(12)
                    )
                }
            }
        }
    )
}

/** Confirmation used before one server is removed from a profile. */
@Composable
fun ConfirmDeleteNodeDialog(
    profileName: String,
    nodeName: String,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit
) {
    val context = LocalContext.current
    MonoDialogFrame(
        title = context.getString(R.string.delete_node_title),
        onDismissRequest = onDismiss,
        actions = {
            MonoSecondaryButton(context.getString(R.string.cancel), onDismiss)
            MonoPrimaryButton(context.getString(R.string.delete), onConfirm)
        },
        content = {
            Text(
                text = context.getString(R.string.delete_node_confirmation, nodeName, profileName),
                color = Mono.Gray,
                fontSize = MonoSize(13),
                maxLines = 5,
                overflow = TextOverflow.Ellipsis
            )
        }
    )
}

/** Small confirmation used before a profile is removed. */
@Composable
fun ConfirmDeleteDialog(
    profileName: String,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit
) {
    val context = LocalContext.current

    MonoDialogFrame(
        title = context.getString(R.string.delete_profile_title),
        onDismissRequest = onDismiss,
        actions = {
            MonoSecondaryButton(context.getString(R.string.cancel), onDismiss)
            MonoPrimaryButton(context.getString(R.string.delete), onConfirm)
        },
        content = {
            Text(
                text = context.getString(R.string.delete_profile_confirmation, profileName),
                color = Mono.Gray,
                fontSize = MonoSize(13),
                maxLines = 4,
                overflow = TextOverflow.Ellipsis
            )
        }
    )
}

// --------------------------------------------------------------------------- helpers

private fun saveNode(
    context: Context,
    onSave: (Node) -> Unit,
    name: String,
    server: String,
    port: String,
    secret: String,
    username: String,
    method: String,
    vmessSecurity: String,
    useTls: Boolean,
    useReality: Boolean,
    sni: String,
    realityKey: String,
    shortId: String,
    protocol: Protocol,
    onError: (String?) -> Unit
) {
    val host = server.trim().removeSurrounding("[", "]")
    val portNumber = port.toIntOrNull()

    val error = when {
        host.isBlank() -> context.getString(R.string.error_server_required)
        portNumber == null || portNumber !in 1..65535 -> context.getString(R.string.error_port_invalid)
        secret.isBlank() && protocol !in setOf(Protocol.HTTP, Protocol.SOCKS) -> context.getString(R.string.error_key_required)
        protocol in setOf(Protocol.HTTP, Protocol.SOCKS) && username.isBlank() && secret.isNotBlank() -> context.getString(R.string.proxy_username_required)
        protocol == Protocol.VLESS && useReality && realityKey.isBlank() -> context.getString(R.string.error_reality_key_required)
        else -> null
    }
    onError(error)
    if (error != null) return

    val tls = TlsConfig(
        enabled = true,
        serverName = sni.trim(),
        insecure = false,
        reality = if (protocol == Protocol.VLESS && useReality) {
            RealityConfig(
                enabled = true,
                publicKey = realityKey.trim(),
                shortId = shortId.trim()
            )
        } else {
            null
        }
    )

    val nodeName = name.trim().ifBlank { "${protocolName(protocol)} $host" }
    val uuid = if (protocol == Protocol.VLESS || protocol == Protocol.VMESS) secret.trim() else ""
    val password = if (protocol !in setOf(Protocol.VLESS, Protocol.VMESS)) secret.trim() else ""
    val encryptionMethod = if (protocol == Protocol.SHADOWSOCKS) method.trim() else ""
    val security = if (protocol == Protocol.VMESS) vmessSecurity.trim().ifBlank { "auto" } else "auto"

    onSave(
        Node(
            name = nodeName,
            type = protocol,
            server = host,
            serverPort = portNumber!!,
            uuid = uuid,
            password = password,
            username = if (protocol in setOf(Protocol.HTTP, Protocol.SOCKS)) username.trim() else "",
            security = security,
            method = encryptionMethod,
            tls = if ((useTls && protocol != Protocol.SOCKS) || (protocol == Protocol.VLESS && useReality) || protocol == Protocol.HYSTERIA2) tls else null
        )
    )
}

private fun readClipboard(context: Context): String? {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return null
    val clip = clipboard.primaryClip ?: return null
    if (clip.itemCount == 0) return null
    val item = clip.getItemAt(0) ?: return null
    return item.coerceToText(context)?.toString()
}

private fun protocolName(protocol: Protocol): String = when (protocol) {
    Protocol.VLESS -> "VLESS"
    Protocol.VMESS -> "VMess"
    Protocol.TROJAN -> "Trojan"
    Protocol.SHADOWSOCKS -> "Shadowsocks"
    Protocol.HYSTERIA2 -> "Hysteria2"
    Protocol.HTTP -> "HTTP(S)"
    Protocol.SOCKS -> "SOCKS5"
}
