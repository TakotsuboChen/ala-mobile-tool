# ABS 模块控制笔记（工程向）

> 状态：**活跃** · 最后编纂：2026-12-30
> 一句话结论：ABS/TC 模块实现的控制机制、可调参数路径与升级验证清单（含 8.1.1 `IRDSWheel.usesABS` 移除改 hook `carModifier.get_PlayerUsesABS` 及 `IRDSWheel` 字段 `+0x8` 偏移变化）；引擎机制的科学结论见 `TECHNICAL_ANALYSIS.md` §2/§3。

> 文档规范见 [`docs/README.md`](../README.md)。


> 本文档承接 `TECHNICAL_ANALYSIS.md`（论文体逆向分析）中拆分出的**工程实现内容**：
> 模块当前的 ABS 控制方式、可调参数路径、以及升级游戏版本时的验证清单。
> 游戏引擎机制的科学结论（控制律、死代码判定、效果评估）见 TECHNICAL_ANALYSIS.md。
>
> 所有 RVA / 偏移 / 常数为 8.0.4 (200146) 专属。

---

### 8.1.1（`200156`）ABS / TC 结构重构适配（2026-12-30 `[V]`）

8.1.1 测试版在游戏原生「高级」设置中开放了官方线性踏板与 TC/ABS 开关，同时重构了 `IRDSWheel` 物理层：

- **`IRDSWheel` 新增 `HybridComponent hybrid @ 0x1C0`**：所有原 `>= 0x1C0` 字段整体后移 **`+0x8`**（影响 `pedal_hook.c`、`kerb_haptic.c` 与 `slip_feedback.c`）。
- **`IRDSWheel.usesABS (0x3CE)` 已被彻底删除**：改为在 `IRDSWheel.RoadForce` 内部调用 `carModifier.get_PlayerUsesABS`（8.1.1 RVA `0x17C91F0`）判定玩家车是否启用 ABS；ABS 滑移修正拆入独立方法 `IRDSWheel.ApplyBrakeSlipCorrection`，指令级指示灯拦截点迁至 `0x179A75C`（`OffsetTable.IRDS_WHEEL_ROADFORCE_ABS_WRITE`）。
- **模块控制与「不修改」语义升级**：
  - 模块内 TC 与 ABS 档位默认项由旧版「默认」更名为「**不修改**」，「最高（默认）」去掉括号改为「**最高**」；
  - `pedal_hook.c` 新增 `proxy_get_player_uses_abs` 拦截 `carModifier.get_PlayerUsesABS`：当 `abs_custom=0`（不修改）时透传游戏返回值并采样原生状态 `g_native_abs_enabled` 供围场上报；当 `abs_custom=1`（自定义档位含关闭）时强制按模块设置覆写；
  - 原生 TC 开关由游戏 `carModifier.TractionControlDynamicAssist`（`0x17C92AC`）直接写 `icinp->tcsEnable (+0xC6)`；模块 `tc_custom=0` 时在 `TractionFilter` 中不再强行覆盖原生关态，并逐帧采样 `tcsEnable` 供围场上报。

---

## 1. 模块当前的 ABS 控制方式（历史 8.0.4–8.1.0 档案）

native 层四层机制（`native/src/pedal_hook.c`），全部经 logcat 与实测验证：

### 层 1 — FixedUpdate 入口写 per-wheel usesABS

```c
// proxy_fixed_update() — pedal_hook.c
// ⚠️ 拦截判定用白名单 is_target_player_car（this == g_player_controller）。
// 旧版用 is_player_controller（0x108 字段探测），AI 车该字段可能非空，
// 会把 absEnable=false + usesABS=false 误写到 AI 车（与关 TC 波及 AI 同根因，
// 2026-08-27 修复）。
if (!g_config.enable_abs && is_target_player_car(this)) {
    write_bool_field(this, 0xC4, false);   // absEnable — 无读者，仅防御性保留
    void *wheels_arr = *(void **)((uintptr_t)this + 0x28);
    for (int i = 0; i < 4; i++) {
        void *wheel = *(void **)((uintptr_t)wheels_arr + 0x20 + i * 8);
        if (wheel != NULL) write_bool_field(wheel, 0x3CE, false);  // usesABS ← 真正生效
    }
}
```

