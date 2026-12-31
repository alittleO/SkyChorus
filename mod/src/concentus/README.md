# Concentus（Opus 解码）

Opus 参考解码器的 Java 移植，取自 Maven Central 的 `io.github.jaredmdobson:concentus:1.0.2` 源码包（SHA-256 以 `bf3bf881` 开头，`a189` 结尾）。许可是 BSD 三条款，全文随成品放在 `META-INF/licenses/Concentus-LICENSE.txt`。

单独放一个源码集，编译时看不到 Minecraft 和 SkyChorus 的任何类。包名改成 `dev.skychorus.lib.concentus`，别的 Mod 自带同一个库也不会相撞。

和原版不同的地方，源码里都用 `SkyChorus:` 注明：

- 输出从 16 位整数改成同样刻度的浮点，不取整，也不在满刻度处削平。
- SILK 先写进自己的缓冲再相加。
- 修正 `OpusDecoder` 里一处漏加 `pcm_ptr` 的下标，一个包里装着几帧、又正好切换模式时会写错位置。
- 按 RFC 8251 第 9 节更新 `Bands.java` 里混合模式的频带折叠。原版照的是更早的 RFC 6716，和现在的 libopus 解出来不一样。
- 去掉编码器和解码用不到的方法，剩 69 个文件。
