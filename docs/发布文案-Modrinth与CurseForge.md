# SkyChorus — Modrinth / CurseForge / MC 百科发布文案草案

> GitHub 仓库与源码地址：https://github.com/alittleO/SkyChorus （Issues：https://github.com/alittleO/SkyChorus/issues）
>
> 对应版本 **0.7.4**，成品 JAR 在 https://github.com/alittleO/SkyChorus/releases/tag/v0.7.4
>
> 上架时的依赖栏：把 **Net Music**（两个平台的项目名都是 `net-music`）填进 Modrinth 的 Optional 和 CurseForge 的 Optional Dependency。对外写“兼容 NetMusic”，不写成官方联动。

---

## English Description (Modrinth / CurseForge)

**SkyChorus** projects synced lyrics, floating atmospheric echoes, and reactive starlight across the Minecraft sky — with native depth occlusion for **Sodium, Iris shaders, and Voxy**, an independent **32-bit float Hi-Fi audio engine**, **Windows desktop player sync (SMTC)**, and **NTP-synced multiplayer broadcasts**. Already using **NetMusic**? Put a disc in its music player and the lyrics light up in the sky.

### Key Features

- **World-Anchored Sky Lyrics & Shader / Voxy Compatibility (0 Mixin)**
  - Curved sky-dome typography with accurate near-scene + **Voxy LOD far-terrain depth occlusion**: mountains, trees, and buildings naturally occlude lyrics, while lyrics stay readable through glass. With shaders on, window frames dim the lyrics behind them.
  - Preserves your shader's sunsets, volumetric clouds, fog, and night sky without overexposing text (tested with Photon, Complementary, and MakeUp + Iris & Neo Voxy).
  - Separate Chinese/English OFL font selectors with live typeface preview, font search, drag-and-drop `.ttf`/`.otf` import, and an album-cover adaptive palette plus five built-in ones.
  - Word-by-word lighting in three steps: words to come are translucent, the word being sung glows brightest, and sung words stay lit. Colours flow along the line, and line changes land on the voice.
  - **Stardust** (default) or **Glimmer** sparkle above the characters, drifting echo words in four layouts, and lyrics in 1 to 4 directions at once that can slowly follow your view.
  - Sub-line of your choice (`Next line`, `Translation`, `Auto`, `Off`), a separate translation size (40–100% of the main line), and a switch that hides backing vocals in brackets.
  - **Presets** keep fonts, palette, lyric height and echo words as one look. Switch with one click or `/skychorus preset`.
- **Works with NetMusic (optional)**
  - **Music players light up the sky**: put a disc in a NetMusic music player and everyone nearby who can hear it sees the lyrics overhead. The sound still comes from the player, and the lyrics follow the position that is really being played. NetEase Cloud Music discs get their lyrics and cover colours automatically.
  - **Burn discs**: turn the online song in your Walkman into a NetMusic disc for others to play. Works with NetEase Cloud Music songs and direct audio links. The server checks for a blank disc, uses it up and writes the new one.
  - Play written discs and the NetMusic song list straight from the Walkman.
  - SkyChorus is a separate project and is not affiliated with NetMusic.
- **Listen Your Way (No Speakers Required by Default)**
  - **Sky Walkman**: Solo playback right in your ears — local files, Windows desktop player follow, or online sources. Five **play modes** (loop, shuffle, repeat one, play to the end, stop after this song) with previous and next buttons.
  - **Windows Desktop Player Follow (SMTC)**: Keep playing music in **Spotify, Apple Music, browser, NetEase, QQ Music**, or any Windows media app with zero file downloads. SkyChorus reads title, cover art, and timeline directly via Windows SMTC and drives the sky lyrics & palette in real time. Tested so far with Apple Music and QQ Music.
  - **Cosmic Flicker**: Synchronized world / dimension / radius broadcasts for everyone with millisecond-level monotonic clock sync (no speakers needed).
  - **Broadcast Speaker & Sophon**: Optional physical directional speakers with raycast wall-occlusion low-pass filtering, plus cross-dimension, unloaded-chunk remote management and grouping.
  - **Personal Override**: Any player can switch between `Follow / Mute / My own` at any time without interrupting others.
- **Zero-Dependency Hi-Fi Audio Engine**
  - Independent thread-local OpenAL context (unaffected by `F3+T` or shader reloads), 32-bit float pipeline, highest-order Sinc resampling, explicit **Hi-Fi Bit-Perfect Pass-Through**, and **ReplayGain** (Off / Album / Track).
  - Built-in decoders with sample-exact seeking: **FLAC (16/24-bit)**, **WAV (8–32 bit / float)**, **MP3 (CBR/VBR/ABR)**, **Ogg Vorbis**, **Opus**, **AAC / M4A**, **ALAC**, plus automatic multi-channel stereo downmix.
- **Synced Lyrics & Optional Multi-Source Support**
  - Supports **TTML**, word-by-word & standard **LRC**, bilingual `.zh.lrc`, embedded tags, and `.show.json` starlight cues.
  - Optional online lookup via **LRCLIB** & public lyrics endpoints (disabled by default).
  - Supports public direct audio URLs and Bilibili / NetEase / QQ Music public links.
  - **Multiplayer Safety**: Online sources cannot be broadcast directly to players; server owners control an explicit domain allowlist (`/skystation source add <domain>`, empty by default), a review queue, and a per-song size limit for submissions (1–512 MiB, adjustable in game with the Sophon). No DRM or VIP paywall bypassing.

