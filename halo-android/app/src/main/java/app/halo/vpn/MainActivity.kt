package app.halo.vpn

import android.Manifest
import android.app.UiModeManager
import android.content.Intent
import android.content.res.Configuration
import android.content.pm.PackageManager
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.toArgb
import app.halo.vpn.ui.DarkHalo
import app.halo.vpn.ui.HaloRoot
import app.halo.vpn.ui.HaloTheme
import app.halo.vpn.ui.LightHalo
import app.halo.vpn.ui.MainViewModel
import app.halo.vpn.ui.HaloTvRoot
import app.halo.vpn.ui.isDark
import app.halo.vpn.ui.AppUpdateDialog
import app.halo.vpn.update.AppUpdates
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions

class MainActivity : ComponentActivity() {
    private val vm: MainViewModel by viewModels()
    private val resumed = mutableStateOf(false)
    private val updateDialog = mutableStateOf(false)

    private val askVpn = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (it.resultCode == RESULT_OK) vm.connect() else vm.message.value = "Без разрешения Android не даст включить VPN"
    }
    private val askQuickVpn = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (it.resultCode == RESULT_OK) HaloVpnService.start(this, HaloVpnService.ACTION_CONNECT_AUTO)
        else vm.message.value = "Без разрешения Android не даст включить VPN"
    }
    private val askNotify = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    /** QR-код подписки: ссылка https://… или halo://install-config?url=… */
    private val scan = registerForActivityResult(ScanContract()) { r ->
        val text = r.contents?.trim() ?: return@registerForActivityResult
        val uri = runCatching { android.net.Uri.parse(text) }.getOrNull()
        when {
            uri?.scheme == "halo" -> uri.getQueryParameter("url")?.let { vm.addSubscription(it) }
            text.startsWith("http") -> vm.addSubscription(text)
            else -> vm.message.value = "В QR-коде нет ссылки на подписку"
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val television = getSystemService(UiModeManager::class.java)?.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION ||
            packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)
        if (!television && Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            askNotify.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (savedInstanceState == null) {
            handle(intent)
            // Не дублируем запрос VPN при открытии из виджета или уведомления.
            if (intent?.getBooleanExtra(EXTRA_CONNECT, false) != true &&
                app.halo.vpn.core.Store(this).autoConnect && vm.vpn.value is app.halo.vpn.core.VpnState.Off
            ) connect()
        }
        setContent {
            val updates by AppUpdates.ui.collectAsState()
            LaunchedEffect(resumed.value, updates.version, updates.checking, updates.automatic) {
                if (!television && resumed.value && !updates.checking && updates.version != null &&
                    AppUpdates.claimOffer(this@MainActivity)
                ) updateDialog.value = true
            }
            val theme by vm.theme.collectAsState()
            val dark = isDark(theme)
            LaunchedEffect(dark) {
                val bar = (if (dark) DarkHalo.nav else LightHalo.nav).toArgb()
                enableEdgeToEdge(
                    statusBarStyle = if (dark) SystemBarStyle.dark(android.graphics.Color.TRANSPARENT) else SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
                    navigationBarStyle = if (dark) SystemBarStyle.dark(bar) else SystemBarStyle.light(bar, bar),
                )
            }
            HaloTheme(theme) {
                if (television) HaloTvRoot(vm, onConnect = ::connect)
                else HaloRoot(vm, onConnect = ::connect, onScanQr = ::scanQr)
                if (updateDialog.value) AppUpdateDialog { updateDialog.value = false }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    /** halo://install-config?url=… — добавить подписку; из плитки или уведомления — сразу подключиться. */
    private fun handle(intent: Intent?) {
        if (intent?.getBooleanExtra(EXTRA_UPDATE, false) == true) updateDialog.value = true
        val data = intent?.data
        if (data?.scheme == "halo") data.getQueryParameter("url")?.let { vm.addSubscription(it) }
        if (intent?.getBooleanExtra(EXTRA_CONNECT, false) == true) {
            requestVpn(auto = intent.getBooleanExtra(EXTRA_AUTO, false))
        }
    }

    private fun connect() = requestVpn(auto = false)

    private fun requestVpn(auto: Boolean) {
        if (vm.subs.value.isEmpty()) {
            vm.message.value = "Сначала добавьте подписку во вкладке «Доступ»"
            return
        }
        val ask = VpnService.prepare(this)
        when {
            ask != null -> (if (auto) askQuickVpn else askVpn).launch(ask)
            auto -> HaloVpnService.start(this, HaloVpnService.ACTION_CONNECT_AUTO)
            else -> vm.connect()
        }
    }

    private fun scanQr() {
        scan.launch(ScanOptions().setPrompt("Наведите камеру на QR-код подписки").setBeepEnabled(false).setOrientationLocked(false))
    }

    override fun onResume() {
        super.onResume()
        resumed.value = true
    }

    override fun onPause() {
        resumed.value = false
        super.onPause()
    }

    override fun onStart() {
        super.onStart()
        visible = true
        vm.onVisible()
        AppUpdates.onOpen(this)
    }

    override fun onStop() {
        visible = false
        vm.onHidden()
        super.onStop()
    }

    companion object {
        const val EXTRA_UPDATE = "app_update"
        const val EXTRA_CONNECT = "connect"
        const val EXTRA_AUTO = "connect_auto"

        @Volatile
        var visible = false
    }
}
