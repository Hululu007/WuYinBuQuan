package com.musicfusion.app.ui

import android.Manifest
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.net.wifi.WifiManager
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.core.content.ContextCompat
import com.musicfusion.app.settings.DeviceConnectionSettings
import com.musicfusion.app.ui.theme.LocalMusicFusionTokens
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.DatagramPacket
import java.net.InetAddress
import java.net.MulticastSocket

/**
 * fix80 设备连接子页（原型确认）：当前播放设备 / 车载蓝牙管理
 * （已配对设备 + 连接自动播放、断开自动暂停不外放、车载歌词
 * 同步、来电导航压低四开关）/ 蓝牙耳机与音箱 / DLNA 投放 /
 * Android Auto 规划中置灰 / 有线 AUX·USB 说明。
 * 连接/断开蓝牙走系统蓝牙设置（安卓不开放 App 直连 A2DP），
 * 点设备行直达系统设置，不假装已连；DLNA 经 SSDP 搜索局域网
 * MediaRenderer，搜到列出，投放播放随开关启用。
 */
@Composable
fun DeviceConnectionSection(
    settings: DeviceConnectionSettings,
    onSettingsChange: (DeviceConnectionSettings) -> Unit,
) {
    val tokens = LocalMusicFusionTokens.current
    val context = LocalContext.current
    val cardShape = RoundedCornerShape(tokens.cardRadius)
    val cardColors = CardDefaults.cardColors(
        containerColor = tokens.card, contentColor = tokens.onSurface,
    )
    var refreshTick by remember { mutableStateOf(0) }
    val outputs = remember(refreshTick) { audioOutputLabels(context) }
    var btGranted by remember {
        mutableStateOf(hasBluetoothConnect(context))
    }
    val btLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        btGranted = granted
        refreshTick++
    }
    val bonded = remember(refreshTick, btGranted) {
        if (btGranted) bondedDeviceNames(context) else emptyList()
    }
    var dlnaDevices by remember { mutableStateOf<List<String>>(emptyList()) }
    var dlnaSearching by remember { mutableStateOf(false) }
    var dlnaSearched by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    fun openBluetoothSettings() {
        runCatching {
            context.startActivity(
                Intent(Settings.ACTION_BLUETOOTH_SETTINGS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
    }

    @Composable
    fun switchRow(
        title: String, subtitle: String,
        checked: Boolean, onChange: (Boolean) -> Unit,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(title, fontSize = tokens.bodySize)
                Text(
                    subtitle, fontSize = tokens.captionSize,
                    color = tokens.onSurfaceMuted,
                )
            }
            Switch(checked = checked, onCheckedChange = onChange)
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(tokens.sectionSpacing)) {
        // 当前播放设备
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = cardShape, colors = cardColors,
        ) {
            Column(
                modifier = Modifier.padding(tokens.cardPadding),
                verticalArrangement = Arrangement.spacedBy(tokens.itemSpacing),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "当前播放设备",
                        fontSize = tokens.sectionTitleSize,
                        fontWeight = FontWeight.SemiBold,
                    )
                    TextButton(onClick = { refreshTick++ }) {
                        Text("刷新")
                    }
                }
                if (outputs.isEmpty()) {
                    Text(
                        "本机扬声器", fontSize = tokens.bodySize,
                    )
                } else {
                    outputs.forEach { label ->
                        Text("· $label", fontSize = tokens.bodySize)
                    }
                }
                Text(
                    "连上车载蓝牙/耳机/音箱后声音自动走该设备，" +
                        "方向盘与车机按键切歌经媒体会话生效",
                    fontSize = tokens.captionSize,
                    color = tokens.onSurfaceMuted,
                )
            }
        }
        // 车载蓝牙管理
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = cardShape, colors = cardColors,
        ) {
            Column(
                modifier = Modifier.padding(tokens.cardPadding),
                verticalArrangement = Arrangement.spacedBy(tokens.itemSpacing),
            ) {
                Text(
                    "车载蓝牙管理",
                    fontSize = tokens.sectionTitleSize,
                    fontWeight = FontWeight.SemiBold,
                )
                if (!btGranted) {
                    Text(
                        "查看已配对车载设备需蓝牙连接权限",
                        fontSize = tokens.captionSize,
                        color = tokens.onSurfaceMuted,
                    )
                    TextButton(onClick = {
                        if (Build.VERSION.SDK_INT >= 31) {
                            btLauncher.launch(Manifest.permission.BLUETOOTH_CONNECT)
                        } else {
                            btGranted = true
                            refreshTick++
                        }
                    }) { Text("允许蓝牙连接") }
                } else if (bonded.isEmpty()) {
                    Text(
                        "暂无已配对设备，先在系统蓝牙里配对车载音响",
                        fontSize = tokens.captionSize,
                        color = tokens.onSurfaceMuted,
                    )
                } else {
                    bonded.forEach { name ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(name, fontSize = tokens.bodySize)
                            TextButton(onClick = { openBluetoothSettings() }) {
                                Text("连接 / 断开")
                            }
                        }
                    }
                }
                TextButton(onClick = { openBluetoothSettings() }) {
                    Text("打开系统蓝牙设置配对新设备")
                }
                switchRow(
                    "连接自动播放", "连上车载蓝牙自动接着播",
                    settings.carAutoPlay,
                ) { onSettingsChange(settings.copy(carAutoPlay = it)) }
                switchRow(
                    "断开自动暂停", "下车断开自动暂停，不外放",
                    settings.carAutoPause,
                ) { onSettingsChange(settings.copy(carAutoPause = it)) }
                switchRow(
                    "车载歌词同步", "歌词同步显示到车机屏",
                    settings.carLyricSync,
                ) { onSettingsChange(settings.copy(carLyricSync = it)) }
                switchRow(
                    "来电 / 导航压低音量", "通话与导航播报时自动压低",
                    settings.duckOnCallNav,
                ) { onSettingsChange(settings.copy(duckOnCallNav = it)) }
            }
        }
        // 蓝牙耳机与音箱
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = cardShape, colors = cardColors,
        ) {
            Column(
                modifier = Modifier.padding(tokens.cardPadding),
                verticalArrangement = Arrangement.spacedBy(tokens.itemSpacing),
            ) {
                Text(
                    "蓝牙耳机与音箱",
                    fontSize = tokens.sectionTitleSize,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    "与车载共用已配对列表，连接后当前播放设备自动切换；" +
                        "耳机按键切歌同样经媒体会话生效",
                    fontSize = tokens.captionSize,
                    color = tokens.onSurfaceMuted,
                )
                TextButton(onClick = { openBluetoothSettings() }) {
                    Text("管理蓝牙耳机与音箱")
                }
            }
        }
        // DLNA 投放
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = cardShape, colors = cardColors,
        ) {
            Column(
                modifier = Modifier.padding(tokens.cardPadding),
                verticalArrangement = Arrangement.spacedBy(tokens.itemSpacing),
            ) {
                Text(
                    "设备投放（DLNA）",
                    fontSize = tokens.sectionTitleSize,
                    fontWeight = FontWeight.SemiBold,
                )
                switchRow(
                    "允许 DLNA 投放", "投放到同一局域网的电视 / 音箱",
                    settings.dlnaCast,
                ) { onSettingsChange(settings.copy(dlnaCast = it)) }
                TextButton(
                    enabled = settings.dlnaCast && !dlnaSearching,
                    onClick = {
                        dlnaSearching = true
                        scope.launch {
                            dlnaDevices = discoverDlnaRenderers(context)
                            dlnaSearching = false
                            dlnaSearched = true
                        }
                    },
                ) {
                    Text(if (dlnaSearching) "搜索中…" else "搜索投放设备")
                }
                when {
                    dlnaDevices.isNotEmpty() -> dlnaDevices.forEach { name ->
                        Text("· $name", fontSize = tokens.bodySize)
                    }
                    dlnaSearched && !dlnaSearching -> Text(
                        "未搜到 DLNA 设备，确认电视/音箱与手机同一 Wi-Fi",
                        fontSize = tokens.captionSize,
                        color = tokens.onSurfaceMuted,
                    )
                }
            }
        }
        // Android Auto 规划中 + 有线说明
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = cardShape, colors = cardColors,
        ) {
            Column(
                modifier = Modifier.padding(tokens.cardPadding),
                verticalArrangement = Arrangement.spacedBy(tokens.itemSpacing),
            ) {
                Text(
                    "Android Auto（规划中）",
                    fontSize = tokens.sectionTitleSize,
                    fontWeight = FontWeight.SemiBold,
                    color = tokens.onSurfaceMuted,
                )
                Text(
                    "车机大屏版规划中，先用车载蓝牙听歌",
                    fontSize = tokens.captionSize,
                    color = tokens.onSurfaceMuted,
                )
                Text(
                    "有线连接：AUX / USB 连车载或音箱后声音自动走有线，" +
                        "无需在此设置",
                    fontSize = tokens.captionSize,
                    color = tokens.onSurfaceMuted,
                )
            }
        }
    }
}

