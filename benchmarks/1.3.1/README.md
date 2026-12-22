# 1.3.1 首页波形缩放对比

## 测试方法

在 Android 15（API 35）x86_64 模拟器上使用 SwiftShader、1080 × 2340 屏幕和 Debug 包。测试直接向首页使用的 `PlaybackWaveform` 发送双指触摸事件，使用经典峰值和 200 dp 高的波形区。两个模式读取同一段有音量起伏的 60 秒、48 kHz 单声道测试音，格式分别为 PCM16 WAV 和 AAC-LC M4A。每次更换测试组合时重新打开波形会话。

- 每次用 2 秒围绕中点放大 16 倍。第一组从 60 秒放大到 3.75 秒，第二组从 960 毫秒放大到 60 毫秒。
- 每种组合预热 1 次，正式测量 4 次，逐轮交换两种模式的顺序。下表不计预热。
- 统计可见时间范围改变后完成的 Compose 绘制次数。每秒重绘次数按 4 轮总次数除以 8 秒计算。P95 是每轮 95% 的重绘间隔不超过的时长，表中取 4 轮平均。间隔超过 25 毫秒的比例按 4 轮合计计算。
- 到达目标范围后，保持按压 700 毫秒取图，松手 850 毫秒后再次取图并逐像素比较。取图过程不计入重绘时间。

## 测量结果

| 起始范围 | 格式 | 更新方式 | 每秒重绘次数 | 间隔 P95 | 间隔超过 25 毫秒 | 松手前后画面相同 |
| --- | --- | --- | ---: | ---: | ---: | ---: |
| 60 秒 | WAV | 实时 | 48.1 | 27.1 毫秒 | 11.0% | 4/4 |
| 60 秒 | WAV | 松手后 | 50.4 | 28.7 毫秒 | 5.5% | 0/4 |
| 60 秒 | M4A | 实时 | 47.5 | 30.7 毫秒 | 14.4% | 4/4 |
| 60 秒 | M4A | 松手后 | 49.8 | 26.4 毫秒 | 6.6% | 0/4 |
| 960 毫秒 | WAV | 实时 | 39.9 | 38.1 毫秒 | 33.7% | 4/4 |
| 960 毫秒 | WAV | 松手后 | 46.4 | 27.6 毫秒 | 11.2% | 0/4 |
| 960 毫秒 | M4A | 实时 | 44.5 | 36.9 毫秒 | 26.1% | 4/4 |
| 960 毫秒 | M4A | 松手后 | 47.8 | 24.7 毫秒 | 4.2% | 0/4 |

实时模式的 16 次正式测量中，手指仍按住时的波形都与松手后相同。关闭开关后，16 次都在松手后才补齐细节。从整段开始放大时，实时模式每秒少约 2 次重绘。放大到几十毫秒时差异更明显，尤其是 WAV，实时模式约有三分之一的重绘间隔超过 25 毫秒。需要边放大边辨认细节时建议保持默认开启。如果更在意缩放时的流畅度，可以在设置中关闭。

测试只计波形区绘制，不覆盖整个首页的排版、屏幕显示延迟、触摸硬件或功耗。不同手机的芯片、屏幕刷新率和音频解码速度会影响结果。原始记录见[整段缩放](wide.txt)和[局部缩放](detail.txt)。

## 复现

安装 `debugConfigDebug` 应用和对应的 Android 测试 APK，准备一台空闲的测试设备。用 FFmpeg 生成同源文件，再执行 [WaveformGestureBenchmark](../../app/src/androidTest/java/com/enoogo/materialrecorder/v2/audio/WaveformGestureBenchmark.kt)。以下命令使用 PowerShell。

```powershell
ffmpeg -f lavfi -i "sine=frequency=440:duration=60:sample_rate=48000" -af "volume=5,tremolo=f=13:d=0.8" -ac 1 -c:a pcm_s16le zoom.wav
ffmpeg -i zoom.wav -c:a aac -b:a 128k zoom.m4a
$pkg = "com.enoogo.materialrecorder.debug"
$runner = "$pkg.test/androidx.test.runner.AndroidJUnitRunner"
$test = "com.enoogo.materialrecorder.v2.audio.WaveformGestureBenchmark"
adb push zoom.wav zoom.m4a /data/local/tmp/
adb shell run-as $pkg mkdir -p files
adb shell run-as $pkg cp /data/local/tmp/zoom.wav /data/local/tmp/zoom.m4a files/
foreach ($wide in "true", "false") {
    adb shell am instrument -w -e gestureBench true -e wideZoom $wide -e class $test $runner
    adb shell run-as $pkg cat files/gesture.txt
}
```