### 层 2 — carController 入口双重保险

carController（FixedUpdate RVA + 0xA8，尾跳目标）入口再写同组字段。
carController 被独立调用（logcat 确认 proxy 触发），但它本身不含 ABS 逻辑——
写入生效靠轮子 `usesABS`。

### 层 3 — PlayerControls.Update 第三重保险

每帧再写一次 `absEnable` + `usesABS`。

### 层 4 — HandleABS 入口 hook（无效但保留）

hook 安装正常（配置链完整），但 `HandleABS` 是无调用者的死方法，永不触发。纯防御性保留。

### 禁用原理（对应技术解析 §3/§4）

```
模块写 usesABS = false
  → RoadForce 门控: usesABS==false 且 carModifier.playercar==true（玩家车）
    → 跳过 ABS 段 → tempBrakeF 保持 brakeFrictionTorque（满刹车扭矩上限）
      → 车轮锁死（用户实测确认："重刹轮子直接锁死，非常明显"）
```

---

## 2. 运行时可调参数路径（潜在功能）

基于反汇编确认的活跃字段，可作为未来的 ABS 强度/手感调节选项：

| 目标 | 字段（偏移） | 效果 |
|---|---|---|
| 等效关 ABS（另一种路径） | 写 `lowAbsDisableSpeed` = `fullAbsEnableSpeed` (0x410/0x414) 相同值 | 速度因子恒 0 → 跳过 ABS 段，无需写 usesABS |
| ABS 更早满强度 | 写大 `fullAbsEnableSpeed` (0x414) | 低速即满强度（更保护） |
| 缓解低速刹不住 | 抬高 `legacyLowBrakePressureFront/Rear` (0x3E4/0x3E8) | 提升低速压力下限（技术解析 §9.2 的 32% 上限问题） |
| 释放深度 | 写 per-wheel `rawBrakeBiasValue` (0x3E0) | 调 pulse 相位的刹车释放比例 |
| per-wheel 选择性 ABS | 按 `isFront` (0x2C4) 选择性写 `usesABS` (0x3CE) | 如只禁前轮/后轮 ABS |
| ABS 灯可视化 | 拦截 RoadForce 释放/管理写入指令（base+0x1A7B7DC）+ 该轮制动压力 0xF0 过滤 | **已实装**（2026-08-30，见 §2c）——旧"读 pulseBrakes"方案已废弃（0x408 是 25Hz 相位时钟非介入标志，车动即翻） |

**不建议**：滑移阈值 0.15 位于 `.rodata`（0x929A54），修改需改只读内存页，风险高。

### 2b. 档位实装定案（2026-08-28，工程要点）

ABS 档位已实装（设计全文见 `ABS_LEVEL_DESIGN.md`，机制实测见技术解析 §2.8.2 修正块），工程层只记实现要点：

