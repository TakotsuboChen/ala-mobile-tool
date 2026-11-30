# Ala Mobile Tool

<p align="center">
  <img src="https://img.shields.io/badge/license-Apache%202.0-blue.svg" alt="License">
  <img src="https://img.shields.io/badge/LSPosed%20API-102-green" alt="LSPosed API">
  <img src="https://img.shields.io/badge/version-1.0.5-green" alt="Version">
  <img src="https://img.shields.io/badge/target-Ala%20Mobile-red" alt="Target">
</p>

<p align="center">
  <strong>Ala Mobile Pro 的体验增强 LSPosed / NPatch 模块</strong><br>
  线性踏板 · 原生 TC/ABS 与制动调校 · 全局 120 FPS · 触觉与视觉反馈 · 围场计时赛排行榜 · 付费解锁
</p>

---

> ⚠️ **免责声明**：本项目仅供 **个人学习、技术研究与逆向工程教学** 使用。它通过修改游戏运行时
> 行为（内存读写、函数钩子、输入注入）增强操控体验，**可能违反游戏服务条款并导致账号封禁**。
> 请自行承担全部风险，作者不承担任何直接或间接损失的责任。与游戏开发商、发行商无任何关联。

---

## 演示

| 单踏板 | 双踏板 |
|---|---|
| <img src="docs/images/single-pedal.gif" width="340"> | <img src="docs/images/dual-pedal.gif" width="340"> |

**单踏板**：手指上下滑动，上半区油门、下半区刹车。**双踏板**：左右两指分别控制独立踏板（默认模式）。

| 布局编辑 | 模块设置界面 |
|---|---|
| <img src="docs/images/overlay-edit.gif" width="340"> | <img src="docs/images/settings-ui.gif" width="340"> |

点按工具按钮切换模块悬浮窗显隐，快速连击 3 次隐藏游戏内自带 UI/HUD 与工具图标（单局赛道内有效，模块踏板与指示灯保留原状态），隐藏时支持空白处双指 3D 变焦、五区边缘/中线滑动自由调节视角与相机位置（左边缘俯仰、下边缘偏航、右边缘前后、上边缘左右、竖直中线上下，无范围限制）、连点空白处 5 下切换 3 轴位移速度（×10 / ×1，再连点 5 下恢复）、连点空白处 3 下恢复 HUD（保留已调相机与位移倍速）及长按空白处 3 秒恢复默认相机；长按工具按钮进入编辑模式：拖拽移动、四角缩放、长按空白 2 秒重置。工具按钮位置同样支持拖拽并持久化保存。

---

## 功能

| 分类 | 能力 |
|---|---|
| **操控** | 线性踏板悬浮窗（关闭 / 单踏板 / 双踏板，默认双踏板）· 单踏板死区与过渡点、双踏板 6 种优先级策略与方向反转 · 油门 / 刹车独立响应曲线（线性 / 多点保单调三次样条自定义）· 透明度 / 边框 / 圆角可调 |
| **驾驶辅助** | 原生 TC 调校（游戏默认 / 5 档削减强度 + 4 档介入时机，默认开启）· 原生 ABS 调校（游戏默认 / 5 档干预强度，默认开启）· 最大制动压力 50–100% · 自动 DRS 与主动空力 · 自锁式超车按键（点按切换 OTK）· 解除最大转向角度限制 |
| **实时反馈** | TC/ABS 介入指示灯（上缘弓形，25Hz 同频闪烁，默认开启）· 抓地力反馈（六通道振感 / 下缘光斑 / 全部 / 关闭，1/4 强度提示最佳抓地力，默认关闭）· 路肩振感（颗粒率随车速线性变化，默认关闭；启用前确认与抓地力振感覆盖冲突） |
| **显示与稳定** | 快速三击工具图标隐藏游戏 HUD 与工具图标（单局有效，隐藏状态下支持空白处双指 3D 相机变焦、五区边缘/中线无限制视角机位微调与连点 5 下切换 10× 位移滑动速度，连点空白处 3 下恢复 HUD 并保留视角/缩放/倍速，长按空白处 3 秒恢复默认相机，退赛或重开全部自动恢复；隐藏左上方按钮、上方长条、右上方排行 / 成绩、小地图、靠近其他赛车位置指示与 DRS / OTK / 功能按键，保留模块踏板、关键告警与转向）· 强制全局 120 FPS（改写目标帧率而不修改游戏存档，默认关闭；开启时提示部分机型锁帧排查）· DLC 更新防卡加载（元数据 10s 超时 + 3s 同步兜底，默认开启）· DLC 赛道防重开闪退（动态采集 DLC 场景并恒走 Addressables 路线） |
| **计时赛** | 禁止删除下一圈成绩（冲出限制只废本圈，默认开启）· 有效圈自动识别（20 条官方 GP 赛道）· 42 台车型识别（2023 地效与 2026 主动空力）与 13 项车辆调教自动采集 · 辅助配置逐维一致性判定与踏板活跃度检验 |
| **围场** | 在线排行榜（积分总榜默认全部、赛道榜默认 8.1.0，返回列表保留页签与滚动位置）· 圈速详情弹窗 · 零辅助金标（线性踏板 + 关闭 TC + 关闭 ABS）· 通行证注册登录与找回（忘记用户名 / 重置密码）· 有效圈自动上传（断网本地暂存 30 天自动补传）· 车手主页 · 账号设置（256px 头像裁剪、改名、屏蔽缺失记录）· 围场指南 |
| **其他** | 解锁付费内容（DLC 与内购，默认关闭）· 隐藏原生油门 / 刹车按键（保留离合，默认开启）· 主菜单音乐替换（默认开启）· 开场 V10 引擎声浪（默认开启）· 多源并发检查更新（稳定版 / 预览版通道）· 免 Root 一键导出合并日志（含双端崩溃自捕与 NPatch 框架日志） |

