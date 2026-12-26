# NPatch 缓存问题导致的启动闪退 — 调查记录

> 状态：**活跃** · 最后编纂：2026-12-26
> 一句话结论：NPatch 历代启动与缓存问题全集（Bug A 缓存损坏 / B 缓存可写 / C 服务未就绪 / D R8 折叠 / E 作用域未勾选 / §16 `:npatch_splash` 双解压 / §17 Bug F 零清单直载 / §18 Bug G `__openat` 竞态 `SIGILL` / **§19 Bug H Android 9/10 `__NR_statx` `SIGSYS` 修复 `#179` + `8.1.0 Fix 7` 切至 Lv0 `--injectdex` 零 `origin.apk` 直启**）。
> ⚠️ **架构变更注记（2026-12-02 `Fix 1` / 2026-12-26 `Fix 7`）**：`Fix 1` 起全面单轨化内置免管理器 `NPatch 875`，淘汰 Bug C/E；**`Fix 7` 起进一步切至 `sigBypassLevel=0`（Lv0 None）+ `--injectdex` 且不嵌 `origin.apk`、移除 `:npatch_splash`**，从结构上同时淘汰 `code_cache/<hash>.apk` 解压（`cache/` 仅 `863 KB`）、Bug A/B、Bug G/H 与全部 native 去签 hook 风险（历史诊断指纹作为长期资产保留）。

> 文档规范见 [`docs/README.md`](../README.md)。


> ⚠️ **本文件记录五个不同的 NPatch 问题，症状各异、根因不同，排查前先对号入座**（前四者是框架层问题，§15 是**配置层**问题）：
>
> | | Bug A（#147，§1–§10） | Bug B（Android 16 W^X，§11） | Bug C（服务回落缺失，§12） | Bug D（R8 混淆，§13） | **Bug E（作用域未勾选，§15）** |
> |---|---|---|---|---|---|
> | 症状 | **开屏白屏闪退** | **开屏白屏闪退** | **不崩溃，模块静默不加载** | **不崩溃，诊断包缺 `logcat.log`** | **不崩溃，模块静默不加载（与 C 同症状）** |
> | 崩溃栈 | `Unable to instantiate application` → `Resources.getAssets()` **NPE** | `Unable to instantiate application` → `SecurityException: Writable dex file ... is not allowed` | **无崩溃栈**（进程正常起，只是没 hook） | **无崩溃栈**（`runCatching{}.getOrNull()` 静默降级） | **无崩溃栈**（模块代码从未被注入） |
> | 根因 | 缓存 **内容损坏**（无完整性校验/无 fsync/无锁） | 缓存**权限可写**（未设只读） | 管理器不在后台时**模块清单能加载、但服务未就绪**（`VectorServiceClient.service` = null ⇒ 模块不实例化） | `ShizukuService` 被 **R8 折叠成抽象空壳 `mm0`**（零构造器），Shizuku 反射实例化失败 | **NPatch 管理器里没给本模块勾选游戏包作用域** ⇒ 框架不注入 |
> | 触发条件 | 任意 Android 版本 | **Android 14+（本机 Android 16 实证）** | **NPatch 1.0.8+ 本地模式 + 管理器未运行** | 任意版本（**843 及以前**）；需 Shizuku 可用才会走到这条路径 | 用户新装/重装后忘记勾作用域 |
> | 用户侧解法 | **清「游戏」缓存**（不是 NPatch 数据） | **无效** → 只能升级 NPatch 到 **830+**（已修） | **先把 NPatch 管理器挂后台再开游戏**（治标）；根治等上游修服务层 | **无需处置**（不影响模块可用性）；换 Shizuku 实现**无效** | **到管理器给本模块勾选游戏包作用域，重启游戏** |
> | 上游状态 | 1.0.8 已修（原子写 + 锁） | **830 测试版已修** | **836 存在**；**843 测试版已修**（上游提交 `bbd8897` "keep framework service binder local"，见 §12.8） | **845 已修**（上游提交 `63f8f6be` proguard keep 规则，见 §13.5） | 非 bug，无需修复 |
>
> **一句话区分**：崩溃栈里出现 `Writable dex file ... is not allowed` = Bug B；出现 `Resources.getAssets()` null = Bug A；**不崩溃但模块零日志** ⇒ 看 NPatch 文件日志：**有 `npatch/log/` 段且含 `Loaded cached module`** = Bug C（服务未就绪）；**连 `npatch/log/` 段都没有、导出日志里只有「模块进程日志」一段** = **Bug E（作用域没勾，模块根本没被注入）**；**诊断包能导出但 `collection-report.txt` 写 `Included system logcat via Shizuku: No`、logcat 有 `NoSuchMethodException: mm0.<init> []`** = Bug D（不影响模块可用性）。
>
> 📌 **版本号速查见 §14**：NPatch 的 `VERSION_CODE` = `git commitCount`，私有仓与公开镜像差 5，**版本号不能直接当代码内容用**。当前主线：844 = `63f8f6be`、845 = `f962cd83`、**846 = `e6a1fd21`（最新，2026-10-18）**。

> 结论一句话（Bug A）：**这是 NPatch（本地注入框架）框架层的 bug，与 `ala-mobile-tool` 模块无关。**
> 根因 = NPatch 保存的 origin-apk 缓存文件损坏，而 NPatch 对缓存命中**只检查文件是否存在、不校验完整性**，导致每次启动都用坏文件构建 Resources → 系统静默失败 → 实例化 Application 时 NPE。
>
> **用户侧解法：清「游戏」的缓存（不是 NPatch 的数据），或卸载重装。** 见 §8.1。
>
> 调查日期（首次）：2026-09-13 · 复现例二：2026-09-15 · 复现例三（修复验证）：2026-09-15
> 调查对象：用户单机故障（共存版 `com.Takotsubo.AlamobileFormula`，NPatch 本地模式）
> 信任分级：[V] 已用命令/源码核实 · [?] 推断 · [X] 已证伪

---

## 0. 复现例清单（三次独立报告，同一指纹）

| # | 日期 | 设备 / ROM | 崩溃时段 | 启动次数 | 修复方式 | 结果 |
|---|---|---|---|---|---|---|
| 1 | 2026-09-13 | 一加 Ace 5 / ColorOS 16 (A16) | 15:16–15:30（14 min） | 22 | 未记录用户动作，后自愈 | 恢复 [V] |
| 2 | 2026-09-15 | iQOO Neo 9 / OriginOS 6 (A16) | 16:24–18:17（1h52m） | 20 | 未执行 §8.1（用户清的是 **NPatch 数据**，无效） | 见 #3 |
| 3 | 2026-09-15 | 同上 | 22:50 同一次会话 | — | **「清除游戏缓存」→ 一次即愈** | 成功 [V] |

**关键**：例 2 与例 3 是**同一台设备、同一天**——例 2 是错误处方（清 NPatch 数据）的实证失败，例 3 是正确处方（清游戏缓存）的实证成功。这是本文件最强的一组对照证据。

### 0.1 三次报告共同的日志指纹（无 adb 也可判定）

同时满足以下三条即是本 bug，无需任何其它证据：

1. `cacheApkPath` 在整段崩溃期内**恒定**（如 `/data/user/0/<pkg>/cache/code_cache/558144399.apk`）；
2. 连续多次启动全部以**同一崩溃栈**结束（`Resources.getAssets()` null → `Unable to instantiate application`）；
3. 全程 **零** `Extracting origin.apk`（该行虽为 `Log.i` 但不落媒体日志，见 §5.1；用"恒定 cacheApkPath + 重复崩溃"替代即可判定）。

判据是**指纹**，不是机型/系统版本——例 1/2 分属 ColorOS 16 与 OriginOS 6，机制完全相同。

## 1. 现象与原始证据

用户报告"游戏闪退，后面又自己好了"。两份日志：

| 日志 | 来源 | 内容 |
|---|---|---|
| `20260913.log` | `Android/media/com.Takotsubo.AlamobileFormula/npatch/log/` | NPatch 崩溃日志（677 行），崩溃时段 15:16:10–15:30:27 |
| `ala_tool_log_20260913_182624.txt` | 模块导出（游戏恢复后） | 模块进程 01:xx/15:xx/18:xx 三段 + 18:22 游戏进程成功启动日志 |

关键症状：
- **关掉 NPatch 作用域也打不开**（用户原话）。
- 崩溃栈恒定：`Unable to instantiate application com.pairip.application.Application ... Resources.getAssets() on a null object reference @ LoadedApk.getAssets / makeApplicationInner / handleBindApplication`。
- 一段时间后**无需用户操作自愈**。

---

## 2. 崩溃机制（AOSP 逐跳）[V]

> 关键认知：`Unable to instantiate application X` 是 `LoadedApk.makeApplicationInner` 的 **catch-all 包装**——类名 X 只是"被实例化的那个类"，**不是肇事者**。

```
NPatch 用 cache apk 作为 sourceDir 造 LoadedApk
  → LoadedApk.getResources() 惰性构造
  → ApkAssets 打不开该 APK（zip 截断 / magic 错 / EACCES / arsc 损坏）→ 抛 IOException
  → ResourcesManager.createAssetManager 对普通路径吞异常 return null
    （仅 overlay / sharedLib 才容忍继续）
  → createResourcesImpl null → createResources null
  → LoadedApk.mResources = null（赋值处无 null 检查）
  → makeApplicationInner 里 getAssets() 对 null 解引用 → NPE
```

- `LoadedApk.getAssets()` = `return getResources().getAssets();`（AOSP 15 `LoadedApk.java:1360`），**无 null 检查**。
- `LoadedApk.getResources()`（`:1379`）里 `mResources = ResourcesManager.getInstance().getResources(...)`，**无 null 检查**，原样 `return mResources`。
- `ResourcesManager.createAssetManager` 对普通 APK path 的 `IOException`：`Log.e("failed to add asset path")` → `return null`（AOSP 15 `:657`）。
- AOSP 12/13/14/15/main 五份源码该写法逐字一致 [V]。
- `ContextImpl.setResources(null)` 无运行时检查 → 资源创建失败若发生在 `createAppContext` 阶段会被推迟到下一个消费者爆发。

**这是典型的"错误搬运而非错误处理"**：底层两处沉默的 `null` 把错误推迟两层，最终在最不相干的 `getAssets()` 爆炸。

### 2.1 为什么崩溃点在 `makeApplicationInner` 而非更早 [V]

正常流程 `handleBindApplication` 会在 `createAppContext`（`ActivityThread.java:7597`）时强制构造 `mResources`，所以正常启动永远不会带着 null 资源进入 `makeApplicationInner`。本案能崩在 `makeApplicationInner`，说明 `createAppContext` 拿到的那个 `LoadedApk` 与 `makeApplicationInner` 后来用的**不是同一个对象**：

- NPatch `LSPApplication.java:527` 调 `ContextImpl.createAppContext(activityThread, stubLoadedApk)` —— 初始化的是 **stubLoadedApk** 的资源；
- 但 `:504` 已把 `mBoundApplication.info` 换成 **appLoadedApk**，`makeApplicationInner`（`ActivityThread.java:7680` 读 `data.info`）用的是它；
- 两者**各建各的资源、互不共享**，且从 `getPackageInfoNoCheck`（`:472`）到替换 `info`（`:504`）之间 **NPatch 没有任何代码触发过 appLoadedApk 的资源构造**（`:473/:484` 只有 `getClassLoader()`，`:478-480/:503` 只反射改字段）[V]。
- 于是 appLoadedApk 资源的**首次惰性构造被推迟到 `makeApplicationInner`**，坏 cache apk 的失败正好暴露在那里。

---

## 3. NPatch 侧根因（源码）[V]

`patch-loader/src/main/java/top/nkbe/npatch/loader/OriginApkHelper.java`：

| 行 | 内容 | 问题 |
|---|---|---|
| `:45` | cache-hit 判定 `if (!Files.exists(internalCacheApk))` | **唯一判定**，无 size / CRC / zip 可开性校验 |
| `:52` | `Files.copy(is, internalCacheApk)` | **无 fsync**，无原子 rename，无 FileLock |

