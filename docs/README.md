# docs 文档规范与索引

> 状态：**活跃** · 最后编纂：2027-01-03
> 一句话结论：所有研究结论必须落盘，按「研究 → 发现 → 固化」三段式写，**永不删除已否决的方案**。

---

## 0. 为什么有这份规范

这个项目的知识几乎全部来自逆向工程与实机验证，成本极高：

- 一个字段偏移要反汇编几十条指令才能确认
- 一个 hook 点选错要装机跑圈才能暴露
- 一条「这条路不通」的结论背后往往是数小时的试错

**这些结论一旦丢掉，下次会话就要从头再挖一遍。** 本项目已经发生过多次：
同一个坑被反复踩（`carModifier.cM` 探针、日志截断掩盖证据、NPatch 缓存问题三次复发）。

所以本规范的核心不是「文档要好看」，而是：

1. **写下来** —— 研究做完当场写，不留到下次会话
2. **写对地方** —— 原理归原理、实现归实现，不要混在一篇里
3. **写清楚可信度** —— `[V]` 验证过 / `[?]` 待验证 / `[X]` 已证伪
4. **永不删除** —— 已否决的方案是资产，删掉就会有人再试一次

---

## 1. 文档骨架（强制）

**每篇文档从头就按这个结构写**，不要先随便写再改：

```markdown
# <主题>

> 状态：活跃 / 冻结 / 已归档 · 最后编纂：YYYY-MM-DD
> 一句话结论：<给赶时间的人看的一句话>

## 1. 结论（发现）
可直接采信的事实。每条带证据等级 [V] / [?] / [X]。

## 2. 依据（研究）
怎么查出来的：反汇编地址、实机日志片段、源码对照、资源解析。
**保留原始证据**（指令、日志行、字节），不要只写"经分析确认"。

## 3. 实现（固化）
模块里对应哪段代码、哪个偏移常量、哪个配置开关、哪个日志特征串。
让下一个人能直接定位到代码。

## 4. 已否决的方案
试过但失败的方案 + 失败原因 + 失败时的现象指纹。
**永不删除**——这是最容易重复踩的坑。

## 5. 待验证
[?] 项清单，每条写清「依赖什么才能验证」。
```

### 可选节（按需增删）

- `## 6. 升级检查清单` —— 游戏版本升级时必须重新核对的事项
- `## 附录` —— 大表格、完整数据转储

---

## 2. 分流规则：新发现该写哪

| 内容类型 | 去处 | 判据 |
|---|---|---|
| **引擎机制、逆向结论** | `TECHNICAL_ANALYSIS.md` | 讲的是"游戏怎么运作"，与模块无关也成立 |
| **模块实现、踩坑记录** | `notes/<主题>.md` | 讲的是"模块怎么做"，换实现就失效 |
| **设计决策、跨仓契约** | `design/<主题>.md` | 讲的是"为什么这么定"，约束后续改动 |
| **已失效、仅存历史** | `archive/` | 内容已被取代，但删除会丢教训 |

### 边界判定口诀

> 问自己：**"如果模块重写一遍，这条还成立吗？"**
> - 成立 → 原理类，进 `TECHNICAL_ANALYSIS.md`
> - 不成立 → 工程类，进 `notes/`

### 跨仓契约

`design/PADDOCK_PLAN.md` 是模块与 `ala-mobile-paddock` 服务端的**唯一契约源**。
任何 API 形状、积分公式、字段语义变更，必须在同一会话内同时改两侧代码与本文件。

---

## 3. 编纂规则（勤于编纂）

### 3.1 什么时候写

- **当天**：任何经过验证的发现，当天写进对应文档
- **不许攒**：不要想着"等这波做完一起写"——会话结束就忘了
- **失败也写**：试过不通的方案立刻进 §4，不要等确认"真的不通"

### 3.2 ⚠️ 历史遗留问题：`/handoff` 不是知识沉淀

**这是本规范要解决的核心问题，先看清成因。**

`/handoff` 的设计目标是「**给下一个会话看的状态快照**」，不是「知识沉淀」。所以它记的是：

- "这次做到哪了" → 状态，下一次会话就过期
- 而不是 "我们学到了什么" → 知识，应该长期有效