- **注入点**：`proxy_fixed_update` 白名单分支，**覆写块（abs_apply_gear）必须排在 usesABS=false 关闭块之前**——基线捕获要求字段未被模块碰过，关闭路径先跑会污染 usesABS 基线。
- **usesABS 残留恢复（实机 bug 教训）**：关闭路径写 `usesABS=false` 后，游戏**永远不会自己写回**（原生唯一写者 Awake 装车写一次）——恢复方向必须模块自己实现：关闭时置 `g_abs_uses_taking_over`，enable_abs 回 true 后一次性恢复捕获基线。漏置位的表现：切到关闭后切回任何档位（含总开关回默认）都停在关闭状态。
- **通道结构（v6 修订，2026-08-29）**：b（干预强度，绝对值覆写）、usesABS（关闭/恢复）两条字段通道 + **制动压力 0xF0 重映射通道**（`abs_remap_brake_request`，proxy_fixed_update **orig 后**覆写 `wheel.brake(0xF0)`：ABS 段 `min(1, s·T_b·p_raw/F_base(v))` 饱和映射、跳过段线性 `p_raw·s`）。**T_b(0x88) 不再覆写**（v2 全局缩/v3 p₀ 同缩/v4 门控分流/v5 输入端线性缩放均被否决，演化史见 `ABS_LEVEL_DESIGN.md` §4 v6 条）——F_base 速度-上限曲线（100 km/h→2916、≥288→4500）**任何设置任何状态下逐位原生**，滑条只把行程 0-100% 重映射到 0-s·T_b、封顶在原生曲线。前后轮判定经 controller.wheelRL(0xB0)/wheelRR(0xB4) 引用比对（p₀ 取 0x3E8/0x3E4）。换车检测（wheels 数组指针变化）重置基线重捕（b 基线 per-car）。
- **运行时真值（ABSdiag 实测）**：前轮 `T_b=4500`（75×bias60）、后轮 `T_b=3000`（75×40）、`b=0.000`、uses 基线=1——与 SetBrakeBiasValues 计算式逐位吻合。档位定案（第三轮，2026-08-28）：高 0.40 / 中 0.60 / 低 0.80（方波平均 0.70/0.80/0.90），原厂 b=0（平均 0.50）。现行值以 `ModConfig.kt` AbsStrength 为单一事实源，标定史见 `ABS_LEVEL_DESIGN.md` §4。
- **制动压力 v6 实机验证（2026-08-29，abs_pressure=0.90）**：关 ABS 段全速域（343→10 km/h）`bp=0.900`、`tf=4500` 恒定 → 扭矩恒 4050（线性标尺成立）；开 ABS 段 `bp` 逐位吻合 `min(1, 4050/F_base(v))`——343 km/h 处 0.900（顶格 r=1）、255 处 0.910（饱和映射签名：≠线性 0.9）、187.6 km/h 处翻到 1.000（与解析交点 `2r−r²=0.9` → 188 km/h 精确命中），<188 段输出=原生封顶曲线本身。
- **0x3D4（currentBrakeBiasFront）读法未解**：float 读出 denormal≈0、int 读出 2049——非功能字段，abs_diag 已移除该列；bias 真值从 T_b 反推（4500/75=60）。
- **诊断**：`abs_diag_log`（白名单内限频 25 帧）——标定完可整段移除；⚠️ 旧记录"0x408 pulseBrakes 是真实介入标志"**已被 2026-08-30 实装证伪**——它是每帧无条件翻转的 25Hz 相位时钟（技术解析 §2.3.5），"介入标志"只是相对恒 false 的 absTriggered 而言的观测用途；介入可视化现走 §2c 指令拦截方案。
- **诊断日志残留注意**：abs_diag_log 的 rfHits 行（total/player/hitAge）是 TC/ABS 指示灯的诊断，标定完可一并移除。

### 2c. TC/ABS 介入指示灯实装定案（2026-08-30，工程要点）

UI/配置层见 README；此处只记信号链路的实机教训（四轮演化，每轮死法不同）：