**这是"漏修"而非设计取舍**——同一 NPatch 内别处已经做对了：
- `OriginApkHelper.prepareNativeLibraryDir:94-98` **有 FileLock**（注释明写"多进程并发 bootstrap"）；
- `SigBypass.extractOriginalApk:754` cache-hit **有 `length() == entry.getSize()` 校验**。

唯独 **origin-apk 缓存两样皆无**。

**档位关系** [V]：effective `sigBypassLevel >= SIGBYPASS_BASIC(1)`（即 1/2/3/4/5 全档）走 cache 模式（`LSPApplication.java:421 → :426-431 → :420 loadedApkUsesOriginCache=true`）；0 档不走。effective level 由 `resolveSigBypassLevel`（`:408/:171-194`）优先读 manifest metadata `npatch` JSON，fallback config.json。崩溃日志已显示 `LoadedApk source mode=cache` → 该机 effective ≥ 1。

---

## 4. 排除项 [X]/[V]

- **[X] 模块无关**：崩溃窗口内全 677 行日志**零** `AlaMobileTool` / `libala` / `ShadowHook` / `tools.alamobile` 痕迹；崩溃发生在 `NPatch bootstrap completed` **之后**——即模块已加载完，死在真正 Application 实例化时。18:22 成功启动时同一 `com.pairip.application.Application@78199eb` 正常实例化，排除类本身问题。
- **[X] PairIP 无关**：本游戏 PairIP 是 **lite 死代码**（无 `<clinit>`、构造器只调 super、`checkLicense` 已被共存版 patch 成 `return-void`，见 `coex-apk-builder` skill）。它只是"被实例化的那个类名"，无辜背锅。
- **[X] 作用域无关**：`scope from Manager` 成功更新的 6 次（#18–#23）照样崩；**例 2 又实证 9 次**（`Success update LoadedModule scope from Manager` 后依旧必崩）。作用域只影响模块列表，与 `source mode=cache` 对 sourceDir 的选择正交。
- **[X] 重启无关**：pid 从 32571 归零到 4905（zygote 重启）后仍崩 5 次。**例 2 更强**：20 次启动 pid 从 1896 单调递增到 31842，全程**从未归零**——设备根本没重启过。
- **[X] 缓存刷新无关**：崩溃窗口 `cacheApkPath=558144399.apk` 14 分钟恒定、全程**零** `Extracting origin.apk` —— 坏缓存从未被刷新（这一条证伪了最初"自愈=缓存被 wipe"的假设）。**例 2 复现同一恒定值，持续 1h52m（16:24→18:17，20 次启动）。**
- **[X] 清 NPatch 管理器数据无效**（例 2 实证）：坏文件在**游戏的** dataDir（`/data/user/0/com.Takotsubo.AlamobileFormula/cache/code_cache/`），不在 `top.nkbe.npatch` 的 dataDir。清 NPatch 数据不仅碰不到目标，还会删掉 `cache/npatch/modules/`（模块 native 库缓存）→ 下次启动重新解压全部模块 `.so`（日志实证 `Load modules` 耗时从 45ms 涨到 230ms）。
- **[X] 模块无关（例 2 另证实）**：例 2 用户导出的模块日志**只有「模块进程日志」一段，没有游戏进程段**——游戏从未跑到模块初始化，因为进程根本没活到 `onPackageReady`。
- **[X] `:478 if (!loadedApkUsesOriginCache)` 跳过 restoreVisibleLoadedApkResources** 不是本崩溃根源：那是资源表错配 → `NotFoundException`；本崩是 `mResources=null` → `NPE`，机制不同。

---

## 5. 为什么"关掉作用域也没用" [V]

作用域（scope）只影响**加载哪些模块**，不影响 NPatch 的 `source mode=cache` 对 sourceDir 的选择。坏的是那份 origin-apk 缓存，与模块列表正交。例 1 的 #18–#23、例 2 的 #9 次，都是"管理器已连上、作用域更新成功、仍然崩"的实证。

### 5.1 媒体日志的覆盖边界（无 adb 诊断前必读）[V]

用户能提供的最好证据是 NPatch 自己写的 `/sdcard/Android/media/<游戏包>/npatch/log/<date>.log`（例 1/2/3 用的都是它；模块 App 持 AFA 即可直读，无需 root）。

但这份日志**不是 logcat 全量**，判读前必须先知道它切掉了什么：

| 调用 | 是否落媒体日志 | 原因 |
|---|---|---|
| `XLog.i/w/e("NPatch…")` | ✅ | 走 `XLog.mirror()`，白名单 = tag 以 `NPatch` 开头（`XLog.java:69`） |
| `Log.i(TAG,"…")` 且 TAG=`NPatch` | ❌ | 不经 `XLog`。**实证**：`Signature bypass level: ...`（`LSPApplication.java:413`）在此份日志中出现 **0 次** |
| `Log.d(TAG,"Internal cache hit: …")` | ❌ | 同上 + 级别过滤（见 §8.2 第 4 条） |
| `android.util.Log` 直用（模块侧等） | ❌ | 文件头注释明写"deliberately outside this pipeline" |

**两个实操推论**：

1. **看不到 `Signature bypass level` 不代表没打印**——`LSPApplication.java:411-413` 与 `Loaded patch config` 是相邻两条，后者每次都出现，前者从未出现，即可反推机制。
2. **不要用"日志里没有 `Extracting`"单独下结论**（该行虽为 `Log.i`，但只在重建分支才打印）。判定本 bug 的可靠组合是 **§0.1 的三条指纹**。

---

## 6. 为什么"后面又自己好了"（自愈机制）[V/?]

AOSP 侧无负缓存、无重试：`null` 一旦赋进 `mResources` 就**永久驻留**（`if (mResources==null)` 不再为真），同一进程后续 `getResources()` 永远 null；但**失败不跨启动持久**，新进程重置。

坏 cache apk 只能被以下四类清理换掉：

| 触发 | 机制 | 与本案符合度 |
|---|---|---|
| **清「游戏」的缓存** | 系统「清除缓存」= `CLEAR_CACHE_ONLY` → 清空 `<游戏 dataDir>/cache/`（`code_cache/` 在内）→ `Files.exists=false` 走重建 | ★★ **例 3 实证一次即愈 [V]** |
| **系统清 `code_cache`** | dataDir/cache 是标准 cache 目录，OEM 清理 / `pm trim-caches` / 存储清理整删 → 下次 `Files.exists=false` 走重建 | ★ 与例 1"过一阵自愈"吻合 [?] |
| 重打补丁 | `CacheCleaner.handlePatchUpgrade`：patchedApk stamp（lastModified-length）变 → `wipeAll(cacheRoot)` | 可能（若用户重注入过） |
| 游戏升版 | `CacheCleaner.sweepOriginApkCache`：CRC 变 → 删旧文件 | 本版本内不会 |
| 卸载重装 | install 清 dataDir | 例 ? 未发生；属兜底方案 |

**例 1 自愈窗口**：最后一次崩溃 15:30:27 → 成功启动 18:22，这段无日志覆盖 [?]。
**例 3 修复窗口**：18:17:31 最后一次崩溃 → 22:50:22 首次成功启动，用户在执行 §8.1 第 1 步（清游戏缓存）后一次即通 [V]。

**为什么例 1/例 2 持续十几分钟到近两小时且重启无效**：坏文件**跨启动存活**并被反复当作有效 cache——这正是 `:45` 只查 `Files.exists` 的直接后果。

---

## 7. 候选根因排序

1. **坏 cache apk 常驻**（无 fsync 的 copy 被中断 / 一次并发破坏后落盘）→ 此后每次启动命中同一坏文件 → 每次必崩，直到四类清理任一扫掉。**与全部日志证据最一致**。
2. 多进程并发首启竞态（进程 A 半写入 `Files.copy`，进程 B 命中 `Files.exists` 拿到半成品）——**[?] 只能解释坏文件如何产生**，不能解释"重启后仍被反复命中"。
3. `CacheCleaner.handlePatchUpgrade` stamp 竞态 wipe（两进程冷启动且 stamp 文件缺席时都走 `wipeAll` + extract 交错）。
4. `splitSourceDirs` 未重映射（cache 模式下 split 路径仍是 patched 安装路径）——与本次日志符合度低（单 base.apk）。

---

## 8. 处置建议

### 8.1 对用户（可直接转发）

> ️ **旧版话术写的是"清除该应用的数据/缓存"，歧义过大**——已被两个用户各自解读成"清 NPatch 管理器的数据"，无效且是**负收益**（见 §4）。以下为修正版，务必逐字照发。

> 闪退原因查清楚了：**是 NPatch（本地注入框架）的缓存文件坏了，不是 Ala Mobile Tool 模块的问题**。铁证——你关掉模块作用域也照样打不开，说明模块根本没参与，崩溃发生在模块加载之前。
>
> 修法（**先试第 1 步，基本一次就好；千万不要清 NPatch 管理器的数据**）：
>
> 1. 打开**系统设置 → 应用管理 → 找到这个游戏（不是 NPatch）→ 存储 → 点「清除缓存」**，只点"清除缓存"、**别点"清除数据"**，然后直接开游戏。
> 2. 找不到那个按钮：用手机管家/存储清理，针对这个游戏清一次缓存。
> 3. 还是不行：**卸载游戏 → 重新安装 → 重新注入**（会清游戏内本地进度，先确认能接受）。
>
> ️ 以后遇到这个闪退，**不要清 NPatch 管理器的数据**——坏掉的不是它，清它不但没用，还会让下次启动重解压所有模块、变慢。
>
> 成因是 NPatch 保存"原版 APK 备份"时偶尔会写坏，下次启动又只检查文件在不在、不检查完不完整，于是每次都用坏文件启动 → 闪退。等它自己好不可靠，按上面清一次即可。模块本身没问题，不用怀疑。

### 8.2 对 NPatch 上游（issue 修复方向）

> 已提交：**https://github.com/7723mod/NPatch/issues/147**（2026-09-13，账号 TakotsuboChen，截至 2026-09-15 state=open、0 条回复）

`prepareOriginApk` 三处补强（另附"cache-hit 假阴性"问题，见下）：

1. cache-hit 分支增加完整性校验（`length() == entry.getSize()`，或试开 zip 尾目录 `End of Central Directory`）；失败则删除并重建；
2. 写入改为临时文件 + `fsync` + 原子 `rename`；
3. 补 `FileLock`（与 `prepareNativeLibraryDir` 对齐）；
4. **cache-hit 为 hit 时日志级别过低**：`:55` 走 `Log.d(TAG, "Internal cache hit: ...")`，而 `:46` 的 `Extracting` 走 `Log.i`。`XLog.mirror()` 是**按级别过滤**的（其内置 `LogPrinter` 在低于自身 priority 时不落盘），因此用户可拿到的媒体日志里**永远看不到任何 cache 命中/重建痕迹**——只能靠"`cacheApkPath` 恒定 + 反复崩溃"间接推断。建议命中分支也改为 `Log.i`。

---

## 9. 待补项

- **例 3 之前的两条 [?] 已闭合**：①"清游戏缓存能清掉 `code_cache`"→ 例 3 实证一次即愈 [V]；②"typical `sigBypassLevel`"→ 已从 `安装包/Ala Mobile 8.0.6 Takotsubo 共存版 (NPatch打包 + 自签).apk` 中解出 = **5**（`assets/npatch/config.json` 与 manifest `npatch` metadata **两处一致**；`resolveSigBypassLevel` 以 **manifest 优先**、config.json 仅 fallback）[V]。⚠️ **结论**：5 档 > `SIGBYPASS_BASIC(1)`，故**所有共存版用户**都在 cache 模式下——**"降档到 0 规避"不是可行退路**（共存版存在的理由之一就是绕开游戏签名/许可校验，0 档会丢掉它）。
- 若要 100% 坐实"是缓存文件损坏而非别的启动期异常"，需一份**完整 logcat（含 `ResourcesManager: failed to add asset path` 与 `AndroidRuntime`）**——但用户群 99% 无电脑（见记忆 [[users-cannot-use-adb]]），实操上难获取。**例 3 的"清缓存即愈"已从行为侧等效坐实**，此条降为可选。

---

## 10. 一句话总结

