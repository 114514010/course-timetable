# 课程表（KCB Timetable）

一个装在 Android 平板/手机上的**可自定义课程表** App：作息表自己搭，每节课上什么、几点开始几点下课都在 App 里改，周一至周日全覆盖，支持晚自习、单双周和上课提醒；有课表照片可以直接识别成草稿，整套课表也能导出成专有的 `.kcb` 文件，换机迁移或发给同学都用它。

无广告、无账号、不联网，数据只存本机。

## 功能

- **自定义作息表**：节次名称、开始/结束时间任意改，支持增删、排序、多套作息表切换（上学日 / 周末 / 假期）。
- **七天排课**：周一至周日按作息表生成节次行，点格子选科目或手输新科目；同一科目全周同色。
- **单双周**：一套作息装两周课，可按开学日期自动判周次，也可手动切到单周 / 双周预览。
- **照片识别导入**：拍/选一张课表照片，离线中文 OCR 认出节次与科目，生成一套「照片导入」作息表，逐格校对即可。模型打包在 APK 内，识别全程不联网。支持「一/二/三」这类不带时间的行标签、五列或七列布局；斜拍会先按表头倾斜角把图片拉平再切格，整行被识别成一段文字时会按空格拆回到各列。
- **上课提醒**：按节次提前推送通知，默认提前 5 分钟，可整体关闭。
- **全周总览**：七列网格一屏看完整周。
- **`.kcb` 导入导出**：文件带头部标识、版本、生成时间与校验码，导入前校验，损坏或被改动的文件不会覆盖现有课表。
- 深色模式跟随系统，横屏平板优先布局。

## 安装

1. 下载 Release 里的 `课程表-v1.1.1.apk`（约 12 MB，内置 OCR 模型；1.0 版只有 25 KB，没有识别）。
2. 传到平板后点击安装，系统提示“未知来源”时允许；HyperOS 的安全检测提示选择继续安装即可。
3. 首次打开会带一套参考作息（早读 + 第 1–7 节 + 晚自习 1–3），在「设置 → 节次与时间」里改成自己的。

## 使用

- 主界面点任意一节课的卡片填科目；顶部胶囊切换作息表与周次；「全周」切总览视图。
- 「设置」里分五块：作息表、节次与时间、科目库、上课提醒、数据与文件。
- 有课表照片时：设置 → 数据与文件 → 从照片识别课表 → 选图。正对拍、整张表在画面里最好认；认出后会新建一套「照片导入」作息表并切过去，逐格改就行。单双周先按两周同内容填，需要区分再手动改。
- 导出：设置 → 数据与文件 → 导出，选目录保存为 `.kcb`。
- 导入：同一个地方点导入，选文件；会提示将覆盖当前课表。

## `.kcb` 文件格式

纯文本，UTF-8，结构为「文件头 + `---` + JSON 正文」：

```
KCB
version=1
created=2026-12-15T00:01:37+08:00
checksum=42f42566
---
{"app":"kcb-timetable","version":1,"profiles":[...],"subjects":[...],"lessons":{...},...}
```

| 字段 | 含义 |
| --- | --- |
| `KCB` | 格式标识，必须在首行 |
| `version` | 格式版本，高版本文件在旧版 App 上提示升级 |
| `created` | 生成时间，仅展示 |
| `checksum` | 正文摘要前 8 位，不匹配即判为损坏 |
| `profiles` | 作息表集合（名称、节次、时间） |
| `subjects` | 科目与配色 |
| `lessons` | 课程安排，按作息表 → 周次（w1/w2）→ 星期 → 节次索引到科目 |

## 构建

依赖：JDK 17、Android SDK（`build-tools;34.0.0`、`platforms;android-34`）、`python3`、`unzip`。

```bash
export SDK_ROOT=/path/to/android-sdk
./build.sh
# 首次会自动拉 ML Kit 依赖（约 30 MB AAR，缓存在 third_party/，不入库）
# 产物：build/课程表.apk
```

`build.sh` 走的是 aapt2 → javac → d8 → zipalign → apksigner 的原生流程，不依赖 Gradle。ML Kit 的中文识别模型随 AAR 一起打进 `assets/mlkit-google-ocr-models`，`lib/` 只保留 arm64-v8a 与 armeabi-v7a 两种 `.so`，所以包从 25 KB 长到 12 MB。首次运行会自动生成自签名 keystore（`keystore/kcb-release.jks`，口令写在脚本里，仅供本地调试；正式发布请换成自己的密钥并妥善保管）。

依赖解析见 `tools/mldeps.py`：从 Google Maven 递归取 `com.google.mlkit:text-recognition-chinese` 的依赖闭包，合并各 AAR 的 assets 与 jni。ML Kit 需要的 `MlKitInitProvider`、`MlKitComponentDiscoveryService` 及其三个 Registrar 是手工合并进 `AndroidManifest.xml` 的（aapt2 不做清单合并）。

## 目录

```
app/src/main/AndroidManifest.xml      清单（最小权限，无 INTERNET）
app/src/main/java/org/wyx/kcb/        WebView 壳、文件读写桥接、闹钟与通知、OCR
app/src/main/assets/index.html        全部界面与业务逻辑（离线单页）
tools/mldeps.py                       ML Kit 依赖下载与打包布局
build.sh                              一条命令出包
```

## 说明

- 识别是「先给草稿、你再校对」：照片歪了、字太密、表格有合并单元格都会认错，草稿不好就删掉那套作息表重来。
- 通知为本地闹钟（`AlarmManager`），部分系统需要单独授予「精确闹钟」权限，未授权时退化为普通闹钟，可能差几分钟。
- 卸载 App 会清空本地数据，卸载前请先导出 `.kcb`。