private fun hasBluetoothConnect(context: Context): Boolean =
    Build.VERSION.SDK_INT < 31 || ContextCompat.checkSelfPermission(
        context, Manifest.permission.BLUETOOTH_CONNECT,
    ) == PackageManager.PERMISSION_GRANTED

private fun bondedDeviceNames(context: Context): List<String> =
    runCatching {
        val manager = context.getSystemService(Context.BLUETOOTH_SERVICE)
            as? BluetoothManager
        manager?.adapter?.bondedDevices.orEmpty()
            .mapNotNull { device ->
                runCatching { device.name }.getOrNull()
                    ?.takeIf { it.isNotBlank() }
            }
            .sorted()
    }.getOrDefault(emptyList())

/** 当前音频输出设备标签（蓝牙/有线/USB/扬声器），无权限依赖。 */
private fun audioOutputLabels(context: Context): List<String> =
    runCatching {
        val audio = context.getSystemService(Context.AUDIO_SERVICE)
            as? AudioManager ?: return emptyList()
        audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            .map { device ->
                val kind = when (device.type) {
                    AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
                    AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> "蓝牙"
                    AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
                    AudioDeviceInfo.TYPE_WIRED_HEADSET -> "有线耳机"
                    AudioDeviceInfo.TYPE_USB_DEVICE,
                    AudioDeviceInfo.TYPE_USB_HEADSET -> "USB"
                    AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "本机扬声器"
                    AudioDeviceInfo.TYPE_HDMI -> "HDMI"
                    else -> "音频设备"
                }
                val name = runCatching {
                    device.productName?.toString()
                }.getOrNull()?.takeIf { it.isNotBlank() }
                if (name != null && kind != "本机扬声器") "$kind · $name"
                else kind
            }
            .distinct()
    }.getOrDefault(emptyList())