**NPatch 的 origin-apk 缓存无完整性校验 + 无 fsync + 无锁（同仓库别处都有）→ 缓存一旦写坏就常驻 → 每次启动以坏文件建 Resources → AOSP 静默吞成 null → `getAssets()` NPE → 系统包成「无法实例化 Application」。与模块、PairIP、作用域、重启、Android 版本均无关；**清「游戏」的缓存即修**（三次报告验证，例 3 一次即愈）——**清 NPatch 管理器的数据无效且有害**。**

---

## 11. Bug B：Android 16 W^X「可写 dex」拒绝加载（2026-10-06 新增）

> **与 §1–§10 的 Bug A（#147）是两回事**：症状同（都崩在 `Unable to instantiate application`），
> 但 Bug A 是缓存**内容坏**、Bug B 是缓存**权限可写**。⚠️ **Bug B 清游戏缓存无效**（重建后权限仍是 600）。

### 11.1 现象与证据链 [V]

| 证据 | 值 |
|---|---|
| 崩溃栈 | `RuntimeException: Unable to instantiate application ... : SecurityException: Writable dex file '/data/user/0/<pkg>/cache/code_cache/<hash>.apk' is not allowed`（`Caused by` 在 `dalvik.system.DexFile.openDexFileNative`） |
| 设备 | MEIZU 20 / Flyme 12.6 / **Android 16（API 36）** |
| 缓存 APK 权限 | `-rw-------`（**600，owner 可写**） |
| 崩溃时刻 | 装新包后首次启动；**旧缓存（1.0.7 写的）启动正常** |
| 修复验证 | NPatch **830 测试版**：同一文件权限变 **`-r--------`（400，只读）** → 启动成功、模块正常加载 [V] |
| 上游确认 | 维护者 @nikobe918 确认 830 **修了"缓存未设只读"** [V] |

### 11.2 机制 [V]

Android 14+ 的 **W^X（Write xor Execute）** 规则：**dex 文件若位于应用可写目录（如 `cache/code_cache/`），就不能带写权限位**。NPatch 把 `origin.apk` 解包到游戏的 `cache/code_cache/` 时若保留可写权限，Android 16 的 `DexFile.openDexFileNative` 直接抛 `SecurityException` → Application 实例化失败 → 白屏闪退。

**为什么是"修 A 引入 B"的回归**：NPatch 0.7.4 的更新日志明写「**自動將快取後的 APK 設為「唯讀」狀態**」——即**曾经设过只读**。1.0.8 为修 #147 重写了 origin.apk 写入路径（临时文件 + fsync + 原子 rename），**把 `setReadOnly()` 那步弄丢了** → Android 16 上必崩。**与打包版本、模块、PairIP、作用域均无关**（崩在模块加载之前）。

### 11.3 用户侧处置 [V]

- **唯一可行解法 = 升级 NPatch 到 830+**（清缓存/清数据**均无效**——权限由框架写入决定，重建后仍 600）。
- ⚠️ **不能靠"清游戏缓存"救**（那是 Bug A 的处方）——这正是两 bug 必须区分的原因：误用 Bug A 处方会让用户白折腾。
- 用户群 99% 无 root（见记忆 [[users-cannot-use-adb]]），**`chmod 400` 这个 workaround 对终端用户不可行**，只能等/用修复版 NPatch。
- 判定指纹（无 adb）：崩溃栈含 `Writable dex file ... is not allowed` 即本 bug，与 Android 版本强相关（14+，本机 16 实证）。

### 11.4 与 Bug A 的对照速查

| | Bug A（#147） | Bug B（本节） |
|---|---|---|
| 崩溃栈关键行 | `Resources.getAssets()` **NPE** | `SecurityException: Writable dex file` |
| 根因 | 缓存内容损坏 | 缓存权限可写 |
| 触发系统 | 任意 | **Android 14+** |
| 清游戏缓存 | **有效** | **无效** |
| 解法 | 清游戏缓存 / 重装 | **升级 NPatch 830+** |
| 上游状态 | 1.0.8 已修 | 830 测试版已修 |

---

## 12. Bug C：管理器不在后台时模块静默不加载（服务未就绪，2026-10-16 新增）

> ⚠️ **本节结论经两轮修正**：初判"836 删了 NeoLocal 回落链"是**错的**（被 logcat 实证推翻）。真实根因见 §12.3 —— **缓存被读了、模块清单也加载了，但模块服务未就绪 ⇒ 模块不实例化**。

### 12.1 现象与用户话术 [V]

用户（一加平板 2 Pro / OPD2413 / **ColorOS 16 / Android 16 / API 36**，NPatch **1.0.9 (836)** 本地模式，**KernelSU root**）报告：

> 「NPatch 不挂后台就失效，好像跟 1.0.8 区别不大？貌似以前 1.0.7 的时候不这样」

**症状**：NPatch 管理器进程不在后台时启动游戏 → **游戏正常启动、不崩溃**，但**模块完全没加载**（overlay / 解锁 / native hook 全无，游戏侧 `ala_tool.log` 零行）。把 NPatch 管理器挂到后台再启动游戏 → 模块正常。

### 12.2 诊断证据链 [V]

**受控实验（同设备/同包/同模块，唯一变量 = 启动游戏时管理器进程是否存活）**：

| 实验 | 管理器状态 | 结果 |
|---|---|---|
| A（复现 ×2） | **死**（缓存已写） | **失败 2/2** |
| B（对照 ×2） | **活** | **成功 2/2** |
| C | 死，但**刚成功启动过**（缓存必已写） | **失败** |

**进程内存实证（`/proc/<pid>/maps`，root）**：成功态游戏进程 maps 有 **2 行 `tools.alamobile.mod/base.apk`**（模块被 mmap）；失败态 **0 行** ⇒ 模块代码从未进进程。

**缓存文件实证（`/data/data/<游戏包>/shared_prefs/npatch.xml`，root）**：`modules` 字段**有完整内容**（模块路径），失败启动前后**未被覆写**（`last_fallback_reason = "bind_timeout"`）⇒ **排除"缓存为空/被覆写"**。

**logcat 实证（root 抓全缓冲区，ColorOS 下 NPatch 的 `android.util.Log` 只进 logcat 不落文件）—— 决定性对照**：

| 标记 | 失败态（管理器死） | 成功态（管理器活） |
|---|---|---|
| `Loading modules from local cache: [...]` | ✅ **有** | ✅ 有 |
| `Loaded cached module tools.alamobile.mod` | ✅ **有** | ✅ 有 |
| `Manager not ready in time; starting with local cached modules` | ✅ | — |
| `Manager binder connected and registered successfully` | ❌ | ✅ |
| **`VectorServiceClient service is not ready ...`** | **✅ ×2** | ❌ |
| **`AlaMobileTool: Module loaded in process`** | **❌** | **✅** |

**⇒ 缓存清单加载成功，但模块类从未实例化** —— 断点在"服务未就绪"。

**另有一条 ColorOS 系统日志（解释了为何管理器连不上）**：
```
I OplusAppStartupManager: prevent start top.nkbe.npatch, cmp {...manager.ModuleService} by com.Takotsubo.AlamobileFormula ... Type bs
```
`Type bs` = bindService —— **ColorOS 关联启动管控拦截了游戏对管理器的 bindService**（这是 ColorOS 侧行为，非 NPatch 独有；Linux 下无此拦截）。

### 12.3 机制（真实根因）[V/源码]

**1.0.7 vs 1.0.8+ 的关键差异 = `RemoteApplicationService` 构造函数是否抛异常**（逐版本 diff 源码，`references/NPatch` 已 unshallow + fetch tag）：

| 版本 | 构造函数 | 管理器不可达时 | `LSPApplication` 的 `if (service == null)` 兜底 |
|---|---|---|---|
| **1.0.7** | `throws RemoteException` | **抛异常** → 上层 catch → `service = null` | ✅ **成立** → 走 `NeoLocalApplicationService`（离线可用）⇒ 清单**+服务**都有 ⇒ 模块加载 |
| **1.0.8/1.0.9/836** | **不抛**（架构重写） | 构造成功 → `service != null`（内部 binder 未连） | ❌ **永不成立** → 停在 `RemoteApplicationService` ⇒ 有清单**无服务** ⇒ 模块不实例化 |

**836 的确切失败链**：
1. `RemoteApplicationService` 构造**不抛异常**（架构重写后不再抛）⇒ `LSPApplication` 第 313 行 `if (service == null)` **不成立**
2. 构造内部：`bind_timeout` → `loadModulesFromCache()` **成功读到清单**（日志 `Loading modules from local cache` / `Loaded cached module`）→ `applyLocalCachedModules()` 把清单存进 `cachedModuleScope`
3. `Startup.initXposed(..., service)` 传的 `service` = `RemoteApplicationService`，其内部 binder 未连 ⇒ **`VectorServiceClient.INSTANCE.service` 为 null**
4. `LSPLoader.initModules()` → `registerModuleRuntimeAppInfos()` 反射取 `VectorServiceClient.service`，为 null → `Log.w("service is not ready ...")` → **return，模块注册/实例化全部跳过**
5. ⇒ 模块清单在，但模块类从未实例化 ⇒ 游戏进程无模块代码（maps 0 行）

**上游已两次尝试修复但均不彻底**（公开仓库 commit）：
- `a9dc4619`（v1.0.9 tag，10-06）："管理器被關閉時以本地快照啟動" —— 改 `RemoteApplicationService` 内部（800ms 超时 + 缓存预载），**但没改 `LSPApplication` 的 `if (service == null)` 判据** ⇒ 服务层面仍缺失
- `c712f4e3`（10-06）："綁定管理器逾時時向 ConfigProvider 取最新模組範圍" —— 仍只处理**清单**，未处理**服务**

⇒ **两次修复都在"清单"层面，未触及"服务未就绪"这个真正的断点**。

**版本对应（供上游对照）**：用户设备 verCode=836；公开仓库 HEAD `31301d7c`（TG release notes 明列 #158+#160 = 这两个 commit）代码内容 ≈ 836，仅 commit 计数环境不同（私有 dev 仓库 836 vs 公开镜像 831）。

### 12.4 影响面 [V]

- **仅影响 NPatch 本地模式**（`useManager=true`）——即**绝大多数终端用户**（非 root 走 NPatch，见记忆 [[users-cannot-use-adb]]）。
- **与模块、共存包、PairIP、作用域、Android 版本均无关**——纯 NPatch 框架层服务回落回归。
- **与 Bug A/B 的区别**：A/B 是**崩溃**（白屏闪退），C 是**静默不加载**（游戏能玩，只是没模块）——用户感知完全不同，容易误判为"模块 bug"。
- 版本相关性：**1.0.7 无**，**1.0.8 起有**（用户原话"跟 1.0.8 区别不大"），**836 确定存在**。

### 12.5 用户侧处置 [V]

- **治标（立刻可用）**：**每次开游戏前，先把 NPatch 管理器 App 打开一次**（挂后台即可，不必停留）。管理器进程存活 ⇒ binder 连上 ⇒ 服务就绪 ⇒ 模块加载。
- **治本**：等上游修复（见 §12.6）。用户当前 836 无法通过设置绕过。
- ⚠️ **不要建议用户"清缓存/清数据"**——那是 Bug A 的处方，对 C 无效且有害（会清掉模块 native 缓存）。

### 12.6 上游 issue 草稿（Bug C）

