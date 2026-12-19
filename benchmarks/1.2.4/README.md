# 1.2.4 一小时波形对照

同一段 48 kHz 单声道合成音频，每分钟有 43 秒声音、17 秒静音。以下三张图使用播放器的 `PlaybackTrace` 绘制，宽度均为 1,080 像素，显示完整一小时。静音处应当只剩水平中线。

**1.2.3 的 M4A 总览**。经典模式取约 128 组音频包，间隔约 28 秒。插值覆盖了许多静音段。

![旧版 M4A 总览的相邻声音大多连成色块](old-aac-overview.png)

**1.2.4 的 M4A 总览**。本次取到 660 处，时间间隔平均约 5.5 秒，可以看出每分钟的停顿。

![新版 M4A 总览显示周期性的静音段](new-aac-overview.png)

**同源 WAV 总览**。两个版本的 WAV 总览图相同。

![WAV 的声音和停顿分布](new-wav-overview.png)

## 波形位置

取录音中间 30 分钟，将放大后每个峰值区间的起始帧映射到一小时总览的对应区间。比较正峰值，取差的绝对值，再除以 32,768，结果按区间平均。下表的百分比表示相对满幅的振幅差，不能换算成播放时间偏移。WAV 参照也使用经典模式抽样。

| 一小时 M4A 总览与参照的平均差 | 1.2.3 | 1.2.4 |
|---|---:|---:|
| 同源 WAV 一小时总览 | 21.50% | 5.34% |
| 同一个 M4A 放大到 30 分钟 | 12.97% | 3.36% |

新版按文件的绝对帧位置切分取样区间。每个 AAC 包的优先级固定，区间一分为二时，原来的取样通常会保留在其中一侧。读取目标包前会先解码相邻的前一个包，用于重建交叠的音频窗口。抽样峰值独立缓存，不会混入放大后的精确 PCM。

## 预览耗时

在 Android 15 x86_64 只读模拟器上使用 debugConfigDebug 构建，经典模式，每版连续三轮，每轮新建读取会话。下表为从开始读取到每阶段完成的累计耗时中位数，不含界面绘制。原始记录见 [1.2.3](before.txt) 和 [1.2.4](after.txt)。

| M4A 读取阶段 | 1.2.3 | 1.2.4 |
|---|---:|---:|
| 第一张整段预览 | 215 毫秒 | 215 毫秒 |
| 中间预览 | 无 | 507 毫秒 |
| 最后一张抽样预览 | 758 毫秒 | 1,713 毫秒 |

新版最后一张预览的后台计算时间有所增加。计算期间可以操作波形，开始新手势时会取消旧视野的细化。取样上限随解码速度调整，耗时也受设备、声源和存储缓存影响。经典模式不会为一小时总览解码整段录音，短促的瞬态仍可能漏掉。放大到一分钟以内后，松手可查看精确峰值。

## 复测

用 FFmpeg 生成一对音频，放入调试应用的 `files` 目录。在模拟器中安装 debugConfigDebug 和对应的 androidTest APK，然后执行以下 PowerShell 命令。

```powershell
ffmpeg -f lavfi -i 'aevalsrc=(0.4*sin(2*PI*347*t)+0.18*sin(2*PI*733*t))*(0.68+0.3*sin(2*PI*t/37))*lt(mod(t\,60)\,43):s=48000:d=3600' -c:a aac -b:a 96k 3600.m4a -c:a pcm_s16le 3600.wav
$runner = 'com.enoogo.materialrecorder.debug.test/androidx.test.runner.AndroidJUnitRunner'
$prefix = 'com.enoogo.materialrecorder.v2.audio'
adb shell am instrument -w -e bench after -e durations 3600 -e phases browse,browse,browse -e class "$prefix.WaveformBenchmark" $runner
adb shell am instrument -w -e compareHour true -e class "$prefix.AacWaveformTest#hourOverviewStaysAlignedWithPcmAndZoom" $runner
adb logcat -d -s WaveCheck:I
```

测试在应用的 `files` 目录写入 `after.txt`、`aac-overview.png` 和 `wav-overview.png`。旧版用 1.2.3 标签的原始读取器和绘图代码，使用相同的对照测试，省略新版的中间预览调用和对新版精度、缓存复用的断言。
