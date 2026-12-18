# 局域网热点（LocalHotspot）

一款通过 **Shizuku** 提权授权、调用 Android 系统 `WifiManager.startLocalOnlyHotspot()` API 创建**无互联网出口的本地 Wi-Fi 热点**的 Android 应用。

连接该热点的设备只能与本机及其他连接设备在局域网内互通，**没有 NAT / 网络共享 / 广域网出口**，适合文件互传、局域网联机、设备调试等场景。

- 包名：`com.lohs.hotspot`
- 版本：1.2
- 最低系统：Android 8.0（API 26）
- 目标系统：Android 15（API 35）
- APK：交付时位于主目录 `LocalHotspot-v1.2.apk`（使用 Android 调试证书签名，可直接侧载）
- 源码：本目录

---

## 功能

- 一键开启 / 关闭 LocalOnlyHotspot
- **自定义名称与密码（v1.2 新增）**：可自行填写热点名称与密码，留空则由应用生成 `LocalHotspot_xxxx` 与 15 位随机密码；支持显示/隐藏密码，设置会被记住
- **频段选择（v1.1 新增）**：设备支持 5GHz 热点时，界面会出现「频段：自动 / 5GHz」选项；选择 5GHz 后热点将固定在 5GHz 频段（信道由系统自动选择），并在连接信息卡显示实际频段徽章
- 通过 Shizuku UserService 以 **ADB shell（UID 2000）** 身份自动完成：
  - 授予「附近设备」（Android 13+）或「定位」（Android 12 及以下）权限
  - 授予通知权限
  - Wi-Fi 关闭时自动打开 Wi-Fi
  - Android 12 及以下系统在定位开关关闭时按需打开定位开关
- 展示热点名称、密码、安全类型，并生成本地扫码连接二维码（ZXing，无网络请求）
- 前台服务保活，通知栏常驻显示状态与「关闭热点」快捷操作
- 未安装 / 未启动 Shizuku 时，可回退到「普通模式」：由系统弹窗手动授予权限后开启
- 用户从系统设置手动关闭热点时，应用会同步回到未开启状态

---

## 安装与使用

1. 安装 `LocalHotspot-v1.2.apk`（需要允许“安装未知应用”）。
2. 启动 Shizuku：
   - 非 Root 设备：打开 Shizuku App，按引导通过“无线调试”启动 Shizuku（重启手机后需要重新启动）。
   - Root 设备：也可以在 Shizuku App 中直接以 Root 方式启动。
3. 打开「局域网热点」，点击 **开启局域网热点**：
   - 首次使用会在 Shizuku 弹窗中请求授权，请选择允许。
   - 随后应用会自动授权并准备 Wi-Fi，成功后会显示 SSID、密码和二维码。
4. 另一台设备扫描二维码或手动输入 SSID / 密码连接。
   - 该热点**没有互联网访问**，手机可能会提示“已连接，但无法访问互联网”，这是预期行为。
   - 如果客户端手机自动切回移动数据，请关闭客户端的“移动数据”或选择“保持连接”，以确保局域网流量走 Wi-Fi。
5. 点击应用内 **关闭热点**，或通知栏的 **关闭热点**，即可销毁热点。

> 同一时间一个设备只能存在一个 LocalOnlyHotspot。如果系统已经开启了“个人热点 / 网络共享”，需要先关闭它。

---

## 工作原理

```
MainActivity
   │  用户点击“开启”
   ▼
ShizukuGateway ──bindUserService──► ShizukuShellService（UID 2000 / shell，或 root）
   │                                  │ /system/bin/pm grant ...
   │                                  │ /system/bin/svc wifi enable
   │                                  │ /system/bin/settings put secure location_mode 3 (Android 12-)
   ▼
HotspotService（前台服务，specialUse）
   │  startForeground() + 保活
   ▼
HotspotManager
   │  WifiManager.startLocalOnlyHotspot(callback, mainHandler)
   ▼
WifiManager.LocalOnlyHotspotReservation
   │  getSoftApConfiguration() (API 30+) / getWifiConfiguration() (API 26-29)
   ▼
SSID / 密码 / 安全类型 ──► 界面 + 二维码 + 通知
```

