# 课程表（KCB Timetable）

> **这个 App 的清单里没有 `INTERNET` 权限。** 装好之后它连不上网，也就不存在上传课表、埋点回传、广告请求这类事情。OCR 模型打包在 APK 内，识别全程在本机完成；`.kcb` 文件也只在你选的地方读写。
>
> 数据边界：只存本机 SharedPreferences，`allowBackup=false`，不进云备份、不参与设备迁移。

一个装在 Android 平板/手机上的**可自定义课程表** App：每节课上什么、几点开始几点下课、要不要提醒、备注写什么，都逐节可改；支持单双周以及任意 N 周循环、按日期的临时更改、上课提醒；整张课表能导出成专有的 `.kcb` 文件，换机迁移或发给同学都用它。

无广告、无账号、不联网，数据只存本机。

## 功能

- **每节课自带时间**：不再是“时间只挂在节次上”，每个格子都能单独填开始/结束时间，同一节次在不同天、不同周可以不一样。
- **逐节提醒**：每节课自己开关提醒、自己设提前几分钟；到点按这一节的时间发通知，内容带科目、节次和时间。
- **逐节备注**：比如“带练习册”“调到实验室”，单日列表里直接显示。
- **循环周**：默认 2 周（单双周），可改成 3/4/5/6/8 周；每周一份课表，分别编辑，按开学日自动推算今天是第几周。
- **临时更改**：只改某个具体日期的某一节（比如“12-16 周三第3节 改为心理、10:30 开始”），不影响循环模板，可单条撤销。
- **七天排课 + 全周总览**：周一至周日都能排，七列网格一屏看全。
- **照片识别导入**：拍/选一张课表照片，离线中文 OCR 认出节次与科目。模型打包在 APK 内，全程不联网。
- **`.kcb` 导入导出**：文件头带标识、版本、时间与校验码，导入前校验，损坏或被改动的文件不会覆盖现有课表。

## 安装

