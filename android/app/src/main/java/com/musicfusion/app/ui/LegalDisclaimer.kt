package com.musicfusion.app.ui

/**
 * 法律声明全文（fix38，设置›关于›法律声明）：免责条款十条 +
 * 隐私说明，与 docs/legal-disclaimer.md 同步维护，改一处同步另一处。
 */
data class LegalSection(val isHeading: Boolean, val text: String)

val LEGAL_DISCLAIMER_SECTIONS: List<LegalSection> = listOf(
    LegalSection(true, "1. 应用性质"),
    LegalSection(false, "「五音不全」是一款开源音乐播放器工具软件，仅提供本地文件播放、用户自备音源的聚合检索与播放、MV 播放、K歌、电台收听等播放器功能。本应用本身不生产、不存储、不传播任何音乐、MV、歌词、电台节目等受版权保护的内容。"),
    LegalSection(true, "2. 不内置音源与插件"),
    LegalSection(false, "本应用不内置任何音乐版权音源文件，不内置、不捆绑、不推荐任何第三方音源插件。所有在线内容均来自用户自行导入的第三方插件或用户自行配置的服务器（如用户自建 NAS、Jellyfin、Navidrome 等），其来源、合法性与可用性由用户自行判断并承担责任。"),
    LegalSection(true, "3. 版权与使用限制"),
    LegalSection(false, "音乐、歌词、MV、封面等内容的著作权归其权利人所有。用户应确保其导入、播放、下载、录制的内容已取得合法授权，或属于法律允许的合理使用范围。未经权利人许可，不得利用本应用复制、下载、传播受版权保护的作品，不得用于商业用途。依据《中华人民共和国著作权法》《信息网络传播权保护条例》等法律法规，因用户使用行为产生的侵权责任由用户自行承担。"),
    LegalSection(true, "4. 第三方插件与内容"),
    LegalSection(false, "第三方插件由其作者独立开发与维护，与本应用开发者无关。本应用不对插件的安全性、合法性、稳定性作任何保证；插件访问的第三方服务条款由用户与该服务之间约束。因使用第三方插件或内容产生的纠纷、损失，由用户与相关方自行解决。"),
    LegalSection(true, "5. 电台与流媒体"),
    LegalSection(false, "电台目录信息来自公开电台索引服务，节目流由各电台运营方提供。本应用仅作播放工具，不对节目内容、版权与可用性负责。"),
    LegalSection(true, "6. K歌录音"),
    LegalSection(false, "K歌录音、混音文件仅保存在用户设备或用户自建服务器。录制他人声音或公开传播录音前，用户应取得相关人员同意并遵守法律法规。"),
    LegalSection(true, "7. 隐私"),
    LegalSection(false, "本应用不收集用户个人信息。插件凭据（如 Cookie）仅保存在用户设备本地，不上传至开发者服务器。用户自建服务器的数据由用户自行管理。"),
    LegalSection(true, "8. 无担保与责任限制"),
    LegalSection(false, "本应用按 AGPL-3.0 许可证「按现状」提供，不作任何明示或默示担保。在法律允许的最大范围内，开发者不对因使用或无法使用本应用造成的任何直接或间接损失承担责任。"),
    LegalSection(true, "9. 商标"),
    LegalSection(false, "应用中出现的第三方名称、商标归其权利人所有，仅用于说明兼容性，不代表任何关联或背书。"),
    LegalSection(true, "10. 条款更新"),
    LegalSection(false, "本声明随版本更新，用户继续使用即视为接受最新版本。如不同意，请停止使用并卸载本应用。"),
    LegalSection(true, "隐私说明"),
    LegalSection(false, "本应用不收集、不上传用户个人信息，无账号体系、无广告与行为追踪。插件凭据（如 Cookie）仅保存在用户设备本地，不上传至开发者服务器；插件备份导出不含插件配置与 Cookie。"),
    LegalSection(false, "用户自建服务器（NAS）中的曲库、同步与录音数据由用户自行管理，开发者无法访问。卸载应用将删除本机数据，请提前导出插件备份。"),
)
