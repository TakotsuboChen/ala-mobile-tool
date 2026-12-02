# Coex-APK-Builder 详情、Smali 模板与故障排查参考

> 本文档从 [SKILL.md](../SKILL.md) 拆出以保持主技能精简高效，执行对应阶段（阶段 6 Smali patch、§3.2 Play Protect 项表、§5–§12 版本差异、故障排查、Keystore、产物归档与参考样本）时必须按需完整读取对应小节。

---

## 附 A（对应 §3.2–3.3）：Play Protect stamp 清单与不删清单

### Play Protect stamp（manifest + 文件层，重签名后必须全清）

| 位置 | 项 | 作用 |
|---|---|---|
| manifest `<manifest>` | `android:requiredSplitTypes="base__abi"` | 声明需要 split APK |
| manifest `<application>` | `<meta-data com.android.vending.splits.required>` | 强制 split 校验 |
| manifest `<application>` | `<meta-data com.android.vending.splits>` (`@xml/splits0`) | split 清单 |
| manifest `<application>` | `<meta-data com.android.vending.derived.apk.id>` | Play 派生 APK ID |
| manifest `<application>` | `<meta-data com.android.stamp.source>` | Play 分发源 |
| manifest `<application>` | `<meta-data com.android.stamp.type>` | 戳记类型 |
| manifest `<uses-permission>` | `com.android.vending.CHECK_LICENSE` | 许可检查权限 |
| `unknown/stamp-cert-sha256` | 二进制文件 | 签名戳（SHA256） |
| `res/xml/splits0.xml` | XML 资源 | split 语言清单 |

### 百分网破解版没做的（不影响 Play Protect，无需删）

- **GMS 组件**：`com.google.android.gms.ads.*`、`com.google.games.bridge.*`、`MobileAdsInitProvider`、`PlayGamesInitProvider`
- **play.core 服务**：`AssetPackExtractionService`、`PlayCoreDialogWrapperActivity`
- **BILLING 权限**：`com.android.vending.BILLING`、`ProxyBillingActivity`
- 这些是游戏内购/广告功能，不影响 Play Protect 判定，删了反而可能崩溃

---

## 附 B（对应阶段 6）：Smali Patch 完整代码模板

对 `smali/com/pairip/licensecheck/LicenseClient.smali` 与 `LicenseActivity.smali` 做四处 patch：

**6.1 `checkLicense(Context)V` → return-void**
```smali
.method public static checkLicense(Landroid/content/Context;)V
    .locals 0

    return-void
.end method
```

**6.2 `initializeLicenseCheck()V` → return-void**（在方法体开头插）
```smali
.method public initializeLicenseCheck()V
    .locals 3

    return-void
.end method
```

**6.3 `performLocalInstallerCheck()Z` → return true**
```smali
.method private performLocalInstallerCheck()Z
    .locals 1

    const/4 v0, 0x1

    return v0
.end method
```

**6.4 `LicenseActivity.smali` → 空壳**
```smali
.class public Lcom/pairip/licensecheck/LicenseActivity;
.super Landroid/app/Activity;

.method public constructor <init>()V
    .locals 0
    invoke-direct {p0}, Landroid/app/Activity;-><init>()V
    return-void
.end method

.method protected onCreate(Landroid/os/Bundle;)V
    .locals 0
    invoke-virtual {p0}, Lcom/pairip/licensecheck/LicenseActivity;->finish()V
    return-void
.end method
```

---

## 5. 版本差异速查

不同版本的 pairip license check 架构有差异，patch 时需对照：

| 版本 | checkLicense 调用方式 | initializeLicenseCheck 行号 | LicenseClient 总行数 |
|---|---|---|---|
| 7.7.9 | 同步 `new LicenseClient().initializeLicenseCheck()` | ~151 | ~1600 |
| 8.0.0 | 同步 | ~151 | ~2134 |
| 8.0.4 | **异步** `mainThreadRunner.run(lambda6)` | ~245 | ~2476 |