几点说明：

- **`startLocalOnlyHotspot` 本身是 Android 8.0 起对第三方应用开放的公开 API**，并不是只有系统应用才能调用；但它有比较严格的运行条件：需要运行时权限（Android 13+ 为 `NEARBY_WIFI_DEVICES`，旧系统为 `ACCESS_FINE_LOCATION` + 定位开关）、需要调用方处于前台（或前台服务进程），Android 10+ 还不能直接由普通应用打开 Wi-Fi。
- 因此本应用让 **Shizuku** 负责“提权准备”：在 shell 进程里执行 `pm grant`、`svc wifi enable` 等普通应用无权执行的命令。真正的热点调用仍由**本应用自己的前台进程**完成，这样可以满足系统的“调用方必须在前台”校验（shell 进程本身不是前台应用，直接由 shell 调 API 反而容易触发 `ERROR_INCOMPATIBLE_MODE`）。
- Shizuku 提权通道有两条，自动依次尝试：
  1. **远程进程通道（优先）**：直接通过已建立的 Shizuku Binder 调用 `newProcess`，以 shell（或 root）身份启动 `/system/bin/sh -c <命令>`，不依赖 Shizuku App 的 UserService 启动流程，速度快。
  2. **UserService 通道（回退）**：如果当前 Shizuku 版本不再提供远程进程接口，则自动回退到官方的 `Shizuku.bindUserService`，在 shell 身份的 UserService 中执行同样的命令。
  
  v1.0.1 修复了部分机型上 UserService 绑定超时（界面提示“连接 Shizuku 服务超时”）导致无法继续的问题：现在远程进程通道会直接接管授权命令，不再卡在 UserService 启动上。
- Shizuku 授予的权限是持久的；即使之后 Shizuku 停止运行，已授予的权限仍然有效。
- Android 8.0 / 8.1 使用 `reservation.getWifiConfiguration()` 取 SSID 与密码；Android 11+ 优先使用 `reservation.getSoftApConfiguration()`。
- 热点没有 NAT、没有 DHCP 的默认网关/互联网路由，因此接入设备无法通过本机访问广域网；它与系统“个人热点 / 网络共享”是两套机制。

### 频段与自定义名称/密码的实现（v1.1–v1.2）

公开 SDK 直到 Android 16（API 36）才提供 `startLocalOnlyHotspotWithConfiguration(SoftApConfiguration, Executor, callback)`，且 36.0 的公开 `SoftApConfiguration.Builder` 只有 `setChannels()`；到 Android 16.1（API 36.1）才公开 `setWifiSsid()` / `setPassphrase()`。本应用按能力探测分三条路径：

| 系统版本 | 路径 |
| --- | --- |
| 隐藏 API 已放开（任意 Android 13+） | 反射构造完整配置（SSID + WPA2 密码 + `BAND_5GHZ`/信道 0 + 关闭自动休眠），调用隐藏重载 `startLocalOnlyHotspot(SoftApConfiguration, Executor, callback)` |
| Android 16.1+，且未放开隐藏 API | 用公开的 `setWifiSsid` / `setPassphrase` / `setChannels` 构造配置，调用公开的 `startLocalOnlyHotspotWithConfiguration`，无需重启 |
| 其他 Android 13–16.0 | 只能先通过 Shizuku 执行 `settings put global hidden_api_policy 1` 并重启应用一次，走第一行路径 |
| Android 12 及以下 | 服务端要求 Settings/SUW 身份才能自定义热点配置，第三方应用无法指定频段；选项置灰 |

