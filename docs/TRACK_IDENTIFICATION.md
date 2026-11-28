# 赛道识别表（8.1.0 · 20 条官方赛道）

> 状态：**活跃** · 最后编纂：2026-11-29（8.1.0 / 200151 扩表至 20 条赛道）
> 一句话结论：0–15 在 `BuildSettings` 中连续排列（`buildIndex 2–17`）；8.1.0 新增 16–19 在远端 `tracksdlc0` Addressables bundle 中，其 `buildIndex = -1`、`CommonUtilities.GetGPIndex(-1) = -3` [V]。全 20 条现统一走 `SceneManagerHelper.get_ActiveSceneName()` 精确映射 [V]。

## 1. 结论（发现）

1. **0–15 Built-in GP 赛道**：`base.apk` `BuildSettings` 下标 `2–17`（16 条）[V]。8.1.0 同步将 `gp_index = 0` 与 `gp_index = 4` 的中文展示名分别更名为 `🇦🇺 阿尔伯特公园赛道（旧）` 与 `🇪🇸 加泰罗尼亚赛道（旧）`，以区分同名新版布局。
2. **16–19 DLC 赛道（8.1.0 `tracksdlc0`）**：不再编入 `BuildSettings`（共 31 场景：`0` splashINtro、`1` Garage_Baked、`2–17` Built-in 16 条、`18–30` preRunExperimental..PodiumScene）[V]。`TracksDLCManager` 通过 Addressables 异步加载 `tracksdlc0_scenes_all.bundle`，导致 `ActiveSceneBuildIndex = -1`、`GetGPIndex(-1) = -3` [V]。
3. **统一权威方案**：`lap_hook.c` 的 `probe_track_identity()` 已改为全 20 条统一由 `Photon.Pun.SceneManagerHelper.get_ActiveSceneName()` 查表映射 `gp_index ∈ [0, 19]`；`buildIndex` + `GetGPIndex` 仅保留作 0–15 诊断交叉校验 [V]。

## 2. 依据（8.1.0 APK & DLC 资源实证）

- `build/v8.1.0-official/base.apk` (`BuildSettings.scenes`, UnityPy)：索引 2–17 为 16 条 Built-in 场景，拼写保持游戏原始值（`Shangai` 单 `a`、`Barcellona` 双 `l`、`a1Ring` 首字母小写）[V]。
- `build/v8.1.0-official/dlc/tracksdlc0_assets_all.bundle` (`TrackData`, UnityPy) [V]：
  - `id=16 m_Name='Singapore' gpName='Lion City Gp' loc='singapore' sceneName='Singapore' len=4927.0 laps=62 night=1`
  - `id=17 m_Name='Melbourne_newLayout' gpName='Victorian GP' loc='victorian' sceneName='NewMelbourne' len=5278.0 laps=58 night=0`
  - `id=18 m_Name='BarcellonaNew' gpName='Catalunian GP' loc='catalunia_gp' sceneName='BarcellonaNew' len=4657.0 laps=66 night=0`
  - `id=19 m_Name='Miami' gpName='Palm Coast GP' loc='miami' sceneName='Miami' len=5412.0 laps=57 night=0`
- `build/v8.1.0-official/dlc/tracksdlc0_scenes_all.bundle` (`AssetBundle.m_Container`, UnityPy) [V]：
  - `Assets/AddressableTracks/DLC_Tracks_0/Singapore/Singapore.unity`
  - `Assets/AddressableTracks/DLC_Tracks_0/MelbourneLayout2/NewMelbourne.unity`
  - `Assets/AddressableTracks/DLC_Tracks_0/BarcellonaNew/BarcellonaNew.unity`
  - `Assets/AddressableTracks/DLC_Tracks_0/Miami/Miami.unity`
- 历史实机交叉验证（8.0.x 期 Built-in 4/16 条实机 `LAPscene` 跑通，`gpIndex = buildIndex - 2` 全吻合）[V]；8.1.0 新赛道圈速记录与围场上传/播报已获实机联调通过 [V]（2026-11-29 用户实测反馈），四条新增赛道的逐条 `LAPscene` 原始日志行待留档 [?]。

## 3. 全 20 条公式与场景映射表

| gpIndex | 来源 | buildIndex | Scene.name (`ActiveSceneName`) | 展示名（模块 + 围场全称） | 历史状态 |
|---|---|---|---|---|---|
| `0` | Built-in | `2` | `MelbourneRifatta` | `🇦🇺 阿尔伯特公园赛道（旧）` | 已改名（旧） |
| `1` | Built-in | `3` | `Shangai` | `🇨🇳 上海国际赛车场` | |
| `2` | Built-in | `4` | `Sakhir` | `🇧🇭 巴林国际赛车场` | |
| `3` | Built-in | `5` | `Imola` | `🇮🇹 伊莫拉赛道` | |
| `4` | Built-in | `6` | `Barcellona` | `🇪🇸 加泰罗尼亚赛道（旧）` | 已改名（旧） |
| `5` | Built-in | `7` | `Monaco` | `🇲🇨 摩纳哥赛道` | |
| `6` | Built-in | `8` | `Montreal` | `🇨🇦 吉尔·维伦纽夫赛道` | |
| `7` | Built-in | `9` | `a1Ring` | `🇦🇹 红牛环赛道` | |
| `8` | Built-in | `10` | `Silverstone` | `🇬🇧 银石赛道` | |
| `9` | Built-in | `11` | `Hockenheim` | `🇩🇪 霍根海姆赛道` | |
| `10` | Built-in | `12` | `Hungaroring` | `🇭🇺 亨格罗宁赛道` | |
| `11` | Built-in | `13` | `Spa` | `🇧🇪 斯帕-弗朗科尔尚赛道` | |
| `12` | Built-in | `14` | `Monza` | `🇮🇹 蒙扎国家赛车场` | |
| `13` | Built-in | `15` | `Suzuka` | `🇯🇵 铃鹿赛道` | |
| `14` | Built-in | `16` | `Interlagos` | `🇧🇷 英特拉格斯赛道` | |
| `15` | Built-in | `17` | `Dubai` | `🇦🇪 迪拜赛车场` | |
| `16` | `tracksdlc0` | `-1` | `Singapore` | `🇸🇬 滨海湾市街赛道` | **8.1.0 新增** |
| `17` | `tracksdlc0` | `-1` | `NewMelbourne` | `🇦🇺 阿尔伯特公园赛道（新）` | **8.1.0 新增** |
| `18` | `tracksdlc0` | `-1` | `BarcellonaNew` | `🇪🇸 加泰罗尼亚赛道（新）` | **8.1.0 新增** |
| `19` | `tracksdlc0` | `-1` | `Miami` | `🇺🇸 迈阿密国际赛道` | **8.1.0 新增** |

## 4. 实现（固化）

- Native 探测链：`native/src/lap_hook.c`（`resolve_track_methods` + `kTrackSceneNames[20]` + `probe_track_identity`），调用 `Photon.Pun.SceneManagerHelper.get_ActiveSceneName()`，校验 `gp_index ∈ [0, 19]`。
- 模块展示名：`app/src/main/kotlin/tools/alamobile/mod/ui/screen/paddock/LeaderboardScreen.kt` `TRACK_NAMES`（20 项）。
- 围场服务端展示名：`../ala-mobile-paddock/constant/paddock.go` `TrackCount = 20`、`TrackNames`。

## 5. 待验证

- `[?]` 8.1.0 实机复核 `Singapore` / `NewMelbourne` / `BarcellonaNew` / `Miami` 逐条 `LAPscene` 原始日志并补录到 §2（已知新赛道记录联调总体通过）。
