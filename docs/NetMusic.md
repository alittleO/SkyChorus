# 从 NetMusic 借鉴哪些做法

[NetMusic 上游仓库](https://github.com/TartaricAcid/NetMusic)默认检出 `1.20`。这次对照的是 [`1.21` 分支的 b44ee58](https://github.com/TartaricAcid/NetMusic/tree/b44ee583db5f946229c08371aac99aeae166c31d)。本地 [gradle.properties](../references/NetMusic/gradle.properties) 中的 `1.5.2-neoforge+mc1.21.1` 与「你好，新蒸程！」实例中的 JAR 版本标识一致。

**最值得参考的是大喇叭如何决定谁在听。** 在这个版本里，本地文件播放和大喇叭直播是两条路径。把自己电脑里的路径发给朋友，朋友并不会因此拿到音频。天际回响应当独立管理录音、歌词和演出时间，按权限分发给听众。

| 从本地源码看起 | 观察 | 天际回响采用的做法 |
| --- | --- | --- |
| [TileEntityBigMegaphone](../references/NetMusic/src/main/java/com/github/tartaricacid/netmusic/tileentity/TileEntityBigMegaphone.java) 和 [BigMegaphoneUtil](../references/NetMusic/src/main/java/com/github/tartaricacid/netmusic/util/BigMegaphoneUtil.java) | 刷新听众列表，进入半径为最大范围的约八成，离开才按完整半径判定。支持红石触发，广播入口以 M3U8 等直播源为主 | 把范围放到整组喇叭所属的电台上。保留进出两条边界和红石触发，进入一只喇叭附近不触发重新开歌 |
| [BigMegaphoneStartMessage](../references/NetMusic/src/main/java/com/github/tartaricacid/netmusic/network/message/BigMegaphoneStartMessage.java) | 开播消息带位置、会话号、地址、名称与范围 | 增加曲目版本和统一起播时间，让晚到的人直接进入当前段落 |
| [BigMegaphoneClientManager](../references/NetMusic/src/main/java/com/github/tartaricacid/netmusic/client/audio/BigMegaphoneClientManager.java) | 按距离挑选声音，利用会话号处理过期事件，限制重试 | 每个台只解码一次。附近喇叭只参与声场计算。切歌时丢弃旧的异步结果 |
| [NetMusicAudioStream](../references/NetMusic/src/main/java/com/github/tartaricacid/netmusic/client/audio/NetMusicAudioStream.java) 和 [LocalFileHandler](../references/NetMusic/src/main/java/com/github/tartaricacid/netmusic/client/api/implement/LocalFileHandler.java) | 通过输入处理器读取音频，再用缓冲队列供给播放器。已有处理本地文件的入口 | 把个人曲库和服务器缓存接到统一的播放器。预解码放后台，并补上定位、暂停和实际播放进度 |
| [LyricParser](../references/NetMusic/src/main/java/com/github/tartaricacid/netmusic/api/lyric/LyricParser.java) | 从平台响应中取原文与译文，将行时间映射到游戏刻 | 直接读取用户的歌词文件。保留毫秒与逐字信息，用本机实际播放位置驱动文字 |

## 自有工程的边界

- SkyChorus 自己实现播放器、文件管理、区域广播、天空渲染和界面。第一版不依赖 NetMusic。装有两个模组的实例要测试按键冲突、音量控制和重复出声。
- 参考仓库保留独立的 Git 历史和上游地址。查阅源码时切换参考仓库的分支不会改动自有工程。以上本地链接以检出 `1.21` 为准。
- 上游[默认分支的许可说明](https://github.com/TartaricAcid/NetMusic/blob/1.20/README.md#license-许可证)区分源码与资源，当前 `1.21` 构建属性另有 `mod_license=MIT` 字段。此次只做行为和架构对照。若后续打算搬用具体源码、贴图或声音，先核对那个版本与文件的许可。

[项目首页](../README.md) · [开发与验收](../mod/README.md)
