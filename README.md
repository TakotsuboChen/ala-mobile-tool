# Ala Mobile Tool

<p align="center">
  <img src="https://img.shields.io/badge/license-Apache%202.0-blue.svg" alt="License">
  <img src="https://img.shields.io/badge/version-1.0.7%20Fix%203-green.svg" alt="Version">
  <img src="https://img.shields.io/badge/Android-8.0%2B%20(arm64--v8a)-brightgreen" alt="Android">
  <img src="https://img.shields.io/badge/target-Ala%20Mobile%20Pro%208.1.0%20Fix%207-red" alt="Target">
</p>

<p align="center">
  <strong>Ala Mobile Pro 的开源体验增强工具</strong><br>
  线性踏板 · 原生 TC/ABS 与制动调校 · 全局 120 FPS 与超采 / TAA · 触觉与视觉反馈 · 自定义涂装与市场 · 围场排行榜
</p>

---

> ⚠️ **免责声明**：本项目仅供 **个人学习、技术研究与逆向工程教学** 使用。它通过修改游戏运行时
> 行为（内存读写、函数钩子、输入注入）增强操控与视觉体验，**可能违反游戏服务条款并导致账号封禁**。
> 本工具默认开启「解锁付费内容」（仅用于技术研究、兼容性测试及正版用户离线环境辅助），未购买正版的用户须在体验后 **24 小时内**前往「配置 → 常规」手动关闭此开关，并通过官方渠道支持正版游戏。请自行承担全部风险，作者不承担任何直接或间接损失的责任。与游戏开发商、发行商无任何关联。

---

## 演示

| 单踏板 | 双踏板 |
|---|---|
| <img src="docs/images/single-pedal.gif" width="340"> | <img src="docs/images/dual-pedal.gif" width="340"> |

**单踏板**：手指上下滑动，上半区油门、下半区刹车。**双踏板**：左右两指分别控制独立踏板（默认模式）。

| 布局编辑 | 设置界面 |
|---|---|
| <img src="docs/images/overlay-edit.gif" width="340"> | <img src="docs/images/settings-ui.gif" width="340"> |

点按游戏内左上角工具按钮切换悬浮控件显隐；长按工具按钮进入全屏编辑模式，可自由拖拽移动、四角缩放，长按空白 2 秒重置。工具按钮位置同样支持直接拖动并自动记忆。

---

## 功能

