package app.happ.vpn.ui.screens

import android.content.pm.ApplicationInfo
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.happ.vpn.core.*
import app.happ.vpn.ui.MainViewModel
import app.happ.vpn.ui.components.*
import app.happ.vpn.ui.theme.Mono
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun SplitTunnelSection(viewModel: MainViewModel, settings: Settings) {
    var appsOpen by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<Int?>(null) }
    var ruleOpen by remember { mutableStateOf(false) }
    MonoSectionLabel("Раздельное туннелирование")
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text("Приложения и сайты", color = Mono.White)
        Switch(settings.splitTunnelEnabled, onCheckedChange = { enabled ->
            viewModel.updateSettings { it.copy(splitTunnelEnabled = enabled) }
        }, colors = MonochromeSwitchColors())
    }
    if (!settings.splitTunnelEnabled) {
        Muted("Выключено: используются обычные настройки маршрутизации VPN. Сохранённые списки не удаляются.")
        return
    }
    Muted("Приоритет как на ПК: выбранные приложения → правила сайтов сверху вниз → обычные обходы сети → маршрут по умолчанию. После изменения переподключите VPN.")
    Choice("Приложения", settings.packageMode, PackageMode.entries) { mode ->
        viewModel.updateSettings { it.copy(packageMode = mode) }
    }
    MonoSecondaryButton("Выбрать приложения (${settings.packages.size})", onClick = { appsOpen = true })
    if (settings.packageMode == PackageMode.PROXY_ONLY && settings.packages.isNotEmpty()) {
        Muted("Выбранные приложения → VPN. Остальные → правила сайтов, затем напрямую.")
    } else {
        Choice("Для остального трафика", settings.splitTunnelDefault, listOf(RuleTarget.PROXY, RuleTarget.DIRECT)) { target ->
            viewModel.updateSettings { it.copy(splitTunnelDefault = target) }
        }
    }
    if (settings.packageMode != PackageMode.ALL && settings.packages.isNotEmpty()) {
        Muted("Android определяет приложение по UID. Приложения с общим UID разделяют правило. Для неизвестного UID работают правила сайтов и маршрут по умолчанию.")
        if (settings.fakeIpEnabled) {
            Muted("Для правил приложений выключите Fake-IP: текущий Xray не сохраняет нужный для определения UID адрес после FakeDNS. Иначе подключение будет остановлено с объяснением.")
            MonoSecondaryButton("Выключить Fake-IP", onClick = { viewModel.updateSettings { it.copy(fakeIpEnabled = false) } })
        }
    }
    MonoSectionLabel("Правила сайтов")
    Muted("Домены определяются через HTTP/TLS sniffing. Зашифрованные имена (ECH) и подключения без доступного имени могут не совпасть с правилом. DNS-запросы обрабатываются отдельно.")
    settings.routeRules.forEachIndexed { index, rule ->
        Column(Modifier.fillMaxWidth().background(Mono.Surface).padding(10.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("${index + 1}. ${rule.name.ifBlank { "Правило сайта" }}", color = Mono.White, modifier = Modifier.weight(1f))
                Switch(rule.enabled, onCheckedChange = { enabled ->
                    viewModel.updateSettings { old -> old.copy(routeRules = old.routeRules.mapIndexed { i, r -> if (i == index) r.copy(enabled = enabled) else r }) }
                }, colors = MonochromeSwitchColors())
            }
            Muted("${label(rule.target)} · ${rule.summary()}")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Изменить", color = Mono.White, modifier = Modifier.clickable { editing = index; ruleOpen = true }.padding(6.dp))
                Text("↑", color = Mono.White, modifier = Modifier.clickable {
                    if (index > 0) viewModel.updateSettings { old -> old.copy(routeRules = old.routeRules.toMutableList().apply { add(index - 1, removeAt(index)) }) }
                }.padding(6.dp))
                Text("↓", color = Mono.White, modifier = Modifier.clickable {
                    if (index < settings.routeRules.lastIndex) viewModel.updateSettings { old -> old.copy(routeRules = old.routeRules.toMutableList().apply { add(index + 1, removeAt(index)) }) }
                }.padding(6.dp))
                Text("Удалить", color = Mono.White, modifier = Modifier.clickable {
                    viewModel.updateSettings { old -> old.copy(routeRules = old.routeRules.filterIndexed { i, _ -> i != index }) }
                }.padding(6.dp))
            }
        }
    }
    MonoSecondaryButton("Добавить правило сайта", onClick = { editing = null; ruleOpen = true })
    if (appsOpen) AppPicker(settings.packages, onDismiss = { appsOpen = false }) { selected ->
        viewModel.updateSettings { it.copy(packages = selected) }; appsOpen = false
    }
    if (ruleOpen) SiteRuleEditor(editing?.let { settings.routeRules.getOrNull(it) }, onDismiss = { ruleOpen = false }) { rule ->
        val index = editing
        viewModel.updateSettings { old ->
            old.copy(routeRules = if (index == null) old.routeRules + rule else old.routeRules.mapIndexed { i, r -> if (i == index) rule else r })
        }
        ruleOpen = false
    }
}

