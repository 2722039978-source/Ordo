# ORDO

ORDO 是一款原生 Android 课表与日程应用，将课程、天气、考试和待办放进同一条时间线。首次打开即可离线体验演示课表、五套天气场景和识图样例。

## 应用截图

以下画面来自 Android 15 模拟器运行 `v1.0.0` 发版 APK，使用内置演示课表与天气。[截图运行记录](https://github.com/2722039978-source/Ordo/actions/runs/47543165726)

| 光谱流 | 周课表 | 气象面板 |
| --- | --- | --- |
| <img src="screenshots/stream.png" alt="光谱流与下一节课程" width="235"> | <img src="screenshots/matrix.png" alt="五天周课表与节次时间轴" width="235"> | <img src="screenshots/hub.png" alt="六项气象仪表与空气质量" width="235"> |

## 设计语言

| 课程详情与色标 | 大气色票与点阵设置 |
| --- | --- |
| <img src="screenshots/course-detail.png" alt="课程详情中的色标、备注和待办" width="260"> | <img src="screenshots/palette.png" alt="六套大气色票、点阵算子与网格间距" width="260"> |

Kyoto Dusk 是默认色票。天空以五个固定色标垂直渐变，叠加可切换的数字、圆点、扫描线和颗粒。课程色块取自当前色票，界面按局部亮度切换深浅墨色。光谱尺、周课表时间光束和气象曲线通过阻尼弹簧衔接。悬浮卡片用半透明底色和细描边建立层级，时钟、周次和仪表数值采用等宽数字。

| 色票 | 0% | 25% | 50% | 75% | 100% |
| --- | --- | --- | --- | --- | --- |
| Kyoto Dusk | `#0A1633` | `#1E3D6E` | `#8294A8` | `#EBAE7E` | `#E66C27` |
| Hakone Mist | `#102027` | `#2F4858` | `#76929C` | `#CAD6CE` | `#E8DFC8` |
| Okinawa Noon | `#0B335E` | `#1B6CA8` | `#6BB6D6` | `#CDE6EE` | `#F4EFE6` |
| Shibuya Rain | `#070B14` | `#132038` | `#2A486B` | `#497B8F` | `#88C4C8` |
| Sapporo Snow | `#18202B` | `#435266` | `#8B9BB0` | `#D5DCE4` | `#F2F4F7` |
| Volcanic Dawn | `#160C18` | `#3E1A36` | `#86384B` | `#D86E51` | `#F3B76B` |

## 安装与构建

在 [Releases](https://github.com/2722039978-source/Ordo/releases) 下载 APK。自 v1.1.0 起，公开 APK 使用 R8 和资源裁剪，并沿用 v1.0.0 的安装签名。最低支持 Android 8.0（API 26）。

本地构建使用 JDK 17 或 21、Android SDK Platform 35 和 Build-Tools 36.0.0。设置 `ANDROID_HOME` 或在本机 `local.properties` 中填写 `sdk.dir`。

```sh
./gradlew testDebugUnitTest assembleDebug
./gradlew assembleRelease
```

本地 `assembleRelease` 生成待签名的优化 APK。

## 课表导入

西安工商学院可从教务导入选择学校入口，在内置浏览器登录后打开学生课表，选择学期并读取。核对页会显示教务周历中的第 1 周周一，可手动补填日期并按学校作息调整各节时间。课表备注中的未排课项目会保留为核对提示。

课程支持教务 WebView、文件、AI 识图和手动导入。默认 AI 识图使用离线演示，自有 HTTPS Chat Completions 服务可通过本机 `local.properties` 的 `vision.endpoint`、`vision.model` 和 `vision.apiKey` 配置。