### Requirements & Compatibility
- **Minecraft**: `1.21.1`
- **Loader**: `NeoForge` `21.1.72+` (required on both client and server for multiplayer)
- **Optional**: Sodium, Iris, Neo Voxy, NetMusic (zero hard dependencies, 0 Mixins)
- **Desktop Player Follow**: Windows 10 (1809+) / Windows 11 only

### Privacy & Network Policy
- Online lyric lookup and desktop player follow are **OFF by default**.
- Browser window titles are never sent for lyric lookup unless explicitly enabled by the user.
- With NetMusic installed, following its music players is **on by default**. For a NetEase Cloud Music disc, SkyChorus asks NetEase for the lyrics and cover of that song ID. Discs with a plain address trigger no lookup unless online lyrics are on. You can turn following off on the Walkman's Discs page.
- All outbound URL fetches block loopback, LAN, and private IP ranges on every redirect hop.

### License
- Mod code: **MIT License**
- Bundled third-party codecs & fonts: BSD 3-Clause (Concentus), Apache 2.0 (vo-aacenc tables), CC0 (minimp3 port), SIL OFL 1.1 (fonts). See `THIRD_PARTY_LICENSES.md` and `META-INF/licenses/`.

---

## 中文简介（MC 百科 / GitHub / B 站）

**天际回响（SkyChorus）** 是一个为 Minecraft **1.21.1（NeoForge）** 打造的音乐广播与天际歌词模组，**0 Mixin** 原生兼容 **Sodium + Iris 光影 + Neo Voxy 远景**，内置独立 **32-bit 浮点 Hi-Fi 音频引擎**、**Windows 桌面播放器跟随（SMTC）** 与 **毫秒级多人同步广播**。

### 核心特性
- **苍穹天际屏与 Voxy + 光影双深度遮挡**：远山、树木、建筑精准遮挡歌词，透玻璃仍可见字，开光影时窗框会挡暗后面的笔画；不破坏光影日落、体积云与星空，切换光影与 `F3+T` 音乐不断流。支持中英文字体独立下拉预览与拖入导入、专辑封面低饱和自适应取色与五套内置色盘、缓慢跟随视角与 1 到 4 个方向环绕显示。
- **逐字明暗与氛围**：没唱到的字半透明，正在唱的字最亮，唱过的字稳稳亮着；颜色沿句子流动，换句对准开口。字顶光效有星尘（默认）和微芒两种，两翼回响词有四档排布。主句下面可以放下一句、译文、智能或关闭，译文大小单独可调，括号里的伴唱可以隐藏。
- **预设**：中英文字体、色盘、歌词高度和回响词存成一套，在随身听里或用 `/skychorus preset` 一键切换。
- **兼容 NetMusic（网络音乐机，可选安装）**：
  - **唱片机一响，天空就亮**：把唱片放进它的唱片机，附近听得到的人抬头就能看到歌词。声音仍由唱片机出，歌词跟着它真正放到的位置走，网易云的唱片会自动配上歌词和封面配色。
  - **刻唱片**：随身听里的网易云歌曲和音频直链，能刻进它的空白唱片，给别人放。由服务端检查和写入，刻不了的会说明原因。
  - 身上刻好的唱片和它的歌单，也能直接在随身听里放。天际回响是独立项目，与 NetMusic 没有隶属关系。
- **四种道具，个人与多人隔离**：
  - **天际随身听**：个人独享，默认无需喇叭；支持本地曲库、在线取歌、跟随电脑播放器与放 NetMusic 唱片；列表循环、随机播放、单曲循环、顺序播放、放完就停五种播放模式，可切上一首和下一首。
  - **宇宙闪烁仪**：向全服、当前维度或指定半径同步广播，无需摆喇叭，多人时钟同步误差毫秒级。
  - **广播喇叭 + 智子**：可选物理空间音响（穿墙低通闷音 + 方位分离），智子可跨维度、跨未加载区块远程编组与统控。
  - 听众随时可一键切换「听广播 / 静音 / 听自己的」。
- **零外部依赖 Hi-Fi 音频引擎**：独立 OpenAL 上下文 + 32 位浮点 + 最高阶 Sinc 重采样 + 一键 **原声直通（Hi-Fi）** + **ReplayGain 响度均衡**；原生支持 FLAC（16/24 位）、WAV、MP3、Ogg Vorbis、Opus、AAC/M4A、ALAC 与多声道自动下混。
- **跟随电脑播放器（零下载看天际歌词）**：Windows 10 1809+ 直接读取系统媒体会话，支持跟随网易云、QQ 音乐、汽水、Spotify、Apple Music 与浏览器，声音仍由原播放器出，天空自动取色匹配同步歌词。目前实测过 Apple Music 和 QQ 音乐。
- **隐私与安全**：联网补词与桌面跟随默认关闭；装了 NetMusic 时默认跟着它的唱片机，遇到网易云的唱片会按编号向网易云取歌词和封面，可以在「唱片」页关掉；浏览器标题默认不自动外发；禁止访问内网地址；多人在线来源须经服主白名单放行与审核入库，投稿的单曲上限可以在游戏里调（1–512 MiB）；不绕过任何 VIP 或加密缓存。