结果是：**187 份 handoff 归档、约 2400 条 `[V]` 结论，全部埋在 `.handoffs/` 里，没有索引、没人会翻，等于丢了。**

抽样实证（这些结论都有价值、都没进 `docs/`）：

| handoff | 只存在于归档的研究结论 |
|---|---|
| `20260906170000` | `{{at_me}}` @车手五轮实测矩阵定案、金标播报紧凑版分层、迪拜赛道正名三处联动 |
| `20261003222408` | 金标播报迁移幂等验证、真库测试 9 passed、部署链四轮流程 |

**CLAUDE.md / memory 只兜住了"高频引用"的结论**（反复踩的坑），
**一次性的、低频但仍有价值的发现没有任何落点**——这是结构性缺口，不是疏忽。

### 3.3 回收已丢失的研究成果

`.handoffs/` 里的内容按以下判据分流：

| handoff 内容 | 处理 |
|---|---|
| 具体研究结论（字段含义、hook 选型、实测矩阵、踩坑） | **回收**进对应 `docs/` 文档 |
| 纯状态（"工作区 clean"、"已推送"、构建耗时） | 丢弃，无长期价值 |
| 已被后续推翻的结论 | 回收进对应文档 §4「已否决的方案」，标 `[X]` |
| 项目约定 / 红线 | 进 `CLAUDE.md` 或 memory |

**回收不是抄一遍**：要按五节骨架重新组织，同一主题的多条结论合并成一条，
补上现在的状态（是否仍然有效）。

**回收进度**记录在本文件 §7。

### 3.4 什么时候编纂旧内容

每次修改一篇文档时，顺手做一次编纂：

1. **过时结论** → 标 `[X]` 并说明被什么取代，移到 §4
2. **已实现的设计** → 从"待验证"移到"结论"
3. **重复内容** → 合并，保留更完整的那份
4. **过程叙述** → 压缩成结论 + 证据，删掉"我先试了…然后发现…"的流水账
5. **文档头** → 更新「最后编纂」日期

### 3.5 状态标记

| 状态 | 含义 | 行为 |
|---|---|---|
| **活跃** | 当前有效，持续维护 | 正常读写 |
| **冻结** | 结论稳定，不再补充 | 只在发现错误时改 |
| **已归档** | 已被取代 | 只读，不再修改 |

---

## 4. 证据等级

| 标记 | 含义 | 例子 |
|---|---|---|
| `[V]` | 已验证 | 实机日志确认 / 反汇编实证 / 命令输出 |
| `[?]` | 待验证 | 推断、记忆、未经复核 |
| `[X]` | 已证伪 | 试过不通，附原因 |

**继承来的结论默认 `[?]`**，除非本会话重新验证过。不要把别人的推断洗成事实。

---

## 5. 文档索引

### 原理类

| 文档 | 状态 | 内容 |
|---|---|---|
| [`TECHNICAL_ANALYSIS.md`](TECHNICAL_ANALYSIS.md) | 活跃 | **引擎机制逆向分析主文档**。篇章编号按成篇顺序追加，不预设。已完成：§1 方法论、§2 ABS、§3 TC/ESC、§4 圈速与赛道（含 §4.5 载油量不影响圈速）、§5 8.1.0 DLC 赛道加载与重开竞态（含 Beta 2 修复）、§6 8.1.0 涂装与头盔材质、运行期重载、车队车手名录/配色及全游戏双 TMP 姓名强调样式机制 |
| [`TRACK_IDENTIFICATION.md`](TRACK_IDENTIFICATION.md) | 活跃 | **20 条**官方赛道权威表（8.1.0：Built-in 0–15 + Addressables DLC 16–19），`TECHNICAL_ANALYSIS` §4 的数据源 |

### 工程笔记（`notes/`）