> **标题**：Local mode: module not instantiated when manager not running (regression since 1.0.8) — `VectorServiceClient.service` null in the `bind_timeout` fallback path
>
> **环境**：NPatch 1.0.9 (836) local manager mode, Android 16 (API 36), ColorOS 16, OnePlus Pad 2 Pro (OPD2413)
>
> **复现**：
> 1. 杀掉管理器进程（`am force-stop top.nkbe.npatch`）
> 2. 启动已 patch 的目标 App
> 3. → 目标 App 正常启动、**不崩溃**，但模块不注入（无 hook、无模块日志）
> 4. 反之先启动管理器（保持后台）再启动 → 模块正常注入
>
> **关键日志（logcat，失败态）**：
> ```
> I NPatch: Loading modules from local cache: [{"path":".../tools.alamobile.mod.../base.apk","packageName":"tools.alamobile.mod"}]   ← 缓存读到了
> I NPatch: Loaded cached module tools.alamobile.mod                                                                                  ← 清单加载了
> W NPatch: Manager not ready in time; starting with local cached modules
> W NPatch-Loader: VectorServiceClient service is not ready for native LoadedModule proxy        ← 断点
> W NPatch-Loader: VectorServiceClient service is not ready for LoadedModule path compatibility  ← 断点
> ```
> （**无** `AlaMobileTool: Module loaded in process`；成功态有，且**无** "service is not ready"）
>
> **根因**：`LSPApplication` 的 `if (service == null)` 兜底（→ `NeoLocalApplicationService`）在 1.0.8 起**永不触发** —— 因为 `RemoteApplicationService` 构造函数从 `throws RemoteException` 改成了不抛异常，`bind_timeout` 时 `service` 仍非 null，但其内部 binder 未连 ⇒ `Startup.initXposed(..., service)` 使 `VectorServiceClient.service` 为 null ⇒ `LSPLoader.initModules()` 里 `registerModuleRuntimeAppInfos()` 提前 return，**模块清单有、服务没有 ⇒ 模块不实例化**。
>
> **期望**：`bind_timeout` 分支下，`service` 应能在服务层提供离线实现（如 1.0.7 的 `NeoLocalApplicationService`），或让 `VectorServiceClient` 接受从缓存加载的模块清单 —— 否则清单加载无意义。

### 12.7 一句话总结

**Bug C = NPatch 1.0.8+ 本地模式下"缓存兜底只兜了模块清单、没兜模块服务"**：管理器不在后台时，清单能从缓存加载，但 `VectorServiceClient.service` 为 null ⇒ 模块**永不实例化**（1.0.7 因构造函数抛异常而走 `NeoLocalApplicationService`，清单+服务齐全故正常）。**用户治标 = 开游戏前先开一次管理器；治本 = 等上游修服务层兜底。**

### 12.8 上游修复（843 测试版，2026-10-17）[V]

作者（`HSSkyBoy` / Neko Beillc）在 #154 回复中确认根因成立，并说明修法：

> 修法上我不打算照建議換成 NeoLocalApplicationService，因為那樣會丟掉 bind_timeout 之後的 Provider 對帳和背景重連升級。我會讓 RemoteApplicationService 對外提供一個穩定的本地 binder，這樣管理器晚點連上或中途被殺，都不會讓核心的 service 變成 null。

**对应提交**（私有 dev 仓库，公开仓库尚未同步）：

| 提交 | 内容 |
|---|---|
| `bbd8897` | `fix(loader): keep framework service binder local so modules load without the manager` ← **Bug C 主修** |
| `6872a71` | `fix(manager): warn when diagnostic export cannot see patched app logs`（诊断导出加告警） |
| `cc60416` | `build(deps): 更新 Vector 核心基座至最新版本 (core-837) 並升級 Gradle Wrapper 到 9.8.0` |
| `d097b31` | `fix(manager): 修復 A10 可能獲取不到存儲權限的問題`（= 公开仓库 `2a3a57e2`） |

**发布形态**：**843 测试版**（TG 频道分发，非 GitHub Release；公开仓库最新 Release 仍是 `v1.0.9`）。

**为什么这个修法对**（我核过源码可达性）：`VectorServiceClient.init()` 只要求 `asBinder() != null` 就收下服务；一旦收下，`XposedInit` 调 `getLegacyModules()` 会进入 `RemoteApplicationService.getLegacyModules()` 的 `current == null || !managerAvailable.get()` 分支 → `return getCachedModuleScope(true)` → **返回 `applyLocalCachedModules()` 已填好的缓存清单**（`RemoteApplicationService.java:475-498`）。清单本来就在，只被 `asBinder()` 挡在门外 ⇒ 「稳定本地 binder」正好补上缺的那一环，同时保留 Provider 对帐与后台重连升级（这是 `NeoLocalApplicationService` 给不了的）。

**✅ 实测验证（2026-10-17 22:25–22:27，一加平板 2 Pro / ColorOS 16 / Android 16）**：Bug C **已修复**。

| 场景 | 管理器状态 | `service is not ready` | `Installed native LoadedModule service proxy` | `Module loaded in process` | 进程 maps | 功能初始化日志 |
|---|---|---|---|---|---|---|
| **843 失败态** | 死 | ❌ **消失** | ✅ | ✅ | **6 段** | **16 条** |
| **843 成功态** | 活 | ❌ | ✅ | ✅ | 6 段 | 16 条 |
| （836 失败态对照） | 死 | ✅ ×2 | ❌ | ❌ | **0 段** | 0 条 |

失败态完整链路（`Manager not ready in time` 之后**直接**接上模块加载）：

```log
I NPatch  : Loading modules from local cache: [...]
I NPatch  : Loaded cached module tools.alamobile.mod
W NPatch  : Manager not ready in time; starting with local cached modules
I NPatch-Loader: Installed native LoadedModule service proxy      ← 836 在此处是两条 service is not ready
I AlaMobileTool: Module loaded in process com.Takotsubo.AlamobileFormula
```

模块功能侧同样完整（两态各 16 条，逐条一致）：`Native hooks installed (isAvailable=true)`、`lap hooks initialized`、`MusicPlayer initialized`、`PaddockUploader started`、`initUnlock: enable_unlock=1`、配置仲裁 `winner=remote prefs ... pedalMode=DUAL`。

**⚠️ 一个未被修复的边界（ColorOS 特有，非回归）**：管理器**晚于游戏启动**时，游戏进程**不会自动重连**。原因 = ColorOS 的 `OplusAppStartupManager` 让 `bindService` **同步返回 false**（`bindInitiated = false`）⇒ `scheduleGiveUp()` 的重连机制**根本没注册**。这与作者在 #154 的自述一致：「如果你的機型連 Android 標準的自動重啟服務進程都跳過，還是需要某個東西（打開任一 scope app 或 manager 本身）觸發一次重連」。**但这已不影响可用性**——模块在管理器缺席时就已经完整加载，重连只关系到「热重载/作用域实时更新」这类后续能力。

**另一条给上游的观察（bindService 同步返回 false）**：`OplusAppStartupManager` 在 `00:38:47.078` 拦截 bindService，而 `Manager not ready in time` 出现在 `00:38:47.098`——**仅隔 20ms**，远小于代码里的 `CONNECTION_TIMEOUT_SEC = 2`。说明 ColorOS 是**同步返回 false**（`bindServiceCompat` 返回 false ⇒ `bindInitiated = false` ⇒ `latch.await()` 根本不执行），而非"绑上了但超时"。

---

## 13. Bug D：诊断导出 Shizuku logcat 通道断裂（R8 混淆，2026-10-17 新增）

> **对号入座**：诊断包能正常导出、`app/` 日志齐全，但 `collection-report.txt` 里恒定写着
> `Included system logcat via Shizuku: No (Shizuku not ready or process capture skipped)`，
> 且 logcat 有 `NoSuchMethodException: mm0.<init> []` ⇒ **本节**。
> 与 Bug A/B/C 均无关（不影响模块可用性，只影响诊断包里的系统日志段）。

### 13.1 现象 [V]

用户在 NPatch 管理器里对共存版导出诊断日志，得到的 zip 里：

```
Collected log files: 4
Skipped log files: 0
Collected log bytes: 393032
Included system logcat via Shizuku: No (Shizuku not ready or process capture skipped)
```

`app/` 目录下 4 个 `ala_tool` 日志正常，唯独缺 `logcat.log`。**用户侧无感**（`runCatching{}.getOrNull()` 静默降级），只有拿到诊断包的人才会发现少了一段。

### 13.2 决定性证据 [V]

`adb logcat`（2026-10-17 23:24:22，一加平板 2 Pro / ColorOS 16 / Android 16 / NPatch 843）：

```log
I UserServiceManager: New service record top.nkbe.npatch:npatch (...): version=1, daemon=false, apk=.../top.nkbe.npatch/base.apk
V UserServiceManager: Starting process for service record top.nkbe.npatch:npatch (...)
I ShizukuServiceStarter: starting service top.nkbe.npatch/mm0...
W ShizukuServiceStarter: unable to start service top.nkbe.npatch/mm0...
W ShizukuServiceStarter: java.lang.NoSuchMethodException: mm0.<init> []
```

**`mm0` = R8 折叠后的 `top.nkbe.npatch.ShizukuService`**（`dexdump`/`baksmali` 实证）：

```smali
.class public abstract Lmm0;
.super Landroid/os/Binder;
.implements L喵喵喵猫喵猫喵喵喵喵喵喵喵喵;   # INPatchShizukuService
# static fields ...
```

- **零方法、零构造器**（`grep "^\.method" mm0.smali` 无输出）
- **零子类**（全 dex 无 `.super Lmm0;`）

### 13.3 机制 [V/源码+反编译]

**1. NPatch 侧**（`nkbe/util/ShizukuApi.kt` `bindUserServiceIfNeeded()`）：

```kotlin
val component = ComponentName(lspApp.packageName, ShizukuService::class.java.name)
Shizuku.bindUserService(args, connection)
```

`ShizukuService::class.java.name` 在 R8 后返回 **`"mm0"`** —— 组件名被混淆。

**2. Shizuku 侧**（`moe.shizuku.starter.ServiceStarter.main` → `rikka.shizuku.n40`）：
读取传入的组件名 → `Class.forName("top.nkbe.npatch.mm0")` → `getConstructor(空参)` → `newInstance()`。

```smali
# n40.smali:640
invoke-virtual {p0, v1}, Ljava/lang/Class;->getConstructor([Ljava/lang/Class;)Ljava/lang/reflect/Constructor;
invoke-virtual {p0, v1}, Ljava/lang/reflect/Constructor;->newInstance([Ljava/lang/Object;)Ljava/lang/Object;
```

**3. 断点**：`mm0` 是 `abstract` 且**无构造器** ⇒ `getConstructor()` 直接抛 `NoSuchMethodException` ⇒ user service 进程起不来 ⇒ `getUserService()` 超时 ⇒ `dumpLogcat()` 返回 null ⇒ 诊断包标注 `No`。

**4. 为什么 R8 会折叠**：`manager/proguard-rules.pro` **无任何 shizuku keep 规则**（`grep -i shizuku` 零命中）。R8 看到 `ShizukuService` 只被 `ComponentName` 以字符串形式引用（`::class.java.name`），判定为"未被真实使用"，把实现类整体优化掉，只留 AIDL 基类骨架。

### 13.4 为什么「换 Shizuku 实现」修不好 [V/实测]

作者（`HSSkyBoy` / Neko Beillc）在 TG 建议换用其自维护的 Shizuku fork（`github.com/HSSkyBoy/Shizuku`）。**实测对照**：

| 实验 | Shizuku 实现 | 诊断包结果 |
|---|---|---|
| 基线（22:41） | 官方 `13.6.0` | `Included system logcat via Shizuku: **No**` |
| 换 fork 后（23:24） | HSSkyBoy `13.6.1.r1192` | `Included system logcat via Shizuku: **No**` |

两次诊断包**字节数几乎相同**（25306 / 25305），`app/` 日志完全一致，唯一变量 = Shizuku 实现，**结果不变**。

**根因层判断**：
- Shizuku fork 的改动集中在 **server 侧**：`/data/local/tmp/shizuku` 路径、看门狗、无线 ADB 配对自动化、权限管理 UI、开机自启（见 fork 的 release notes 与 commit 列表）。
- `ServiceStarter` 的反射实例化路径（`Class.forName` → `getConstructor` → `newInstance`）**与上游一致**（fork APK 反编译实证：`rikka/shizuku/n40.smali:616,640` 仍是 `Constructor.newInstance`）。
- ⇒ **换客户端实现碰不到服务端类被混淆这件事**。这是"换工具修不了被工具调用的对象的 bug"。

### 13.5 上游修复与实测验证（845，2026-10-17）[V]

**上游已修**：提交 `63f8f6be`（2026-10-17 23:07，公开仓库 `origin/miuix`）：

```diff
 manager/proguard-rules.pro
+-keep class top.nkbe.npatch.ShizukuService { <init>(); }
```

提交说明与本文档 §13.3 的独立分析**完全一致**：