**v1.1 的缺陷（v1.1.1 已修复）**：指定频段必须传自定义 `SoftApConfiguration`，而平台的默认配置生成逻辑 `WifiApConfigStore.generateLocalOnlyHotspotConfig()` 只在 `customConfig.getSsid() == null` 时补 SSID，**不会补密码**。v1.1 只调用了 `setChannels()`，于是系统补了一个 `AndroidShare_xxxx` 的 SSID、但没有密码，热点变成开放网络。v1.1.1 起应用自己生成 `LocalHotspot_xxxx` 名称与 15 位随机密码（字符集与系统一致，排除 0/O 等易混淆字符），并显式设置 `SECURITY_TYPE_WPA2_PSK`。

**自定义名称与密码（v1.2）**：名称和密码同样不能走系统默认的 `startLocalOnlyHotspot()`（那条路径的名称与密码完全由系统生成），必须使用上面的自定义配置路径。因此：

- 留空名称与密码时保持 v1.1.1 的行为（自动生成），只选 5GHz 时才需要一次性放开隐藏 API。
- 一旦填写名称或密码，即使频段选「自动」也会走自定义配置路径（频段不指定，交由系统选择），同样需要一次性放开隐藏 API；Android 16.1+ 则无需重启。
- 校验规则：名称最多 32 字节（中文约 10 个字）；密码 8–63 位、仅限可打印 ASCII 字符。留空名称或密码时，空缺项自动生成。
- 自定义配置失败（如 ROM 拒绝）时回退到系统默认配置，并在连接卡片下方提示「未能应用自定义配置」，不会静默失败。

其他说明：

- `hidden_api_policy=1` 是开发者级全局设置，对本机所有应用放开隐藏 API 限制。应用会在重启前弹窗告知，并提供恢复命令：`adb shell settings delete global hidden_api_policy`（同样在下次进程启动后生效）。该设置在 Android 16 上仍然有效（ActivityManagerService 会读取 `Settings.Global.HIDDEN_API_POLICY` 并应用到新启动的应用进程）。
- 自定义配置会显式关闭 `setAutoShutdownEnabled`，避免没有客户端连接时热点被系统自动关闭。
- 若 5GHz 配置被系统拒绝（如驱动/国家码限制），应用会自动回退到系统默认频段重试一次，并在连接信息卡下方给出黄色提示，不会让开启流程直接失败。
- 热点开启后显示的频段徽章来自系统返回的 `SoftApConfiguration.getChannels()`；无法读取时显示“5GHz 已请求”。

---

## 代码结构

```
app/src/main/
├── AndroidManifest.xml
├── aidl/com/lohs/hotspot/shizuku/IShizukuShellService.aidl
├── java/com/lohs/hotspot/
│   ├── MainActivity.java           界面、权限、Shizuku 交互、状态渲染
│   ├── HotspotManager.java         LocalOnlyHotspot 的启动/停止与凭据解析
│   ├── BandSupport.java            5GHz 频段检测、配置构造与隐藏 API 路径
│   ├── HotspotService.java         前台服务、常驻通知
│   ├── QrCodeUtil.java             Wi-Fi 扫码二维码生成
│   ├── shizuku/
│   │   ├── ShizukuGateway.java     Shizuku 授权检查、UserService 绑定、命令执行
│   │   └── ShizukuShellService.java 运行在 shell 进程中的 UserService
│   └── ui/
│       ├── BackdropView.java       深色渐变 + 柔光背景
│       └── PowerOrbView.java       核心开关球（空闲/启动/运行/错误动画）
└── res/                            布局、图标、主题、drawable
```

依赖：

- `dev.rikka.shizuku:api:13.1.5` / `provider:13.1.5`
- `com.google.zxing:core:3.5.3`（仅本地生成二维码）

---

## 构建

环境要求：JDK 17、Android SDK Platform 36、Build-Tools 35.0.0。

```bash
cd LocalHotspot
export JAVA_HOME=/path/to/jdk17
export ANDROID_HOME=/path/to/android-sdk
./gradlew :app:assembleRelease
# 产物：app/build/outputs/apk/release/app-release.apk
```

或直接用 Android Studio 打开 `LocalHotspot/` 目录。