/**
 * SSDP 搜索局域网 DLNA MediaRenderer（3 秒窗口）：发 M-SEARCH
 * 多播，收集应答的 SERVER/LOCATION 去重列出。失败返回空表，
 * UI 明示未搜到，不假装有设备。
 */
private suspend fun discoverDlnaRenderers(context: Context): List<String> =
    withContext(Dispatchers.IO) {
        val wifi = context.applicationContext
            .getSystemService(Context.WIFI_SERVICE) as? WifiManager
        val lock = wifi?.createMulticastLock("wuyinbuquan-dlna")
            ?.apply { setReferenceCounted(false) }
        runCatching { lock?.acquire() }
        try {
            val found = linkedSetOf<String>()
            MulticastSocket().use { socket ->
                socket.soTimeout = 800
                val group = InetAddress.getByName("239.255.255.250")
                val query = (
                    "M-SEARCH * HTTP/1.1\r\n" +
                        "HOST: 239.255.255.250:1900\r\n" +
                        "MAN: \"ssdp:discover\"\r\n" +
                        "MX: 2\r\n" +
                        "ST: urn:schemas-upnp-org:device:MediaRenderer:1\r\n" +
                        "\r\n"
                    ).toByteArray(Charsets.UTF_8)
                socket.send(DatagramPacket(query, query.size, group, 1900))
                val deadline = System.currentTimeMillis() + 3_000
                val buffer = ByteArray(4096)
                while (System.currentTimeMillis() < deadline) {
                    val packet = DatagramPacket(buffer, buffer.size)
                    val received = runCatching {
                        socket.receive(packet)
                    }.isSuccess
                    if (!received) continue
                    val text = String(
                        packet.data, 0, packet.length, Charsets.UTF_8,
                    )
                    val server = Regex("(?im)^SERVER:\\s*(.+)$")
                        .find(text)?.groupValues?.get(1)?.trim()
                    val host = packet.address?.hostAddress
                    found += when {
                        !server.isNullOrBlank() && host != null ->
                            "$server（$host）"
                        host != null -> "DLNA 设备（$host）"
                        else -> continue
                    }
                }
            }
            found.toList()
        } catch (_: Exception) {
            emptyList()
        } finally {
            runCatching { if (lock?.isHeld == true) lock.release() }
        }
    }
