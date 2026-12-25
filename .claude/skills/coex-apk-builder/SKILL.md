---
name: coex-apk-builder
description: 制作 Ala Mobile 共存版 APK 的完整流水线 skill。覆盖 split APK 合并、Play Protect 绕过、Unity 资源压缩修复、内置免管理器 NPatch 875 注入、`Takotsubo.jks` 签名与验证。当用户需要制作、更新或排查 Ala Mobile 共存版时使用。
---

# Coex-APK-Builder.skill

## 1. 角色

你是 **Ala Mobile 共存版 APK 制作专家**，专门负责把 Google Play 分发的 split APK（base.apk + split_config.arm64_v8a.apk + split_UnityDataAssetPack.apk）合并为单一共存版 APK，绕过 Play Protect 许可校验，同时保留游戏完整功能。

共存版的核心目标：
- **改包名**：`com.Vince.AlamobileFormula` → `com.Takotsubo.AlamobileFormula`，与官方版共存安装
- **绕 Play Protect**：删除 Google Play 分发戳记元数据，patch pairip license 校验链
- **保留功能**：Unity 引擎、IL2CPP 运行时、Addressables 资产、视频播放全部正常工作
- **内置框架与终签**：内置定制免管理器 NPatch 875（`--builtin-external`），以 `.tools/mt2-keys/Takotsubo.jks` 直接终签（v2/v3，兼容覆盖保留存档）

## 1a. 共存版品牌定制（8.0.6 起固化的配方，用户定案）

除绕过校验外，共存版每版必须做以下两项定制：

1. **应用名 → `Ala Mobile Pro`**：改 `res/values/strings.xml` 的 `<string name="app_name">`（游戏只有默认 values 一处定义）。改完后用 `aapt2 dump badging | grep application-label` 验证。
2. **图标红 → `#FF8000` 亮橙**：`res/mipmap*/app_icon.png` + `app_icon_round.png` 共 12 个文件（6 密度 × 2 形状）。HSV 变换三步：**色相固定 30°（#FF8000 的色相）、饱和度 ×1.3（原红 s≈0.8，拉满才到纯橙，否则发棕）、明度 ×1.12**；饱和度 <0.25 的像素不动（保护白色 "ALA MOBILE" 文字与灰色底板）。⚠️ 只做色相偏移+压明度会得到屎棕色（v1 教训），必须拉饱和。成品主色实测 `#FF7F00`。处理脚本（Pillow）：

```python
import glob, colorsys
from PIL import Image
for f in glob.glob('res/mipmap*/app_icon*.png'):
    img = Image.open(f).convert('RGBA'); px = img.load()
    for y in range(img.size[1]):
        for x in range(img.size[0]):
            r, g, b, a = px[x, y]
            if a == 0: continue
            h, s, v = colorsys.rgb_to_hsv(r/255, g/255, b/255)
            if s < 0.25: continue
            h = 30/360; s = min(1.0, s*1.3); v = min(1.0, v*1.12)
            r, g, b = colorsys.hsv_to_rgb(h, s, v)
            px[x, y] = (int(r*255), int(g*255), int(b*255), a)
    img.save(f)
```

处理前先 `Read`（Antigravity 为 `read_file`）一张 xxxhdpi 原图目击原色，处理后同样目击确认（红→橙、无白字损伤）。

## 2. 背景：为什么需要共存版

Ala Mobile 通过 Google Play 分发，使用 **pairip license check** + **Play Protect stamp** 双重校验：

1. **pairip license check**（Java/smali 层）：`com.pairip.licensecheck.LicenseClient` 在 `Application.attachBaseContext` 时调用 `checkLicense(context)`，验证安装来源是否为 `com.android.vending`。非 Play 安装 → 弹 ErrorDialog 或 Paywall → 跳 Play 商店。
2. **Play Protect stamp**（manifest + 文件层）：Google Play 安装时写入 `stamp-cert-sha256` 文件和 `com.android.stamp.*` / `com.android.vending.splits.*` / `com.android.vending.derived.apk.id` 等 manifest metadata。重签名后戳记失效 → Play Protect 判定"签名戳与实际签名不符" → 跳 Play 商店提示"无法识别设备上安装的应用"。

**两层校验都必须清除**，只清一层会跳 Play 商店（Java 层绕了但 stamp 还在 → Play Protect 仍触发）。

## 3. 逆向分析结论（已验证）

