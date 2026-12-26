# 游戏内比赛长度新增「1 laps」选项（`race_length_hook`）

> 状态：**活跃** · 最后编纂：2026-12-23
> 一句话结论：默认在 Ala Mobile「设置 → 玩法 → 比赛长度」下拉框首位注入 `"1 laps"`，存档写哨兵值 `8`（零迁移成本）、全局查询安全投影为 `0`（沿用 3 圈油量/胎耗/策略配置），仅在 `StandingsLogic.Awake` 改写 `lapsCount[0] = 1` 与 `prerunHandler` 补足赛前标签和变动检测。

---

## 1. 结论（发现）

1. **原版比赛长度共有 8 档（`0..7`），且有 31 处调用方消费 `GlobalVariables.GetRaceLengthSetting()`** `[V]`：原版 `settingsHandler.game_laps`（`+0xB0`）下拉列表固定为 `0: 3 laps`、`1: 5 laps`、`2: 10 laps`、`3: 15 laps`、`4: 20 laps`、`5: 35% length`、`6: 50% length`、`7: Full length`。
2. **禁止把新索引 `8` 直接透传给所有调用方** `[V]`：`StandingsLogic.Awake`（`lapsCount[idx]` 长度 8）与 `prerunHandler.setCorrectLabel`（`lapsLabels[idx]` 长度 8）会直接抛 `IndexOutOfRangeException`，`CommonUtilities.ComputeFuelToLoad` 也会因找不到分支算出 `0` 油量。
3. **三层映射方案可实现零存档漂移、全系统安全与默认启用（无需模块 UI 开关）** `[V]`：
   - **UI 层**：在 `settingsHandler.game_laps` 下拉首位（UI 索引 `0`）幂等插入 `"1 laps"`（8 → 9 项），原 `0..7` 后移至 UI 索引 `1..8`；
   - **存储层**：选 `"1 laps"` 写回 `_gameRaceLength = 8`，选原选项写回 `0..7`（老存档完全无漂移，卸载模块后也不破坏 `0..7` 语义）；
   - **消费层**：`GlobalVariables.GetRaceLengthSetting()` 遇到 `8` 时默认投影返回 `0`（安全复用 3 圈的油量、胎耗、安全车、进站策略与天气曲线）；仅在 `StandingsLogic.Awake` 上下文内将 `this.lapsCount[0]` 从 `3` 覆写为 `1`，在 `prerunHandler.setCorrectLabel` 临时把 `lapsLabels[0]` 换为 `"1 laps"` 后还原，并在 `prerunHandler.checkForChangedLaps` 内返回真实 `8` 以触发 `1 laps ↔ 3 laps` 切换时的赛前刷新。

---

## 2. 依据（研究）

基于 `Ala Mobile 8.1.0` 正式版（`versionCode 200155`）`libil2cpp.so` 反汇编与全节调用图扫描实证：

- **设置菜单下拉框与存取路径** `[V]`：
  - `settingsHandler.game_laps` 位于实例 `+0xB0`（`TMPro.TMP_Dropdown`），其当前选中值 `m_Value` 位于 `+0x130`；`List<OptionData>` 内部 `_items` 在 `+0x10`、`_size` 在 `+0x18`，`OptionData.m_Text` 在 `+0x10`。
  - `settingsHandler.Awake`（`0x1AA8B70`）初始化设置页；`settingsHandler.loadSettingsToMenu`（`0x1AA8F98`）读 `GlobalVariables.GetRaceLengthSetting()` 填 `game_laps.value`；`settingsHandler.acceptNewValues`（`0x1AA964C`）把 `game_laps.m_Value` 写入 `settingsValues._gameRaceLength` 并落盘。
- **比赛总圈数消费链** `[V]`：
  - `StandingsLogic.Awake`（`0x1A94A20`）先初始化 `int[] lapsCount` 并存入 `this+0x88`，仅 4 条指令后即调用 `GlobalVariables.GetRaceLengthSetting()`（`0x18F2E74`），随后按返回值索引 `lapsCount[ret]` 赋值有效比赛圈数 `effLaps`。因此在 `proxy_get_race_length_setting` 内检查 `_Thread_local g_cur_standings_logic` 时，`lapsCount` 已保证非空且长度 ≥ 1，直接修改 `lapsCount[0] = 1` 并返回 `0` 即可令整场正赛（含领奖台结算）精确为 1 圈。
- **赛前界面的显示与变化检测** `[V]`：
  - `prerunHandler.setCorrectLabel`（`0x1A9F588`）按 `GetRaceLengthSetting()` 索引 `this.lapsLabels`（`+0x180`，`string[]`）渲染赛前圈数标签；在调用原方法前把 `lapsLabels[0]` 临时替换为 `"1 laps"`（带 GC write barrier）并在返回后还原原字符串，避免破坏切换回 `"3 laps"` 时的标签。
  - `prerunHandler.checkForChangedLaps`（`0x1AA2EF0`）拿当前 `GetRaceLengthSetting()` 与缓存 `oldLaps` 比较；若此处也投影为 `0`，在 `1 laps` 与 `3 laps` 间切换时将误判为「未改变」而不刷新赛前标签，故通过 `_Thread_local g_in_check_changed_laps` 返回真实值 `8`。
