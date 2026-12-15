# 课程表 APK 下载

安装包约 12 MB，属于二进制文件，仓库内不放本体，点下表「下载」直接取包。

全部版本使用同一签名（SHA-1 `cf65ed741bbc3a5aff9683eaf3fe78420350fcfb`），可直接覆盖安装，不必先卸载。

| 版本 | 大小 | 下载 | SHA-256 |
|---|---|---|---|
| **v2.2.0（最新）** | 12.02 MB | [下载](https://aka.doubaocdn.com/s/UFeStuDNcQ) | `8ff58fc508193650765c16db6e3e776af13d2121c4915dc04e40ed1155dc77c6` |
| v2.1.1 | 12.01 MB | [下载](https://aka.doubaocdn.com/s/oj2ZOOSaYY) | `18f58e373e4ec01fb68f7a143ec0b19b15c23b62e3fd09c6d120882eb1b53d4c` |
| v2.1.0 | 12.01 MB | [下载](https://aka.doubaocdn.com/s/bwazIuDbVl) | `e94cbca820c073df32a3f6ab06ee3be1f137b221c8344ddd4a87628a3a9fa124` |
| v2.0.0 | 12.01 MB | [下载](https://aka.doubaocdn.com/s/w7xHlydRSU) | `4b63568e64cb02e486cc9eaf0b438a1f42c25e22b1778bbf46493637c5cacc75` |
| v1.1.2 | 12.00 MB | [下载](https://aka.doubaocdn.com/s/v83buBtDbM) | `e905047ba4a65875075051de430684150cef8a32df05a8a59a533a4c56231f87` |
| v1.1.1 | 12.00 MB | [下载](https://aka.doubaocdn.com/s/KmopoEtqjf) | `e2a97a7176bad3e3563b9a67c04b33e9b878ea3335a8172150815d688bdaac44` |
| v1.1.0 | 12.00 MB | [下载](https://aka.doubaocdn.com/s/SbKLxE4UO5) | `9745a6ba539443032ac876fdd870dd84b912b0494d2b05e161b2ab0f4a517385` |
| v1.0.0（已废弃） | 24.5 KB | [下载](https://aka.doubaocdn.com/s/caRBp7TLpJ) | `01f617065a05097bd9f81fdbc2f6970e8a2cf6013819102cb1a7a028c3a9e63a` |

## 版本差异

- **v2.2.0**：第二节数据结构大改。每节课独立时间、逐节提醒、逐节备注，支持任意 N 周循环（单双周 = N2），支持按具体日期设临时更改。KCB 文件格式升到 v2，旧 v1 文件仍能读入并自动迁移。
- **v2.1.x**：删除 WebView，界面全部原生 View 搭建；内置 ML Kit 离线中文识别模型，可拍照/选图导入课表。
- **v2.0.0**：同上，识别解析器初版。
- **v1.x**：早期 WebView 外壳版本，已被 v2.x 全面取代，仅作留档。

## 说明

- 下载链接为第三方 CDN 直链，可能随时间失效；失效时请在本仓库提 Issue，或按 `build.sh` 自行编译。
- 自行校验：下载后对文件跑 `sha256sum`，与上表比对一致即为完整包。
- 最低系统要求：Android 6.0（API 23）。