1. 下载最新安装包：**[Releases → v2.3.1](https://github.com/114514010/course-timetable/releases/tag/v2.3.1)** 页内附件 `kcb-2.3.1.apk`（14.5 MB，内置 OCR 模型，arm64 + armeabi-v7a 双 ABI）。
   直链：`https://github.com/114514010/course-timetable/releases/download/v2.3.1/kcb-2.3.1.apk`
   历史版本的下载方式见 [`apk/README.md`](apk/README.md)。
2. 传到平板后点击安装，系统提示“未知来源”时允许；HyperOS 的安全检测提示选择继续安装即可。
3. 首次打开会带一套参考作息（早读 + 第 1–7 节 + 晚自习 1–3），在「设置」里改成自己的。
4. 从 2.1.x 或更早版本升级可直接覆盖安装，数据自动迁移，不会丢。

## 使用

- **点格子**：改这一节的模板——科目 / 开始结束时间 / 提醒开关与提前分钟 / 备注。
- **长按格子**：建“临时更改”，只影响那一天那一节；弹窗里可“撤销临时更改”。
- **顶部「第N周」**：切到要编辑的周、改循环周数、改课表标题；「今天」回到跟随实际周。
- **设置**：照片识别、节次、科目、周次与循环、上课提醒、数据（导出/导入/清空本地课程/清空临时更改）。
- 识别排不成表时会弹出「识别到的文字」，可复制或转「粘贴文字导入」，一行一节，例如 `一 数学 数学 物理 外语 外语`。

## `.kcb` 文件格式

纯文本，UTF-8，结构为「文件头 + `---` + JSON 正文」，正文是 v2 结构：

```
KCB
version=2
created=2026-12-15T21:00:00+08:00
checksum=6006b28c
---
{"app":"kcb-timetable","version":2,"title":"...","termStart":"2026-09-01","cycle":2,...}
```

| 字段 | 含义 |
| --- | --- |
| `KCB` | 格式标识，必须在首行 |
| `version` | 格式版本，`>2` 在旧版 App 上提示升级 |
| `created` | 生成时间，仅展示 |
| `checksum` | 正文摘要前 8 位（djb2 ^ FNV-1a），不匹配即判为损坏 |
| `title` | 课表标题 |
| `termStart` | 第 1 周周一，用于推循环周 |
| `cycle` | 循环周数（2 = 单双周） |
| `subjects` | `[{id,name,color}]` |
| `periods` | 节次骨架 `[{id,name,start,end,kind}]`，仅作默认时间 |
| `weeks` | `[{index,days:{"0":{"periodId":{"s","start","end","on","lead","note"}}}}]`，每周一份 |
| `overrides` | 临时更改 `[{date,pid,s,start,end,on,lead,note}]`，按 `date + pid` 命中，优先级最高 |
| `remind` | 全局默认 `{enabled,lead}`，单节可覆盖 |

每格都写全时间与提醒，不做省略；读取时缺字段走默认值并自动补齐。旧版（version=1，`profiles` + `lessons` 结构）文件可直接导入，自动迁移。

## 版本

- **2.2.0**：数据格式升到 v2。每节课可单独设起止时间、提醒开关与提前分钟、备注；支持任意 N 周循环；新增“临时更改”（只改某个具体日期的某节课，可撤销）；通知按每节自己的时间发。
- **2.1.1**：识别还原改为“按行编号、不依赖行标签”，OCR 漏掉“一/二/六”这类单字标签也能排对；剔掉表格外的杂字。
- **2.1.0**：同一张照片跑三轮（原图 / 裁剪放大 / 整图放大）取最好结果。
- **2.0.0**：界面与逻辑全部改为原生 Java（`MainActivity` 直接搭 View），删掉 WebView。
- 1.1.2：识别改为多层兜底。1.1.1：支持无时间行标签、斜拍纠偏。1.1.0：加入离线中文 OCR。1.0.0：首版。

## 构建

依赖：JDK 17、Android SDK（`build-tools;34.0.0`、`platforms;android-34`）、`python3`、`unzip`。

```bash
export SDK_ROOT=/path/to/android-sdk
./build.sh
# 首次会自动拉 ML Kit 依赖（约 30 MB AAR，缓存在 third_party/，不入库）
# 产物：build/课程表.apk
```

`build.sh` 走 aapt2 → javac → d8 → zipalign → apksigner 的原生流程，不依赖 Gradle。ML Kit 的中文模型随 AAR 打进 `assets/mlkit-google-ocr-models`，`lib/` 只保留 arm64-v8a 与 armeabi-v7a。依赖解析见 `tools/mldeps.py`；`MlKitInitProvider`、`MlKitComponentDiscoveryService` 及三个 Registrar 是手工合并进 `AndroidManifest.xml` 的（aapt2 不做清单合并）。

## 目录

```
app/src/main/AndroidManifest.xml      清单（最小权限，无 INTERNET）
app/src/main/java/org/wyx/kcb/
  MainActivity.java                   全部原生界面（纯 Java View，无 WebView）
  Schedule.java                       课表模型 v2：循环周 / 临时更改 / 展开某天（纯 Java，可离线测试）
  Store.java                          持久化与界面适配层
  Kcb.java                            .kcb 文件读写与校验
  OcrParser.java                      OCR 结果 → 课表的版式还原
  Ocr.java                            ML Kit 中文离线识别
  Reminders.java                      闹钟与通知
apk/README.md                        各版本安装包下载索引（本体在 Releases）
tools/mldeps.py                       ML Kit 依赖下载与打包布局
build.sh                              一条命令出包
```

## 说明

- 仓库只放源码；APK 作为 **Releases 附件**分发，`.kcb` 课表文件不入库（见 `.gitignore`）。最新版走 Releases，历史版本见 [`apk/README.md`](apk/README.md)。
- 安装包与旧版同一签名（SHA-1 `cf65ed741bbc3a5aff9683eaf3fe78420350fcfb`），可覆盖安装；v2.3.1 的 SHA-256 为 `cc4cbbcce1b97679a0c62639a0b777d91df46c5468f20922dc3f64fc8350b70f`。
- 识别是“先给草稿、你再校对”：照片歪了、字太密、有合并单元格都会认错。
- 通知为本地闹钟（`AlarmManager`），部分系统需单独授予“精确闹钟”权限，未授权时可能差几分钟。
- 卸载 App 会清空本地数据，卸载前请先导出 `.kcb`。