private fun label(value: Any): String = when (value) {
    PackageMode.ALL -> "Все приложения"
    PackageMode.PROXY_ONLY -> "Выбранные через VPN"
    PackageMode.BYPASS_ONLY -> "Выбранные напрямую"
    RuleTarget.PROXY -> "Через VPN"
    RuleTarget.DIRECT -> "Напрямую"
    RuleTarget.REJECT -> "Блокировать"
    else -> value.toString()
}

@Composable
private fun <T> Choice(title: String, selected: T, options: List<T>, onSelect: (T) -> Unit) {
    Muted(title)
    options.forEach { option ->
        Row(Modifier.fillMaxWidth().clickable { onSelect(option) }.padding(vertical = 6.dp)) {
            Text(if (selected == option) "●  " else "○  ", color = Mono.White)
            Text(label(option as Any), color = Mono.White)
        }
    }
}

private data class InstalledApp(val packageName: String, val title: String, val system: Boolean)

@Composable
private fun AppPicker(initial: List<String>, onDismiss: () -> Unit, onSave: (List<String>) -> Unit) {
    val context = LocalContext.current
    var selected by remember { mutableStateOf(initial.toSet()) }
    var query by remember { mutableStateOf("") }
    var system by remember { mutableStateOf(false) }
    var loadError by remember { mutableStateOf(false) }
    val apps by produceState<List<InstalledApp>?>(null) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                context.packageManager.getInstalledApplications(0)
                    .filter { it.packageName != context.packageName }
                    .map { InstalledApp(it.packageName, it.loadLabel(context.packageManager).toString(), it.flags and ApplicationInfo.FLAG_SYSTEM != 0) }
                    .sortedBy { it.title.lowercase() }
            }.onFailure { loadError = true }.getOrDefault(emptyList())
        }
    }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.fillMaxWidth().fillMaxHeight(0.92f).padding(14.dp).background(Mono.Black).padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Приложения (${selected.size})", color = Mono.White)
            MonoField(query, { query = it }, label = "Поиск по имени или пакету")
            Row {
                Checkbox(system, onCheckedChange = { system = it }); Text("Системные приложения", color = Mono.White)
            }
            if (apps == null) Muted("Загрузка…")
            if (loadError) Muted("Не удалось получить список. Сохранённый выбор не изменён.")
            val missing = if (apps == null || loadError) emptyList() else selected.filter { pkg -> apps!!.none { it.packageName == pkg } }
            if (missing.isNotEmpty()) {
                Muted("Не установлены: ${missing.joinToString()}")
                MonoSecondaryButton("Убрать отсутствующие", onClick = { selected = selected - missing.toSet() })
            }
            val filtered = apps.orEmpty().filter { (!it.system || system || it.packageName in selected) &&
                (it.title.contains(query, true) || it.packageName.contains(query, true)) }
                .sortedByDescending { it.packageName in selected }
            LazyColumn(Modifier.weight(1f)) {
                items(filtered, key = { it.packageName }) { app ->
                    Row(Modifier.fillMaxWidth().clickable { selected = if (app.packageName in selected) selected - app.packageName else selected + app.packageName }.padding(vertical = 4.dp)) {
                        Checkbox(app.packageName in selected, onCheckedChange = { checked -> selected = if (checked) selected + app.packageName else selected - app.packageName })
                        Column { Text(app.title, color = Mono.White); Muted(app.packageName) }
                    }
                }
            }
            MonoPrimaryButton("Сохранить", onClick = { onSave(selected.sorted()) })
            MonoSecondaryButton("Отмена", onClick = onDismiss)
        }
    }
}

