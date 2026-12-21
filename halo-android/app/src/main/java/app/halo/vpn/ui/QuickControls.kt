package app.halo.vpn.ui

import android.app.StatusBarManager
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.graphics.drawable.Icon
import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.halo.vpn.HaloTile
import app.halo.vpn.HaloWidget
import app.halo.vpn.R

private const val TILE_HELP = "Раскройте шторку, нажмите «Изменить» и перетащите Halo VPN в быстрые настройки."
private const val WIDGET_HELP = "Удерживайте пустое место на главном экране телефона, выберите «Виджеты» и найдите Halo VPN."

private fun addTile(context: Context, result: (String) -> Unit) {
    if (Build.VERSION.SDK_INT < 33) return result(TILE_HELP)
    runCatching {
        val manager = context.getSystemService(StatusBarManager::class.java) ?: return result(TILE_HELP)
        manager.requestAddTileService(
            ComponentName(context, HaloTile::class.java), "Halo VPN",
            Icon.createWithResource(context, R.drawable.ic_tile), context.mainExecutor,
        ) { code ->
            result(when (code) {
                StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED -> "Плитка добавлена в шторку"
                StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED -> "Плитка уже есть в шторке"
                else -> TILE_HELP
            })
        }
    }.onFailure { result(TILE_HELP) }
}

private fun pinWidget(context: Context): Boolean = runCatching {
    val manager = AppWidgetManager.getInstance(context)
    manager.isRequestPinAppWidgetSupported &&
        manager.requestPinAppWidget(ComponentName(context, HaloWidget::class.java), null, null)
}.getOrDefault(false)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun QuickControlsSheet(close: () -> Unit) {
    val context = LocalContext.current
    val c = LocalHalo.current
    var help by remember { mutableStateOf<String?>(null) }
    ModalBottomSheet(onDismissRequest = close, containerColor = c.bg) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            T("Виджет и плитка", size = Sz.title, weight = Bold)
            T("Одно нажатие подключает VPN в режиме «Авто», повторное отключает.", color = c.muted, lines = 3)
            GroupRow(last = false, onClick = {
                help = null
                if (pinWidget(context)) close() else help = WIDGET_HELP
            }) {
                T("Виджет на рабочий стол", Modifier.weight(1f), size = Sz.body, weight = Semi)
                T("Добавить", weight = Semi, color = c.accent)
            }
            GroupRow(last = true, onClick = { addTile(context) { help = it } }) {
                T("Плитка в шторке", Modifier.weight(1f), size = Sz.body, weight = Semi)
                T(if (Build.VERSION.SDK_INT >= 33) "Добавить" else "Как добавить", weight = Semi, color = c.accent)
            }
            help?.let { T(it, color = c.accent, lines = 6) }
        }
    }
}