| 文档 | 状态 | 内容 |
|---|---|---|
| [`notes/LAP_HOOK_NOTES.md`](notes/LAP_HOOK_NOTES.md) | 活跃 | 计时赛圈速监听：hook 层次、HandleSectorsTimes 语义、会话门禁、20 赛道识别、8.1.1 `bestLapTimeInfo` `0x248` 与原生线性踏板/TC/ABS 逐帧采样上报 |
| [`notes/DLC_GUARD_NOTES.md`](notes/DLC_GUARD_NOTES.md) | 已归档 | **DLC 护栏机制（已退役）**：8.0.6–8.1.0 Fix 3 启动卡加载与重开竞态的逆向档案；8.1.0 Fix 4 已离线全量内置 DLC，模块 `dlc_guard_hook` 已于 `1.0.6 Beta 4` 彻底删除 |
| [`notes/INTRO_FAST_BOOT_AND_OFFLINE_DLC.md`](notes/INTRO_FAST_BOOT_AND_OFFLINE_DLC.md) | 活跃 | **8.1.0 Fix 4/5 离线全量 DLC 与极速零卡顿开屏转场**：自动化 DLC 烘焙与 7 处 `libil2cpp.so` 原地修补、`boot.config` `-2.23s` 冷启根因、纯白遮罩、硬件 `SurfaceView` Z 序/单层淡黑/`150ms` 缓冲刷新、全内存 V10 与 Flyme Cirrus `51ms` 哑音实证、`ForceUpdateGate` 本地秒放行+后台异步+`isIl2CppLoaded` 轮询与 `fps_unlock` 早期禁调 Unity ICall 闪退实证（11 条已否决死路） |
| [`notes/LIVERY_FAST_LOAD.md`](notes/LIVERY_FAST_LOAD.md) | 活跃 | **自定义涂装零延迟加载与热路径零卡顿架构（v3.4）**：原版 5 处主线程瓶颈反汇编、128 槽常驻 GPU `Texture2D` 池（≥9 GiB 双年代常驻 / 低内存 Grand Festival `nice(0)` 并行预解）、非池不可读纹理 `Apply` 防护、`IRDS.UI.sharedMaterialsManager` 命名空间与 GPU 池精准按需解绑（根治赛道变黑并打通赛道热换装）、开屏 3 低优核预解码 + 帧节流上传与 `aliv_secure_zero` `memset` 屏障优化，以及 **v3.4 消除 `GetResolvedTeam`/`PlayerPrefs` 热路径同步 FUSE `stat()`/`open()`（独立代次可读性缓存，根治中端机第 2 圈过弯单帧冻结 160–344ms）** |
| [`notes/MODULE_ABS_NOTES.md`](notes/MODULE_ABS_NOTES.md) | 活跃 | ABS/TC 模块实现：控制机制、8.1.1 `usesABS` 移除改 hook `carModifier.get_PlayerUsesABS` 与 `IRDSWheel +0x8` 偏移变化、可调参数、升级验证清单 |
| [`notes/NPATCH_CACHE_CRASH_NOTES.md`](notes/NPATCH_CACHE_CRASH_NOTES.md) | 活跃 | NPatch Bug A–E、§16 `:npatch_splash` 双解压、§17 Bug F 零清单直载、§18 Bug G（`Fix 6`：`NPatch-LogFlusher` `__openat` 竞态 `SIGILL` → `FLUSHER_ALLOWED` 门闩）与 **§19 Bug H（`Fix 7`：Android 9/10 `__NR_statx` `SIGSYS` 修复 `#179` + 切至 Lv0 `--injectdex` 零 `origin.apk` 直启，缓存 `780 MB → 863 KB`）** |
| [`notes/CROSS_PROCESS_CHANNELS.md`](notes/CROSS_PROCESS_CHANNELS.md) | 活跃 | 模块进程 → 游戏进程的全部跨进程通道审计与裁决 |
| [`notes/CAR_IDENTIFICATION.md`](notes/CAR_IDENTIFICATION.md) | 活跃 | **玩家车身份识别**：carId 运行时读取路径、42 台车映射表、真实型号名不存在的证据 |
| [`notes/CAR_SETUP.md`](notes/CAR_SETUP.md) | 活跃 | **车辆调教读取**：`GlobalVariables.currentCarSetup` 静态字段路径、14 字段偏移与量纲、刹车平衡单字段语义 |
| [`notes/TELEGRAM_BOT.md`](notes/TELEGRAM_BOT.md) | 活跃 | **服务端 Telegram Bot 接入**：规则引擎单一共享（`bot_core`）、平台差异三处收敛、entities 渲染、代理与隐私模式约束 |
| [`notes/FPS_UNLOCK.md`](notes/FPS_UNLOCK.md) | 活跃 | **强制全局 120 FPS**：引擎三档硬编码（30/60/120）、移动端 UI 只给 30/60、ICall thunk 的 proxy 写法、切存档污染风险与「改入参不写字段」的取舍 |
| [`notes/PADDOCK_UI_NOTES.md`](notes/PADDOCK_UI_NOTES.md) | 活跃 | **围场 UI 实现笔记**：导航栈重复 push 致 `pop()` 失效、`optString` 把 JSON null 变 `"null"` 的假网络错误、头像页成功即退出 |
| [`notes/RESILIENT_HTTP_NOTES.md`](notes/RESILIENT_HTTP_NOTES.md) | 活跃 | **全局抗 TCP 半开黑洞网络层（`ResilientHttp`）**：`MEIZU_20` `ss -tinp` HTTP/2 黑洞实证、40s 短保活 + 15s PING + 原子轮换 `ConnectionPool` + 幂等单次透明重试 + `NetworkCallback`/前台恢复清池，全模块统一替换裸 OkHttp 与 `HttpURLConnection` |
| [`notes/BUILD_PERFORMANCE.md`](notes/BUILD_PERFORMANCE.md) | 活跃 | **构建性能优化**：`buildConfigField` 时间戳摧毁增量链（52s→1s）、R8 的 50~73s 是单线程全程序分析物理下限、dev/staging 变体分层、`build/` 误删 31GB 的风险与修复 |
| [`notes/MIUIX_095_UPGRADE.md`](notes/MIUIX_095_UPGRADE.md) | 活跃 | **MIUIX 0.9.5-rc06 / miuix-nav 升级笔记**：工具链全量对齐（Gradle 9.9.3/AGP 9.5.3/Kotlin 2.5.0/compileSdk 37.2/JVM 21）、`GlassTopAppBar` + 标准 `GlassNavigationBar` 定案、`Route` `@Serializable` 崩溃、顶栏穿透修复与已否决的 iOS 液态玻璃方案 |
| [`notes/PAUSE_MENU_AND_MUSIC_FIX.md`](notes/PAUSE_MENU_AND_MUSIC_FIX.md) | 活跃 | **赛道内全模式暂停返回主菜单与主菜单音乐静音类型混淆修复**：`UI/PauseCanvas` 与 `GlobalVariables.raceMode` 0–4 实证、三钩恢复计时赛 `ToMainMenu` 并保存圈速直返 `Garage_Baked`、以及根治 `music_hook.c` 误调 `TweenVolume.set_volume` 致返回主菜单 `SIGSEGV` |
| [`notes/RACE_LENGTH_ONE_LAP.md`](notes/RACE_LENGTH_ONE_LAP.md) | 活跃 | **游戏内比赛长度新增「1 laps」选项（`race_length_hook`）**：31 处 `GetRaceLengthSetting` 调用方审计、UI 索引 `0` ↔ 存储哨兵 `8` ↔ 全局投影 `0` 映射、`StandingsLogic.Awake` `lapsCount[0]=1` 与 `prerunHandler` 标签/变动检测协同 |
| [`notes/SETTINGS_DEFAULTS_AND_GAME_MIRROR.md`](notes/SETTINGS_DEFAULTS_AND_GAME_MIRROR.md) | 活跃 | **新安装默认设置覆写、无陀螺仪设备隐藏 UI 与重力感应自愈、默认国家中国、去首次 Sign in 弹窗（`settings_defaults_hook`）与游戏外部数据镜像恢复（`GameMirror`）**：`initializeSettingValuesForOpenGl/Vulkan` 原后覆写 `GlobalVariables.sV` 22 字段（含 `_graphicsShadow=0`）+ `!PlayerPrefs.HasKey("SelFlag")` 写 `"cn"` + `ProcessAuthentication` 去首次 Sign in；Android `SensorManager(TYPE_GYROSCOPE+TYPE_GRAVITY)` 与 `SystemInfo.supportsGyroscope` 双检，无陀螺仪设备经 `SaveLoadManager.loadPlayerSettings` 冷启动自愈 `_androidUsesGiro=0`（不碰非 Tilt 模式）并在 `controlAdjustHandler.Start/AndroidUsesGyro` 彻底隐藏勾选框；清数据镜像恢复 `GameMirror` |
| [`notes/RENDER_RESOLUTION_AND_AA_RESEARCH.md`](notes/RENDER_RESOLUTION_AND_AA_RESEARCH.md) | 活跃 | **渲染分辨率覆盖、照相模式超清对齐与去 Logo（`res_hook`）及抗锯齿覆盖（`DirectTAA v1r2`）逆向实测**：Unity 2022.3.62f3 Vulkan 管线真相、50%–200% 覆盖与叠加相机统一绑入 `superResRT`（含 `standaloneTAA` 下 `overlay_via_sceneRT` 条件回写取代已否决的 `e63835f` 解绑方案）、照相模式快门开/关 >100% 直取 `taaRT`/`superResRT` 与去 Logo、以及 `DirectTAA v1r2`（Adreno 650 兼容门禁）、Adreno 740 功耗边界与 14 条已否决死路 |
| [`notes/UNITY_LOG_HOOK.md`](notes/UNITY_LOG_HOOK.md) | 活跃 | **Unity C# 异常/错误只读捕手（`unity_log_hook`）**：Unity 2022.3 `libunity.so` 走 `Application.HasLogCallback`/`CallLogCallback` 派发机制实证、无委托判空安全反汇编依据、非阻塞 5s 去重 + 60 条上限异步落盘 `ala_tool_native.log` 实现与已否决的 `DebugLogHandler` 方案 |
| [`notes/UPDATE_AND_DOWNLOAD.md`](notes/UPDATE_AND_DOWNLOAD.md) | 活跃 | **更新检查、跨进程强更缓存与多源测速下载（`1.0.7 Fix 3`）**：`Fix 1` 漏检 `Fix 2` 根因、`CrossPkgMailbox/update_latest.json` 跨进程 0ms 秒判缓存、API/APK 镜像分池实测与假 404 防护、以及并发 256KB `Range` 真字节测速 + `PK\x03\x04` 验真 + 低速自动切源下载器 |
| [`notes/TRACK_LIMITS_OVERLAY.md`](notes/TRACK_LIMITS_OVERLAY.md) | 活跃 | **显示实际赛道边界（`track_limits_hook`）**：全 `libil2cpp.so` 唯一删成绩碰撞链路（`trackColliderIds` 4 轮 OR 合并）、PhysX 4.1 `Gu::TriangleMesh` CPU 直读绕过 `m_IsReadable=False`、主赛道连通分量过滤 + 路肩漏面毛刺清理 + 开放端点自动桥接、以及伊莫拉三重原版地图坑与红牛环漏面实证 |

