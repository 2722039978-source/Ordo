# ORDO

ORDO 是一款原生 Android 课表与日程应用，将课程、天气、考试和待办放进同一条时间线。首次打开即可离线体验演示课表、五套天气场景和识图样例。

## 设计语言

Kyoto Dusk 是默认色票。天空以五个固定色标垂直渐变，叠加可切换的数字、圆点、扫描线和颗粒。课程色块取自当前色票，界面按局部亮度切换深浅墨色。光谱尺、周课表时间光束和气象曲线通过阻尼弹簧衔接。

| 色票 | 0% | 25% | 50% | 75% | 100% |
| --- | --- | --- | --- | --- | --- |
| Kyoto Dusk | `#0A1633` | `#1E3D6E` | `#8294A8` | `#EBAE7E` | `#E66C27` |
| Hakone Mist | `#102027` | `#2F4858` | `#76929C` | `#CAD6CE` | `#E8DFC8` |
| Okinawa Noon | `#0B335E` | `#1B6CA8` | `#6BB6D6` | `#CDE6EE` | `#F4EFE6` |
| Shibuya Rain | `#070B14` | `#132038` | `#2A486B` | `#497B8F` | `#88C4C8` |
| Sapporo Snow | `#18202B` | `#435266` | `#8B9BB0` | `#D5DCE4` | `#F2F4F7` |
| Volcanic Dawn | `#160C18` | `#3E1A36` | `#86384B` | `#D86E51` | `#F3B76B` |

## 安装与构建

在 [Releases](https://github.com/2722039978-source/Ordo/releases) 下载 Debug APK。最低支持 Android 8.0（API 26）。

本地构建使用 JDK 17 或 21、Android SDK Platform 35 和 Build-Tools 36.0.0。设置 `ANDROID_HOME` 或在本机 `local.properties` 中填写 `sdk.dir`。

```sh
./gradlew testDebugUnitTest assembleDebug
```

课程支持教务 WebView、文件、AI 识图和手动导入。默认 AI 识图使用离线演示，自有 HTTPS Chat Completions 服务可通过本机 `local.properties` 的 `vision.endpoint`、`vision.model` 和 `vision.apiKey` 配置。
