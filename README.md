<h1 align="center">Material Recorder</h1>

<p align="center">
  Android 本地录音机 · Material Design 3 · Material Symbols Rounded<br>
  <strong><a href="https://github.com/Enoogo/material-recorder/releases/download/1.3.0/Material-Recorder-1.3.0.apk">下载 1.3.0 APK</a></strong>
  &nbsp;·&nbsp; <a href="https://github.com/Enoogo/material-recorder/releases">版本记录</a>
  &nbsp;·&nbsp; <a href="#从源码构建">从源码构建</a>
</p>

<p align="center">
  <img src="Pictures/recording.png" alt="深色界面中正在录制声音，底部有暂停和停止键" width="31%">
  <img src="Pictures/playback.png" alt="首页波形上的 A、B 标记、循环按钮和导出按钮" width="31%">
  <img src="Pictures/library.png" alt="录音按日期分组，带有文件信息、描述和书签" width="31%">
</p>

打开应用，点麦克风就能开始录音。也可以把「录音」磁贴加到系统快捷设置，点一次开始，再点一次保存。录音保存在手机上，可以按名称或描述搜索，通过系统分享面板发送给微信等应用。

## 安装

<img align="right" src="Pictures/welcome.png" alt="Material Recorder 首次打开时的欢迎页" width="155">