### 设计契约（`design/`）

| 文档 | 状态 | 内容 |
|---|---|---|
| [`design/PADDOCK_PLAN.md`](design/PADDOCK_PLAN.md) | 活跃 | 围场私服契约源：API 形状、v42 有辅助+零辅助双轨积分公式（上限 150）、独立零辅助/车型筛选赛道榜、四事件破纪录播报、赛道显示名与圈速详情取数路径 |
| [`design/ABS_LEVEL_DESIGN.md`](design/ABS_LEVEL_DESIGN.md) | 活跃 | ABS 档位调节设计（v2） |
| [`design/TC_LEVEL_DESIGN.md`](design/TC_LEVEL_DESIGN.md) | 活跃 | TC 档位调节设计 |
| [`design/AVATAR_OSS.md`](design/AVATAR_OSS.md) | 活跃 | **头像对象存储直连**：OSS V4 与 AWS SigV4 的三处差异、版本号进路径不进 query、迁移三条红线、缓存/解码阈值耦合 |
| [`design/BUILTIN_NPATCH_DESIGN.md`](design/BUILTIN_NPATCH_DESIGN.md) | 活跃 | **内置免管理器 NPatch 设计方案**（单轨 `8.1.0 Fix 7`）：零清单直载 `AlaMobileModule`、`InstanceMode` 实例隔离、**Lv0 (`-l 0 --injectdex`) 零 `origin.apk` 缓存直启 + 移除 `:npatch_splash` 中转**、离线全量 DLC + 极速纯白冷启、`Takotsubo.jks` 原签名覆盖 |
| [`design/LIVERY_DESIGN.md`](design/LIVERY_DESIGN.md) | 活跃 | **云端涂装系统与本地涂装装配设计契约（v4）**（市场 / 下载配额与赞助提额 / 四态涂装编辑默认不修改与原厂分离 / 本地 `.aloc` 直读防 Android 16+ FUSE 白模 / 1950–2026 现实涂装车队车手英文名·型号引擎·国籍·F1 官方色自动注入与存量免重下回填 / 增量复用与免配额自愈 / 上传草稿分层与事务 / 双向反馈与认领 / 审核试用原包 CDN 302+本地复用+断点续传+读流退避重试 / 审核 `publishing` 异步缓存 / 审核历史快照 / `.aliv` 内存解密 + C `liblivery-png.so`） |
| [`design/LIVERY_CDN_RESEARCH.md`](design/LIVERY_CDN_RESEARCH.md) | 活跃 | **涂装市场低成本存储与 CDN 分发研究**（Cloudflare R2 + EdgeOne 上线 `publishing` ~23–25 VIP 预热与熔断 + 平时 `6` 个三网跨大区核心 L2 锚点纯完整 `GET` 双轨保活 + `3 GiB` 有界 `?proxy=1` 热备、`liveries19` & `liveries29` 实测） |