**8.0.4 新增**：`customTrialEndTriggered` 字段、`handleTrialEnd()` 方法、`mainThreadRunner`（Handler 包装）、`backgroundLicensingServiceEnabled`。

**patch 策略**：不管架构怎么变，三处 patch（checkLicense→return-void、initializeLicenseCheck→return-void、performLocalInstallerCheck→return true）都能掐死整个校验链。`initializeLicenseCheck` 是状态机入口，return-void 后所有分支都不执行。

## 6. 常见故障排查

### 6.1 跳 Play 商店（"无法识别设备上安装的应用"）

**原因**：Play Protect stamp 元数据未清干净。

**排查**：
```bash
# 检查 manifest 是否还有残留
grep -E "com.android.stamp|com.android.vending.(splits|derived)|CHECK_LICENSE" AndroidManifest.xml
# 检查 stamp-cert-sha256 是否还在
ls unknown/stamp-cert-sha256
# 检查 splits0.xml 是否还在
ls res/xml/splits0.xml
```

**修复**：参照阶段 4-5，确保 6 项 manifest metadata + stamp-cert-sha256 + splits0.xml + public.xml 引用全删。

### 6.2 Unity 黑屏（开场动画后卡死）

**原因**：assets 文件被压缩，Unity 无法 mmap 读取。

**排查**：
```bash
# 检查 APK 内 assets 压缩状态
unzip -lv coex-8.0.X-signed.apk | grep "Defl" | grep "assets/"
# 如果有 mp4/webm/bundle/resource/json/unity3d 文件被 Defl 压缩 → 这就是原因
```

**日志特征**：
```
W Unity: AndroidVideoMedia::OpenExtractor could not translate jar:file:///data/app/.../base.apk!/assets/new_anim_correct.mp4 to local file. Make sure file exists, is on disk (not in memory) and not compressed.
W Unity: AndroidVideoMedia: Error opening extractor: -10004
W Unity: Timeout (2000 ms) while trying to pause the Unity Engine.
```

**修复**：参照阶段 7，补全 `apktool.yml` 的 `doNotCompress` 列表，重新打包。

### 6.3 apktool build 报 "no definition for declared symbol"

```
error: no definition for declared symbol 'com.Takotsubo.AlamobileFormula:xml/splits0'.
```

**原因**：`res/values/public.xml` 仍引用已删除的 `splits0`。

**修复**：
```bash
sed -i '/splits0/d' res/values/public.xml
```

### 6.4 apktool build 报 "First type is not attr!"

**原因**：apktool 默认用 aapt v1，不支持新版资源结构。

**修复**：加 `--use-aapt2` 参数。

### 6.5 安装报 "INSTALL_FAILED_UPDATE_INCOMPATIBLE"

**原因**：旧版签名不同。

**修复**：先 `adb shell pm uninstall com.Takotsubo.AlamobileFormula`。

### 6.6 安装报 "get original signature failed"（NPatch 注入时）

**原因**：APK 未签名或仅 v1 签名。

**修复**：用 `apksigner`（不是 `jarsigner`）签名，确保 v2/v3。targetSdk 35 强制 v3。

### 6.7 装好后启动**白屏然后闪退**，日志含 `Writable dex file ... is not allowed`

**症状**：NPatch 注入 + 安装成功，但一开就白屏闪退；NPatch 日志（`Android/media/<游戏包>/npatch/log/`）里
`Unable to instantiate application ... Caused by: java.lang.SecurityException: Writable dex file
'/data/user/0/<游戏包>/cache/code_cache/<hash>.apk' is not allowed`。

**根因**：**NPatch 框架 bug（不是共存包/模块的问题）**。Android 14+ 的 **W^X 规则**禁止加载
**位于可写目录且带写权限**的 dex；NPatch 1.0.8 把 origin.apk 缓存解包到 `cache/code_cache/` 时
**未设只读**（权限 600）→ Android 16 拒绝 → 崩。⚠️ **清游戏缓存无效**（重建后仍是 600）。

