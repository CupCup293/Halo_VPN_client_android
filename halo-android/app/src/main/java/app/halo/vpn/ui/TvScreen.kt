package app.halo.vpn.ui

import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.halo.vpn.core.ConfigBuilder
import app.halo.vpn.core.Mode
import app.halo.vpn.core.VpnState

private enum class TvPage(val title: String) {
    Connection("Подключение"), Servers("Серверы"), Subscriptions("Подписки"), Settings("Настройки"),
}

@Composable
fun HaloTvRoot(vm: MainViewModel, onConnect: () -> Unit) {
    val vpn by vm.vpn.collectAsState()
    val mode by vm.mode.collectAsState()
    val servers by vm.servers.collectAsState()
    val testing by vm.testing.collectAsState()
    val subscriptions by vm.subs.collectAsState()
    val active by vm.activeSub.collectAsState()
    val allInOne by vm.allInOne.collectAsState()
    val downloading by vm.updating.collectAsState()
    val adding by vm.adding.collectAsState()
    val autoConnect by vm.autoConnect.collectAsState()
    val failover by vm.failover.collectAsState()
    val message by vm.message.collectAsState()
    val focus = remember { FocusRequester() }
    val snackbar = remember { SnackbarHostState() }
    var page by rememberSaveable { mutableStateOf(TvPage.Connection) }
    var link by remember { mutableStateOf("") }
    var search by rememberSaveable { mutableStateOf("") }
    val context = LocalContext.current
    val keyboard = LocalSoftwareKeyboardController.current

    fun addSubscription() {
        if (link.isBlank() || adding != null) return
        keyboard?.hide()
        vm.addSubscription(link.trim())
    }

    BackHandler(page != TvPage.Connection) {
        page = TvPage.Connection
        focus.requestFocus()
    }
    LaunchedEffect(Unit) { focus.requestFocus() }
    LaunchedEffect(message) {
        val current = message ?: return@LaunchedEffect
        snackbar.showSnackbar(current)
        if (vm.message.value == current) vm.message.value = null
    }
    LaunchedEffect(subscriptions) {
        if (subscriptions.any { it.url == link.trim() }) link = ""
    }

    Scaffold(snackbarHost = { SnackbarHost(snackbar) }) { insets ->
        Column(
            Modifier.fillMaxSize().padding(insets).padding(horizontal = 42.dp, vertical = 23.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text("Halo VPN", style = MaterialTheme.typography.headlineMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TvPage.entries.forEach { item ->
                    TvButton(
                        item.title, selected = page == item,
                        modifier = if (item == TvPage.Connection) Modifier.focusRequester(focus) else Modifier,
                    ) { page = item }
                }
            }
            LazyColumn(
                modifier = Modifier.fillMaxWidth().weight(1f),
                contentPadding = PaddingValues(top = 4.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                when (page) {
                    TvPage.Connection -> {
                        item {
                            Text(
                                when (val state = vpn) {
                                    VpnState.Off -> "VPN отключён"
                                    VpnState.Connecting -> "Подключение…"
                                    is VpnState.On -> "VPN подключён"
                                    is VpnState.Failed -> state.message
                                },
                                style = MaterialTheme.typography.headlineMedium,
                            )
                        }
                        item { Text("Режим · ${mode.title}") }
                        servers.current?.let { current -> item { Text("Сервер · $current") } }
                        item {
                            TvButton(
                                if (vpn is VpnState.On) "Отключить VPN" else "Подключить VPN",
                                enabled = vpn != VpnState.Connecting && subscriptions.isNotEmpty(),
                            ) { if (vpn is VpnState.On) vm.disconnect() else onConnect() }
                        }
                        if (subscriptions.isEmpty()) item {
                            TvButton("Добавить подписку") { page = TvPage.Subscriptions }
                        }
                    }
                    TvPage.Servers -> {
                        item {
                            OutlinedTextField(
                                value = search, onValueChange = { search = it }, label = { Text("Поиск сервера") },
                                singleLine = true, keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                keyboardActions = KeyboardActions(onSearch = { keyboard?.hide() }),
                            )
                        }
                        item {
                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                TvButton(ConfigBuilder.AUTO, selected = servers.selected == ConfigBuilder.AUTO, enabled = servers.servers.isNotEmpty()) { vm.select(ConfigBuilder.AUTO) }
                                TvButton(if (testing) "Проверка…" else "Проверить задержку", enabled = !testing && servers.servers.isNotEmpty()) { vm.testAll() }
                            }
                        }
                        val found = servers.servers.filter { it.name.contains(search.trim(), ignoreCase = true) }
                        if (found.isEmpty()) item { Text("Подходящих серверов пока нет") }
                        items(found, key = { it.name }) { server ->
                            val suffix = server.delay?.takeIf { it > 0 }?.let { " · $it мс" }.orEmpty()
                            TvButton(server.name + suffix, selected = servers.selected == server.name, modifier = Modifier.fillMaxWidth()) {
                                vm.select(server.name)
                            }
                        }
                    }
                    TvPage.Subscriptions -> {
                        item {
                            OutlinedTextField(
                                value = link, onValueChange = { link = it }, label = { Text("Ссылка подписки") },
                                modifier = Modifier.fillMaxWidth(), singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                                keyboardActions = KeyboardActions(onGo = { addSubscription() }),
                            )
                        }
                        item {
                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                TvButton(if (adding != null) "Добавляем…" else "Добавить", enabled = link.isNotBlank() && adding == null, onClick = ::addSubscription)
                                TvButton("Вставить ссылку") {
                                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                    val text = clipboard.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString()
                                    if (text.isNullOrBlank()) vm.message.value = "В буфере обмена нет ссылки" else link = text.trim()
                                }
                                if (subscriptions.isNotEmpty()) TvButton("Обновить", enabled = !downloading) { vm.updateSubscriptions() }
                            }
                        }
                        if (subscriptions.size > 1) item {
                            TvButton("Все подписки", selected = allInOne) { vm.setAllInOne(true) }
                        }
                        items(subscriptions, key = { it.id }) { subscription ->
                            TvButton(subscription.title, selected = !allInOne && active == subscription.id, modifier = Modifier.fillMaxWidth()) {
                                if (allInOne) vm.setAllInOne(false)
                                vm.useSubscription(subscription.id)
                            }
                        }
                    }
                    TvPage.Settings -> {
                        item { AppUpdateControls() }
                        item { Text("Маршрутизация", style = MaterialTheme.typography.titleLarge) }
                        items(Mode.entries, key = { it.id }) { item ->
                            TvButton(item.title, selected = mode == item) { vm.setMode(item) }
                        }
                        item {
                            TvButton("Подключать при запуске · ${if (autoConnect) "Вкл" else "Выкл"}", selected = autoConnect) {
                                vm.setAutoConnect(!autoConnect)
                            }
                        }
                        item {
                            TvButton("Резервный сервер · ${if (failover) "Вкл" else "Выкл"}", selected = failover) {
                                vm.setFailover(!failover)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TvButton(
    text: String,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.onFocusChanged { focused = it.hasFocus },
        border = BorderStroke(if (focused) 3.dp else 1.dp, if (focused || selected) colors.primary else colors.outline),
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = if (focused || selected) colors.primaryContainer else colors.surface,
            contentColor = if (focused || selected) colors.onPrimaryContainer else colors.onSurface,
        ),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
    ) { Text(text, maxLines = 1, overflow = TextOverflow.Ellipsis) }
}