- **实机验证（`MEIZU_20`，`Ala Mobile Pro 8.1.0 Fix 6` + `1.0.7 Alpha 1`，2026-12-23）** `[V]`：
  - 日志实证命中 `race_length: hooks installed (ok=1, base=...)` 与 `race_length: injected '1 laps' into settingsHandler.game_laps (options=9)`，进游戏「设置 → 玩法 → 比赛长度」可见首位 `1 laps`，实跑 1 圈正赛正常结算领奖台。

---

## 3. 实现（固化）

- **Native 模块**：[`native/src/race_length_hook.h`](../../native/src/race_length_hook.h) / [`native/src/race_length_hook.c`](../../native/src/race_length_hook.c)（经 `native/CMakeLists.txt` 编入 `libala-core.so`，由 `native/src/ala_core.c` `nativeInitRaceLength` 触发安装）。
- **Java/Kotlin 接线**：
  - [`app/src/main/kotlin/tools/alamobile/mod/offsets/OffsetTable.kt`](../../app/src/main/kotlin/tools/alamobile/mod/offsets/OffsetTable.kt)（10 个 8.1.0 `200155` 偏移常量，见 §6）；
  - [`app/src/main/kotlin/tools/alamobile/mod/NativeBridge.kt`](../../app/src/main/kotlin/tools/alamobile/mod/NativeBridge.kt)（`nativeInitRaceLength` + `initRaceLengthSafe`）；
  - [`app/src/main/kotlin/tools/alamobile/mod/AlaMobileModule.kt`](../../app/src/main/kotlin/tools/alamobile/mod/AlaMobileModule.kt)（主入口默认调用 `initRaceLengthSafe()`，用户定案不在模块界面加开关）。
- **日志特征串**：
  - 安装：`race_length: hooks installed (ok=1, base=0x...)`
  - 选项注入：`race_length: injected '1 laps' into settingsHandler.game_laps (options=9)`
  - 保存映射：`race_length: acceptNewValues ui=<u_idx> -> saved=<s_idx>`
  - 正赛生效：`race_length: StandingsLogic.Awake applied 1-lap override`

---

## 4. 已否决的方案

- **[X] 让 `GlobalVariables.GetRaceLengthSetting()` 直接向全部 31 处调用方返回新索引 `8`**：
  - 失败原因：`StandingsLogic.Awake`（`lapsCount[8]`）与 `prerunHandler.setCorrectLabel`（`lapsLabels[8]`）均为长度为 8 的定长数组，直接越界抛 `IndexOutOfRangeException`；`CommonUtilities.ComputeFuelToLoad` 落空返回 `0` 载油量。不要再试。
- **[X] 在 `settingsHandler.game_laps` 末尾追加而不做 UI↔存储映射，或在模块设置页额外暴露开关**：
  - 否决原因：用户明确要求「模块侧来改，不用在模块界面加什么开关，默认 Hook 就行」，且放首位（`1 laps` → `3 laps` → …）最贴合圈数升序直觉；存储侧保留 `0..7` 原编码 + `8` 哨兵可避免污染既有存档。

---

## 5. 待验证

- **[?]** 若用户在选中 `"1 laps"`（存盘 `_gameRaceLength = 8`）后彻底卸载模块、直接运行无模块原版游戏，原版 `settingsHandler.loadSettingsToMenu` 与 `StandingsLogic.Awake` 读到 `8` 的越界保护行为尚未实测（依赖卸载模块复测；当前单轨内置 NPatch 架构下无模块时游戏仍正常启动，用户只需在设置重新选择任意原版档位即可恢复）。

---

## 6. 升级检查清单（8.1.0 `200155` 基准）

游戏大版本升级时必须逐项核对以下 10 个方法 RVA 与 6 个字段偏移：

| 类型 | 符号 | `200155` 值 |
|---|---|---|
| Method | `settingsHandler.Awake` | `0x1AA8B70` |
| Method | `settingsHandler.loadSettingsToMenu` | `0x1AA8F98` |
| Method | `settingsHandler.acceptNewValues` | `0x1AA964C` |
| Method | `GlobalVariables.GetRaceLengthSetting` | `0x18F2E74` |
| Method | `StandingsLogic.Awake` | `0x1A94A20` |
| Method | `prerunHandler.setCorrectLabel` | `0x1A9F588` |
| Method | `prerunHandler.checkForChangedLaps` | `0x1AA2EF0` |
| Method | `TMPro.TMP_Dropdown.get_options` / `set_value` / `RefreshShownValue` | `0x329C7AC` / `0x329C820` / `0x329C4AC` |
| Field | `settingsHandler.game_laps` / `TMP_Dropdown.m_Value` | `+0xB0` / `+0x130` |
| Field | `StandingsLogic.lapsCount` / `prerunHandler.lapsLabels` | `+0x88` / `+0x180` |
| Field | `List<T>._items` / `_size` / `OptionData.m_Text` | `+0x10` / `+0x18` / `+0x10` |
