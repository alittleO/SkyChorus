# Third-Party Licenses & Notices / 第三方许可与致谢

SkyChorus's own source code is licensed under the [MIT License](LICENSE).  
The mod JAR bundles the following third-party code, data tables, and fonts under their respective open-source licenses. Full license texts are shipped inside the JAR under `META-INF/licenses/` and each bundled font directory.

---

## Code & Lookup Tables

| Component | Upstream | License | Notes |
| --- | --- | --- | --- |
| **Concentus** (Opus decoder) | `lostromb/concentus` | BSD 3-Clause | Decoder-only subset relocated under `dev.skychorus.lib.concentus`; full text in `META-INF/licenses/Concentus-LICENSE.txt` |
| **minimp3** (MP3 scalar algorithm port) | `lieff/minimp3` | CC0 1.0 | Pure-Java scalar decode port in `dev.skychorus.client.audio.Mp3Decoder` |
| **vo-aacenc** (AAC Huffman & lookup tables) | `mstorsjo/vo-aacenc` | Apache License 2.0 | Standard tables only in `AacTables.java`; notice in `META-INF/licenses/vo-aacenc-NOTICE.txt` |

---

## Bundled Fonts (All SIL Open Font License 1.1)

Every bundled font includes its `OFL.txt` inside the JAR alongside the font binary. Fonts declaring Reserved Font Names (RFN) are redistributed strictly unmodified.

| Font | Upstream / Copyright | License | RFN / Modification Note |
| --- | --- | --- | --- |
| **Instrument Serif** | The Instrument Serif Project Authors | SIL OFL 1.1 | Unmodified original |
| **Cormorant Garamond** | Christian Thalmann / Catharsis Fonts | SIL OFL 1.1 | Unmodified original |
| **Bodoni Moda** | Indestructible Type | SIL OFL 1.1 | Unmodified original |
| **DM Serif Display** | Colophon Foundry / Google Fonts | SIL OFL 1.1 | **RFN** — unmodified original |
| **Noto Sans SC** (UI) | Google / Adobe | SIL OFL 1.1 | No RFN; subset to common CJK + tabular numerals |
| **Zhuque Fangsong (朱雀仿宋)** | TrionesType / JadeFoci (Latin via Alegreya) | SIL OFL 1.1 | No RFN; official unmodified release (`ZhuqueFangsong-Regular.ttf`) |
| **SlideChunFeng (演示春风楷)** | Keynoteart / SlideFont (`maoken-fonts/slidefont`) | SIL OFL 1.1 | No RFN; official unmodified release under SIL OFL 1.1 |
| **Long Cang (龙藏体)** | The Long Cang Project Authors (Google Fonts) | SIL OFL 1.1 | No RFN; official unmodified release |
| **Yozai (悠哉字体)** | LXGW / Y.Oz (`lxgw/yozai-font`) | SIL OFL 1.1 | **RFN** — official unmodified release |

> Additional SIL OFL 1.1 fonts (e.g., LXGW WenKai, Smiley Sans, Noto Serif SC, SlideQiuHong, etc.) can be imported at runtime by dropping `.ttf` / `.otf` files into `<gameDir>/skychorus/client/fonts/` or dragging them onto the Sky Walkman window.