支持 Android 8.0 及以上。下载 [Material Recorder 1.3.0](https://github.com/Enoogo/material-recorder/releases/tag/1.3.0) 的 APK 并安装，首次打开时完成设置，录音时允许麦克风权限。

Material Recorder 的包名是 `com.enoogo.materialrecorder`，可以与 Audio Recorder AR 并排安装。两款应用分别保存录音和设置。要带入旧录音，请先在旧应用将文件另存到公共目录，再点新应用首页左上角的导入图标。

在系统快捷设置里点编辑，把带麦克风图标的「录音」磁贴拖到常用区域。开始录音后，磁贴会切换成停止图标。需要更多控制时，可以回到应用暂停、继续或结束录音。

<br clear="right">

## 预录制

<p align="center"><img src="Pictures/pre-recording.png" alt="预录制设置，保留最近一分钟" width="412"></p>

1. 在「设置」中选好录音格式、声道、采样率和音源，再打开「预录制」里的开关。首次使用需要麦克风权限，录制系统声音还需要系统授权。
2. 开启后马上开始采集，磁贴显示带时钟的麦克风。默认滚动保留最近 1 分钟，可以在「预录制时长」里选择 1 到 5 分钟。缩短时长会丢弃超出窗口的声音，调长后从当前缓存继续累积。
3. 点一次磁贴，把刚才的声音接到文件开头并继续录制。还可以点通知里的「继续录制」或首页的录音按钮。再次点磁贴保存，随后自动恢复预录制。
4. 在通知中点「关闭并清空」或关闭设置开关，即可停止预录制。续录期间关闭开关会保留正在录制的文件，结束后不会重新开启预录制。

例如，保留最近 1 分钟，等 3 分钟后点磁贴，再录 10 秒并保存，文件约长 70 秒。如果刚打开预录制 15 秒就点磁贴，只会带入已有的 15 秒。分段和自动停止从点下「继续录制」时开始计时，暂停时间不计入。

**预录制默认关闭。** 开启后会持续占用所选音源并显示前台通知。声音只缓存在内存中，按默认的 48 kHz 单声道计算，每分钟约需 5.76 MB。等待期间不写入录音文件或数据库，也不进行音频编码。关闭开关或进程结束时，未保存的声音随之清除。应用会记住时长，进程结束后需手动重新开启预录制。

## 从整段录音放大到采样点

打开录音时，应用会保留一张整段录音的波形。首页还会预读 PCM16 WAV 当前视野两侧的波形。两指捏合缩小时，已有的细节留在原来的时间位置，新露出的部分先用较宽范围的预览补上。波形上方显示采样率和当前范围内每声道的采样点数。点数按采样率和时间范围计算，文件时长的取整可能带来少量误差。

在首页用两指分开放大，捏合缩小。第二根手指按下时，两指中点对应的声音位置就固定下来。缩放时即使手指向一侧偏移，这个位置也不会跟着移动。暂停播放后可以把红色播放线移出视野，轻点波形重新定位。单指横拖可以查看相邻片段，进度条两端对应可见时间范围。

在首页或列表播放器中，轻点进度条可直接跳转。想微调时，按住进度条任意位置横拖，滑块从当前进度开始移动。手指移动 10 像素，滑块移动 1 像素。松手后播放器跳到选好的时间。首页放大波形后可以进一步提高定位精度，最小时间单位为毫秒。

<p align="center">
  <img src="Pictures/trace-40.png" width="48%" alt="40 毫秒内的 1920 个采样点连成连续曲线">
  <img src="Pictures/samples.png" width="48%" alt="1 毫秒内的 48 个采样值，圆点标出各采样位置">
  <br><sub>48 kHz 单声道示例。左图显示 40 毫秒，右图显示 1 毫秒。中间横线表示零振幅。</sub>
</p>

### M4A 波形读取

常见的单音轨 AAC-LC 录音会在内存中建立音频包位置表。浏览长录音时先显示整段轮廓，再根据设备解码速度加密取样。取样区间按文件中的绝对时间对齐，放大和横移时会复用相同位置的峰值，减少波峰看起来前后挪动的情况。打开其他录音或离开播放器后释放这些数据。录音结束时无需等待整段解析，不写入永久波形文件或数据库。

浏览长录音建议使用经典峰值。抽样可能漏掉极短的声音，放大到一分钟以内可以查看精确峰值。精细峰值需要逐包解码可见范围内的全部音频，时间较长。遇到不支持直接读取的文件时，播放器会自动使用原有 Android 解码路径。查看[一小时波形对照和耗时](benchmarks/1.2.4/README.md)以及[1.2.3 解码测试](benchmarks/1.2.3/README.md)。

### 选择波形渲染方式

在「设置 → 播放波形渲染方式」里点选模式。每项右侧的信息按钮可以查看算法说明，不会改变当前选择。

<p align="center"><img src="Pictures/waveform-modes.png" alt="经典峰值和精细峰值，右侧是各自的信息按钮" width="412"></p>

| 模式 | 如何取样 | 适合的情况 |
| --- | --- | --- |
| 经典峰值（默认） | 在 WAV 的每个小区间抽取两小段连续采样，兼容的长 M4A 分阶段读取对齐的音频包。可见范围不超过一分钟时，松手后补齐精确峰值。 | 浏览长录音、频繁缩放 |
| 精细峰值 | 沿用 1.2.1 的方法。先画完整预览，再加密抽样。松手后在首页后台扫描当前范围内的全部采样，整幅更新峰值。 | 查看很短的突发声，可接受较多的后台计算 |

最小显示范围为 1 毫秒。采样点间距足够时会用圆点标出各采样值。立体声的左声道在上，右声道在下。离开录音时释放内存缓存，新录音无需生成永久波形文件。

在录音列表点选录音，底部播放器会直接读取音频并显示整条波形。轻点或拖动就能定位。列表中不支持缩放，超过一分钟的录音使用抽样预览，减少播放时的后台解码。

<p align="center"><img src="Pictures/list-player.png" alt="录音列表底部播放器，红线两侧用不同颜色区分已播放和待播放的波形" width="412"></p>

WAV 录音显示文件中的 PCM 采样值。M4A 和 3GP 显示解码后的采样值，有损压缩前的信号无法还原。打点、播放定位和片段导出以毫秒为单位。

### 循环播放和导出

1. 播放或暂停时，点带加号的书签，在红线处打点。再次点击设置第二个点，之后每次点击都会替换最早的点。
2. 点循环按钮，从两个点中时间较早的一个开始循环。再点一次恢复正常播放。重新打点或跳到区间外也会退出循环。
3. 点下载按钮，选择保存位置，将两点之间的原速音频另存为 16 位 PCM WAV。无需先开启循环。导出的文件不带原录音的描述或地址。

## 自动停止录音

在设置的「录音时长」下方开启「自动停止录音」，点「自动停止时长」输入小时和分钟。默认关闭，首次开启时为 1 小时，可选 1 分钟至 23 小时 59 分钟。

<p align="center"><img src="Pictures/durations.png" alt="每段录音 2 小时，累计 2 小时 30 分钟后自动停止" width="412"></p>

「录音时长」决定单个文件的长度。「自动停止时长」累计本次录音的所有分段，暂停不计时。例如按图中设置，录满 2 小时会保存第一段，再录 30 分钟就会保存第二段并结束。如果两个时间同时到达，应用会直接保存并停止。

## 给录音保存地址

<table>
<tr>
<td width="36%" valign="top">
<img src="Pictures/address.png" alt="录音详情示例，录音地址和描述分别保存" width="100%">
</td>
<td valign="top">

### 首次开启

1. 打开手机的系统定位服务。
2. 在应用设置中打开「录音开始时自动获取定位」。仅授予系统权限不会打开这个开关。
3. 允许使用期间访问位置。需要更具体的地点时，可以选择精确定位。
4. 开始一段新录音。保存后点右上角「⋮」→「信息」，查看「录音地址」。

### 没有显示街道地址时

- **显示经纬度**表示已经取得位置，但系统未能将坐标转换成文字地址。
- **显示未保存地址**时，请检查系统定位、应用权限和自动定位开关。信号较弱时，可以移到开阔处再录一段。没有定位结果也能保存录音。
- 已录完的旧文件不会自动补填当前位置。

</td>
</tr>
</table>

**分享前请检查地址。** 自动定位默认关闭。开启后，WAV 和 M4A 默认把位置写入独立的录音地点标签，分享原文件时地址也会随文件发送。关闭「将地址写入音频文件」后，新录音的地址只在应用内保存。3GP 始终只在应用内保存地址。

## 录音名称与描述

点「重命名」会自动弹出键盘并选中名称。按一次退格即可清空，也可以直接输入新名字。录音结束后的名称和描述、已有录音的备注、搜索框、作者名和自定义命名文字也支持点按全选。想用点按定位光标，可以在设置中关闭「点击输入框之后自动全选」。关闭后重命名仍会弹出键盘。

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

## 录制与回放

| 默认参数 | 设置 |
| --- | --- |
| 录音格式 | WAV，16 位 PCM |
| 采样率 | 48 kHz |
| 声道 | 单声道 |
| 每段时长 | 2 小时，到时保存并继续录制下一段 |
| 预录制 | 关闭，时长 1 分钟 |
| 自动停止录音 | 关闭 |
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

[RecorderUiTest](app/src/test/java/com/enoogo/materialrecorder/v2/app/RecorderUiTest.kt) 使用 Robolectric 的原生图形渲染，在 Android 17（API 37）、简体中文、412 × 892 dp 的环境中绘制实际 Compose 界面。录音、采样点和地址使用示例数据。所有截图均在 [Pictures](Pictures) 中。

```powershell
$env:RECORDER_PREVIEW_DIR = (Resolve-Path .\Pictures).Path
.\gradlew.bat :app:testDebugConfigDebugUnitTest --tests '*RecorderUiTest' --rerun-tasks
```

## 许可与致谢

基于 [Enoogo/audio-recorder](https://github.com/Enoogo/audio-recorder) 和 [Dimowner/AudioRecorder](https://github.com/Dimowner/AudioRecorder) 开发。感谢 Dmytro Ponomarenko 与原项目贡献者。图标采用 Google [Material Symbols Rounded](https://developers.google.com/fonts/docs/material_symbols)，已转换为 Android 矢量资源。

© 2026 [Enoogo](https://github.com/Enoogo) · [Apache License 2.0](LICENCE)

