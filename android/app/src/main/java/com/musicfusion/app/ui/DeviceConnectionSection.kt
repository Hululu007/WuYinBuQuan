package com.musicfusion.app.ui

import android.Manifest
import android.bluetooth.BluetoothA2dp
import android.bluetooth.BluetoothHeadset
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.ToneGenerator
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
import androidx.compose.runtime.DisposableEffect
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
import com.musicfusion.app.player.BluetoothPhoneMusicRouter
import com.musicfusion.app.settings.DeviceConnectionSettings
import com.musicfusion.app.ui.theme.LocalMusicFusionTokens
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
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
 * fix83 老式车载音响兼容（原型确认）：不做 QPlay 私有协议，
 * 走标准蓝牙——A2DP 媒体音频/HFP 通话经系统 profile 代理实测
 * 连接状态，AVRCP 按键通道安卓不开放连接状态读取，以已配对
 * 设备服务 UUID 判支持、再由上车四步测试实测确认；老车兼容
 * 模式开启后媒体元数据减负（PlaybackQueue 只发短歌名/歌手）。
 * fix84 蓝牙电话音乐（原型确认）：仅通话通道老车（如实测 SGM）
 * 开启后歌曲走通话通道（SCO）放歌，自研标准 API 实现、不用
 * QPlay 私有协议；已有 A2DP 媒体音频时开关拦截不可开，
 * 单声道/通话音量/来电自动暂停让行在开关副文案明示。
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
    // fix83 三通道检测：A2DP/HFP 经 profile 代理读已连接设备地址，
    // 代理随权限授予建立、离开页面关闭，不常驻占用。
    var a2dpConnected by remember { mutableStateOf<Set<String>>(emptySet()) }
    var hfpConnected by remember { mutableStateOf<Set<String>>(emptySet()) }
    var channelTick by remember { mutableStateOf(0) }
    val profileProxies = remember { arrayOfNulls<BluetoothProfile>(2) }
    fun refreshChannels() {
        a2dpConnected = connectedAddresses(profileProxies[0])
        hfpConnected = connectedAddresses(profileProxies[1])
        channelTick++
    }
    DisposableEffect(btGranted) {
        val adapter = if (btGranted) {
            (context.getSystemService(Context.BLUETOOTH_SERVICE)
                as? BluetoothManager)?.adapter
        } else null
        if (adapter != null) {
            val listener = object : BluetoothProfile.ServiceListener {
                override fun onServiceConnected(
                    profile: Int, proxy: BluetoothProfile,
                ) {
                    profileProxies[
                        if (profile == BluetoothProfile.A2DP) 0 else 1
                    ] = proxy
                    refreshChannels()
                }
                override fun onServiceDisconnected(profile: Int) {
                    profileProxies[
                        if (profile == BluetoothProfile.A2DP) 0 else 1
                    ] = null
                    refreshChannels()
                }
            }
            runCatching {
                adapter.getProfileProxy(
                    context, listener, BluetoothProfile.A2DP)
            }
            runCatching {
                adapter.getProfileProxy(
                    context, listener, BluetoothProfile.HEADSET)
            }
        }
        onDispose {
            if (adapter != null) {
                profileProxies.forEachIndexed { index, proxy ->
                    if (proxy != null) runCatching {
                        adapter.closeProfileProxy(
                            if (index == 0) BluetoothProfile.A2DP
                            else BluetoothProfile.HEADSET, proxy)
                    }
                }
            }
        }
    }
    val oldCarDevices = remember(refreshTick, btGranted, channelTick) {
        if (btGranted) {
            oldCarDeviceChannels(context, a2dpConnected, hfpConnected)
        } else emptyList()
    }
    // fix83 上车四步测试答题（null 未答）：配对/听到歌/按键/歌名
    var testAnswers by remember {
        mutableStateOf<List<Boolean?>>(listOf(null, null, null, null))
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
        checked: Boolean, enabled: Boolean = true,
        onChange: (Boolean) -> Unit,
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
            Switch(
                checked = checked, onCheckedChange = onChange,
                enabled = enabled,
            )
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
        // 老式车载音响兼容（fix83 原型确认）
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
                        "老式车载音响兼容",
                        fontSize = tokens.sectionTitleSize,
                        fontWeight = FontWeight.SemiBold,
                    )
                    TextButton(onClick = { refreshChannels(); refreshTick++ }) {
                        Text("检测三通道")
                    }
                }
                Text(
                    "不走 QPlay 私有协议，用标准蓝牙：媒体音频（A2DP）" +
                        "出歌声、按键（AVRCP）方向盘切歌、通话（HFP）" +
                        "接电话。有媒体音频就能直接播；只有通话通道的" +
                        "老车默认播不了歌，可开下方蓝牙电话音乐用通话" +
                        "通道放歌（单声道），或用下方兜底办法。",
                    fontSize = tokens.captionSize,
                    color = tokens.onSurfaceMuted,
                )
                if (!btGranted) {
                    Text(
                        "检测三通道需先允许蓝牙连接权限（上方车载蓝牙管理）",
                        fontSize = tokens.captionSize,
                        color = tokens.onSurfaceMuted,
                    )
                } else if (oldCarDevices.isEmpty()) {
                    Text(
                        "暂无已配对设备，先在系统蓝牙里配对车载音响再检测",
                        fontSize = tokens.captionSize,
                        color = tokens.onSurfaceMuted,
                    )
                } else {
                    oldCarDevices.forEach { device ->
                        Text(device.name, fontSize = tokens.bodySize)
                        Text(
                            "媒体音频 A2DP：" + when {
                                device.a2dpConnected -> "已连接，能出歌声"
                                device.a2dpSupported -> "支持，未连接"
                                else -> "不支持，播不了歌"
                            },
                            fontSize = tokens.captionSize,
                            color = tokens.onSurfaceMuted,
                        )
                        Text(
                            "按键 AVRCP：" + if (device.avrcpSupported) {
                                "支持，方向盘按键待下方实测确认"
                            } else {
                                "未见支持，按键切歌可能无效"
                            },
                            fontSize = tokens.captionSize,
                            color = tokens.onSurfaceMuted,
                        )
                        Text(
                            "通话 HFP：" + when {
                                device.hfpConnected -> "已连接"
                                device.hfpSupported -> "支持，未连接"
                                else -> "不支持"
                            },
                            fontSize = tokens.captionSize,
                            color = tokens.onSurfaceMuted,
                        )
                    }
                    val verdict = when {
                        oldCarDevices.any { it.a2dpConnected } ->
                            "结论：媒体音频通道已连通，可直接播放歌曲"
                        oldCarDevices.any { it.hfpConnected } &&
                            settings.bluetoothPhoneMusic ->
                            "结论：当前只有通话通道连通，蓝牙电话音乐" +
                                "已开启，歌曲走通话通道（单声道、音量" +
                                "走通话音量）；音质要好请用蓝牙接收器 + AUX"
                        oldCarDevices.any { it.hfpConnected } ->
                            "结论：当前只有通话通道连通，默认播不了歌；" +
                                "开启下方蓝牙电话音乐可用通话通道放歌" +
                                "（单声道），或用蓝牙接收器 + AUX、" +
                                "AUX 线或 FM 发射器兜底"
                        oldCarDevices.any { it.a2dpSupported } ->
                            "结论：有设备支持媒体音频但还没连上，" +
                                "在系统蓝牙里连接后重新检测"
                        else ->
                            "结论：已配对设备都不支持媒体音频，播不了歌；" +
                                "请用蓝牙接收器 + AUX、AUX 线或 FM 发射器兜底"
                    }
                    Text(verdict, fontSize = tokens.bodySize)
                }
                switchRow(
                    "老车兼容模式",
                    "只发歌名/歌手短文本、不发专辑封面，给老车机减负" +
                        "（下一首生效）",
                    settings.oldCarCompatMode,
                ) { onSettingsChange(settings.copy(oldCarCompatMode = it)) }
                // fix84 蓝牙电话音乐：仅通话车载连通时可开，已有
                // A2DP 媒体音频拦截；已开启时随时可关
                val a2dpConnectedAny =
                    oldCarDevices.any { it.a2dpConnected }
                val hfpOnlyConnected =
                    oldCarDevices.any { it.hfpConnected } &&
                        !a2dpConnectedAny
                if (hfpOnlyConnected && !settings.bluetoothPhoneMusic &&
                    settings.promptHfpOnlyCar
                ) {
                    Text(
                        "检测到仅通话车载已连接：开启蓝牙电话音乐" +
                            "即可用通话通道放歌（单声道）",
                        fontSize = tokens.bodySize,
                    )
                    TextButton(onClick = {
                        onSettingsChange(
                            settings.copy(bluetoothPhoneMusic = true))
                    }) { Text("开启蓝牙电话音乐") }
                }
                switchRow(
                    "蓝牙电话音乐",
                    when {
                        a2dpConnectedAny ->
                            "已有媒体音频通道（A2DP），无需通话通道放歌"
                        !hfpOnlyConnected && !settings.bluetoothPhoneMusic ->
                            "仅通话车载连上后可开启，先连接车载蓝牙" +
                                "再点上方检测三通道"
                        else ->
                            "用通话通道（HFP）放歌：单声道、音质像" +
                                "打电话，音量走通话音量，来电自动暂停让行"
                    },
                    settings.bluetoothPhoneMusic,
                    onChange = {
                        onSettingsChange(settings.copy(bluetoothPhoneMusic = it))
                    },
                    enabled = settings.bluetoothPhoneMusic || hfpOnlyConnected,
                )
                if (settings.bluetoothPhoneMusic) {
                    TextButton(onClick = {
                        scope.launch {
                            // 临时借一份通话通道路由播测试音；
                            // 歌曲播放中路由已持有时引用计数不误关
                            if (BluetoothPhoneMusicRouter.acquire(context)) {
                                delay(1_200)
                                runCatching {
                                    val tone = ToneGenerator(
                                        AudioManager.STREAM_VOICE_CALL, 80)
                                    tone.startTone(
                                        ToneGenerator.TONE_PROP_BEEP, 800)
                                    delay(900)
                                    tone.release()
                                }
                                BluetoothPhoneMusicRouter.release(context)
                            }
                        }
                    }) { Text("播放通话通道测试音") }
                }
                switchRow(
                    "连上仅通话车载时提示开启",
                    "检测到只有通话通道的车载时，在此提示开启蓝牙电话音乐",
                    settings.promptHfpOnlyCar,
                ) { onSettingsChange(settings.copy(promptHfpOnlyCar = it)) }
                Text(
                    "上车四步兼容测试",
                    fontSize = tokens.bodySize,
                    fontWeight = FontWeight.SemiBold,
                )
                val steps = listOf(
                    "第一步 配对：手机与车载蓝牙配对并连接成功？",
                    "第二步 听到歌：点播放测试音或任意歌曲，车载音响出声？",
                    "第三步 按键切歌：方向盘/车机按键能切下一首？",
                    "第四步 显示歌名：车机屏能显示当前歌名？",
                )
                steps.forEachIndexed { index, label ->
                    Text(label, fontSize = tokens.captionSize)
                    Row(
                        horizontalArrangement =
                            Arrangement.spacedBy(tokens.itemSpacing),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (index == 1) {
                            TextButton(onClick = {
                                scope.launch {
                                    runCatching {
                                        val tone = ToneGenerator(
                                            AudioManager.STREAM_MUSIC, 80)
                                        tone.startTone(
                                            ToneGenerator.TONE_PROP_BEEP, 800)
                                        delay(900)
                                        tone.release()
                                    }
                                }
                            }) { Text("播放测试音") }
                        }
                        TextButton(onClick = {
                            testAnswers = testAnswers.mapIndexed { i, v ->
                                if (i == index) true else v
                            }
                        }) {
                            Text(
                                if (testAnswers[index] == true) "✓ 能" else "能",
                                fontWeight = if (testAnswers[index] == true) {
                                    FontWeight.Bold
                                } else FontWeight.Normal,
                            )
                        }
                        TextButton(onClick = {
                            testAnswers = testAnswers.mapIndexed { i, v ->
                                if (i == index) false else v
                            }
                        }) {
                            Text(
                                if (testAnswers[index] == false) "✓ 不能" else "不能",
                                fontWeight = if (testAnswers[index] == false) {
                                    FontWeight.Bold
                                } else FontWeight.Normal,
                            )
                        }
                    }
                }
                if (testAnswers.all { it != null }) {
                    val conclusion = when {
                        testAnswers[0] == false ->
                            "测试结论：配对未成功，先在系统蓝牙里删除旧" +
                                "配对、车机进入配对模式后重新配对再测"
                        testAnswers[1] == false ->
                            "测试结论：配上了但不出歌声，多半只有通话" +
                                "通道；开启上方蓝牙电话音乐用通话通道" +
                                "放歌，或用蓝牙接收器 + AUX、AUX 线或" +
                                " FM 发射器兜底"
                        testAnswers[2] == true && testAnswers[3] == true ->
                            "测试结论：完全兼容，播歌/按键/歌名都正常"
                        testAnswers[3] == false ->
                            "测试结论：能播歌但歌名显示异常，开启上方" +
                                "老车兼容模式后切下一首再看" +
                                if (testAnswers[2] == false) {
                                    "；按键切歌无效时用手机切歌"
                                } else ""
                        else ->
                            "测试结论：能播歌、歌名正常，按键切歌无效" +
                                "时用手机或播放胶囊切歌"
                    }
                    Text(conclusion, fontSize = tokens.bodySize)
                    TextButton(onClick = {
                        testAnswers = listOf(null, null, null, null)
                    }) { Text("重新测试") }
                }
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