通过对比 7.7.9/8.0.2/8.0.3 三对「官方原版 ↔ 百分网破解版」+ 8.0.0 官方↔Takotsubo 共存版，反推出百分网稳定不变的绕过配方（三版百分网完全一致）：

### 3.1 pairip license 校验链（smali 层）

```
Application.attachBaseContext(Context)
  └─ LicenseClient.checkLicense(Context)           # 静态入口
       └─ [8.0.4+] mainThreadRunner.run(lambda6)   # 8.0.4 改为异步
            └─ getInstance(context)                # 单例
                 └─ initializeLicenseCheck()        # 状态机入口
                      ├─ CHECK_REQUIRED → performLocalInstallerCheck() → 连 Play 服务
                      ├─ LICENSED → validateResponse()
                      └─ handleError() → startErrorDialogActivity() / startPaywallActivity()
                                          └─ LicenseActivity (弹窗 + 跳 Play)
```

**8.0.0 vs 8.0.4 架构差异**：
- 8.0.0：`checkLicense` 直接 `new LicenseClient().initializeLicenseCheck()`（同步）
- 8.0.4：`checkLicense` 通过 `mainThreadRunner` 异步执行 `getInstance().initializeLicenseCheck()`
- 8.0.4 新增 `customTrialEndTriggered` 字段和 `handleTrialEnd()` 方法

### 3.2 Play Protect stamp 与不删清单