| 分类 | 能力 |
|---|---|
| **操控与悬浮窗** | 线性踏板悬浮窗（关闭 / 单踏板 / 双踏板，默认双踏板）· 单踏板死区（0–20%，默认 5%）与过渡点（20–80%，默认 50%）· 双踏板 6 种优先级策略（默认按刹车数值 20% 仲裁）与方向反转（默认关闭）· 油门 / 刹车独立响应曲线（线性 / 多点保单调三次样条自定义，默认线性）· 透明度 / 边框粗细 / 圆角可调 |
| **驾驶辅助** | 原生 TC 调校（默认 / 自定义：关闭与低中高最高 5 档削减强度 + 4 档介入时机）· 原生 ABS 调校（默认 / 自定义：关闭与低中高最高 5 档干预强度）· 最大制动压力（50–100%，默认 100%）· 自动 DRS 与主动空力（默认关闭）· 自锁式超车按键（点按切换 OTK，默认关闭）· 解除最大转向角度限制（默认关闭） |
| **实时反馈** | TC/ABS 介入指示灯（上缘弓形，基于物理轮真实介入信号，默认开启）· 抓地力反馈（实验性：关闭 / 振感 / 视觉 / 全部，六通道物理滑移评估，1/4 强度提示最佳抓地力，默认关闭）· 路肩振感（实验性：同步读取游戏原生路肩材质判据，默认关闭） |
| **画质与照相** | 强制全局 120 FPS（覆写目标帧率而不修改游戏存档，默认关闭）· 覆盖渲染分辨率（不修改 / 自定义 50%–200%，不限于游戏原生 80% 上限，101%–200% 使用独立超采样渲染目标，照相模式输出分辨率同步对齐，默认不修改）· 覆盖抗锯齿（实验性：不修改 / 关闭抗锯齿 / 自研零 Pre-Pass 硬件深度重投影时域抗锯齿 `DirectTAA v1`，覆盖车库与赛道，默认不修改）· 去除照相模式 Logo（隐藏右上角 `ALA MOBILE` 水印，支持热切换，默认关闭） |
| **自定义涂装** | **涂装市场**：浏览、搜索与多维筛选（推荐 / 下载量 / 更新时间、现实 / 虚构涂装、1950–2026 赛季年份、地效 / 主动空力时代）、一键下载与两阶段校验增量更新、投稿与编辑上传、审核与临时试用（支持本地零流量复用、CDN 加速、断点续传与进度展示，主动空力车型头盔附带黑色/黄色 T 架颜色提示）、双向反馈中心、流量配额与赞助提额 · **本地装配与热加载**：支持不修改 / 原厂默认 / 市场 / 本地四态装配，按时代配置各车队车身涂装、漆面材质（色漆层实色/金属 + 清漆层亮面/哑光）、车手头盔与赛车服，支持市场下载与本地 PNG / JPG / TGA 混装；现实涂装自动注入车队/车手元数据与官方配色并支持头盔互换；内置涂装密文 SHA-256 完整性巡检与免流量自动修复；游戏内实时切换刷新，配合开屏后台预解码、热路径零外部存储同步读写与常驻 GPU 纹理池实现近零延迟切换 |
| **玩法与便捷** | 比赛长度支持 1 圈（`1 laps`，常开）· 全模式赛道暂停菜单保留「返回主菜单」（计时赛先自动保存有效最快圈再直返主菜单，常开）· 首次安装无存档时自动预置推荐画质与操控设置、默认国家中国并抑制主界面首次登录弹窗（不影响已有存档，常开）· 硬件直出零卡顿开屏与全内存 V10 引擎开场声浪（默认开启）· 主菜单背景音乐替换（*Hans Zimmer - F1*，默认开启）· 隐藏游戏原生油门 / 刹车按键（保留离合，默认开启） |
| **计时赛与围场** | 禁止删除下一圈成绩（冲出赛道限制只作废本圈，默认开启）· 20 条官方赛道有效圈自动识别 · 42 台车型（2023 地效 / 2026 主动空力）与 13 项车辆调教零 Hook 自动采集 · 辅助配置逐维一致性判定与踏板活跃度检验 · 在线排行榜（积分总榜与分赛道榜）、圈速详情弹窗、零辅助金标、车手主页、断网 30 天本地补传、通行证核验与找回、头像裁剪 / 改名 / 屏蔽缺失记录与围场指南 |
| **系统与可靠性** | 解锁付费内容（DLC 与内购，默认开启，支持运行中即时生效）· 清游戏数据自动镜像恢复（自动备份并恢复涂装资源、装配清单、配置与登录态、控件位置及待传圈速队列）· 全局抗黑洞网络层（HTTP/2 心跳保活、连接池轮换与切网自愈）· 多源并发检查更新、跨进程最新版本门控缓存与先测速选优下载安装（断流或持续低速自动切换备用源，支持稳定版 / 预览版通道）· 免 Root 一键导出合并日志（含双端运行日志、内置框架日志、Unity 运行时异常记录、线程 CPU 占用探针与原生信号级崩溃报告） |