- **最终方案（v5）**：`shadowhook_intercept_instr_addr` 拦截 RoadForce 内 `str s0,[x19,#0x3EC]` @ base+0x1A7B7DC（释放/管理写入——反汇编实证只有滑移超阈帧流经此处，普通写入点 0x1A7B768 每帧必经不可用）。回调读 x19=IRDSWheel，与 `g_player_controller+0x28` wheels[0..3] 指针比对过滤 AI 车，**再查该轮 brake(0xF0)>0.01**（物理效果过滤：ABS 调制段执行条件不含"正在刹车"，油门打滑也命中——不滤则起步红绿齐闪，实机实证）。命中记帧号 `g_abs_hit_seq = g_frame_seq`，查询出口 `age = seq - hit_seq ≤ 2` 判介入并叠 `g_frame_phase`（25Hz）闪烁。
- **⚠️ 回调体内严禁浮点操作（v6 死法，2026-08-30 实机两轮实证——本次拦截器顺带毁了 ABS 档位）**：被拦截指令要重放 s0（T×b 结果写 tempBrakeF）。`SHADOWHOOK_INTERCEPT_DEFAULT` 不保存 FPSIMD——回调里 `*(float*)(wheel+0xF0) > 0.01f` 的浮点比较经 s0 执行，污染重放值：pulse 泄压帧被写入垃圾（第一轮 DEFAULT 下垃圾=0xF0 归一化值 1.0/0.88…；第二轮改 `WITH_FPSIMD_WRITE_ONLY` 垃圾变 0.0——shadowhook 的 FPSIMD 保存/恢复路径恢复进的是零，**flags 补救同样不可信**）。pulse 泄压帧扭矩≈0 → 全泄压 → 方波平均恒 0.5×F_base = 原厂 b=0 行为，**ABS 档位全线失效、手感与"默认最高档"完全一致**。修复 = 回调零浮点：0xF0 过滤改 IEEE754 位型整数比较（`*(uint32_t*)(wheel+0xF0) > 0x3C23D70A`，正 float 位型与无符号整数同序），flags 回退 DEFAULT。验证法：反汇编回调不得出现 vmov/vldr/fcmp 等浮点指令（APK 内 so 实测通过）。**症状指纹**：tempBrakeF 是扭矩量纲（百~千级），日志出现 0~1.5 的小值即 FPSIMD 污染复发。
- **帧号方案是必须的（v3 死法）**：RoadForce 与 CC.FixedUpdate 是独立 MonoBehaviour 物理回调，Unity 不保证同帧先后——帧头清零方案被"RoadForce 先执行、FixedUpdate 后清零"每帧抹掉信号（灯恒灭，实机实证）。生产者记帧号、消费者判年龄，零同步点容忍任意顺序。
- **相位时钟必须单一写点（v4 死法）**：fixed_update 帧头翻一次 + traction_filter 写点再翻一次 = 每帧双重翻转抵消，写点读到相位恒 0 → TC 灯死。时钟收敛到 fixed_update 帧头唯一翻转点，其余只读。
- **TC 信号**：TractionFilter 削减判定（orig 返回 f < accel）&& g_frame_phase。TC 是连续 smoothstep 削减律无内建方波（技术解析 §3.4），直读必常亮；不能借 pulseBrakes 做时钟（ABS 关闭时 0x408 停翻）。
- **游戏无任何 ABS 介入信号字段**（复确认）：absTriggered(0xC8) 恒 false 死字段、HandleABS 零调用者、absEnable 僵尸——介入状态只存在于 RoadForce 控制流，指令级拦截是唯一精确信号源。0x929A54 = −0.15f（.rodata 阈值常数，file offset == VA 验证法：与 0x929E7C = −0.85f 已知常数交叉核对）。
- **诊断**：abs_diag_log 的 `rfHits total/player/hitAge` 三列——total 涨 player 不涨 = 玩家车过滤链断；total 不涨 = 拦截器未命中；hitAge 恒大 = 帧号链路断。标定完可整段移除。

---

## 3. 升级游戏版本时的验证清单

以下结论全部为 8.0.4 (200146) 专属，升级后必须重新验证：

