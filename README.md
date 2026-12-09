<p align="center">
  <img src="docs/images/logo.png" width="96" alt="地铁滴滴滴 Logo">
</p>

<h1 align="center">地铁滴滴滴</h1>

<p align="center">完全离线的地铁到站提醒 Android App —— 坐过站？不存在的。</p>

<p align="center">
  <img src="https://img.shields.io/badge/platform-Android%208.0%2B-3DDC84?logo=android&logoColor=white">
  <img src="https://img.shields.io/badge/Kotlin-Jetpack%20Compose-7F52FF?logo=kotlin&logoColor=white">
  <img src="https://img.shields.io/badge/离线-无需网络-F5E44A">
</p>

---

地铁里信号差、导航 App 不靠谱？「地铁滴滴滴」把**官方列车时刻表**打包进 App，根据当前时间推算列车位置，在**进站前**和**到站/换乘前**提醒你，全程不需要联网。

## 截图

| 附近车站 | 行程 | 日常路线 | 设置 |
| :---: | :---: | :---: | :---: |
| <img src="docs/images/nearby.png" width="200"> | <img src="docs/images/trip.png" width="200"> | <img src="docs/images/routes.png" width="200"> | <img src="docs/images/settings.png" width="200"> |

**通知栏 / 灵动岛实时进度**

<img src="docs/images/notification.png" width="420">

## 功能

- **附近车站**：GPS 定位最近的车站，显示各方向的下一站、下一班车倒计时，点「等车」即开始行程。日常路线生效时段内，要坐的线路和方向会淡色高亮并标出路线名。
- **行程追踪**：等车 → 已上车 → 到站全程跟踪，按时刻表推算每站到达时间，可中途改目的地。
- **自动校准位置**：乘车时只在列车预计停靠车站的短窗口内定位（每趟最多 4 次），按定位修正晚点/早到；会记住各站历史信号，优先在信号好的站、下车前几站定位。
- **日常路线**：保存上班 / 下班等通勤路线，在设定时间段内自动置顶到「附近」，一键出发；可在设置里统一设定上下班时间。
- **到站提醒**：进站提醒、到站 / 换乘提醒可设提前 30 秒 ~ 3 分钟。
- **多种提醒方式**
  - 常驻通知 + 灵动岛风格进度条，到站前闪烁提醒；灵动岛可关闭，改为普通常驻通知
  - 到站提醒可选横幅提醒或始终发普通消息通知（不打断、便于手表同步）
  - 锁屏推送，可同步到小米手表等穿戴设备
  - 声音提醒：「滴滴滴」或语音播报，可设为仅连接耳机时生效
- **睡眠模式**：车上睡着了也不怕，到站前持续响铃，直到点「我醒了」。
- **自动识别上车**（实验功能）：打开 App 时根据位置与日常路线自动判断是否已上车。
- **多城市**：支持北京、上海切换。
- **完全离线**：时刻表、站点、换乘信息全部内置，区分工作日 / 双休日 / 节假日。

## 支持线路

| 城市 | 线路 | 数据来源 |
| --- | --- | --- |
| 北京 | 10 号线、13 号线、16 号线、18 号线 | 北京地铁官网 API 与官方车站时刻表图片、京港地铁官网（16 号线） |
| 上海 | 1 号线、2 号线、金山铁路 | 上海申通地铁官网（首末班、分时段间隔）、12306（金山铁路逐车次） |

有完整官方逐班时刻表的车站按真实发车时间推算；没有的车站按官方首末班 + 发车间隔推算。

## 构建

环境要求：JDK 17+、Android SDK 36。

```bash
./gradlew assembleDebug
# 产物：app/build/outputs/apk/debug/
```

最低支持 Android 8.0（API 26），目标 API 36。

## 项目结构

```
app/src/main/
├── assets/                 # 内置时刻表数据（北京 / 上海）、节假日
└── java/com/dididi/subway/
    ├── data/               # 时刻表模型与加载、设置、通勤路线
    ├── domain/
    │   ├── eta/            # 发车/到站推算（ScheduleEngine、TripEstimator）
    │   └── route/          # 换乘路线规划
    ├── trip/               # 行程前台服务、自动识别上车
    │   └── notify/         # 通知/灵动岛、声音提醒、睡眠叫醒
    └── ui/                 # Compose 页面：附近、行程、日常路线、设置
tools/scraper/              # 时刻表抓取与数据集构建脚本（Python，仅标准库）
```

### 更新时刻表数据

```bash
cd tools/scraper
python3 -I build_dataset.py --fetch          # 北京 → app/src/main/assets/timetable_v1.json
python3 -I shanghai/build_shanghai.py fetch  # 上海：下载原始数据
python3 -I shanghai/build_shanghai.py        # 上海：生成数据集
```

原始网页 / 图片缓存（`raw/`）体积较大，未纳入仓库，可通过上述脚本重新下载。

## 免责声明

时刻表来自各地铁运营方公开信息，实际运行可能因临时调度、故障、节假日调整等与时刻表不一致。本 App 提醒仅供参考，请以车站广播和现场信息为准。