@Composable
private fun SiteRuleEditor(original: RouteRule?, onDismiss: () -> Unit, onSave: (RouteRule) -> Unit) {
    val rule = original ?: RouteRule()
    var name by remember { mutableStateOf(rule.name) }
    var suffix by remember { mutableStateOf(rule.domainSuffix.joinToString("\n")) }
    var exact by remember { mutableStateOf(rule.domain.joinToString("\n")) }
    var keyword by remember { mutableStateOf(rule.domainKeyword.joinToString("\n")) }
    var ip by remember { mutableStateOf(rule.ipCidr.joinToString("\n")) }
    var ports by remember { mutableStateOf(rule.port.joinToString(",")) }
    var protocols by remember { mutableStateOf(rule.protocol.joinToString(",")) }
    var target by remember { mutableStateOf(rule.target) }
    var error by remember { mutableStateOf("") }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.fillMaxWidth().fillMaxHeight(0.94f).padding(14.dp).background(Mono.Black).padding(14.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Правило сайта", color = Mono.White)
            MonoField(name, { name = it }, label = "Название")
            MonoField(suffix, { suffix = it }, label = "Домен и поддомены: example.com", singleLine = false, minLines = 2, maxLines = 4)
            MonoField(exact, { exact = it }, label = "Только точный домен", singleLine = false, minLines = 2, maxLines = 4)
            MonoField(keyword, { keyword = it }, label = "Ключевое слово в домене")
            MonoField(ip, { ip = it }, label = "IP или подсети CIDR")
            MonoField(ports, { ports = it }, label = "Порты: 443, 8000-8999")
            MonoField(protocols, { protocols = it }, label = "Протоколы: http, tls, bittorrent")
            Muted("Несколько значений — через запятую или пробел. Разные заполненные условия объединяются через И. Первое совпавшее правило побеждает.")
            if (rule.ruleSet.isNotEmpty() || rule.invert) Muted("Импортированные geo-условия и инверсия сохраняются без изменения.")
            Choice("Действие", target, RuleTarget.entries) { target = it }
            if (error.isNotBlank()) Muted(error)
            MonoPrimaryButton("Сохранить", onClick = {
                runCatching {
                    fun domains(text: String, old: List<String>): List<String> =
                        if (text == old.joinToString("\n")) old else SiteRuleInput.domains(text)
                    val next = rule.copy(name = name.trim(), domainSuffix = domains(suffix, rule.domainSuffix),
                        domain = domains(exact, rule.domain), domainKeyword = SiteRuleInput.tokens(keyword),
                        ipCidr = if (ip == rule.ipCidr.joinToString("\n")) rule.ipCidr else SiteRuleInput.cidrs(ip),
                        port = SiteRuleInput.ports(ports), protocol = SiteRuleInput.tokens(protocols), target = target)
                    require(!next.isEmpty) { "Добавьте хотя бы одно условие." }
                    require(!next.invert || next.toJson("proxy") != null) { "Xray поддерживает инверсию только одного IP-условия." }
                    next
                }.onSuccess(onSave).onFailure { error = it.message ?: "Некорректное правило" }
            })
            MonoSecondaryButton("Отмена", onClick = onDismiss)
        }
    }
}