1. `bl`/`b` 目标解码扫描 `HandleABS`（0x1A65258）——确认仍为死方法；
2. `#0x3CE`（usesABS）访问扫描——确认门控位置（预计仍在 `RoadForce`）；
3. `.rodata` 0x929A54 浮点值检查——确认阈值仍为 0.15；
4. 重新 dump IL2CPP 并更新 `OffsetTable.kt` / `offsets_sheet.csv`；
5. 实测：写 `usesABS=false` 后重刹是否锁死；
6. `SetBrakeBiasValues`（0x1762BF4）计算式复核——`T_b`（0x88）/`b`（0x3E0）派生关系是否仍成立；
7. `rawBrakeBiasValue`（0x3E0，b 绝对值覆写目标）访问扫描——确认无其他写者；
8. `T_b`（0x88）/`p₀`（0x3E4/0x3E8）与 `pulseBrakes`（0x408）偏移——制动压力重映射的 F_base 分母与介入标志依赖三者；
9. 实测：ABS 自定义档位写入生效（ABSdiag 读回 b/T_b 与档位预期一致）；
10. 实测：制动压力重映射 v6 语义（关 ABS 满踩 = s·T_b 平线；开 ABS 满踩 >188 km/h 平台 s·T_b、<188 贴原生 F_base；交点 `2r−r²=s` 解析核对）。
9. 实测：ABS 自定义档位写入生效（ABSdiag 读回 b/T_b 与档位预期一致）。

---

## 4. 分析工具链备忘

```bash
# 提取 libil2cpp.so（从共存版 APK）
unzip -o -q "安装包/Ala Mobile 8.0.4 Takotsubo 共存版.apk" "lib/arm64-v8a/libil2cpp.so"

# 反汇编（RVA == VA，可直接按地址）
NDK_OBJDUMP=~/android-sdk/ndk/26.1.10909125/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-objdump
$NDK_OBJDUMP -d --start-address=0x1A7B35C --stop-address=0x1A7BE44 lib/arm64-v8a/libil2cpp.so

# VA → file offset 需按 ELF program header 换算后读 .rodata 浮点常数
```

扫描脚本要点：
- `bl`/`b` 扫描：操作码 `w >> 26 ∈ {0x25, 0x05}`，目标 = PC + sext(imm26)×4；
- 偏移访问扫描：须同时覆盖 `(w & 0x3B800000) == 0x38000000`（含 ldrb/strb/SIMD）
  与 `add imm`（`(w & 0x7F800000) ∈ {0x11000000, 0x91000000}`）——
  初版扫描曾因掩码遗漏 `ldrb` 编码组（0x39xxxxxx）而系统性漏报；
- **地址域陷阱**（TC 分析时新发现）：全文件调用图扫描的目标必须换算到
  与指令同一地址域。该 so 代码段 `文件偏移 = VA − 0x4000`，`.rodata` 段
  `VA = 文件偏移`；直接拿 dump.cs 的 RVA 匹配"文件偏移 + imm×4"会系统性零命中
  （旧版 `find_bl.py` 即有此 bug，ABS 的死方法结论靠 proxy hook 无日志交叉验证才未翻车）；
- **浮点 ldr/str 的 imm12 缩放**：实际偏移 = imm12 << 2（float scale=4）。
  把 imm12 直接当偏移会大量误报（如 imm12=0x34 实为偏移 0xD0）；
  `ldrb`/`strb` 的 scale 为 1 不受影响；
- 双字访问漏报：相邻 float 字段可能被 `ldr d0`/`stur d0`（0xFD40xxxx/0xFC03xxxx）
  一次拷贝 8 字节（如 `SetPlayerSettings` 写 `TCLSlip`+`TCLminSPD`），
  单 float 偏移扫描看不见，须补 `0xFC`/`0xFD` 开头的 load/store 指令组；
- 命中点归属用 `script.json` 的方法地址表二分定位。

---

## 5. TC（牵引力控制）工程笔记

> 详细控制律与证据见 `TECHNICAL_ANALYSIS.md` §3。TC 与 ABS 相反：车辆级实现
> 是活代码（`TractionFilter` @ 0x1A64CE4，每物理帧经 `carController`+0xBC 调用）。

### 5.1 模块潜在的 TC 功能路径

