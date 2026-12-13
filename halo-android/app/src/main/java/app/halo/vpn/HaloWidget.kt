package app.halo.vpn

import android.app.Activity
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.VpnService
import android.os.Bundle
import android.widget.RemoteViews
import app.halo.vpn.core.Engine
import app.halo.vpn.core.Store
import app.halo.vpn.core.VpnState

internal val VpnState.active get() = this is VpnState.On || this is VpnState.Connecting

internal val VpnState.statusText get() = when (this) {
    VpnState.Off -> "Выключен"
    VpnState.Connecting -> "Подключение…"
    is VpnState.On -> "Включён"
    is VpnState.Failed -> "Ошибка"
}

// Проверяем разрешение и состояние в момент нажатия. Лаунчер может хранить старый RemoteViews.
internal fun toggleVpn(context: Context, openApp: (Intent) -> Unit) {
    when {
        Engine.state.value.active -> HaloVpnService.start(context, HaloVpnService.ACTION_DISCONNECT)
        Store(context).activeSubs.isEmpty() || VpnService.prepare(context) != null ->
            openApp(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra(MainActivity.EXTRA_CONNECT, true).putExtra(MainActivity.EXTRA_AUTO, true))
        else -> HaloVpnService.start(context, HaloVpnService.ACTION_CONNECT_AUTO)
    }
}

class WidgetToggleActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) toggleVpn(this) { startActivity(it) }
        finish()
    }
}

class HaloWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        render(context, manager, ids)
    }

    companion object {
        fun refresh(context: Context) {
            val manager = AppWidgetManager.getInstance(context) ?: return
            val ids = manager.getAppWidgetIds(ComponentName(context, HaloWidget::class.java))
            if (ids.isNotEmpty()) render(context, manager, ids)
        }

        private fun render(context: Context, manager: AppWidgetManager, ids: IntArray) {
            val state = Engine.state.value
            val color = when (state) {
                is VpnState.On -> 0xFF8FA3FF.toInt()
                is VpnState.Failed -> 0xFFFF9A5C.toInt()
                else -> 0xFFBEC1CE.toInt()
            }
            val action = when (state) {
                VpnState.Connecting -> "Отменить"
                is VpnState.On -> "Отключить"
                else -> "Включить"
            }
            val click = PendingIntent.getActivity(
                context, 0, Intent(context, WidgetToggleActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
            )
            val views = RemoteViews(context.packageName, R.layout.halo_widget).apply {
                setTextViewText(R.id.widget_status, state.statusText)
                setTextColor(R.id.widget_status, color)
                setInt(R.id.widget_icon, "setColorFilter", color)
                setContentDescription(R.id.widget_toggle, "Halo VPN. ${state.statusText}. $action")
                setOnClickPendingIntent(R.id.widget_toggle, click)
            }
            manager.updateAppWidget(ids, views)
        }
    }
}