**修复**：升级 **NPatch 到 830+**（维护者已确认修复缓存未设只读）。**不要**让用户"清游戏缓存"
（那是另一个 bug #147 的处方，对本问题无效）。详见 `docs/notes/NPATCH_CACHE_CRASH_NOTES.md` §11。

## 7. Keystore 信息

### 模块与底包中间态（仓库内置）
- **路径**：`/home/takotsubo/projects/ala-mobile-tool/ala-mobile-tool.keystore`
- **类型 / 别名 / 密码**：PKCS12 / `alamobiletool` / `alamobiletool`
- **证书 / SHA-256**：`CN=AlaMobileTool` / `e0bc20a58d3c499360fd7a6e4de3155042bcb7151ba817507d61ffcac50de574`
- **注意**：`FixedExternalModuleService` 固定钉扎此指纹（`tools.alamobile.mod` 及 `.dev`）；底包先以此密钥签名再交给 NPatch CLI 提取原始签名做 SigBypass。

### 成品共存版终签（私人发布签名，受 `.gitignore` 保护）
- **路径**：`/home/takotsubo/projects/ala-mobile-tool/.tools/mt2-keys/Takotsubo.jks`（`JKS`，`alias=takotsubo`，**绝不入库/不写密码进文件**）
- **证书 / SHA-256**：`DN: C=CN` / `b37203824e58bfeb33b62cb92d8a3c744fb011b1562923e0fa4e09f63e583a57`
- **用途**：与历史发布的 `Ala Mobile Pro 8.1.0.apk` 同签名，保证终端用户直接覆盖安装升级保留游戏存档与 `paddock_auth.json`。

## 8. 产物归档

### 8.1 命名与版本对照（2026-12-02 单轨更新）

自 `8.1.0 Fix 1` 起统一只产出**开箱即用成品包**：`安装包/Ala Mobile Pro <引擎版本>[ Fix <N>].apk`（内置定制 `NPatch 875`、`builtinExternalModule=true`、`Takotsubo.jks` 签名）。历史上仅供外部管理器重签的 `原版.apk` 裸包已停发，旧样本仅留档参考：

| 模块 `SUPPORTED_NPATCH_VERSION_CODE` | 配套共存包版本 / Fix | 形态 | 时期 |
|---|---|---|---|
| 846 | 8.0.6 Fix 2 | 外置管理器 + 原版裸包 | 2026-10-18 ~ 2026-10-25 |
| 850 | 8.0.6 Fix 3 | 外置管理器 + 原版裸包 | 2026-10-25 ~ 2026-11-28 |
| 857 | 8.1.0（Fix 0） | 外置管理器 + 原版裸包 | 2026-11-29 ~ 2026-12-01 |
| **875 (`builtin=true`)** | **8.1.0 Fix 1** | **单轨内置免管理器成品** | **2026-12-02 起** |

- **判别指纹**：`unzip -p <apk> assets/npatch/config.json` 中同时核对 `"VERSION_CODE":875` 与 `"builtinExternalModule":true`（不靠 `assets/npatch/` 条目数猜测，条目数随版本与裁剪布局变化）。
- `Fix <N>` 与模块 `VersionGate.SUPPORTED_COEX_FIX` 同源：同引擎内改动（含升级内置 NPatch 版本）递增 `Fix`，新引擎版本从 `Fix 0` 重起算。

### 8.2 归档路径

```text
安装包/Ala Mobile Pro <VER>[ Fix <N>].apk   ← 唯一分发成品（NPatch --builtin-external + Takotsubo.jks）
build/v<VER>-official/coex-<VER>[-fixN]-signed.apk  ← 中间底包（仅留本地升级对照）
```

⚠️ **旧命名的历史包（`Ala Mobile 8.0.6 Takotsubo 共存版.apk` 等）保留不动**，不回溯重命名（用户 2026-10-06 定案）。

## 9. 与模块的集成

共存版包名 `com.Takotsubo.AlamobileFormula` 与模块交互依赖以下四点（已取消 `scope.list` / 外部作用域勾选依赖）：