### 归档（`archive/`）

| 文档 | 状态 | 内容 |
|---|---|---|
| [`archive/PACKING_NOTES.md`](archive/PACKING_NOTES.md) | 已归档 | 早期重打包工作记录，内容已被 `coex-apk-builder` skill 覆盖 |
| [`archive/UNLOCK_FIX_TASKS.md`](archive/UNLOCK_FIX_TASKS.md) | 已归档 | 8.0.0 时代付费解锁任务清单，偏移已全部失效 |

---

## 6. 检查清单（提交文档前自查）

- [ ] 文档头有「状态 + 最后编纂 + 一句话结论」
- [ ] 五节骨架齐全（结论 / 依据 / 实现 / 已否决 / 待验证）
- [ ] 每条结论带 `[V]` / `[?]` / `[X]`
- [ ] 写的是"在哪查到"，不是"经分析确认"
- [ ] 失败的尝试进了 §4，没有被删
- [ ] 文档索引（本文件 §5）已同步更新
- [ ] 如果改了跨仓契约，`design/PADDOCK_PLAN.md` 与两侧代码同时改了

---

## 7. 历史研究成果回收进度

`.handoffs/` 共 **187 份归档**，约 **2400 条 `[V]` 结论**。
按主题聚类后约 **609 条**有回收价值（其余是构建/部署/工作区状态）。

