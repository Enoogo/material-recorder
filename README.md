<h1 align="center">Material Recorder</h1>

<p align="center">
  Android 本地录音机 · Material Design 3 · Material Symbols Rounded<br>
  <strong><a href="https://github.com/Enoogo/material-recorder/releases/download/1.1.0/Material-Recorder-1.1.0.apk">下载 1.1.0 APK</a></strong>
  &nbsp;·&nbsp; <a href="https://github.com/Enoogo/material-recorder/releases">版本记录</a>
  &nbsp;·&nbsp; <a href="#从源码构建">从源码构建</a>
</p>

<p align="center">
  <img src="Pictures/recording.png" alt="深色界面中正在录制声音，底部有暂停和停止键" width="31%">
  <img src="Pictures/playback.png" alt="浅色界面中播放录音，波形下方可以调节倍速" width="31%">
  <img src="Pictures/library.png" alt="录音按日期分组，带有文件信息、描述和书签" width="31%">
</p>

打开应用，点麦克风就能开始录音。也可以把「录音」磁贴加到系统快捷设置，点一次开始，再点一次保存。录音保存在手机上，可以按名称或描述搜索，通过系统分享面板发送给微信等应用。

## 安装

<img align="right" src="Pictures/welcome.png" alt="Material Recorder 首次打开时的欢迎页" width="155">

支持 Android 8.0 及以上。下载 [Material Recorder 1.1.0](https://github.com/Enoogo/material-recorder/releases/tag/1.1.0) 的 APK 并安装，首次打开时完成设置，录音时允许麦克风权限。

Material Recorder 的包名是 `com.enoogo.materialrecorder`，可以与 Audio Recorder AR 并排安装。两款应用分别保存录音和设置。要带入旧录音，请先在旧应用将文件另存到公共目录，再点新应用首页左上角的导入图标。

在系统快捷设置里点编辑，把带麦克风图标的「录音」磁贴拖到常用区域。开始录音后，磁贴会切换成停止图标。需要更多控制时，可以回到应用暂停、继续或结束录音。

<br clear="right">

## 录音名称与描述

<table>
<tr>
<td width="38%" valign="top">
<img src="Pictures/settings.png" alt="设置中的录音名称格式、自动描述、文件写入和作者名称" width="100%">
</td>
<td valign="top">

### 默认用录音开始时间命名

例如，在 2026 年 12 月 15 日 16 时 41 分 52 秒开始录音，会得到以下内容。

- 文件名为 `2026-12-15_16-41-52.wav`
- 描述为 `2026-12-15_16-41-52`
- 作者为 `Material Recorder`

点「录音名称格式」旁的铅笔，可以组合日期、时间、编号和自定义文字。

### 选择描述的保存方式

- **与录音名称相同**。自动采用文件名，不包括扩展名。
- **使用其他格式**。打开「录音描述格式」，选择预设或点铅笔编辑。名称和描述可以分别组合日期、时间、编号和文字，描述不带扩展名。
- **只生成文件名**。关闭「自动生成录音描述」，新录音的描述留空。
- **只在应用内保留描述**。关闭「将描述写入音频文件」。3GP 只支持在应用内保存描述。

</td>
</tr>
</table>

默认会把描述写入支持的音频文件。分享前可以在录音详情里修改或清空描述。已经发出的文件不会随之改变。

## 录音地址

在设置中打开「录音开始时自动获取定位」并允许定位，即可在录音详情中查看地址。默认关闭，应用只在开始录音时请求一次位置。系统无法解析地址时保留经纬度，未及时获得定位时留空，不影响保存录音。

启用定位后，WAV 和 M4A 默认将地址写入独立的录音地点标签，修改描述不会清除它。分享文件时，接收方也可能读到地址。关闭「将地址写入音频文件」后，新录音的地址仅保存在应用内。3GP 只在应用内保留地址。

## 首页波形和片段

打开录音时，波形显示完整时长。双指分开放大，捏合缩小。放大后单指横拖可移到相邻片段，轻点波形或拖动下方进度条可定位。进度条两端对应可见波形的起止时间。

1. 播放或暂停时，点带加号的书签，在红线处打点。再次点击设置第二个点，之后每次点击都会替换最早的点。
2. 点循环按钮，从两个点中时间较早的一个开始循环。再点一次恢复正常播放。重新打点或跳到区间外也会退出循环。
3. 点下载按钮，选择保存位置，将两点之间的原速音频另存为 16 位 PCM WAV。无需先开启循环。导出的文件不带原录音的描述或地址。

## 录制与回放

| 默认参数 | 设置 |
| --- | --- |
| 录音格式 | WAV，16 位 PCM |
| 采样率 | 48 kHz |
| 声道 | 单声道 |
| 每段时长 | 2 小时，到时保存并继续录制下一段 |
| 录音结束 | 自动保存，不弹出重命名对话框 |

按默认参数，每分钟约占 5.76 MB，连续录制两小时约占 691 MB。若要节省空间，可在设置里改用 M4A。

- **回放**　拖动波形或进度条定位，点倍速菜单调整播放速度。
- **整理**　在录音列表中点书签标记重要录音，使用顶部的筛选、排序和搜索工具查找录音。
- **分享**　点录音旁的「⋮」并选择「分享」，在 Android 分享面板中选接收应用。接收应用不支持多选时可逐条分享。
- **备份**　默认录音目录是 `Android/data/com.enoogo.materialrecorder/files/Music/records/`。卸载前，请将重要录音另存到应用目录之外。

## 从源码构建

使用项目的 Gradle Wrapper、Android SDK 37 和 JDK 21 或更高版本。APK 编译也支持 JDK 17。设置好 `ANDROID_HOME` 或在本地 `local.properties` 中指定 `sdk.dir`。

```powershell
.\gradlew.bat :app:assembleDebugConfigDebug
.\gradlew.bat :app:testDebugConfigDebugUnitTest
.\gradlew.bat :app:assembleReleaseConfigRelease
```

Release 产物在 `app/build/outputs/apk/releaseConfig/release/`。本地签名需设置 `MR_KEYSTORE` 和 `MR_PASSWORD`，密钥别名为 `material-recorder`。未提供签名配置时生成未签名的 Release 包。仓库不包含发布密钥。

### 重新生成截图

[RecorderUiTest](app/src/test/java/com/enoogo/materialrecorder/v2/app/RecorderUiTest.kt) 使用 Robolectric 的原生图形渲染，在 Android 17（API 37）、简体中文、412 × 892 dp 的环境中绘制实际 Compose 界面。录音和列表使用示例数据。所有截图均在 [Pictures](Pictures) 中。

```powershell
$env:RECORDER_PREVIEW_DIR = (Resolve-Path .\Pictures).Path
.\gradlew.bat :app:testDebugConfigDebugUnitTest --tests '*RecorderUiTest' --rerun-tasks
```

## 许可与致谢

基于 [Enoogo/audio-recorder](https://github.com/Enoogo/audio-recorder) 和 [Dimowner/AudioRecorder](https://github.com/Dimowner/AudioRecorder) 开发。感谢 Dmytro Ponomarenko 与原项目贡献者。图标采用 Google [Material Symbols Rounded](https://developers.google.com/fonts/docs/material_symbols)，已转换为 Android 矢量资源。

© 2026 [Enoogo](https://github.com/Enoogo) · [Apache License 2.0](LICENCE)