> `ShizukuService` 只以類別名稱交給 Shizuku，由 `ServiceStarter` 在另一個程序以 `loadClass` 加上無參建構子實例化；manager 本身從不實例化它，R8 因此把它併入抽象的 AIDL Stub，導致 `InstantiationException`、使用者服務永遠起不來，診斷匯出拿不到 logcat。加入 keep 規則保留其無參建構子。

同一提交还修了两处（**三个独立问题**）：

| 修复 | 内容 |
|---|---|
| **① keep 规则** | `-keep class top.nkbe.npatch.ShizukuService { <init>(); }` —— 只保类名+无参构造器，方法体仍混淆 |
| **② `dumpLogcat` 窗口** | `logcat -d -t 5000`（取最后 5000 行原始日志，密集 ROM 上只覆盖几秒）→ `logcat -d -T <10分钟前>` + `ArrayDeque` 只保留最新 `maxLines` 行。**时间窗口与行数上限解耦** |
| **③ Shizuku 断线保护** | `performDexOptMode` / `isPackageInstalledWithoutPatch` 加 `runCatching{}.getOrDefault(false)` —— 修复"UI 判断可用后 Shizuku 才断线"导致的闪退 |

**✅ 实测验证（2026-10-18 00:07，一加平板 2 Pro / ColorOS 16 / Android 16 / NPatch 845 + 共存版 Fix 2）**：

| 项 | 843（修复前） | 845（修复后） |
|---|---|---|
| 诊断包 `collection-report.txt` | `Included system logcat via Shizuku: **No**` | `Included system logcat via Shizuku: **Yes**` |
| 诊断包文件数 | 4（无 `logcat.log`） | **5**（含 `logcat.log`） |
| 诊断包大小 | 25305 B | **26805 B** |
| `ShizukuServiceStarter` 日志 | `starting service top.nkbe.npatch/**mm0**...` → `NoSuchMethodException: mm0.<init> []` | `starting service top.nkbe.npatch/**top.nkbe.npatch.ShizukuService**...` → `Received binder` → `send binder to moe.shizuku.privileged.api` |

845 的完整成功链路（logcat）：

```log
I UserServiceManager: New service record top.nkbe.npatch:npatch (...): version=1, daemon=false, apk=.../base.apk
V UserServiceManager: Starting process for service record top.nkbe.npatch:npatch (...)
I ShizukuServiceStarter: starting service top.nkbe.npatch/top.nkbe.npatch.ShizukuService...
V UserServiceManager: Received binder for service record (...)
I ShizukuServiceStarter: send binder to moe.shizuku.privileged.api in user 0
```

`logcat.log` 内容验证（**② 窗口修复生效**）：17 行，时间跨度 `00:06:24` → `00:07:36`（10 分钟窗口内的最后部分），保留的都是含 `AndroidRuntime`/`DEBUG` 关键字的行，且**保住了关键证据** `Calling main entry moe.shizuku.starter.ServiceStarter` 与模块自己的 `AlaMobileTool: App: XposedService bound`。

**③ 断线保护实测**：`kill -9` 掉 `shizuku_server` 后，在 NPatch 里触发操作 → 显示"Shizuku 未连接" Toast，**NPatch 进程存活（PID 未变）、logcat 零 `FATAL EXCEPTION`**。修复前同场景会闪退。

**回归验证（843 的 Bug C 修复未被破坏）**：845 + Fix 2 冷启动游戏，模块完整加载 —— `Native hooks installed (isAvailable=true)`、`lap hooks initialized`、`MusicPlayer initialized`、`PaddockUploader started`、配置仲裁 `winner=remote prefs ... pedalMode=DUAL`；包名白名单生效（`com.google.android.gms` / `com.google.android.webview` 均 `not a game package, skipping`）。

### 13.6 上游修复建议（已被采纳，保留供后续版本核对）

在 `manager/proguard-rules.pro` 加 keep 规则：

```proguard
# 已采纳的最小形式（63f8f6be）
-keep class top.nkbe.npatch.ShizukuService { <init>(); }
```

如需更保守（保全部成员）：

```proguard
-keep class top.nkbe.npatch.ShizukuService { *; }
-keep class top.nkbe.npatch.INPatchShizukuService { *; }
-keep interface top.nkbe.npatch.INPatchShizukuService { *; }
```

**验证方法**（无需真机也可静态确认）：
```bash
# 从 APK 里确认类名与构造器存在
baksmali d classes.dex -o out
ls out/top/nkbe/npatch/ShizukuService.smali   # 应存在
grep -c "method public constructor <init>()V" out/top/nkbe/npatch/ShizukuService.smali   # 应 ≥1
```

或直接看诊断包：`collection-report.txt` 出现 `Included system logcat via Shizuku: Yes` 即修复。

### 13.7 一句话总结

**NPatch 的诊断导出 Shizuku logcat 通道 = 死的（843 及以前）**：`ShizukuService` 被 R8 折叠成抽象空壳 `mm0`（无构造器），Shizuku 的 `ServiceStarter` 反射实例化必抛 `NoSuchMethodException`。**换任何 Shizuku 实现都无效**（该 bug 在 NPatch 的 R8 规则里，不在 Shizuku 里）；用户侧无感，只是诊断包缺 `logcat.log` 一段。**845 已修**（上游 `63f8f6be`：`-keep ... { <init>(); }`），实测诊断包已含 `logcat.log` 且标注 `Yes`；同提交另修 `dumpLogcat` 时间窗口与 Shizuku 断线闪退两处。

---

## 14. NPatch 版本号 ↔ 上游提交换算表（2026-10-18 新增）

**为什么需要这张表**：NPatch 的 `VERSION_CODE` 是 **`git commitCount`**（`build.gradle.kts:43`：`val verCode by extra(commitCount)`），不是手工维护的版本号。作者的**私有 dev 仓**与公开镜像 `7723mod/NPatch` 提交数不同 ⇒ 同一个 `VERSION_CODE` 在两边指向不同提交，**版本号不能直接当代码内容用**。

**换算规则（公开镜像 → 私有版本号 = `commitCount + 5`）**：

