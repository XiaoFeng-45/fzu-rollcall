# 晚点名助手

福州大学晚点名多端自动签到工具。当前已推出 **Android 原生版**，后续将陆续规划推出 **macOS / Windows / iOS** 版本。

![Platform](https://img.shields.io/badge/Android-8.0%2B-171719?style=flat-square)
![Stack](https://img.shields.io/badge/Kotlin-Jetpack%20Compose-171719?style=flat-square)
![Release](https://img.shields.io/badge/Release-v1.1.4-12704A?style=flat-square)
![License](https://img.shields.io/badge/License-MIT-555555?style=flat-square)

> 版本迭代记录见 [更新日志（CHANGELOG.md）](./CHANGELOG.md)

---

## 界面预览

<p align="center">
  <img src="./docs/preview-home.png" width="320" alt="晚点名助手主界面" />
</p>

---

## 平台支持路线

| 平台 | 目录 | 状态 | 说明 |
|---|---|---|---|
| **Android** | [`android/`](./android) | ✅ 已发布（v1.1.4） | Kotlin + Jetpack Compose，支持离线校园地图、应用内短信认证与精确闹钟自动签到 |
| **macOS** | `macos/` | 🗓 计划中 | 菜单栏常驻与定时提醒 |
| **Windows** | `windows/` | 🗓 计划中 | 系统托盘自动调度 |
| **iOS** | `ios/` | 🗓 计划中 | 原生界面与快捷提醒 |

---

## Android 版核心特性

- **精确自动签到**：基于 `AlarmManager` 精确闹钟按自定义时间窗口与间隔唤醒执行，支持自定义检查间隔（1–60 分钟）；未授权精确闹钟时自动降级为 WorkManager 15 分钟周期任务。
- **离线旗山校园地图选点**：内置福州大学旗山校区 168 个真实建筑与宿舍的 GCJ-02 矢量地图，支持配置个人高德 Key、一键获取当前位置或手动填写坐标。
- **多重防重与安全校验**：提交前先查今日任务（已签到不重复提交），并严格校验配置坐标是否落在学校返回的签到范围内；提交后最多复查 3 次确认状态，只查不重发。
- **多账号 & 假期跳过**：支持最多 3 个账号独立配置与启停；支持按北京时间设置离校假期区间，命中当天不登录、不签到。
- **应用内混合短信认证（v1.1.0 新增）**：非校园网触发短信验证时无需切电脑，直接在 App 内优先通过原生弹窗完成验证；遇滑块/图形风控自动切入内嵌官方认证页（支持一键切换手机版/电脑版），通过后自动保存凭证与信任设备状态。
- **本地加密存储**：学号、密码、Token 及信任设备 Cookie 存入 Android `EncryptedSharedPreferences`（AES256-GCM），不输出日志、禁用云备份。
- **性能优化**：Release 模式启用 R8 代码/资源裁剪与 ART Baseline Profile，结合 OkHttp 连接池复用、内存态会话缓存与并发定位竞速。

---

## Android 版使用教程

### 1. 下载与安装

前往本仓库右侧 **[Releases](https://github.com/XiaoFeng-45/fzu-rollcall/releases)** 页面下载最新 `.apk` 安装包（要求 Android 8.0 及以上），允许「安装未知来源应用」后完成安装。

### 2. 授予必要权限（保证准时触发）

1. **通知权限**：用于接收签到成功、坐标异常或需要手动核实的本机提醒。
2. **精确闹钟权限**：Android 12+ 建议在系统设置中允许「闹钟和提醒」，否则将降级为每 15 分钟检查一次。
3. **电池优化与后台保活**：为避免系统休眠拦截后台唤醒，建议按手机系统开启自启动与无限制省电策略：

| 手机系统 | 推荐后台保活设置 |
|---|---|
| 小米 / Redmi（HyperOS / MIUI） | 应用信息 → 省电策略设为「无限制」；开启「自启动」 |
| 华为 / 荣耀（HarmonyOS / MagicOS） | 应用启动管理 → 关闭「自动管理」，手动勾选「允许自启动 / 后台活动」 |
| OPPO / 一加 / 真我（ColorOS） | 应用管理 → 耗电管理 → 开启「允许完全后台行为」与「允许自启动」 |
| vivo / iQOO（OriginOS） | 应用信息 → 耗电管理 → 选择「允许后台高耗电」，开启自启动 |

### 3. 配置账号

进入底部 **设置 → 账号管理**：

- 填写 **学号 + 密码**（推荐，Token 过期时可自动静默重登一次）或直接填写 **Token**。
- 如需管理多个账号，可点击底部「添加账号」（最多支持 3 个，各自独立启停）。

### 4. 配置签到位置

进入 **设置 → 位置设置**（或在首页签到位置卡片点击「地图选点」）：

- **方式一（推荐）· 校园地图选点**：直接搜索或点选自己所在的宿舍楼/教学楼，一键填入真实 GCJ-02 坐标。
- **方式二 · 当前定位**：在宿舍内点击「使用当前位置」，自动将 WGS-84 转换为 GCJ-02 坐标并填充。
- **方式三 · 高德地图 / 手动输入**：可在地图页右上角切换高德地图（需自行填入免费申请的高德 Android Key），或手动输入经纬度与地址。

> 提交签到始终使用此处保存的**配置坐标**，并在提交前校验是否命中学校返回的签到区域；手机实时定位仅用于辅助选点，签到过程不强制依赖定位权限。

### 5. 调整签到时间、频率与假期

- **设置 → 签到时间与频率**：默认窗口为 `21:35–23:59`，每 `5` 分钟检查一次。可自由修改起止时间，检查间隔支持 `1 / 2 / 5 / 10 / 15` 分钟或点击「自定义」输入 `1–60` 分钟，保存后自动重排闹钟。
- **设置 → 假期跳过**：寒暑假、节假日或请假离校时添加起止日期区间，命中日期将自动跳过，不登录也不提交。
- **设置 → 消息通知**：可点击「发送测试通知」确认手机通知栏能正常弹出提醒。

### 6. 首次验证

完成上述配置后，确认首页「自动签到」开关处于开启状态。建议在首个晚点名窗口开启后点击一次 **立即签到**，核对返回结果并在官方「智汇福大」App 中确认记录无误，之后即可交由后台自动执行。

---

## 常见问题

- **为什么账号签到失败，提示需要认证？** 大概率是没连校园网的问题，需要短信验证。v1.1.0 起可直接在 App 首页点击「立即验证」或在 **设置 → 账号管理** 点「短信验证」完成认证（也可在 PC 端打开 https://yzsxg.fzu.edu.cn/ 过一次短信验证）。经测试验证一次后大约可以持续十五天，看账号风控程度。
- **提示「配置坐标未命中签到范围」？** 说明保存的坐标未落在学校当天划定的围栏内，请重新在「校园地图」选点并确认坐标为 GCJ-02。
- **提示「需要手动核实」？** 表示签到请求已发出，但连续 3 次复查仍未拿到最终成功状态（常见于学校服务器高峰波动）。为防重复提交，App 不会重发，请打开官方 App 核对。
- **高德地图页面打不开？** 默认内置的离线校园地图可直接使用；仅在切换到高德 3D 地图时需要在页内或 `android/local.properties` 填入绑定包名 `cn.fzu.rollcall` 的个人 Key。

---

## 从源码构建（Android）

### 环境要求

- JDK 17
- Android SDK Platform 34 & Build-Tools 34.0.0
- Gradle 8.5（仓库已内置 `android/gradlew` 与 `android/gradlew.bat`）

```bash
git clone https://github.com/XiaoFeng-45/fzu-rollcall.git
cd fzu-rollcall/android

# 编译 R8 优化版 Release APK
./gradlew assembleRelease
```

产物位于 `android/app/build/outputs/apk/release/app-release.apk`。

仓库附带 `.github/workflows/android.yml`：Fork 后在仓库 **Actions** 页面手动触发即可云端自动打包 Release APK（如需内置高德地图 Key，可在 `Settings → Secrets → Actions` 添加 `AMAP_API_KEY`，不填亦可正常构建）。

---

## 工程结构

```text
fzu-rollcall/
├── .github/workflows/android.yml      # GitHub Actions 云端自动构建 Android Release APK
├── docs/preview-home.png              # 主界面预览图
├── CHANGELOG.md                       # 版本更新日志
├── LICENSE                            # MIT 开源协议
├── README.md                          # 多端路线图与使用教程
└── android/                           # Android 原生工程根目录
    ├── build.gradle.kts
    ├── settings.gradle.kts
    └── app/
        ├── build.gradle.kts           # 依赖与 R8 / Release 配置
        ├── proguard-rules.pro         # R8 混淆保护规则
        └── src/main/
            ├── assets/campus-map/     # 离线旗山校区 2.5D 矢量互动地图
            └── java/cn/fzu/rollcall/
                ├── checkin/           # CheckinRepository 签到与复查编排
                ├── crypto/            # AesCrypto AES-128 加解密工具
                ├── data/              # SecureStore 加密存储、Room 历史库、窗口配置
                ├── location/          # 并发定位竞速与 WGS-84 → GCJ-02 转换
                ├── model/             # 账号、假期与签到记录模型
                ├── network/           # AttnClient 接口客户端与 SSO 自动登录
                ├── notify/            # 本机系统通知与前台弹窗事件
                ├── ui/                # Jetpack Compose 界面与底部液态导航引擎
                └── work/              # AlarmManager 精确调度与 WorkManager 执行器
```

---

## 隐私与免责声明

- 本软件为纯本地客户端，所有网络请求仅直连福州大学官方认证与考勤服务，**不经过任何第三方中转服务器，不收集任何个人数据**。
- 账号凭据仅加密保存于本机 `EncryptedSharedPreferences`，并显式设置 `android:allowBackup="false"` 禁止系统云备份。
- 本项目仅用于技术学习交流与**本人真实在校期间**的辅助提醒签到。请严格遵守学校考勤与管理规定，因违规使用产生的一切后果由使用者自行承担。