| 主题 | 待回收条数 | 目标文档 | 状态 |
|---|---:|---|---|
| UI / Compose | 199 | `TECHNICAL_ANALYSIS.md` §5 或 `notes/UI_CONVENTIONS.md` | ⬜ 未开始 |
| 围场 / 服务端 | 106 | `design/PADDOCK_PLAN.md` | ⬜ 未开始 |
| ABS / TC | 91 | `TECHNICAL_ANALYSIS.md` §2/§3 + `notes/MODULE_ABS_NOTES.md` | ⬜ 未开始 |
| 反汇编 / 偏移 | 71 | `TECHNICAL_ANALYSIS.md` §1 + 各 notes | ⬜ 未开始 |
| 跨进程 / 配置 | 56 | `notes/CROSS_PROCESS_CHANNELS.md` | ⬜ 未开始 |
| NPatch | 52 | `notes/NPATCH_CACHE_CRASH_NOTES.md` | ⬜ 未开始 |
| 圈速 / 赛道 | 26 | `notes/LAP_HOOK_NOTES.md` + `TRACK_IDENTIFICATION.md` | ⬜ 未开始 |
| 振感 / 触觉 | 8 | `notes/HAPTICS.md`（待建） | ⬜ 未开始 |

**回收方法**：逐主题扫 `.handoffs/*.md` 的「§2 已验证状态」段，
把该主题的结论抽出来，按五节骨架合并进目标文档，
并核对**是否仍然有效**（早期结论可能已被后续推翻 → 进 §4）。

**状态标记**：⬜ 未开始 · 🟡 进行中 · ✅ 完成