| 上游提交 | 公开 `commitCount` | 私有 `VERSION_CODE` | 内容 |
|---|---|---|---|
| `31301d7c` | 831 | 836 | Android 17 Shizuku 套件查询 + 反射缓存 (#160) |
| `5f132482` | 838 | 843 | .apkm 支持 + 重复下载 `.apk.N` |
| `63f8f6be` | 839 | **844** | Shizuku 用户服务无法启动（§13.5）+ `dumpLogcat` 窗口 + 断线保护 |
| `f962cd83` | 840 | **845** | MagicOS execute-only 页扫描崩溃（§14.1） |
| `e6a1fd21` | 841 | **846** | 首页卡片并排 + 关于页构建信息/官网 + issue 模板 |

⚠️ **偏移锚点会随私有仓发展而变化**：上表以 `31301d7c ↔ 836`（本文档 §12.9 记录的一手对照）为锚点算得 **+5**。**新增记录时必须重新锚定，不要沿用旧偏移硬推**——2026-10-18 本次就曾误用 +6 得出"846 只含到 845"的错误结论，被作者的 TG 发布说明（三条改动全列）当场证伪。

**核对手法（推荐，不依赖偏移）**：拿 `git log --oneline <旧版本对应提交>..origin/dev` 数提交，再与作者发布说明的条目数对齐；**有发布说明截图时以截图为准**，偏移只用于交叉验证。

### 14.1 846 的三条改动（`63f8f6be` / `f962cd83` / `e6a1fd21`）

**① `63f8f6be` — Shizuku 用户服务（详见 §13.5）**

同 §13.5 记录的三处：keep 规则、`dumpLogcat` 时间窗口、Shizuku 断线保护。846 的发布说明把这一条列在最前，说明它被作者视为本轮首要修复。

**② `f962cd83` — MagicOS 等 ROM 的 execute-only (.text) 页扫描崩溃 [V]**

`patch-loader/src/main/jni/src/jni/svc_bypass.cpp`，+22 行。

- **现象**：修补后的 app 冷启动约 1 秒崩溃（上游 issue #156），仅出现在把 `.text` 映射成 **execute-only（XOM，`--x` 无读权限）** 的 ROM（如 Honor MagicOS 9）。
- **根因**：sigbypass **等级 3** 的 svc 重导扫描用 `uint32_t*` 直接读每个可执行 `PT_LOAD` 段找 `svc #0`。XOM 页读操作触发 `SEGV_ACCERR`，因为是普通 load 而非信号处理器捕获，**直接杀进程**。
- **修法**：新增 `ensure_range_readable()`，扫描前对覆盖页 `mprotect(PROT_READ | PROT_EXEC)`（保留可执行；常见 `r-x` 情况为 no-op），失败则 `LOGW` 并跳过该段。`instrument_range` 入口另加 `len < sizeof(uint32_t)` 守卫。
- **为何安全**：注释明确这些是**本进程自己的 app-library 映射**，mprotect 必被允许。
- **包内指纹（升版核对用）**：`assets/npatch/so/arm64-v8a/libnpatch.so` 内含
  `SvcBypass: cannot make [{:#x},{:#x}) readable, skipping scan`，且 `nm -D` 有 `U mprotect@LIBC`。845 及更早无此串。

**③ `e6a1fd21` — 纯 UI + 仓库模板**

`HomeScreen.kt`（265 行，首页计数卡片改并排）、`AboutScreen.kt`（+53，`InfoChip` 显示 `VERSION_NAME`/`VERSION_CODE` + 官网按钮 `https://npatch.nkbe.top`）、`.github/ISSUE_TEMPLATE/*` 重构（新增 `contribution.yml`）、三套 `strings.xml` 各 +3 行（`about_build_number` 等）。

⚠️ **manager 的 UI 改动不进游戏包**：共存版 APK 的 `assets/npatch/` 在 846 是 5 个条目（`config.json` / `loader.bin` / `origin.apk` / `so/{arm64-v8a,x86_64}/libnpatch.so`）；**850 起改为 4 个条目**（扁平 `assets/npatch/libnpatch.so` 单库，见 §14.3）。验证"关于页新增版本号显示"这类改动，对象是 **NPatch 管理器 APK**（`dumpsys package top.nkbe.npatch` 看 `versionCode`），不是游戏 APK。

### 14.3 847 / 849 / 850 的改动（2026-10-25 用户提供发布说明）

⚠️ **本节只记录作者发布说明原文要点，未做偏移换算**——§14 开头明确要求「新增记录必须重新锚定，不要沿用旧偏移硬推」，而这三版对应的公开镜像 `commitCount` 尚未取得。需要换算时按 §14 的「核对手法」重新锚定。

**847 — 签名绕过框架迁移（影响面最大的一版）**

> 我们将签名绕过后端的 PLT/GOT Hook 方案由 爱奇艺的 xHook 全面迁移至 字节跳动的 bhook，同时剥离了 ShadowHook 依赖，使 bhook 得以独立轻量运作。
> 这次重构旨在显著提升原生层签名绕过的效能与整体稳定性……即使是在压缩后发布的版本，它也小了约 0.5MB。
> 由于涉及核心 Native 机制的调整，影响范围较广，特在此频道发布测试版。

⚠️ **对本模块的影响评估（2026-10-25 实测前分析）**：
- **模块自身的 inline hook 不受影响**：`libala-core.so` 的 `NEEDED` 指向 `libshadowhook.so`，而该库是**模块 APK 自己打包的**（101,880 B，`app/build.gradle.kts` 的 `implementation(libs.shadowhook)` + prefab），与框架自带的那份无关。框架剥离 ShadowHook 剥的是它自己的。
- **真实风险点 = inline hook 框架共存**：xHook 走 PLT/GOT 改写（只改调用跳转表，不碰函数体），bhook 是 **inline hook**（改写函数头指令）。模块的 ShadowHook 也是 inline hook。两者作用于完全不同的函数（签名校验 vs `libil2cpp.so`），理论上不冲突，但 inline hook 框架共存历来是脆弱场景——**这正是 847/850 需要实测的核心原因**。

**849 — 匿名可执行段扫描 + 非标准 XML 解析**

> 規避匿名可執行段掃描，修復了對於非標準XML的解析

（与 §14.1② 的 MagicOS execute-only 页扫描修复同族，方向一致：规避对特殊内存映射的扫描。）

**850 — XResources 父类加载器修复**

> The framework InMemoryDexClassLoader was built with stub_classloader as its parent, which does not define XResources' synthetic super (xposed.dummy.XResourcesSuperClass extending android.content.res.Resources). When a module uses XResources, ART resolves android.content.res.XResources with its super unreachable and records the class as erroneous for the whole process, so resource hooking hard-fails (seen on Android 16).
> Build the dummy super class loader (already provided by core's BuildDummySuperClassLoader) and install it as the framework loader's parent at construction, falling back to stub_classloader if it cannot be built. Mirrors JingMatrix/LSPatch.

⚠️ 本模块**不使用 XResources**（资源 Hook 未用；UI 是 Compose，overlay 是原生 Canvas View），故该修复对模块无直接收益，但随 850 一并升级。

### 14.4 实测状态（2026-10-25 · NPatch 850 + Fix 3）[V]

| 项 | 值 | 验证方式 |
|---|---|---|
| 共存版 APK | `安装包/Ala Mobile Pro 8.0.6 Fix 3.apk`（630,816,017 B，md5 `0c82727057d0988603b39776dbeadba2`） | `unzip -p ... config.json` → `"VERSION_CODE":850` |
| `assets/npatch/` 布局 | **4 条目**：`config.json` / `libnpatch.so`(551,176 B) / `loader.bin`(464,940 B) / `origin.apk`(629,928,350 B) | `unzip -l`；对比 846 是 5 条目、`so/<abi>/` 分目录 |
| `origin.apk` | 629,928,350 B，与推送的 Fix 3 裸包**字节数完全相同** | 证明 NPatch 只包壳、游戏本体未改动 |
| 签名 | 证书 SHA-256 `b3720382…3a57`，与 845/846 代**逐位相同** | 老用户可覆盖安装，不必卸载 |
| 模块门控 | `SUPPORTED_NPATCH_VERSION_CODE = 850L` + `SUPPORTED_COEX_FIX = 3` | `1.0.4 Beta 1 (104210)` 起 |
| 用户实机验收 | 用户报「测试正常」 | 用户口述（2026-10-25），MEIZU 20 / Android 16 |

⚠️ **「npatch 条目数 = 5」这个老判据已过期**（846 专属）。改用 `unzip -p <apk> assets/npatch/config.json | grep VERSION_CODE` —— 不依赖目录布局。

### 14.5 实测状态（2026-10-18 · NPatch 846 + Fix 2）[V]

| 项 | 值 | 验证方式 |
|---|---|---|
| 管理器版本 | `versionCode=846` / `versionName=1.0.9` / `lastUpdateTime=2026-10-18 20:37:59` | `dumpsys package top.nkbe.npatch`（MEIZU 20） |
| 游戏包内 loader 含 MagicOS 修复 | 是 | `libnpatch.so` 命中 §14.1② 指纹串 |
| 共存版 APK | `安装包/Ala Mobile Pro 8.0.6 Fix 2.apk`（631,356,783 B，sha256 `9a626be3…bee59`） | 包内 `lspConfig.VERSION_CODE=846` |
| 签名 | 证书 SHA-256 `b3720382…3a57`，与 845 代**逐位相同** | `apksigner verify --print-certs`；老用户可覆盖安装 |
| 用户实机验收 | 用户报"测试没问题" | 用户口述（2026-10-18） |

---

## 15. Bug E：作用域未勾选 ⇒ 模块从未被注入（2026-11-03 新增）

> ⚠️ **这不是 NPatch 的 bug，是配置遗漏**。但它与 Bug C 的**用户可见症状完全相同**（游戏正常、模块功能全无、不崩溃），且排查顺序上应当**先排除它**——因为它的判据最简单（一份导出日志就能定案），而 Bug C 需要 logcat。

### 15.1 现象 [V]

新用户反馈「解锁不生效」。提供了一份模块导出的日志
`ala_tool_log_20261103_205743.txt`（601 行，52,785 B）。

设备：Redmi M2103K19G（`camellian`）/ MIUI V140 / Android 13 (API 33)；
模块 `1.0.4 (104300)`，构建 `2026-10-30 23:15:14`，提交 `3090780`；
游戏包读到 `8.0.6 Fix 3 (200150)`；NPatch 本地模式（`detectOnce → NONROOT`）。

**用户最终确认的根因（用户原话）**：「破案了，是没弄作用域」。

### 15.2 决定性判据：导出日志里只有「模块进程」一段 [V]

```
$ grep -n '^===' ala_tool_log_20261103_205743.txt
1:=== 模块进程日志 (Java) ===
```

`LogExporter.export()` 的正常输出应当依次含这些段（`util/LogExporter.kt:103-178`）：

| 段标题 | 本份日志 | 含义 |
|---|---|---|
| `=== 模块进程日志 (Java) ===` | ✅ 有 | ConfigActivity 进程，与游戏无关 |
| `=== 游戏进程日志 (Java) ===` | ❌ **无** | `/sdcard/Android/media/<pkg>/ala_tool.log` 不存在 |
| `=== 游戏进程日志 (Native) ===` | ❌ **无** | 同上，native 侧 |
| `=== 游戏进程崩溃记录 ===` | ❌ 无 | `ala_tool_crash_native.log` 不存在 |
| `=== NPatch 框架日志 (N 个文件) ===` | ❌ **无** | `npatch/log/` 目录不存在或全被标记过滤 |

**辅助证据**：全文件 grep `Module loaded` / `Package loaded` / `onPackageReady read config` /
`unlock` / `Billing` / `SetUnlocked` —— **全部零命中**。

### 15.3 为什么「零游戏日志」= 模块没被注入 [V]

`AlaMobileModule.onModuleLoaded()` 的**第一句**就是
`logX(Log.INFO, TAG, "Module loaded in process ${param.processName}")`（`AlaMobileModule.kt:127`），
紧接着 `initGameLogger()`（`AlaMobileModule.kt:151`）——注释里明写**必须在所有门控 return 之前**，
专门为了「被拦截」这种最需诊断的场景也留文件日志。

⇒ **只要 NPatch 把模块注入进游戏进程，无论后面被哪个门控拦住，都会留下游戏进程日志。**
一条都没有 ⇒ 注入根本没发生。

### 15.4 必须排除的两个误判 [V]

**① 不是 AFA 权限问题。** 同一份日志里 20:46 起有

```
20:49:28 Mailbox write OK com.Takotsubo.AlamobileFormula/ala_tool_config.json (1241B)
```

`CrossPkgMailbox.write` 内部 `f.parentFile?.mkdirs()`（`config/CrossPkgMailbox.kt:55`）
会**创建** `Android/media/<游戏包>/` 目录。所以目录存在、AFA 已授权（18:33 首次启动时
还是 `EPERM`，20:46 起转 `OK`），但目录里**没有** `ala_tool.log` —— 文件是真的不存在。

**② 不是版本门控问题。** 模块进程读到的游戏版本是 `8.0.6 Fix 3 (200150)`，
正好等于 `SUPPORTED_COEX_FIX = 3`（`VersionGate.kt:66`）；模块 `1.0.4` 要求
NPatch 850（`NPatchVersionGate.kt:62`）。版本维度全部满足 ⇒ 不是被门控拦下，
而是压根没跑到门控。

### 15.5 与 Bug C 的区分（同为「不崩溃 + 模块零加载」）[V]

| | Bug C（服务未就绪） | **Bug E（作用域未勾）** |
|---|---|---|
| `npatch/log/` 目录 | **存在**，含 `Loaded cached module` 但无 `Module loaded in process` | **不存在**（框架根本没走到加载模块） |
| 导出日志的段数 | ≥2 段（模块段 + NPatch 段） | **只有 1 段**（模块段） |
| logcat 特征 | `VectorServiceClient service is not ready` ×2 | 无相关输出 |
| 需要 root 抓 logcat 吗 | **需要** | **不需要**，导出日志即可定案 |
| 处置 | 先开管理器（843 起已修） | 管理器里勾选作用域 |

⇒ **排查顺序：先看导出日志有没有 NPatch 段。没有 = Bug E，一步定案，不用抓 logcat。**

### 15.6 实现（固化）：判据落在代码里的哪一处

- 段标题来源：`util/LogExporter.kt:106`（模块）、`:135`（游戏 Java）、`:139`（游戏 Native）、
  `:147`（崩溃记录）、`:159`（NPatch 框架）
- 游戏日志路径：`util/Logger.kt:90` `gameMediaDir()` = `/sdcard/Android/media/<context.packageName>/`
- 模块注入的第一个日志点：`AlaMobileModule.kt:127` `Module loaded in process`

### 15.7 已否决的方案 [X]

- [X] **靠「日志里有没有某条游戏侧业务日志」判断是否注入** —— 业务日志都在门控之后，
  被拦住时同样为零，无法区分「没注入」与「注入了但被拦」。
  必须用 `onModuleLoaded` 的**第一条**日志（它在所有门控之前）。
- [X] **让用户抓 logcat 再判断** —— 99% 用户没有电脑（memory `users-cannot-use-adb`），
  且 Bug E 用一份导出日志就能定案，不该抬到需要 root/adb 的门槛。

### 15.8 待验证 [?]

- [?] **`LogExporter` 对「段缺失」是静默的**（`foundAny` 只要模块日志读到就是 `true`，
  `LogExporter.kt:180` 的「未找到」分支不会触发）⇒ 用户和我们看到的都是一份
  「看起来正常」的日志，实际少了最关键的一半。**建议改为每段显式输出
  `[未找到：<路径>]`**，让缺失本身成为证据。本会话未实施。
- [?] Bug E 是否应写进用户侧 FAQ/围场指南（目前只在开发侧文档）。

### 15.9 一句话总结

**导出日志只有「模块进程日志」一段、没有任何游戏进程段 ⇒ NPatch 没给本模块勾作用域，
模块从未被注入。让用户到 NPatch 管理器勾上 `com.Takotsubo.AlamobileFormula` 并重启游戏即可。**

---

## 16. 内置开屏 `:npatch_splash` 踩坑记录（2026-12-19/20，`8.1.0 Fix 2`）

> 适用范围：定制免管理器 `NPatch 875`（`references/NPatch` `builtin-alamobile` 分支）新增 `NPatchSplashActivity`（独立 `:npatch_splash` 进程，在 `origin.apk` 重建期间展示转圈与水平进度条）。

### 16.1 结论（发现）

1. **`SPLASH_PROCESS` 必须覆写 `instantiateApplication()` 返回 `new Application()`** `[V]`：entry-hook 模式下 `LSPAppComponentFactoryStub` 跳过 `:npatch_splash` 的 native bootstrap，若不覆写该方法，系统会尝试按原 manifest 实例化 `com.pairip.application.Application` 并抛出 `ClassNotFoundException` 直接闪退。
2. **`NPatchSplashActivity` 必须同步维护 `cache/.npatch_patch_stamp`** `[V]`：清缓存或覆盖升级会清空/失效该文件；若开屏进程只解压 `origin.apk` 和写 `.verified` 而不写 `.npatch_patch_stamp`，主进程 `LSPApplication.createLoadedApkWithContext()` 调用 `CacheCleaner.handlePatchUpgrade()` 时会误判为缓存过期并触发 `wipeAll()`，当场删掉刚解压好的 824 MiB `origin.apk`，迫使 `OriginApkHelper.prepareOriginApk()` 在黑屏下用 16KB buffer **再解压一遍**。

### 16.2 依据（研究与实测证据）

- **闪退原因** `[V]`：`:npatch_splash` 进程未加载 `origin.apk`，找不到原包声明的 `com.pairip.application.Application`（`logcat` 实证 `ClassNotFoundException`）；补丁后 `metaloader.bin` 含 `instantiateApplication`，`MEIZU_20` 启动不再闪退（`logcat -b crash` 为空）。
- **双倍解压时间戳对照（`MEIZU_20`）** `[V]`：
  - 正常热启动：`START NPatchSplashActivity` `00:52:04.152` → `START UnityPlayerActivity` `00:52:04.322`（`0.17s`）→ `GrantPermissionsActivity` `00:52:06.701`（`2.38s`）；
  - 清缓存重建（修复前）：`START NPatchSplashActivity` `00:52:16.662` → `START UnityPlayerActivity` `00:52:30.569`（`13.91s`）→ `GrantPermissionsActivity` `00:52:46.044`（`15.48s`）；
  - 差值 `15.48s - 2.38s = 13.10s`，与 `:npatch_splash` 首轮解压 `864,015,123` 字节 `origin.apk` 的 `13.91s` 精确吻合。
- **源码实证** `[V]`：`LSPApplication.java:481` 无条件调用 `CacheCleaner.handlePatchUpgrade()`；`CacheCleaner.java:22-46` 读不到 `.npatch_patch_stamp` 即执行 `wipeAll(cacheRoot)` 删除 `cache/code_cache/*.apk` 与 `.apk.verified`。

### 16.3 实现（固化）

- `references/NPatch/meta-loader/src/main/java/top/nkbe/npatch/metaloader/LSPAppComponentFactoryStub.java`：新增 `SPLASH_PROCESS` 静态标记与 `instantiateApplication` 覆写（返回 `new Application()`）。
- `references/NPatch/meta-loader/src/main/java/top/nkbe/npatch/metaloader/NPatchSplashActivity.java`：
  - `FLAG_ACTIVITY_CLEAR_TOP` 改为 `FLAG_ACTIVITY_SINGLE_TOP`；
  - 对齐 `CacheCleaner` 协议（`cache/.npatch_patch_stamp` 内容 = `lastModified + "-" + length`）：热启同时校验 stamp 与 `origin.apk`；`!stampCurrent && cacheValid` 时走 `NPatch-StampSync` 清理过期 `native`/`mods`/`npatch`/旧 `.apk`（保留 `libnpatch-*.so` 与同 CRC 有效 `origin.apk`）并写新 stamp；清缓存重建则在加锁解压 + `setReadOnly()` + `isApkValid()` 通过后写入 `.npatch_patch_stamp`。
- 产物：`安装包/Ala Mobile Pro 8.1.0 Fix 2.apk`（`826M`，`Takotsubo.jks` 签名 `b3720382...3a57`，已装至 `MEIZU_20`；离线验证 `classes.dex` 含 `.npatch_patch_stamp` / `NPatch-StampSync` / `NPatchSplashActivity` / `instantiateApplication`）。

### 16.4 已否决的方案 [X]

- **[X] 仅靠 `NPatchSplashActivity` 提前写 `origin.apk` + `.verified` 而不管 `.npatch_patch_stamp`**：会被主进程 `CacheCleaner.handlePatchUpgrade()` 无条件 `wipeAll()` 抹掉重来，导致进度条结束后出现 14–15s 黑屏。不要再试。
- **[X] 在 `NPatchSplashActivity` 中用 `FLAG_ACTIVITY_CLEAR_TOP`**：已替换为 `FLAG_ACTIVITY_SINGLE_TOP`，避免清栈影响目标 Activity 拉起。

### 16.5 待验证 [?] → 已于 `8.1.0 Fix 3` 实机闭合 `[V]`

- **[V] `8.1.0 Fix 3` 全清缓存重建 `MEIZU_20` 实机计时复核（2026-12-20）**：
  - 模拟系统设置「清除缓存」（连同隐藏文件 `.npatch_patch_stamp` 一起清空，不碰存档数据）：
    - `START NPatchSplashActivity` `02:55:25.944` → `START UnityPlayerActivity` `02:55:31.266`（**`5.32s`**，解压 `697,426,638 B` `origin.apk` 并写 `.npatch_patch_stamp = 1797706164172-698789580`）；
    - `START UnityPlayerActivity` `02:55:31.266` → `START GrantPermissionsActivity` `02:55:32.795`（**`1.53s`**，彻底消除旧版 `15.48s` 二次解压黑屏，总计 **`6.85s`**）；
    - 重建产物 `1332483447.apk` 与 `libnpatch-5faee2b317ff5.so` 均为 `-r--------`（`400` 只读）；`ps -A` 仅剩主进程与模块进程（`:npatch_splash` 已自退出）；`logcat -b crash` 为空。
  - 只清 `code_cache`（保留 `.npatch_patch_stamp`）实测同为 `6.23s + 1.60s = 7.83s`，无双解压。
- **[?]** `NPatch-StampSync` 分支在覆盖升级同 CRC 场景下的实机日志仍待后续升级时顺带确认。

---

## 17. Bug F：外置 LSPosed/Vector 注入 `:npatch_splash` 死循环 Toast（2026-12-20）

### 17.1 结论（发现）

- 在装有外置系统级 Xposed 框架（用户日志实证 `OTHER 框架=7954 (builtin=false)`）的设备上，若模块保留标准 `META-INF/xposed/*` / `xposed*` manifest 且只按 `context.packageName` 过滤，外置框架会注入 `:npatch_splash` 空壳子进程（`LSPAppComponentFactoryStub` 故意跳过内置 NPatch 875 bootstrap 并返回裸 `new Application()`）。该空壳子进程误判框架不匹配后常驻后台，以 `2.5s` 周期死循环弹「共存版安装包框架不匹配，功能失效」Toast，同时主进程正常通过 `NPATCH 875` 运行并伴随双 ClassLoader / `ShadowHook errno=2` 干扰 `[V]`。

### 17.2 依据（研究与实测证据）

- 反馈日志 `ala_tool_log_20261220_021021.txt`（Xiaomi `M2105K81AC` / `elish` / Android 17 / HyperOS OS4.0，`1.0.6 Beta 2` + `8.1.0 Fix 2`）`[V]`：
  - `8` 个报错进程（`pid=11561/12490/17106/22815/24485/27212/30533/380`）成对出现：`框架: OTHER 框架=7954 (builtin=false)`、`Deferred context: android.app.Application@...`（裸 `Application`）、`Builtin NPatch framework MISMATCH → toast loop started`；
  - 对应 `6` 个主进程（`11539/12481/17098/24469/27189/335`）：`框架: NPATCH 框架=875 (builtin=true)`、`Deferred context: com.pairip.application.Application@b7db5dd`（真实游戏 `Application`），功能正常但双 `tid` 触发第 2 份 `libala-core.so` 报 `errno=2 (Not initialized)`。
- 实机复核（`MEIZU_20`，`1.0.6 Beta 2` + `8.1.0 Fix 3`）`[V]`：
  - 零清单直载成功（`EnvInfo` 打印 `进程名: com.Takotsubo.AlamobileFormula`、`npatch gate pass: NPATCH 框架=875 (builtin=true)`）；`BillingManager.Awake()` 命中解锁、`Overlay`/`MusicPlayer`/`livery`/`PaddockUploader` 均正常、单 `tid=6818` 零双注入；`:npatch_splash` 在交接 `1s` 后退出无进程残留；`logcat -b crash` 为空。

### 17.3 实现（固化）

- **彻底移除标准 Xposed/LSPosed 清单**：删除 `app/src/main/resources/META-INF/xposed/*`、`AndroidManifest.xml` 的 `xposedmodule`/`xposedminversion`/`xposedscope`、`res/values/arrays.xml` 及 `app/build.gradle.kts` `merges += "META-INF/xposed/*"`；`app/proguard-rules.pro` 改直接 `-keep public class tools.alamobile.mod.AlaMobileModule { public <init>(); }`。
- **内置 NPatch 零清单直载**：`references/NPatch/share/.../ModuleLoader.java` 新增 `loadPinnedModernModule()`，`FixedExternalModuleService.java` 校验签名 SHA-256（`e0bc20a5...e574`）后直载 `tools.alamobile.mod.AlaMobileModule`（API `102`）。
- **`:npatch_splash` 自退出**：`NPatchSplashActivity.java` 在 `launchGameAndFinish()` 交接 `UnityPlayerActivity` 后延迟 `1000ms` 调用 `Process.killProcess(Process.myPid())`。
- **模块纵深防御**：`AlaMobileModule.kt` 新增实例级 `InstanceMode`（按实例持有 `fwName/Code/Props`，禁止共享 `System.setProperty` 串扰）；`NPatchVersionGate.kt` 新增 `currentProcessName()` / `isGameMainProcess()` / `isBuiltinNPatchFramework()` / `evaluateNPatchVerdict()` / `formatFrameworkSummary()`；`ForceUpdateGate.kt` 顶部加主进程双保险；`EnvInfo.kt` 新增 `进程名:`；单测 `NPatchVersionGateTest` `4/4` 通过。

### 17.4 已否决的方案 [X]

- **[X] 保留 `META-INF/xposed/*` 仅靠运行时屏蔽弹窗**：外部 LSPosed/NPatch 管理器列表仍会发现并允许用户误勾模块，违背「彻底不是标准 LSPosed 模块、所有外部管理器不可见」要求。不要再试。
- **[X] 仅在 `ForceUpdateGate` 判断 `context.packageName != GAME_PKG_COEX`**：`:npatch_splash` 等子进程 `packageName` 同样等于游戏包名，挡不住空壳子进程起 Toast 循环。必须校验完整 `processName == COEXISTENCE_PKG`。

### 17.5 待验证 [?]

- **[?]** 外置 LSPosed `7954` 共存设备（如反馈用户 Xiaomi `M2105K81AC` / Android 17）安装 `1.0.6 Beta 2` + `8.1.0 Fix 3` 后确认管理器列表已消失、无误弹窗及无双注入（依赖用户反馈）。

---

## 18. Bug G：`NPatch-LogFlusher` 与 `libc.__openat` inline hook 启动竞态 SIGILL（2026-12-23，`8.1.0 Fix 6`）

### 18.1 结论（发现）

- 在定制内置 `NPatch 875`（`Ala Mobile Pro 8.1.0 Fix 5` 及更早）中，`LSPApplication.createLoadedApkWithContext()` 在配置加载阶段即启动了 `NPatch-LogFlusher` 后台文件写盘线程，而此时 `SigBypass.doSigBypass()` 尚未安装完 `libc.__openat` inline hook；当 `NPatch-LogFlusher` 打开 `/sdcard/Android/media/<pkg>/npatch/log/YYYYMMDD.log`（`FileOutputStream.<init>` → `libc.__openat`）恰好撞上主线程 `bypass_sig.cpp` 对 `__openat` 执行 `HookInline` 指令覆写窗口时，ARM64 执行流踩到半写/已改写的指令字直接触发 **`Fatal signal 4 (SIGILL), code 1 (ILL_ILLOPC)` 于 `libc.so (__openat+12)`**，表现为「冷启动偶发闪退（首次重装后进主菜单前闪退，再次启动恢复正常）」`[V]`。
- 在 `XposedLogPrinter.java` 引入 `FLUSHER_ALLOWED` 门闩（默认 `false`，早期日志暂存内存 `LOG_QUEUE` 不启写盘线程）并在 `LSPApplication.java` `SigBypass.doSigBypass()` 返回后调用 `XposedLogPrinter.allowFlusherStart()` 放行，可彻底消除该竞态（`Ala Mobile Pro 8.1.0 Fix 6` 实机连续 4 次冷启动 0 崩溃，且 `npatch/log/20261223.log` 正常落盘）`[V]`。

### 18.2 依据（研究与实测证据）

- **实机崩溃现场（`MEIZU_20` / Android 16，`8.1.0 Fix 5`，2026-12-23）** `[V]`：
  - `tombstone` / `logcat -b crash`：`pid=18925, tid=18951 (NPatch-LogFlush)`，`Fatal signal 4 (SIGILL), code 1 (ILL_ILLOPC)`，fault addr 落于 `/apex/com.android.runtime/lib64/bionic/libc.so (__openat+12)`；
  - Java/Native 栈：`XposedLogPrinter.drainLogLoop` → `java.io.FileOutputStream.<init>` → `libcore.io.Linux.open` → `libc.__openat+12`。
- **源码竞态链对照（`references/NPatch` `builtin-alamobile`）** `[V]`：
  - `LSPApplication.java:476-477` 在 `createLoadedApkWithContext()` 中先调 `configureOutputLogging()` + `logInfo("Loaded patch config ...")`，`XposedLogPrinter.log()` 立刻 `ensureWorkerStarted()` 拉起后台线程 `NPatch-LogFlusher` 并触发首次 `FileOutputStream` → `__openat`；
  - 主线程直到 `LSPApplication.java:349` 才执行 `SigBypass.doSigBypass(context, config.lspConfig.sigBypassLevel, config.hideLibs)` → `bypass_sig.cpp:1694` 对 `libc.__openat` 执行 `HookInline`；
  - 两者跨线程无任何同步屏障，首次安装或冷启时序下极易在 `__openat+12` 发生指令修补竞态。
- **修复后压测（`MEIZU_20`，`Ala Mobile Pro 8.1.0 Fix 6` + `Ala Mobile Tool 1.0.7 Alpha 1`）** `[V]`：
  - 连续 4 次冷启动（第 1 次含完整 `:npatch_splash` 缓存重建 `28s`，第 2/3/4 次热缓存冷启分别为 `8s` / `8s` / `7s`），4/4 次 `crashes=0`、`splash_alive=none`，`npatch/log/20261223.log`（`58 KB`）完整落盘含早期 `Loaded patch config` 缓冲日志。

### 18.3 实现（固化）

- `references/NPatch/patch-loader/src/main/java/top/nkbe/npatch/loader/XposedLogPrinter.java`：
  - 新增 `private static final AtomicBoolean FLUSHER_ALLOWED = new AtomicBoolean(false);`；
  - `ensureWorkerStarted()` 首行检查 `if (!FLUSHER_ALLOWED.get()) return;`（放行前的日志照常写入 `MAX_QUEUE_CAPACITY = 2048` 的 `LOG_QUEUE` 不丢失）；
  - 新增 `public static void allowFlusherStart()` 置位 `FLUSHER_ALLOWED` 并调用 `ensureWorkerStarted()`。
- `references/NPatch/patch-loader/src/main/java/top/nkbe/npatch/loader/LSPApplication.java`：
  - 在 `SigBypass.doSigBypass(context, config.lspConfig.sigBypassLevel, config.hideLibs);` 之后紧接调用 `XposedLogPrinter.allowFlusherStart();`（L351）。
- 产物与门控同步：
  - 重编 `references/NPatch/out/release/jar-v1.1.0-875-release.jar`，离线验证 `loader.bin` 命中 `allowFlusherStart`；
  - 打包并直签 `安装包/游戏/Ala Mobile Pro 8.1.0 Fix 6.apk`（同步顶层 `安装包/Ala Mobile Pro 8.1.0 Fix 6.apk`，`versionName = "8.1.0 Fix 6"` / `versionCode = 200155`，SHA-256 `fc53cf6f...a44b1ce`，证书 SHA-256 `b3720382...3a57`）；
  - 模块同步更新 `VersionGate.SUPPORTED_COEX_FIX = 6`。

### 18.4 已否决的方案 [X]

- **[X] 启动期直接允许 `NPatch-LogFlusher` 在 `SigBypass.doSigBypass()` 之前执行 `FileOutputStream` 写盘**：与 `bypass_sig.cpp` `HookInline(__openat)` 并发修改同一 `libc` 函数序言，触发 `SIGILL (ILL_ILLOPC)` 于 `__openat+12`。不要再试。
- **[X] 直接关闭 `config.outputLog` 规避竞态**：会丧失启动期框架诊断日志（`LogExporter` 依赖 `npatch/log/` 排查未注入与冷启崩溃现场），不如门闩延迟启动既零丢日志又彻底消竞态。

### 18.5 待验证 [?]

- **[?]** `NPatch-Sweep`（`LSPApplication.java:482`）在 `SigBypass.doSigBypass()` 前同样会并发访问缓存目录文件系统；本次实测 4/4 次冷启未见 `NPatch-Sweep` 触发 `SIGILL`，且自 `8.1.0 Fix 7` 切至 Lv0（无 `libc.__openat` inline hook）起本游戏不再受该竞态影响（仅保留给仍启用 Lv1–Lv3 的场景参考）。

---

## 19. Bug H：Android 9/10 `syscall(__NR_statx)` 触发 `SIGSYS (SYS_SECCOMP)` 与 `8.1.0 Fix 7` 切换 Lv0 零缓存直启（2026-12-26）

### 19.1 结论（发现）

- **Android 9/10（API 28/29）开屏秒崩根因 `[V]`**：`references/NPatch/patch-loader/src/main/jni/src/jni/bypass_sig.cpp` 中的 `query_redirected_statx()` 无条件执行原始系统调用 `syscall(__NR_statx, AT_FDCWD, actual_path, 0, STATX_BASIC_STATS, &stx)`（x86_64 = `332`，ARM64 = `291`）。而 Android 9/10 的 app SECCOMP 白名单**尚未放行 `__NR_statx`**（Android 11 / API 30 才加入）。因此只要开启 Lv1–Lv3 去签（含 Lv4 回退），主进程在 `SigBypass.doSigBypass()` 后第一次调用 `stat`/`lstat` 访问 `base.apk` 即遭内核发送 **`Fatal signal 31 (SIGSYS), code 1 (SYS_SECCOMP)`** 强杀——早于 `XposedLogPrinter.allowFlusherStart()`、`AlaMobileModule` 与 Unity 启动，故现场表现为「点图标秒闪退，且 `Android/media/<游戏包>/` 为空或压根未创建」（已反馈上游 [`7723mod/NPatch#179`](https://github.com/7723mod/NPatch/issues/179)）。
- **两层修复全部落地 `[V]`**：
  1. **通用修复（修 `bypass_sig.cpp`）**：将 `query_redirected_statx()` 改为 `query_redirected_stat()`，使用全版本 Android（API 21–37）SECCOMP 均放行的 `syscall(__NR_newfstatat, AT_FDCWD, actual_path, out_st, 0)`（32 位兜底 `__NR_fstatat64`），`Android10_API29` 模拟器实测 Lv3 启动 0 崩溃。
  2. **本游戏架构定案（`8.1.0 Fix 7` 切至 Lv0 None + `--injectdex` 零 `origin.apk` 直启）**：实机（`MEIZU_20` 覆盖安装 + 清数据全冷启）证实 Ala Mobile 8.1.0 本体（PairIP `checkLicense` 已被共存版 smali patch 切断）**无运行期签名校验**；改为 `--builtin-external -l 0 --injectdex` 且不嵌 `origin.apk`、移除 `:npatch_splash` 中转后，彻底消除 ~780 MB `origin.apk` 缓存解压、进度条、坏缓存/W^X 及全部 native 去签 hook 风险。
- **Android 10 模块侧并发缺口一并闭合 `[V]`**：`targetSdk=35` 缺少 `requestLegacyExternalStorage="true"` 且 `AllFilesPermission.isGranted()` 对 `SDK_INT < 30` 恒返 `true` 未申请 `READ/WRITE_EXTERNAL_STORAGE`，导致 Android 10 跨包写信箱与导出游戏日志静默失效；同步补齐动态存储权限门控、`Logger.init()` 先调 `externalMediaDirs` 自建媒体目录及 `LogExporter` 日志缺失诊断段。

### 19.2 依据（研究与实测证据）

- **远端双用户实报现场（2026-12-25）** `[V]`：
  - 用户 1：`vivo V2020A`（Android 10 / API 29，骁龙），`8.1.0 Fix 5/6` 开屏秒退，`Android/media/` 下无游戏目录；
  - 用户 2：`HONOR KKG-AN00`（Android 10 / API 29，天玑），`:npatch_splash` 橙色进度条刚走完切主进程即秒退，游戏数据目录仅 `8.19 KB`（无任何模块/NPatch 日志）。
- **本地 `Android10_API29`（API 29 `x86_64`）模拟器精准复现** `[V]`：
  - `logcat -b crash`：`Fatal signal 31 (SIGSYS), code 1 (SYS_SECCOMP)`，`Cause: seccomp prevented call to disallowed x86_64 system call 332`（`__NR_statx`），落点 `libnpatch.so`；同期 logcat 甚至有 `SigBypass: Symbol statx not found`。
  - 改用 `__NR_newfstatat` 重编 `jar-v1.1.0-875-release.jar` 后复测：`logcat -b crash` 为空，全链路进入 `UnityPlayerActivity`。
- **Lv0 + `--injectdex` 模拟器与 `MEIZU_20` 实机双验证** `[V]`：
  - `Android10_API29` 模拟器：`Signature bypass level: 0`、`createLoadedApkWithContext cost: 36ms`、`Displayed UnityPlayerActivity: +1s531ms`，0 崩溃，自动生成 `/sdcard/Android/media/com.Takotsubo.AlamobileFormula/ala_tool.log`（1886 B）与 `npatch/`；
  - `MEIZU_20`（Android 16）覆盖安装 + 清数据全新冷启 + 终版优化包（`783 MB`，SHA-256 `3e775519...558bd`，无 `origin.apk`，入口直达 `UnityPlayerActivity`）：`cache/` 仅 **`863 KB`**（`code_cache/` 仅 `516 KB`），`NPatch bootstrap` 耗时 **`150 ms`**，解锁、默认设置、涂装 84 槽双时代预热、音视频、悬浮窗、围场上传全绿，0 崩溃。

### 19.3 实现（固化）

- `references/NPatch/patch-loader/src/main/jni/src/jni/bypass_sig.cpp`：`query_redirected_statx()` → `query_redirected_stat()`（`__NR_newfstatat`）。
- `references/NPatch/patch/src/main/java/top/nkbe/patch/NPatch.java`：
  - `embedOriginal = !isSplit && (sigbypassLevel > Constants.SIGBYPASS_NONE || !injectDex)`（`-l 0 --injectdex` 跳过嵌入 `assets/npatch/origin.apk`）；
  - `copyEntry()` 仅对 `resources.arsc` 强制 `STORED`，`.so` 保留源包压缩方式（防 `extractNativeLibs="true"` 源包体积膨胀 53 MB）。
- 共存底包 `build/v8.1.0-release-coex-dec/AndroidManifest.xml`：移除 `NPatchSplashActivity`（`:npatch_splash`），将 `MAIN/LAUNCHER/LEANBACK_LAUNCHER` 恢复至 `com.unity3d.player.UnityPlayerActivity`；`apktool.yml` 设 `versionName: 8.1.0 Fix 7`；命令行改为 `--builtin-external -l 0 --injectdex -f`。
- 模块侧：
  - `VersionGate.kt`：`SUPPORTED_COEX_FIX = 7`；
  - `AndroidManifest.xml` + `AllFilesPermission.kt` + `App.kt` + `ConfigActivity.kt` + `PermissionGateScreen.kt`：Android 10 `requestLegacyExternalStorage="true"` + 运行时 `READ/WRITE_EXTERNAL_STORAGE` 门控；
  - `Logger.kt` + `LogExporter.kt`：游戏进程先触发 `externalMediaDirs` 自建媒体目录 + 导出日志缺失诊断提示。

### 19.4 已否决的方案 [X]

- **[X] 单传 `-l 0` 而不传 `--injectdex`**：`NPatch.java:557` 在 `!injectDex` 时跳过复制原版 `classes*.dex`，而 Lv0 运行时又跳过 `prepareOriginApk()`，导致外层 APK 无游戏主 dex 直接 `ClassNotFoundException`。**Lv0 必须配 `--injectdex`**。不要再试。
- **[X] `-l 0 --injectdex` 下保留 `copyEntry` 对 `.so` 强制 `STORED`**：对 `extractNativeLibs="true"` 的源 APK 会把 `libil2cpp.so`（60 MB→17 MB）与 `libunity.so`（20 MB→8.8 MB）强行解压，令成品白胖 53 MB（834 MB vs 783 MB）。不要再试。
- **[X] 继续保留 `:npatch_splash` 进度条中转进程**：Lv0 彻底不再解压 `origin.apk`，保留中转只白耗 ~150 ms 与额外子进程。已移除。

### 19.5 待验证 [?]

- **[?]** Android 10 真机远端用户（`vivo V2020A` / `HONOR KKG-AN00`）安装正式分发版 `Ala Mobile Pro 8.1.0 Fix 7.apk` + 新版 `Ala Mobile Tool` 后的真机长跑复测（当前已完成 `Android10_API29` 模拟器与 `MEIZU_20` Android 16 真机双验证，待群内实机反馈闭合）。
- **[?]** 上游 `7723mod/NPatch#179` 是否合入 `__NR_newfstatat` 修复（待上游维护者跟进）。
