# 课程表 APK 下载

## 最新版（推荐）

**v2.2.0** → [GitHub Release 下载](https://github.com/114514010/course-timetable/releases/download/v2.2.0/kcb-2.2.0.apk)

Release 页面：https://github.com/114514010/course-timetable/releases/tag/v2.2.0

- 大小 12.02 MB（12,603,673 字节）
- SHA-256 `8ff58fc508193650765c16db6e3e776af13d2121c4915dc04e40ed1155dc77c6`
- 与旧版同一签名（SHA-1 `cf65ed741bbc3a5aff9683eaf3fe78420350fcfb`），可直接覆盖安装，不必先卸载
- 最低 Android 6.0（API 23），无网络权限

## 历史版本

GitHub Release 里只保留最新版的安装包；历史版本从下面的备用直链取（第三方 CDN，可能失效）。

| 版本 | 大小 | 备用直链 | SHA-256 |
|---|---|---|---|
| v2.1.1 | 12.01 MB | [下载](https://aka.doubaocdn.com/s/oj2ZOOSaYY) | `18f58e373e4ec01fb68f7a143ec0b19b15c23b62e3fd09c6d120882eb1b53d4c` |
| v2.1.0 | 12.01 MB | [下载](https://aka.doubaocdn.com/s/bwazIuDbVl) | `e94cbca820c073df32a3f6ab06ee3be1f137b221c8344ddd4a87628a3a9fa124` |
| v2.0.0 | 12.01 MB | [下载](https://aka.doubaocdn.com/s/w7xHlydRSU) | `4b63568e64cb02e486cc9eaf0b438a1f42c25e22b1778bbf46493637c5cacc75` |
| v1.1.2 | 12.00 MB | [下载](https://aka.doubaocdn.com/s/v83buBtDbM) | `e905047ba4a65875075051de430684150cef8a32df05a8a59a533a4c56231f87` |
| v1.1.1 | 12.00 MB | [下载](https://aka.doubaocdn.com/s/KmopoEtqjf) | `e2a97a7176bad3e3563b9a67c04b33e9b878ea3335a8172150815d688bdaac44` |
| v1.1.0 | 12.00 MB | [下载](https://aka.doubaocdn.com/s/SbKLxE4UO5) | `9745a6ba539443032ac876fdd870dd84b912b0494d2b05e161b2ab0f4a517385` |
| v1.0.0（已废弃） | 24.5 KB | [下载](https://aka.doubaocdn.com/s/caRBp7TLpJ) | `01f617065a05097bd9f81fdbc2f6970e8a2cf6013819102cb1a7a028c3a9e63a` |

## 版本差异

- **v2.2.0**：数据结构大改。每节课独立时间、逐节提醒、逐节备注；支持任意 N 周循环（单双周 = N2）；支持按具体日期设临时更改。KCB 升到 v2，旧 v1 文件可读入并自动迁移。
- **v2.1.x**：删除 WebView，界面全部原生 View 搭建；内置 ML Kit 离线中文识别模型，可拍照/选图导入课表。
- **v2.0.0**：同上，识别解析器初版。
- **v1.x**：早期 WebView 外壳版本，已被 v2.x 取代，仅作留档。

## 校验

下载后运行 `sha256sum 文件名`，与上表比对一致即为完整包。