本次交付的 APK 已用 `assembleRelease` 构建，并通过 `apksigner verify`（v2 签名）。`release` 类型沿用了 Android 调试证书签名（`app/build.gradle` 中 `signingConfig signingConfigs.debug`），仅用于侧载测试；正式分发请替换成你自己的发布证书。

---

## 排错

| 现象 | 可能原因与处理 |
| --- | --- |
| 顶部显示“Shizuku 未连接” | 先安装并启动 Shizuku；非 Root 设备每次重启后需要重新通过无线调试启动。 |
| 提示“Shizuku 待授权”但弹窗不出现 | 打开 Shizuku App，在应用权限列表里为本应用打开授权；或使用“普通模式继续”。 |
| `当前模式不兼容`（ERROR_INCOMPATIBLE_MODE） | 先关闭系统“个人热点 / 网络共享”；保持本应用在前台；部分厂商 ROM 会直接禁止第三方应用创建 SoftAP。 |
| `网络共享被禁止`（ERROR_TETHERING_DISALLOWED） | 检查是否处于工作资料、设备管理员、家长控制等限制下。 |
| `没有可用信道`（ERROR_NO_CHANNEL） | 关闭再打开 Wi-Fi 后重试。 |
| `系统未能创建热点`（ERROR_GENERIC） | 确认「附近设备」或「定位」权限已被系统认可；可切换“普通模式”再试；查看 Shizuku 命令输出。 |
| Shizuku 授权后仍提示缺少权限 | 部分系统会限制 `pm grant`；请改用普通模式在系统弹窗里手动授权，或执行 `adb shell pm grant com.lohs.hotspot android.permission.NEARBY_WIFI_DEVICES`。 |
| 小米 / MIUI 上 `pm grant`、`settings put` 失败 | 在开发者选项中打开“USB 调试（安全设置）”（需要登录小米账号），然后重新启动 Shizuku 再试。 |
| 选择 5GHz 后提示“5GHz 一次性配置失败” | Shizuku 未能写入 `hidden_api_policy`；MIUI 需打开“USB 调试（安全设置）”。也可先切回“自动”频段。 |
| 选择 5GHz 后徽章显示 2.4GHz 或黄色提示 | 系统/驱动拒绝了 5GHz 配置（常见于国家码、DFS 信道限制），应用已自动回退默认频段；可尝试换地点或切回自动。 |
| Wi-Fi 无法自动打开 | 检查飞行模式 / 系统策略；也可以手动打开 Wi-Fi 后再试。 |
| 连接后客户端仍能上网 | 客户端很可能自动切到了移动数据。关闭客户端移动数据，或设置为“此网络无互联网时保持连接”，再访问局域网地址。 |
| 应用被系统杀死后热点消失 | 这是 LocalOnlyHotspot 的设计：Reservation 与进程绑定。应用已使用带通知的前台服务保活，请不要在系统设置中强制停止应用。 |

---

## 已知限制

- 开发环境没有 Android 真机或可运行的模拟器，**代码已完成编译与 Android Lint 静态检查，但未在真实设备上做运行时联调**。首次在手机上安装时，如果遇到厂商 ROM 限制，请参考上面的排错表；不同 ROM 对 LocalOnlyHotspot 的开放程度不同。
- 热点 SSID 与密码由系统随机生成（无法通过公开 SDK 自定义），每次开启可能不同。
- 5GHz 频段选择需要设备硬件支持 5GHz SoftAP，且系统为 Android 13 及以上；Android 13–15 首次启用需通过 Shizuku 修改 `hidden_api_policy` 并重启应用一次。
- 仅支持手机自身作为热点，不支持并发多个 LocalOnlyHotspot。
- 不支持在已开启系统个人热点时同时使用。
- 普通模式在 Android 13+ 需要用户手动允许「附近设备」权限；Android 10+ 普通模式无法自动打开 Wi-Fi，只能跳转系统设置。

---

## 隐私

- 应用未申请 `INTERNET` 权限，也没有任何网络请求、统计或上报。
- 二维码在本地由 ZXing 生成；热点密码会显示在界面和二维码中，请勿随意分享截图。