| 目标 | 路径 | 要点 |
|---|---|---|
| TC 介入灯可视化 | 读 `tclTriggered` (0xCA) | **活跃字段**（每帧先复位后由削减动作置位），与 `absTriggered` 死字段不同 |
| TC 强度调节 | 写 `TCLSlip` (0x34) / `TCLminSPD` (0x38) | 被活跃读取；但会被 `SetPlayerSettings` 在设置变更时覆盖（双字写） |
| 阈值微调（等效） | 无需 hook——游戏设置 `tcl`/`tclMinSpd` 链有效 | 模块只需调游戏设置即可，增益有限 |
| TC 状态灯扩展 | 读 `escTriggered` (0xC9) | ESC 介入标志，同样活跃 |

### 5.2 关 TC 的陷阱（模块已有实现，此处是原理注解）

**直接写 `tclEnable` (0xC6) = false 无效**。玩家车的该字段被
`carModifier.Update` → `TractionControlDynamicAssist`（0x176935C，仅玩家车调用）
每帧重算：先无条件写 true，再按条件写 false（条件写 false 被 singleton 谓词
双重门控，正常赛道不生效——旧"高速 > 22 m/s 关闭"结论已修正为维修区限速器，
见 `TC_LEVEL_DESIGN.md` §2b）。
写 false 后下一物理帧即被覆盖。

**模块现行实现**（`pedal_hook.c` 的 `proxy_traction_filter`，已实测生效）：
hook `TractionFilter` 入口，TC 关闭时直接 `return accel` 不调 orig——
完全绕过游戏削减逻辑，不依赖任何字段状态。与 `carController` 的补偿合成
数学兼容：返回原值 → 削减量 Δ = 0 → `actualInputTorque = τ`（无副作用）。

> ⚠️ **玩家车判定必须是白名单比对**（`is_target_player_car`，
> `this == g_player_controller`），不能用 `is_player_controller`（0x108
> 字段探测）做拦截判定。AI 车的 `playerControls` (0x108) 可能非空，实测
> 曾导致关 TC 波及全部 AI（AI 无 TC 保护 → 打滑失控 → 失误率暴增）。
> `TractionFilter` 是每辆车每物理帧的必经路径，误判必现；setter 路径 AI
> 未必经过，所以油门修复后此缺陷潜伏到 TC hook 上线才暴露。拦截类 hook
> 一律白名单；`is_player_controller` 只用于 setter 透传的宽松过滤和野指针
> 二次校验。

其他理论路径（均未采用）：
1. hook `TractionControlDynamicAssist` 直接 return——会跳过其中的圈速无效化
   逻辑（`PlayerGotOutOfTrack` → `InvalidateLap`），有副作用；
2. 临时改写实例 `tclEnable` 再恢复——比现行方案复杂且需处理重入，无收益。

### 5.3 TC 行为速查（实测对照用）

- 生效车速区间：**全速域活跃**（正常赛道行驶 tclEnable 恒为 true；旧"3.6–79 km/h"中的 79 km/h 上限实为维修区限速器，低速端由 TC 时机档 minSPD 门控管辖，见 `TC_LEVEL_DESIGN.md` §2b）；
- 空挡（gear == 1，UI 显示 N）直通豁免；UI 显示的"1 挡"是 gear==2，起步期间 TC 正常活跃（§2b 反汇编修正）；
- 满削减保留 15% 油门（`c_T` = −0.85，`.rodata` @ 0x929E7C，只读不建议改）；
- 判据是**综合滑移指标** W = max(|slipRatio/maxSlip|, |slipAngle/maxAngle|)，
  纵向滑移与横向侧偏都会触发，不限于驱动轮空转；
- 移动端松油门回落斜率在 `drivetrain.slipRatio`（0xCC，驱动轮聚合）≥ 0.2 时
  切换为更快的 `throttleReleaseTimeTraction`——手感上"TC 激活时松油门更灵"。