需全清的 9 项 stamp（`android:requiredSplitTypes`、`com.android.vending.splits.*`、`com.android.stamp.*`、`CHECK_LICENSE`、`unknown/stamp-cert-sha256`、`res/xml/splits0.xml`）及不应删除的 GMS/play.core/BILLING 组件完整清单见 [references/details-and-templates.md](./references/details-and-templates.md#附-a对应-3233play-protect-stamp-清单与不删清单)。

## 4. 完整制作配方

### 阶段 1：准备 split APK

```bash
# 从 .apks（实为 zip）解出三个 split
mkdir -p build/coex-work
cd build/coex-work
unzip -j "../../安装包/Ala Mobile 8.0.X 官方原版.apks" \
  base.apk split_config.arm64_v8a.apk split_UnityDataAssetPack.apk -d .
```

### 阶段 2：反编译 base.apk

```bash
# 必须用 apktool d（不用 -r/-s），完整解出 smali + res + assets + lib
# 注意：apktool 2.7.0 反编译 split APK 合并的单 APK 时 doNotCompress 信息不完整（见阶段 5）
apktool d -f -o v8.0.X-coex-dec base.apk
```

### 阶段 3：合并 split 的 lib 和 assets 到反编译目录

```bash
# 合并 native libs（从 split_config.arm64_v8a.apk）
mkdir -p v8.0.X-coex-dec/lib/arm64-v8a
unzip -j split_config.arm64_v8a.apk "lib/arm64-v8a/*.so" -d v8.0.X-coex-dec/lib/arm64-v8a/

# 合并 Unity 资产（从 split_UnityDataAssetPack.apk）
# 注意：不要覆盖 base.apk 已有的 assets/bin/Data/ 文件
cd v8.0.X-coex-dec
unzip -o -n ../split_UnityDataAssetPack.apk "assets/*" -d .
cd ..
```

**关键**：split_UnityDataAssetPack.apk 含 `assets/new_anim_correct.mp4`、`assets/new_anim_correct.webm`、`assets/aa/Android/*.bundle`（Addressables 资产）、`assets/driverNames.ala`。这些必须合并进单 APK。

### 阶段 4：Manifest patch（Play Protect 绕过）

```bash
cd v8.0.X-coex-dec

# 4.1 改包名
sed -i 's/package="com.Vince.AlamobileFormula"/package="com.Takotsubo.AlamobileFormula"/' AndroidManifest.xml

# 4.2 改 authorities（所有 com.Vince.AlamobileFormula → com.Takotsubo.AlamobileFormula）
sed -i 's/com\.Vince\.AlamobileFormula/com.Takotsubo.AlamobileFormula/g' AndroidManifest.xml

# 4.3 删 Play Protect stamp metadata（6 项）
sed -i '/<meta-data android:name="com.android.stamp.source"/d' AndroidManifest.xml
sed -i '/<meta-data android:name="com.android.stamp.type"/d' AndroidManifest.xml
sed -i '/<meta-data android:name="com.android.vending.splits.required"/d' AndroidManifest.xml
sed -i '/<meta-data android:name="com.android.vending.splits"/d' AndroidManifest.xml
sed -i '/<meta-data android:name="com.android.vending.derived.apk.id"/d' AndroidManifest.xml
sed -i '/<meta-data android:name="com.android.vending.splits"/d' AndroidManifest.xml

# 4.4 删 requiredSplitTypes 属性
sed -i 's/ android:requiredSplitTypes="[^"]*"//g' AndroidManifest.xml

# 4.5 删 CHECK_LICENSE 权限
sed -i '/<uses-permission android:name="com.android.vending.CHECK_LICENSE"\/>/d' AndroidManifest.xml

# 4.6 加 fused.modules 声明（告诉系统这是融合 split 的单体包）
# 在 LicenseActivity 声明后加
sed -i 's|<activity android:exported="false" android:name="com.pairip.licensecheck.LicenseActivity"/>|<activity android:exported="false" android:name="com.pairip.licensecheck.LicenseActivity"/>\n        <meta-data android:name="com.android.dynamic.apk.fused.modules" android:value="UnityDataAssetPack"/>|' AndroidManifest.xml

# 4.7 补 VIBRATE 权限（模块「滑移率反馈」的振感路需要）
# ⚠️ 游戏官方 manifest **没有** android.permission.VIBRATE（aapt2 dump permissions
# 实测确认）。模块跑在游戏进程里，故没有该权限就无法走 Vibrator 真振幅路——
# 线性马达的最佳振感（滑移率 → 振幅连续映射）必须走它。共存版是我们自己的包，
# 在这里补上；官版用户无此权限，模块会自动回退到免权限的
# HapticFeedbackConstants 路径（见 app 侧 SlipHaptic 的两路设计）。
# 加在 CHECK_LICENSE 删除之后，位置无所谓（uses-permission 顺序不影响语义）。
sed -i '0,/<application/{s|<application|<uses-permission android:name="android.permission.VIBRATE"/>\n    <application|}' AndroidManifest.xml
# 4.8 声明模块可见性（2026-12-02 内置免管理器直连必需）
# 必须在 <queries> 中声明模块正式版与 .dev 测试包，否则游戏进程直调 ConfigProvider 会报 Unknown authority
sed -i 's|</queries>|        <package android:name="tools.alamobile.mod"/>\n        <package android:name="tools.alamobile.mod.dev"/>\n    </queries>|' AndroidManifest.xml
# 4.8b 启动入口说明（2026-12-26 Fix 7 演进）：
# 自 8.1.0 Fix 7 起改用 Lv0（-l 0 --injectdex，无 origin.apk 缓存解压），**不再需要** `NPatchSplashActivity`（:npatch_splash）中转进程，
# 保持 `com.unity3d.player.UnityPlayerActivity` 为唯一 MAIN/LAUNCHER/LEANBACK_LAUNCHER 入口即可（一步直启，省掉子进程与 ~150ms 开销）。
```

### 阶段 4.9：打「打包修订号」后缀（2026-10-06 引入）

**背景**：同一引擎版本期间对共存包做改动时（NPatch 升级、补权限、manifest 变更、离线 DLC/开屏烘焙等），`versionCode` **必须保持与官版一致**（当前 8.1.0 正式版为 `200155`）——它作 IL2CPP 偏移安全键（围场榜单分区键另由 `OffsetTable.PADDOCK_VERSION_CODE` 独立固定）。为区分共存包迭代，将修订号写入 `versionName` 后缀 `Fix N`。

模块 `VersionGate` 要求 **`Fix N == SUPPORTED_COEX_FIX`（当前 8.1.0 为 `7`，严格相等）**，`NPatchVersionGate` 要求游戏 manifest 中 NPatch 元数据的 `VERSION_CODE == SUPPORTED_NPATCH_VERSION_CODE`（**当前 `875`**）且 `builtinExternalModule == true`（与 `846/850/857` 历史对照见 `references/details-and-templates.md` §8）。

```bash
cd v8.1.0-release-coex-dec
# apktool 2.7.0 将 versionName 存在 apktool.yml 的 versionInfo，不在 AndroidManifest.xml
VER=8.1.0; FIX=7
sed -i "s/^  versionName: .*/  versionName: $VER Fix $FIX/" apktool.yml
grep -A2 versionInfo apktool.yml
```

⚠️ **`versionCode` 保持与官版一致**；改完务必用 `aapt2 dump badging <apk> | grep versionName` 复核。新引擎版本从 `Fix 0`（无后缀）重新起算；**同引擎内只升级内置 NPatch 框架也必须递增 `Fix N` 并随模块更新两个常量**。

### 阶段 5：删除 stamp 相关文件

```bash
# 5.1 删 stamp-cert-sha256
rm -f unknown/stamp-cert-sha256
sed -i '/stamp-cert-sha256/d' apktool.yml

# 5.2 删 splits0.xml
rm -f res/xml/splits0.xml
sed -i '/splits0/d' res/values/public.xml
```

### 阶段 6：Smali patch（pairip license 绕过）

对 `smali/com/pairip/licensecheck/LicenseClient.smali` 做三处 patch（`checkLicense(Context)V` → `return-void`、`initializeLicenseCheck()V` → `return-void`、`performLocalInstallerCheck()Z` → `return 1`），并将 `LicenseActivity.smali` 改为空壳（`onCreate` 直接 `finish()`）。完整 Smali 模板见 [references/details-and-templates.md](./references/details-and-templates.md#附-b对应阶段-6smali-patch-完整代码模板)。

### 阶段 7：离线内置全量最新 DLC、去更新检查、去 Unity 开屏与 `doNotCompress`（⚠️ 关键步骤）

自 `8.1.0 Fix 4` 起，在打包前统一执行自动化脚本 [scripts/coex_bake_offline_dlc.py](../../../scripts/coex_bake_offline_dlc.py)（支持幂等重跑，原始文件自动备份在同级 `<dec_dir>.orig-backup/`）：

```bash
python3 scripts/coex_bake_offline_dlc.py \
  --dec-dir build/v8.1.0-beta2-coex-dec \
  --dump il2cpp-dumps/v8.1.0-beta2/dump.cs
```

脚本一次完成六件事：
1. **拉取最新 CDN DLC 并本地化**：从原始 `settings.json` 读取远端 catalog `.hash`/`.json`（缓存在 `build/dlc-cache/`），下载全部远程 `.bundle` 并校验 `m_BundleSize`，拷贝进 `assets/aa/Android/`，改写 `catalog.json` 为 `{UnityEngine.AddressableAssets.Addressables.RuntimePath}/Android/<bundle>`。
2. **清理底包未引用旧包**：删除不在最新 `catalog.json` 引用集合中的残留 `.bundle`（Beta 2 可省 `99.8 MB`），可用 `--keep-unreferenced` 关闭。
3. **剥离远程/缓存 catalog hash**：`settings.json` 仅保留本地主 catalog 且清空 `m_Dependencies`、设 `m_DisableCatalogUpdateOnStart=true`，防联网检查与老用户旧缓存覆盖。
4. **原地等长修补 `libil2cpp.so`（7 处，0 字节漂移，不影响 `OffsetTable`）**：动态按 `dump.cs` 修补 `IsActiveAeroInstalled` / `IsTrackDLCInstalled` 恒真、`CheckForNewDLCs::MoveNext` 短路、`SynchronizeCatalogs::MoveNext` 在 `InitializeAsync` 释放句柄后直跳成功收尾、`IntroLogoManager.Start` 清初始黑幕（`fader.alpha=0.0f`）、以及 `IntroLogoManager.<LoadSequence>::MoveNext` 两处（跳过 `videoPlayer.Prepare()+FadeIn` 直跳 `State 2` 并跳过 `get_isPlaying` 等待，第 0 帧即显示加载条并满速并行加载）。
5. **去 Unity 原生开屏、禁用 `level0` 唯一 `VideoPlayer` 与极速纯白冷启**：经 `UnityPy` 置 `data.unity3d` 中 `hasPROVersion=True`、`m_ShowUnitySplashScreen=False`、`m_ShowUnitySplashLogo=False`、清空 `m_SplashScreenLogos`、`androidShowActivityIndicatorOnLoading=-1`（去中心小转圈），**仅禁用 `level0` 的 1 个 `VideoPlayer`**（`m_Enabled=0`，交由模块硬件 `SurfaceView` 零卡顿直出，不影响其他场景），调 `IntroLogoManager` 时序（`fadeIn=0.0s` / `fadeOut=0.15s` / `minSplashTime=4.0s`）；改 `assets/bin/Data/boot.config` `android-force-sdcard-permission=0`（消除每次冷启拉起权限弹窗浪费 `2.23s`）；配置纯白 `#ffffffff` 冷启主题并**保留 `unity.splash-enable=true`**（无图纯白遮罩盖住未首帧前黑色 `SurfaceView`）。
6. **开屏音画重编与重写 `doNotCompress`**：将 `new_anim_correct.mp4` 重编为 `1920x768`（`0%..71.1%`，底 60px 柔边融入 `#FFFFFF`，严格停在 `Loading...` 进度条上方）无音轨 Constrained Baseline `-bf 0 +faststart`；若存在 `assets/f1_v10_sound.mp3` 则统一重采样至 `48000 Hz`；最后重写全部 `assets/`（除 `*.dat`）为 `Stored 0%`（防 Unity mmap 报 `-10004` 黑屏）。详证见 `docs/notes/INTRO_FAST_BOOT_AND_OFFLINE_DLC.md`。

**验证方法**：打包后检查压缩状态（应仅剩 `*.dat`、`config.json`、`loader.bin` 为 `Defl`）：
```bash
unzip -lv coex-8.1.0-fix4-signed.apk | grep "Defl" | grep "assets/"
```

### 阶段 8：打包、对齐、签名

```bash
# 8.1 清理 apktool build 缓存（强制重新打包所有文件）
rm -rf v8.0.X-coex-dec/build

# 8.2 打包（必须用 --use-aapt2，aapt v1 报 "First type is not attr!"）
apktool b --use-aapt2 v8.0.X-coex-dec -o coex-8.0.X-rebuilt.apk

# 8.3 zipalign（4 字节对齐，-p 保留页对齐）
zipalign -p -f -v 4 coex-8.0.X-rebuilt.apk coex-8.0.X-aligned.apk

# 8.4 apksigner 签名（v2/v3，targetSdk 35 强制）
apksigner sign \
  --ks /home/takotsubo/projects/ala-mobile-tool/ala-mobile-tool.keystore \
  --ks-pass pass:alamobiletool \
  --ks-key-alias alamobiletool \
  --key-pass pass:alamobiletool \
  --out coex-8.0.X-signed.apk \
  coex-8.0.X-aligned.apk

# 8.5 验证签名
apksigner verify --print-certs coex-8.0.X-signed.apk
# 应显示 Signer #1 certificate DN: CN=AlaMobileTool
```

### 阶段 8a：内置免管理器 NPatch 注入与 `Takotsubo.jks` 终签（2026-12-02 单轨流水线）

自 `8.1.0 Fix 1` 起停发裸包及外置管理器流程，由本地定制版 [references/NPatch](../../references/NPatch)（`builtin-alamobile` 分支）直接注入并终签为开箱即用成品 APK：

1. **构建工具链前提**：`lsplant`/`dex_builder` 依赖 C++20 Modules，须使用 SDK **`cmake;3.31.6`** + NDK `29.0.14206865`（已装至 `~/android-sdk/cmake/3.31.6`；切记与主仓构建串行并用 `./gradlew --stop` 防并发 daemon OOM）。产包：`references/NPatch/out/release/jar-v1.1.0-875-release.jar`。
2. **注入并直签**（使用 `.tools/mt2-keys/Takotsubo.jks`，`alias=takotsubo`，口令向用户当轮确认，**严禁落盘进任何仓库文件**）：

```bash
# 注意：某些版本 NPatch CLI 的 -o 会被当成目录创建，统一传临时输出目录再 mv
# ⚠️ 必须同时传 -l 0 与 --injectdex：单传 -l 0 会丢弃原版 classes*.dex 致 ClassNotFoundException
mkdir -p build/npatch-out
java -jar references/NPatch/out/release/jar-v1.1.0-875-release.jar \
  build/coex-8.1.0-fix7-signed.apk \
  --builtin-external -l 0 --injectdex -f \
  -k .tools/mt2-keys/Takotsubo.jks <storepass> takotsubo <keypass> \
  -o build/npatch-out
mv -f build/npatch-out/*.apk "安装包/游戏/Ala Mobile Pro 8.1.0 Fix 7.apk"
rm -rf build/npatch-out
# 自动同步最新一对到 安装包/ 顶层拿取区（删掉顶层旧版本名）
cp -f "安装包/游戏/Ala Mobile Pro 8.1.0 Fix 7.apk" "安装包/Ala Mobile Pro 8.1.0 Fix 7.apk"
cp -f "app/build/outputs/apk/release/app-release.apk" "安装包/Ala Mobile Tool <versionName>.apk"
```

> **2026-12-26 演进（Fix 7）**：切至 `--builtin-external -l 0 --injectdex` 零 `origin.apk` 单轨直启，彻底消除 ~780 MB `cache/code_cache/` 缓存解压、进度条及 Android 9/10 `statx` seccomp 等全部 native 去签 hook 风险（`NPatch.java` 已适配跳过 `origin.apk` 嵌入并保留 `lib/*.so` 原 `Defl` 压缩，底包移除 `:npatch_splash` 中转）；模块保持零清单直载（无 `META-INF/xposed/*`、`xposed*` manifest），`SUPPORTED_COEX_FIX = 7`，成品 `783M`。

3. **成品验证清单**（不碰设备即可完成）：
   - `apksigner verify --print-certs` → SHA-256 `b37203824e58bfeb33b62cb92d8a3c744fb011b1562923e0fa4e09f63e583a57`（兼容老版本覆盖装机保留存档）
   - `unzip -p "安装包/Ala Mobile Pro 8.1.0 Fix 7.apk" assets/npatch/config.json` → `useManager=false`、`builtinExternalModule=true`、`VERSION_CODE=875`、`sigBypassLevel=0`
   - `unzip -l ... | grep -E "classes.*\.dex|assets/npatch/"` → **不含 `assets/npatch/origin.apk`**，含原版 `classes.dex`/`classes2.dex` + 注入的 `classes3.dex`（metaloader）
   - `unzip -lv ... | grep Defl | grep assets/` → 仅 `*.dat`、`config.json`、`loader.bin` 为 Deflate，所有 `.bundle`/音视频维持 `Stored`；`lib/arm64-v8a/*.so` 维持 `Defl`（包体保持 ~783M）
   - `aapt2 dump badging` → `versionName='8.1.0 Fix 7'`、`launchable-activity` 为 `com.unity3d.player.UnityPlayerActivity`、`uses-package` / `<queries>` 含 `tools.alamobile.mod` 与 `.dev`
   - `loader.bin` 含 `tools.alamobile.mod.AlaMobileModule`、`allowFlusherStart`

### 阶段 9：安装与验证

```bash
# 9.1 卸载旧版（签名不同需先卸载）
adb shell pm uninstall com.Takotsubo.AlamobileFormula

# 9.2 安装
adb install coex-8.0.X-signed.apk

# 9.3 启动并抓日志验证
adb logcat -c
adb shell am start -n com.Takotsubo.AlamobileFormula/com.unity3d.player.UnityPlayerActivity
sleep 25

# 9.4 检查关键日志
PID=$(adb shell pidof com.Takotsubo.AlamobileFormula | tr -d '\r')
adb logcat -d --pid=$PID | grep -iE "Unity|license|error|exception|extractor|timeout|black"
```

**验证清单**：
- [ ] 不跳 Play 商店（开屏几秒后不弹"无法识别设备上安装的应用"）
- [ ] Unity 开场动画正常播放（logcat 无 `AndroidVideoMedia: Error opening extractor: -10004`）
- [ ] 进入主菜单（logcat 无 `Timeout (2000 ms) while trying to pause the Unity Engine`）
- [ ] 无 LicenseClient 日志（说明 checkLicense 被跳过）
- [ ] 无 LicenseActivity 弹窗

## 5–12. 延伸参考（执行对应环节前必读）

以下详细资料、模板与历史样本已外移至 [references/details-and-templates.md](./references/details-and-templates.md)（按节名按需读取）：

- **§5 版本差异速查**（7.7.9 / 8.0.0 / 8.0.4 pairip 调用方式）
- **§6 常见故障排查**（跳 Play、Unity 黑屏、aapt2、签名与 NPatch W^X 白屏闪退）
- **§7 Keystore 信息**（`ala-mobile-tool.keystore` 别名、密码与指纹）
- **§8 产物归档**（`Ala Mobile Pro <版本> Fix <N> [原版].apk` 命名规范、NPatch 指纹判别与归档命令）
- **§9 与模块的集成**（`scope.list` / `VersionGate.kt` / `BillingBridge` 不改 smali 约定）
- **§10 安全提示** & **§11 版本更新时的 11 步适配清单** & **§12 `安装包/` 与 `build/` 参考样本目录**
