package app.halo.vpn.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.halo.vpn.BuildConfigInfo
import app.halo.vpn.update.AppUpdates
import kotlinx.coroutines.launch

@Composable
internal fun AppUpdateControls() {
    val context = LocalContext.current
    val current by AppUpdates.ui.collectAsState()
    val scope = rememberCoroutineScope()
    Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("Приложение · ${BuildConfigInfo.version(context)}")
        Text("Проверка каждые 6 часов в сети без лимита трафика. Halo скачает обновление и предложит установить его. Установку нужно подтвердить в Android.")
        OutlinedButton(onClick = { AppUpdates.setAutomatic(context, !current.automatic) }) {
            Text("Автообновление · ${if (current.automatic) "Вкл" else "Выкл"}")
        }
        OutlinedButton(enabled = !current.checking, onClick = { AppUpdates.checkNow(context) }) {
            Text(if (current.checking) "Обновление…" else "Проверить обновление")
        }
        current.version?.let { version ->
            OutlinedButton(onClick = { scope.launch { AppUpdates.install(context) } }) { Text("Установить $version") }
        }
        if (current.status.isNotBlank()) Text(current.status)
        TextButton(onClick = { AppUpdates.openReleasePage(context) }) { Text("Страница релиза на GitHub") }
    }
}

@Composable
internal fun AppUpdateDialog(onClose: () -> Unit) {
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Обновление Halo VPN") },
        text = { AppUpdateControls() },
        confirmButton = { TextButton(onClick = onClose) { Text("Позже") } },
    )
}
