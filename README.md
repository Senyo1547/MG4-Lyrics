# MG4-Lyrics

从**仪表屏 Plus 9.5.3** 提取的 Android 歌词库。供 MG4 车机上的仪表音乐卡片、悬浮窗等界面复用。输入原厂媒体中心的带时间戳歌词，或 DiPlay 会话里实时变化的标题，输出当前行文字和高亮比例。

| 音源 | 歌词如何取得 | 同步依据 |
| --- | --- | --- |
| 车机 QQ 音乐、酷我 | 将当前歌曲数据交回原厂媒体中心，解析两种歌词回调 | 原厂播放位置和相邻两行时间戳 |
| CarPlay 经 DiPlay | 从 `com.shihab.diplay` 的 MediaSession 区分动态标题和普通曲目信息 | 相邻两次有效歌词变化的时间间隔 |
| 蓝牙、U 盘 | 只有原厂媒体中心返回兼容的歌词列表时才显示 | 沿用原厂时间轴 |
| 其他标准 MediaSession | 读取曲目信息，歌词行留空 | 无 |

这是可嵌入的库。宿主负责界面生命周期、选择音源、提供播放状态和必要的会话访问权限。模块不联网搜词、不读取 U 盘文件、不下载封面，不含 APK、签名材料或歌曲数据。

## 接入 Android 项目

Android 11 起可用，Java 8 源码。宿主项目需要提供 `com.android.library` 插件版本。将本仓库放在宿主根目录下的 `MG4-Lyrics/`，在宿主的 `settings.gradle` 加入

```groovy
include ':mg4lyrics'
project(':mg4lyrics').projectDir = file('MG4-Lyrics')
```

在应用模块的 `build.gradle` 加入

```groovy
dependencies {
    implementation project(':mg4lyrics')
}
```

也可直接复制 [Java 源码目录](src/main/java/io/github/senyo1547/mg4lyrics) 并合并 [清单中的包可见性声明](src/main/AndroidManifest.xml)。所有示例使用 `io.github.senyo1547.mg4lyrics` 包。

### 1. 原厂媒体中心

在音乐卡片开始监听时创建一个实例。实例内部使用工作线程，每两秒读取一次当前曲目。停止监听时调用 `close()` 注销进度回调、解绑并释放线程。恢复监听时重新创建。

```java
MediaCenterLyrics nativeLyrics = new MediaCenterLyrics(context);

// 每次绘制取同一份快照。playing 由宿主提供，未知备用位置传 -1。
MediaCenterLyrics.State state = nativeLyrics.state();
LyricTimeline.Frame frame = state.frame(playing, -1L);
// state.kind、state.title、state.artist 可用于音源和曲目显示。
// state.timeline 在等待回调时为 null。

// 销毁卡片时
nativeLyrics.close();
```

`frame` 优先用原厂位置。播放中且位置更新不超过 4 秒时，按系统运行时间补齐帧间进度。没有新位置时可传入宿主推算的毫秒位置。暂停时如需冻结在最后一次绘制的位置，可在宿主保留最后一帧。

### 2. DiPlay 和音源选择

如果宿主已有当前播放的 `MediaController`，直接调用 `sessions.update(controller)`。换回原厂时调用 `sessions.update(null)`。用同一个实例每秒更新一次，即使标题没有变化也要更新，以便识别普通歌曲。

若要在多个会话中选择，宿主可用已获通知使用权的 `NotificationListenerService` 组件调用 `MediaSessionManager.getActiveSessions(component)`。本库不会自行注册通知监听服务。以下示例在主线程运行。

```java
// 创建卡片时
SessionLyrics sessions = new SessionLyrics();

// 每秒执行。controllers 是宿主读取的 List<MediaController>。
// keepNativePaused 可沿用仪表屏策略，在无音乐活动且 60 秒内读到原厂曲目时为 true。
MediaCenterLyrics.State nativeState = nativeLyrics.state();
MediaController selected = SessionLyrics.select(
        controllers, !nativeState.title.isEmpty(), keepNativePaused);
sessions.update(selected);

// 每帧绘制时
LyricTimeline.Frame current = sessions.source().isEmpty()
        ? nativeLyrics.state().frame(playing, -1L)
        : sessions.frame();
```

独立会话优先选播放中或缓冲中的来源，有副标题者优先。原厂曲目存在时跳过暂停的外部会话。只有原厂来源需要绑定车机服务，只接 DiPlay 时可省略该实例。

### 3. 高亮和滚动

```java
// 将 painter 保存为 View 的成员，在 onDraw 中传入当前帧。
private final LyricPainter painter = new LyricPainter();

private void drawLine(android.graphics.Canvas canvas, LyricTimeline.Frame current) {
    painter.draw(canvas, current, 24f, 64f, getWidth() - 48f, 32f);
}
```

参数依次为画布、歌词帧、左边界、文字基线、可用宽度、字号，尺寸单位均为像素。播放时由宿主调度重绘。也可直接使用 `current.text` 和 `current.fraction` 实现自定义界面。行内进度为按时间计算的比例，长行滚动时高亮边界尽量保持在可视宽度的 45% 处。

## 对照原版实现

- [MediaCenterLyrics](src/main/java/io/github/senyo1547/mg4lyrics/MediaCenterLyrics.java) 和 [Track](src/main/java/io/github/senyo1547/mg4lyrics/Track.java) 从 McLive 和 MediaCenterReader 提取。使用原厂 IMediaService 的 21 读取曲目，26 请求歌词，15 和 16 订阅和注销播放位置。复用同一次读取的原始曲目数据，按音源、歌名、歌手识别切换。每次请求独立回调，丢弃上首歌迟到的结果。
- [DiPlayLyrics](src/main/java/io/github/senyo1547/mg4lyrics/DiPlayLyrics.java) 和 [SessionLyrics](src/main/java/io/github/senyo1547/mg4lyrics/SessionLyrics.java) 来自 MediaEngine。副标题变化后先按歌词模式处理，2.5 秒内标题不变则恢复普通字段。动态模式用副标题作歌名、专辑字段优先作歌手。默认每行 3 秒，采用 0.8 至 9 秒之间的有效换行间隔。普通标题可能在前几秒被暂时误判，同一歌手快速切歌也可能触发误判。
- [LyricTimeline](src/main/java/io/github/senyo1547/mg4lyrics/LyricTimeline.java) 和 [LyricPainter](src/main/java/io/github/senyo1547/mg4lyrics/LyricPainter.java) 提取过滤、选行和绘制逻辑。过滤空行、署名和歌曲头部，最后一行按 4 秒估算。首句开始前返回空帧。

原厂服务名和 Parcel 格式取自仪表屏 Plus 使用的 MG4 车机环境，其他固件可能不同。原版列表解析至少需要三条记录。未提供对应歌词回调的音源不会自动生成歌词。

## 验证

使用 JDK 17，在仓库根目录运行

```sh
sh verify.sh
ANDROID_JAR="$ANDROID_HOME/platforms/android-33/android.jar" sh verify.sh
```

第一条运行纯 Java 测试，第二条同时编译全部 Android 源码。测试数据为人工构造，覆盖选行边界、拖动、长行滚动、信息行过滤、DiPlay 切换和蓝牙标题。此独立版本尚未实车验证，测试不涉及真实 Binder 回调或 Android 画布。

## 许可与来源

沿用仪表屏 Plus 的 [Apache License 2.0](LICENSE)，原作者和改动说明见 [NOTICE.md](NOTICE.md)。