> 「围场」是本模块的在线计时赛平台。默认接入官方服务端，也可在设置页切换为自建服务端
> （见基于 Go + React 的姊妹仓库 [ala-mobile-paddock](https://github.com/TakotsuboChen/ala-mobile-paddock)）。

---

## 安装

### 前提

- **系统与架构**：Android 8.0 及以上，**arm64-v8a**
- **模块版本**：`1.0.5`（`versionCode 105300`）
- **目标游戏**：**Ala Mobile Pro 8.1.0**（共存版 `com.Takotsubo.AlamobileFormula`，`versionCode 200151`）
- **注入框架**：**LSPosed**（Root）或 **NPatch 857**（非 Root）

> 仅支持 **Ala Mobile Pro** 共存版（包名 `com.Takotsubo.AlamobileFormula`）。当游戏版本、共存修订号或 NPatch
> 版本不匹配时，模块保持**零 Hook**并循环提示更新，游戏可正常启动且不会闪退。

### Root（LSPosed）

1. 从 [Releases](https://github.com/TakotsuboChen/ala-mobile-tool/releases) 下载 `Ala Mobile Tool` APK 并安装
2. 在 LSPosed 管理器中启用 **Ala Mobile Tool**
3. 作用域勾选 **Ala Mobile Pro**（`com.Takotsubo.AlamobileFormula`）
4. 打开模块 App，授予 **「所有文件访问」** 权限（必填，缺了模块无法正常工作）
5. 完成首次引导并登录围场后，启动游戏点击左上角工具按钮展开 Overlay

### 非 Root（NPatch）

1. 安装 [NPatch](https://github.com/nkbe/npatch)（`versionCode 857`）、**Ala Mobile Pro** 共存版游戏与模块 APK
2. 在 NPatch 管理器中为 **Ala Mobile Pro** 勾选 **Ala Mobile Tool** 作用域
3. 同样需在模块 App 内授予「所有文件访问」权限
4. 完成首次引导并登录围场后启动游戏

---

## 快速上手

首次启动按顺序通过 App 内三道门，并确保运行环境与版本校验通过后，模块才会在游戏内生效：

1. **用户协议** — 阅读并滚动到底部后点击「同意」
2. **所有文件访问权限** — 跳转系统设置授予（跨进程配置信箱与日志直读必需）
3. **登录围场** — 注册通行证（用户名 + 密码），按弹窗指令到 QQ 群发送校验消息完成建号

> ⚠️ 未登录围场、游戏/NPatch 版本不匹配或存在强制更新时，模块在游戏内**不安装任何 Hook**——这是有意的门控，不是故障。

打开模块 App，底栏分为四页：

| 页面 | 内容 |
|---|---|
| **概览** | 激活状态卡片、游戏与 NPatch 版本双胶囊、设备信息、多源检查更新、QQ 群 / GitHub / 支持开发入口 |
| **配置** | 四张入口卡片：原生特性控制 / Overlay 控件 / 响应曲线 / 杂项 |
| **围场** | 通行证核验与找回、车手主页、计时赛排行榜、大奖赛 / 娱乐匹配入口、围场指南、账号设置与退出登录 |
| **设置** | 模块更新通道（稳定版 / 预览版）、导出并分享日志、围场服务器切换、清除激活标记、用户协议 |

---

## 已知问题

- **手动换挡**：`DoGearShifting` Hook 存在起步异常，当前处于禁用状态
- **大奖赛 / 娱乐匹配**：围场页占位入口，服务端赛程与匹配功能尚在开发中
- **强制全局 120 FPS**：仅解除软件目标帧率上限，实际帧率仍受屏幕刷新率及设备厂商系统调度约束（例如 ColorOS 的应用增强服务可能仍锁 60 帧）
- **弯道顿挫**：通常来自游戏内置刹车辅助，请在游戏设置中关闭；也可用模块的「防抱死制动系统」干预强度与「最大制动压力」调节
- **抓地力 / 路肩振感**：标注为实验性且默认关闭，不同机型马达硬件差异较大，手感仍在迭代

---

## 自行构建

需要 Android SDK（`compileSdk 37`）、NDK `26.1.10909125` 与 JDK 17+（CI 使用 JDK 21；Gradle `9.6.1` / AGP `9.3.1`）。

```bash
./gradlew :app:assembleDebug     # 调试构建（增量约 1s）
./gradlew :app:assembleDev       # 开发验证构建（纯 D8 无 R8，包名 .dev 可与正式包共存）
./gradlew :app:assembleStaging   # 混淆规则验证构建（R8 仅 shrink，不优化不混淆）
./gradlew :app:assembleRelease   # 正式发布构建（完整 R8）
./gradlew :app:lint              # 提交前 Lint 检查（assemble 任务不自动跑 lint）
```

> 根目录的 `build/` 为本地逆向分析工作区，Gradle 构建产物统一输出到 `build-gradle/`；执行 `./gradlew clean` 不会触及 `build/`。

Native 层位于 `native/`，仅编译 `arm64-v8a`（基于 ShadowHook）。IL2CPP 偏移分析时，从项目内 `安装包/` 或 `build/` 中的对应版本 APK 提取 `lib/arm64-v8a/libil2cpp.so` 与 `assets/bin/Data/Managed/Metadata/global-metadata.dat`，运行 `Il2CppDumper` 输出至 `il2cpp-dumps/v8.1.0/`（注：`tools/run-il2cpp-dumper.sh` 预设路径指向旧版 `v8.0.0`，`8.1.0` 需手动指定输入与输出目录）。方法与字段偏移的**单一事实源**是 [OffsetTable.kt](app/src/main/kotlin/tools/alamobile/mod/offsets/OffsetTable.kt)。

---

## 文档

| 文档 | 内容 |
|---|---|
| [docs/README](docs/README.md) | 文档分流规范、证据等级体系与全量文档索引 |
| [TECHNICAL_ANALYSIS](docs/TECHNICAL_ANALYSIS.md) | 游戏引擎逆向分析（ABS / TC / 转向辅助 / 圈速赛道 / 8.1.0 DLC 竞态） |
| [TRACK_IDENTIFICATION](docs/TRACK_IDENTIFICATION.md) | 20 条官方赛道权威对照表 |
| [docs/notes](docs/notes/) | 各子系统工程笔记与踩坑记录 |
| [docs/design](docs/design/) | 设计决策与跨仓契约（含 `PADDOCK_PLAN.md`、`AVATAR_OSS.md` 等） |

---

## 社区

- [GitHub Issues](https://github.com/TakotsuboChen/ala-mobile-tool/issues) — 反馈问题或提交功能建议
- [QQ 群 757940708](https://qun.qq.com/universal-share/share?ac=1&authKey=V0nuKHg0u%2BZKVi/jgDReAiZSCQdbMb0yMwaOSV49gejQWRtdz%2BG4G6eQQgWyFOJB&busi_data=eyJncm91cENvZGUiOiI3NTc5NDA3MDgiLCJ0b2tlbiI6IjVzRjZTTWpLckJIRExvRTk3K0QzVzJGK2N4QURRM2RwRjJWNkw0L29wcG9oaHIyNXo5T1hLZ2FJVkZXZkhlMVAiLCJ1aW4iOiIxMjU5OTc2NTIwIn0=&data=x1JvsLJUAovAdpfNmLQpuTN_-yGbUrMfCJ1VSQqD-QbIzj9-ZLiRKNEHNbJXpokkPhx5cc-RG47HyWYUrPBtTA&svctype=4&tempid=h5_group_info) — 玩家交流与通行证校验
- 欢迎提交 Pull Request

---

## 许可证

[Apache License 2.0](LICENSE)。游戏名称、素材与商标版权归其各自所有者。