/** fix83 已配对设备三通道状态（A2DP/AVRCP/HFP）。 */
private data class OldCarDeviceChannels(
    val name: String,
    val a2dpConnected: Boolean,
    val a2dpSupported: Boolean,
    val avrcpSupported: Boolean,
    val hfpConnected: Boolean,
    val hfpSupported: Boolean,
)

/** profile 代理已连接设备地址集；无代理/无权限返回空集。 */
private fun connectedAddresses(proxy: BluetoothProfile?): Set<String> =
    runCatching {
        val devices = when (proxy) {
            is BluetoothA2dp -> proxy.connectedDevices
            is BluetoothHeadset -> proxy.connectedDevices
            else -> emptyList()
        }
        devices.mapNotNull { it.address }.toSet()
    }.getOrDefault(emptySet())

/**
 * 三通道判定：A2DP/HFP 连接状态取 profile 代理实测地址集，
 * 支持与否取已配对设备服务 UUID（A2DP Sink 110B、AVRCP
 * Target/Controller 110C/110E、Handsfree 111E/Headset 1108）；
 * AVRCP 连接状态安卓不开放读取，只报支持、靠四步测试实测。
 */
private fun oldCarDeviceChannels(
    context: Context,
    a2dpConnected: Set<String>,
    hfpConnected: Set<String>,
): List<OldCarDeviceChannels> = runCatching {
    val manager = context.getSystemService(Context.BLUETOOTH_SERVICE)
        as? BluetoothManager
    manager?.adapter?.bondedDevices.orEmpty().mapNotNull { device ->
        val name = runCatching { device.name }.getOrNull()
            ?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
        val uuids = runCatching { device.uuids }.getOrNull()
            .orEmpty().map { it.uuid.toString().uppercase() }
        fun has(shortUuid: String) =
            uuids.any { it.startsWith("0000$shortUuid-") }
        OldCarDeviceChannels(
            name = name,
            a2dpConnected = device.address in a2dpConnected,
            a2dpSupported = has("110B"),
            avrcpSupported = has("110C") || has("110E"),
            hfpConnected = device.address in hfpConnected,
            hfpSupported = has("111E") || has("1108"),
        )
    }.sortedBy { it.name }
}.getOrDefault(emptyList())