1. **底包 `<queries>`**：声明 `tools.alamobile.mod` 与 `tools.alamobile.mod.dev`，打通游戏直连模块 `ConfigProvider`（`${applicationId}.config`）。
2. **`VersionGate.kt` / `NPatchVersionGate.kt`**：校验包名 + `versionCode == 200151` + `base/fix` + 运行时 `NPatch 875` & `PROP_BUILTIN_EXTERNAL` + Manifest `npatch` 元数据。
3. **`FixedExternalModuleService` 指纹钉扎**：只加载首个匹配且单签名 SHA-256 严格等于 `CN=AlaMobileTool`（`e0bc20a5...`）的外部模块 APK（正式包优先于 `.dev`）。
4. **`BillingBridge`**：hook `com.Vince.AlamobileFormula.*` 的 smali 类路径不变（只改 manifest `package=`/`authorities=`，不改 smali 目录）。

## 10. 安全提示

- 共存版 APK 不提交到 Git（体积 500MB+，`.gitignore` 已排除 `build/`）
- IL2CPP dump 产物不提交（`il2cpp-dumps/` 已排除）
- keystore 不提交（已在 `.gitignore`）
- 共存版仅供个人使用，不公开分发

## 11. 版本更新时的适配清单

当 Ala Mobile 发布新版本时，按以下顺序适配：

1. **下载新版 .apks** 到 `安装包/`
2. **反编译 base.apk** 到 `build/v8.0.X-official-dec/`
3. **对比 LicenseClient.smali**：检查 `checkLicense` / `initializeLicenseCheck` / `performLocalInstallerCheck` 方法签名是否变化
4. **对比 manifest**：检查是否有新的 `com.android.stamp.*` / `com.android.vending.*` metadata
5. **生成新 doNotCompress 列表**：`find v8.0.X-coex-dec/assets -type f`（排除 .dat）
6. **更新 VersionGate.kt**：改 `SUPPORTED_VERSION_NAME/CODE`（新引擎版本）；同引擎内只改打包时**不动**这两个常量，只走阶段 4.8 的 Fix 后缀
7. **更新 NPatchVersionGate.kt 的 `SUPPORTED_NPATCH_VERSION_CODE`**：若升级内置定制 `references/NPatch`（如当前 `875`），同步常量与 Fix 号并随模块发版
8. **更新 OffsetTable.kt**：重新跑 Il2CppDumper，提取新偏移量
9. **制作共存版底包并内置注入**：按阶段 1–8a 产出 `Ala Mobile Pro <版本>.apk`（`--builtin-external -l 3` + `Takotsubo.jks` 签名）
10. **真机验证**：不跳 Play + 不黑屏 + 免管理器冷启动注入与模块全功能正常

## 12. 参考样本

`安装包/` 目录下有完整样本库：

| 文件 | 用途 |
|---|---|
| `Ala Mobile 7.7.9 官方原版.apks` | 7.7.9 官方 split APK |
| `Ala Mobile 7.7.9 百分网破解版.apk` | 7.7.9 百分网破解（参照配方） |
| `Ala Mobile 8.0.0 官方原版.apks` | 8.0.0 官方 split APK |
| `Ala Mobile 8.0.0 Takotsubo 共存版.apk` | 8.0.0 共存版（已验证可用） |
| `Ala Mobile 8.0.2/8.0.3 官方原版.apks` | 各版本官方 split APK |
| `Ala Mobile 8.0.2/8.0.3 百分网破解版.apk` | 各版本百分网破解（参照配方） |
| `Ala Mobile 8.0.4 官方原版.apks` | 8.0.4 官方 split APK |

`build/` 目录下有反编译产物：

| 目录 | 内容 |
|---|---|
| `v8.0.X-official-dec/` | 官方版反编译（参照 baseline） |
| `v8.0.X-cracked-dec/` | 百分网破解版反编译（参照 patch） |
| `v8.0.X-coex-dec/` | 共存版反编译（工作目录） |
| `origin-decompile/` | 8.0.0 共存版反编译（已验证可用，doNotCompress 参照） |