> 「围场」与「涂装市场」均由后端服务支撑，默认接入官方服务（`https://paddock.takotsubo.cloud`），
> 也可在设置页切换为自建服务端（见基于 Go + React 的姊妹仓库 [ala-mobile-paddock](https://github.com/TakotsuboChen/ala-mobile-paddock)）。

---

## 安装

### 前提

- **系统与架构**：Android 8.0 及以上，**arm64-v8a**（无需 Root，无需安装任何第三方框架管理器）
- **工具版本**：**Ala Mobile Tool `1.0.7 Fix 3`**（`versionCode 107303`）
- **配套游戏**：**Ala Mobile Pro `8.1.0 Fix 7`**（包名 `com.Takotsubo.AlamobileFormula`，`versionCode 200155`，离线内置全量 DLC 与免缓存直启架构）

> 仅支持配套的 **Ala Mobile Pro**。当游戏版本或修订号不匹配时，Ala Mobile Tool 在游戏内保持**零 Hook**并循环提示更新，游戏仍可正常启动且不会闪退。

### 安装步骤

1. 从官方交流群或 [Releases](https://github.com/TakotsuboChen/ala-mobile-tool/releases) 获取并安装 **Ala Mobile Pro `8.1.0 Fix 7`** 与 **Ala Mobile Tool `1.0.7 Fix 3`** 两个 APK
2. 打开 **Ala Mobile Tool**，按提示完成首次引导并授予存储权限（Android 11+ 为 **「所有文件访问」**，Android 10 及以下为传统 **「存储」** 权限，用于跨进程配置同步、涂装本地装配与日志直读）
3. 登录围场通行证后直接启动 **Ala Mobile Pro** 即可生效（采用免缓存直启架构，安装后可直接进入游戏）

---

## 快速上手

首次启动 **Ala Mobile Tool** 需按顺序通过三道引导，并确认版本适配无误后，各项增强功能才会在游戏内激活：

1. **用户协议** — 阅读并滚动到底部后点击「同意」
2. **存储权限** — 按系统版本跳转授予「所有文件访问」（Android 11+）或「存储」权限（Android 10 及以下）
3. **登录围场** — 注册通行证（用户名 + 密码），复制申请指令发送到任一官方 QQ 交流群由机器人完成建号后登录

> ⚠️ 未登录围场、游戏版本不匹配或存在强制更新时，游戏内**不安装任何 Hook**——这是有意的门控，不是故障。
>
> 💾 清除 **Ala Mobile Pro** 游戏数据后，**Ala Mobile Tool** 会自动从本地私有镜像恢复经工具写入的配置、登录态、控件位置、涂装资源与待传圈速队列（卸载 **Ala Mobile Tool** 本身会一并清除镜像）。

应用底栏（平板宽屏自动切换为侧边导航栏）分为四页：

| 页面 | 内容 |
|---|---|
| **概览** | 一体化适配与框架状态检测卡、设备与版本信息、多源检查更新、QQ 群 / GitHub / 支持开发入口 |
| **配置** | 六张入口卡片：常规 / 叠加层 / 操控 / 响应曲线 / 涂装 / 杂项 |
| **围场** | 通行证核验与找回、车手主页、计时赛排行榜、大奖赛 / 娱乐匹配入口、围场指南、账号设置与退出登录 |
| **设置** | 模块更新通道（稳定版 / 预览版）、导出并分享日志、围场服务器切换（CAMDA 默认 / 自定义）、用户协议 |

---

## 已知问题

- **手动换挡**：`DoGearShifting` Hook 存在起步异常，当前不在配置界面开放
- **大奖赛 / 娱乐匹配**：围场页占位入口，服务端赛程与匹配功能尚在开发中
- **强制全局 120 FPS**：仅解除软件目标帧率上限，实际帧率仍受屏幕刷新率及设备厂商系统调度约束（例如部分 ColorOS 机型需关闭系统应用增强锁帧）
- **渲染超采样与 DirectTAA v1（实验性）**：`DirectTAA v1` 在 120 FPS 场景下功耗约增加 30%，高速运动画面可能出现轻微时域残影；200% 超采样叠加游戏内高特效与 `DirectTAA v1` 时 GPU 负载极高，部分设备帧率会大幅下降，建议按机身性能与散热折中选用
- **弯道顿挫**：通常来自游戏内置刹车辅助，建议在游戏设置中关闭，或配合「防抱死制动系统」与「最大制动压力」细调
- **抓地力 / 路肩振感**：标注为实验性且默认关闭，不同机型线性马达特性差异较大，手感仍在迭代

---

## 自行构建

需要 Android SDK（`compileSdk 37`，`minorApiLevel = 2`，`buildToolsVersion 37.0.0`）、NDK `26.1.10909125` 与 JDK `21`（Gradle `9.9.3` / AGP `9.5.3` / Kotlin `2.5.0`）。

```bash
./gradlew :app:assembleDebug       # 调试构建（增量约 1s）
./gradlew :app:assembleDev         # 开发验证构建（纯 D8 无 R8，包名 .dev 可与正式包共存）
./gradlew :app:assembleStaging     # 混淆规则验证构建（R8 仅 shrink，不优化不混淆）
./gradlew :app:assembleRelease     # 正式发布构建（完整 R8）
./gradlew :app:testDebugUnitTest   # 本地单元测试
./gradlew :app:lint                # 提交前 Lint 检查（assemble 任务不自动跑 lint）
```

> 根目录的 `build/` 为本地逆向分析工作区，根工程 Gradle 构建目录指向 `build-gradle/`；执行 `./gradlew clean` 不会触及 `build/`。

Native 层位于 `native/`，仅编译 `arm64-v8a`，产出两个共享库：`libala-core.so`（基于 ShadowHook 的 IL2CPP 运行时 Hook、渲染分辨率 / `DirectTAA v1` 与常驻 GPU 涂装池）与 `liblivery-png.so`（独立高速 PNG-8 调色板量化编码器）。工具内部通过 `libxposed API 102` 接口由游戏包内置定制 `NPatch 875`（`sigBypassLevel=0` + `--injectdex`）零清单直载 `AlaMobileModule`。

IL2CPP 偏移分析时，从对应版本游戏 APK 提取 `lib/arm64-v8a/libil2cpp.so` 与 `assets/bin/Data/Managed/Metadata/global-metadata.dat`，使用 `Il2CppDumper` 输出至 `il2cpp-dumps/`。方法与字段偏移的**单一事实源**是 [OffsetTable.kt](app/src/main/kotlin/tools/alamobile/mod/offsets/OffsetTable.kt)。

---

## 文档

| 文档 | 内容 |
|---|---|
| [docs/README](docs/README.md) | 文档分流规范、证据等级体系与全量文档索引 |
| [TECHNICAL_ANALYSIS](docs/TECHNICAL_ANALYSIS.md) | 游戏引擎逆向分析（ABS / TC / 转向辅助 / 圈速赛道 / 涂装材质与名录等） |
| [TRACK_IDENTIFICATION](docs/TRACK_IDENTIFICATION.md) | 20 条官方赛道权威对照表 |
| [docs/notes](docs/notes/) | 各子系统工程笔记与踩坑记录（含渲染分辨率与 TAA、涂装 GPU 池、开屏与离线 DLC、默认设置与镜像恢复、抗黑洞网络等） |
| [docs/design](docs/design/) | 设计决策与跨仓契约（含 `PADDOCK_PLAN.md`、`LIVERY_DESIGN.md`、`BUILTIN_NPATCH_DESIGN.md` 等） |

---

## 社区

- [GitHub Issues](https://github.com/TakotsuboChen/ala-mobile-tool/issues) — 反馈问题或提交功能建议
- **官方 QQ 交流群（2 群）**：`595019043` — 玩家交流与资源获取（围场通行证校验支持任一官方交流群）
- 欢迎提交 Pull Request

---

## 许可证

[Apache License 2.0](LICENSE)。游戏名称、素材与商标版权归其各自所有者。
