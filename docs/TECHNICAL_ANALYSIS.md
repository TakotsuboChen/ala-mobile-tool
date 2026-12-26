# Ala Mobile 技术解析

> 对 Ala Mobile（`com.Vince.AlamobileFormula`）游戏引擎各子系统的逆向工程分析，
> 涵盖车辆动力学、空气动力学、驾驶辅助系统（ABS/TC/ESC）、DRS 等。
>
> 分析基于 IL2CPP dump（v8.0.4 / versionCode 200146）的字段布局与方法签名，
> 以及 **`libil2cpp.so` 的 ARM64 指令级反汇编**与模块原生钩子的运行时交叉验证。
>
> **文档范围**：本文按子系统分篇，随逆向进度陆续补充。
> 篇章编号按成篇追加顺序分配（详见总目录），当前已完成 ABS 篇、
> 车辆动力学（TC / ESC / 转向辅助）篇、计时赛圈速/赛道识别篇、
> `8.1.0` DLC 赛道与涂装机制篇；
> 空气动力学与 DRS、传动与多线程轮子物理为规划中的占位篇目（见各篇导语）。
>
> **版本适用性**：本文 §1–§4 RVA / 字段偏移 / 常数地址为 8.0.4 (200146) 基线；
> §5–§6 新增篇章以 8.1.0 (200151) 为基线，§5 已附 8.1.0 Beta 2 (200153) 核验与官方修复实证。升级目标版本时须按各篇验证清单重新验证。

---

## 总目录

> 篇章编号按**成篇追加顺序**分配（共享方法篇固定为 §1），不预设规划篇章的编号与顺序；
> 新篇章完成后追加于文末并取下一个可用编号，已有篇章编号不变。

- **共享方法篇**：[1　研究方法与证据体系](#1研究方法与证据体系)
- **已完成**：
  - [2　ABS 防抱死制动系统](#2abs-防抱死制动系统)
  - [3　车辆动力学：TC / ESC / 转向辅助](#3车辆动力学tc--esc--转向辅助)
  - [4　计时赛圈速与赛道识别](#4计时赛圈速与赛道识别)
  - [5　8.1.0 DLC 赛道加载与重开崩溃竞态](#5810-dlc-赛道加载与重开崩溃竞态)
  - [6　8.1.0 涂装与头盔材质及运行期重载机制](#6810-涂装与头盔材质及运行期重载机制)
- **规划中**（顺序与编号待成篇时确定）：
  - 空气动力学与 DRS
  - 传动与多线程轮子物理
- **附录**：[A　ABS 篇证据置信度矩阵](#附录-aabs-篇证据置信度矩阵) · [B　ABS 篇关键常数与地址表](#附录-babs-篇关键常数与地址表) · [C　TC/ESC 篇证据置信度矩阵](#附录-ctcesc-篇证据置信度矩阵) · [D　TC/ESC 篇关键常数与地址表](#附录-dtcesc-篇关键常数与地址表) · [E　圈速篇证据置信度矩阵](#附录-e圈速篇证据置信度矩阵) · [F　圈速篇关键常数与地址表](#附录-f圈速篇关键常数与地址表) · [G　DLC 重开篇证据置信度矩阵](#附录-gdlc-重开篇证据置信度矩阵) · [H　DLC 重开篇关键地址表](#附录-hdlc-重开篇关键地址表) · [I　涂装重载篇证据置信度矩阵](#附录-i涂装重载篇证据置信度矩阵) · [J　涂装重载篇关键地址表](#附录-j涂装重载篇关键地址表)

---

# 1　研究方法与证据体系

> 本部分为全部篇章共享的方法论。各篇结论的可信度判定均以此为准。

## 1.1 数据来源与工具链

1. 从游戏 APK 提取 `libil2cpp.so`（arm64-v8a）；
2. 以 Il2CppDumper 输出（`dump.cs`、`script.json`）获取类型布局与方法地址表
   （该 so 中 RVA = VA；代码段文件偏移 = VA − 0x4000，`.rodata` 段 VA = 文件偏移，
   两者不可混用——全文件调用图扫描必须统一到同一地址域，否则系统性零命中）；
3. 使用 `llvm-objdump`（NDK 26.1.10909125）按地址区间反汇编目标方法；
4. 解析 ELF program header 将 VA 映射到文件偏移，读取 `.rodata` 浮点常数池。

## 1.2 指令级扫描技术

对全文件（60 MB）按 4 字节对齐枚举机器字并解码：

- **调用图重建**：枚举所有 `bl`（操作码 `100101`）与 `b`（`000101`）指令，
  解码 26 位有符号立即数得到跳转目标，用以**证明某方法无调用者**（死方法）；
- **偏移访问扫描**：枚举所有无符号立即数偏移的 `ldr`/`str`/`ldrb`/`strb`/`ldp`
  及 `add imm12` 指令，解码立即数并与字段偏移匹配，定位**字段的全部读者与写入者**；
  掩码须覆盖 SIMD 与字节访问编码（`0xBD40xxxx` / `0x394F3A68` 等），
  否则会系统性漏报 `ldrb`/`strb`（初版扫描曾因掩码遗漏 `0x39` 编码组而误判 `usesABS` 无读者）；
- **常数提取**：经 ELF program header 将 VA 映射到文件偏移后读取 `.rodata` 浮点池。

## 1.3 证据分级

- **[V]** — 已验证：ARM64 反汇编指令级证据，或原生钩子的运行时验证；
- **[?]** — 推断：基于字段名与类型，未经反汇编确认；
- **[X]** — 已证伪：与反汇编证据直接矛盾。

交叉验证来源：(a) 模块原生钩子的 logcat 触发记录；(b) 用户实测现象。
静态结论与二者一致的部分标注 [V]。

---

# 2　ABS 防抱死制动系统

> 本篇回答两个问题：该游戏的 ABS 在运行时**由哪段代码、以何种算法执行**；
> 该算法的**实际控制效果**——是帮助玩家将轮胎滑移维持在最大抓地力极限
> （理想滑移伺服），还是存在显著的抓地力冗余（辅助过度）。

## 2.1 符号约定

| 符号 | 字段（偏移） | 含义 |
|---|---|---|
| $`T_b`$ | `brakeFrictionTorque` (0x88) | 制动摩擦扭矩上限 |
| $`p_{\mathrm{brake}}`$ | `wheel.brake` (0xF0) | 车辆级刹车输入，$`\in[0,1]`$ |
| $`\sigma`$ | `slipRatio` (0x104) | 归一化接地点滑动速度（§2.4） |
| $`\alpha`$ | `slipAngle` (0x170) | 侧偏角 |
| $`\alpha_{\max}`$ | `maxAngle` (0x1AC) | 峰值侧偏角 |
| $`s_{\max}`$ | `maxSlip` (0x1A8) | 动态峰值滑移（仅视觉/声音使用） |
| $`b`$ | `rawBrakeBiasValue` (0x3E0) | 制动偏置（序列化值） |
| $`p_0`$ | `legacyLowBrakePressureF/R` (0x3E4/0x3E8) | 低速压力下限（序列化值） |
| $`s_{\mathrm{ABS}}`$ | `usesABS` (0x3CE) | per-wheel ABS 门控 |
| $`\pi`$ | `carModifier.playercar` (0x9C) | 玩家车标志 |
| $`\lambda`$ | `ABSSlip` (0x30) | ABS 容差因子（死字段） |
| $`k_P`$ | `kP` (0x40C) | 连续衰减增益（恒为 0） |
| $`\Delta t`$ | — | 物理帧时长 $`= 1/50\,\mathrm{s}`$ |

## 2.2 ABS 控制架构

### 2.2.1 核心发现：车辆级 ABS 是死代码

游戏物理基于第三方 Unity 车辆物理库 **IRDS Car Physics**（`IRDS*` 命名空间），
游戏作者在其之上进行了深度修改。库的原始设计保留了完整的车辆级 ABS
（`IRDSCarControllInput.HandleABS()` 与 `absEnable`/`ABSSlip`/`absTriggered` 字段簇），
但**该层级在运行时从未执行**。唯一活跃的 ABS 实现位于轮子物理的
`IRDSWheel.RoadForce()` 中。

```mermaid
flowchart TB
    subgraph VEH["车辆级 IRDSCarControllInput（死代码层）"]
        HA["HandleABS() @ 0x1A65258"]
        DL["ApplyDiffLockABS() @ 0x1A653D0"]
        AE["absEnable (0xC4)"]
        AS["ABSSlip (0x30)"]
        AT["absTriggered (0xC8)"]
    end

    subgraph LIVE["活跃执行层"]
        CC["carController() @ 0x1A645CC<br/>actualBrake ← _brake（玩家刹车输入直通）<br/>TC / ESC / SteerHelp / 换挡<br/>无任何 ABS 逻辑 [V]"]
        RF["RoadForce() @ 0x1A7B35C<br/>滑移检测 + 方波调制<br/>（ABS 唯一执行体）"]
    end

    HA -->|"无调用者"| Z1["死方法"]
    DL -->|"无调用者"| Z1
    AE -->|"无物理读者"| ZF["僵尸字段"]
    AS --> ZF
    AT -->|"唯一写入者已死，恒为 false"| ZF

    FU["FixedUpdate() @ 0x1A64524<br/>更新 bodyVelocity / carSpeed"] -->|"尾跳 b"| CC
    CC -->|"遍历 wheels[4]:<br/>wheel.brake (0xF0) ← actualBrake"| RF
```

### 2.2.2 死代码判定方法

对整个 `libil2cpp.so`（60 MB）枚举全部 ARM64 `bl`/`b` 指令并解码跳转目标（§1.2）：

| 检索目标 | 命中数 | 结论 |
|---|---|---|
| 跳转至 `HandleABS` (0x1A65258) | **0** | 死方法 [V] |
| 跳转至 `ApplyDiffLockABS` (0x1A653D0) | **0** | 死方法 [V] |
| IRDS 物理类代码中访问 `absEnable` (0xC4) | 0（除 `HandleABS` 自身） | 僵尸字段 [V] |
| 写入 `absTriggered` (0xC8) | 0 | 恒为 false [V] |
| 访问 `brakeReducerMultiplier` (0x388) | 0 | 死字段 [V] |
| 写入 `kP` (0x40C) | 0 | 恒为 0 [V] |

值得强调的是早期分析的错误归因：**"HandleABS 被编译器内联至 carController"不成立**。
反汇编表明 `carController` 不含任何 ABS 逻辑（无 `slipRatio`、`maxSlip`、`usesABS` 访问）；
`HandleABS` 拥有完整的方法体却无调用者——hook 从不触发的真实原因是
IL2CPP 保留死方法体，而非内联。

死代码判定的工作流（可复现，方法细节见第一部分 §1.2）：

```mermaid
flowchart TD
    A["枚举全文件 4 字节对齐机器字"] --> B["解码 bl / b 指令<br/>26 位有符号立即数 → 跳转目标"]
    B --> C{"目标 == HandleABS (0x1A65258) ?"}
    C -->|"命中"| D["记录调用者方法"]
    C -->|"不命中"| C
    C -.->|"扫描完毕，命中 = 0"| E["结论：无调用者 → 死方法"]
    F["同理：偏移访问扫描<br/>absEnable 0xC4 / ABSSlip 0x30"] -->|"读者 = 0（除死代码）"| G["结论：僵尸字段"]
```

### 2.2.3 调用链

```mermaid
flowchart TD
    U["Unity 引擎物理帧（50 Hz）"] --> FU["IRDSCarControllInput.FixedUpdate()"]
    FU -->|"bodyVelocity ← body.velocity<br/>carSpeed ← abs(velocity.z)"| CC
    CC["carController()"]
    CC --> C1["actualBrake (0x170) ← _brake (0x178)"]
    CC --> C2["TractionFilter() — TC"]
    CC --> C3["escFilter() — ESC"]
    CC --> C4["SteerHelp()"]
    CC --> C5["遍历 wheels[4]:<br/>stp {actualBrake, steering} → wheel.brake (0xF0)"]
    C5 --> RF["（独立的轮子物理世界）<br/>IRDSWheel.RoadForce()<br/>含全部 ABS 逻辑"]
    RF --> CF["CombinedForce() — Pacejka 轮胎力"]
```

关键结构事实 [V]：`FixedUpdate` 以**尾跳**（`b 0x1A645CC`）进入 `carController`，
这解释了二者 RVA 差值恒为 0xA8 的现象；`carController` 将车辆级刹车输入
（$`p_{\mathrm{brake}} \in [0,1]`$）广播至四轮，随后**每轮独立**在 `RoadForce` 中执行 ABS 调制。

单个物理帧（20 ms）内的执行时序：

```mermaid
sequenceDiagram
    participant CC as carController
    participant WH as IRDSWheel (×4)
    participant RF as RoadForce (ABS 执行体)
    CC->>WH: wheel.brake ← actualBrake（刹车输入 0~1）
    loop 每物理帧（50 Hz）
        RF->>RF: 速度因子 / 压力上限 / 摩擦圆权重
        RF->>RF: pulseBrakes 翻转（25 Hz 方波）
        alt 滑移超阈（> 0.15）且 pulse 帧
            RF->>WH: tempBrakeF = base × b（释放相位）
        else 滑移超阈且非 pulse 帧
            RF->>WH: tempBrakeF = base（kP = 0，无削减）
        else 未超阈
            RF->>WH: tempBrakeF = base
        end
        RF->>WH: 制动扭矩 = tempBrakeF × brakePressure
    end
```

### 2.2.4 `usesABS`：唯一活跃门控及其写入路径

```mermaid
flowchart LR
    SC["IRDSWheel.SettingsChanged()<br/>@ 0x1A79960"] -->|"条件链默认分支"| UA["usesABS (0x3CE)<br/>运行时为 true [V]"]
    SC -.->|"无直接调用者，<br/>经委托间接触发 [?]"| UA
    UA -->|"ldrb — 唯一读者"| RF["RoadForce() 门控"]
```

`SettingsChanged` 的判定逻辑 [V]：读某静态单例链
（`[static+0xB8] → obj`），当 `[obj+0xA0] == NULL`、或 `[obj+0xA0]+0x74 ≠ 1`、
或 `[obj+0xB8]+0x48 == 0` 时写 `usesABS = true`；仅三者同时不满足才写 `false`。
由"模块将 `usesABS` 置 false 后玩家车 ABS 立即消失"的实测 [V] 反推：
运行时玩家车 `usesABS` 必为 `true`，即默认分支。该方法的触发时机（委托/事件）未验证 [?]。

## 2.3 ABS 控制律的形式化描述

以下全部来自 `RoadForce`（0x1A7B35C–0x1A7BE44，约 700 条指令）的逐行反汇编解读 [V]。

控制信号的完整数据流（各符号定义见 §2.1）：

```mermaid
flowchart LR
    V["车速模长 ‖v‖"] --> A["速度因子<br/>（÷13.89 截断）"]
    V --> R["速度比 r<br/>（÷80 截断）"]
    R --> PB["压力上限<br/>两段插值"]
    ANG["侧偏角 / 峰值侧偏角"] --> OM["摩擦圆权重"]
    BIAS["rawBrakeBiasValue b"] --> OM
    BIAS --> REL
    SIG["slipRatio σ"] --> TH{"滑移超阈（> 0.15）?"}
    A --> MOD["方波调制"]
    PB --> MOD
    OM --> MOD
    TH -->|"pulse 帧"| M1["× b（释放）"]
    TH -->|"非 pulse 帧"| M2["× 1（kP ≡ 0）"]
    TH -->|"未超阈"| M2
    M1 --> TAU["制动扭矩 τ"]
    M2 --> TAU
    IN["刹车输入"] --> TAU
```

### 2.3.1 门控条件

设 $`\alpha_v`$ 为速度因子（§2.3.2），则 ABS 调制段被激活当且仅当：

```math
\text{active} \;\Longleftrightarrow\;
\bigl(s_{\mathrm{ABS}} \;\wedge\; \alpha_v > 0\bigr)
\;\vee\;
\bigl(\neg s_{\mathrm{ABS}} \;\wedge\; \neg\pi \;\wedge\; \alpha_v > 0\bigr)
```

即：玩家车（$`\pi = \text{true}`$）必须 $`s_{\mathrm{ABS}} = \text{true}`$；
AI 车无视 `usesABS` 强制参与。

```mermaid
flowchart TD
    A["RoadForce 每物理帧"] --> B{"usesABS ?"}
    B -->|"true"| C{"速度因子 > 0 ?"}
    B -->|"false"| D{"playercar（玩家车标志）?"}
    D -->|"true（玩家车）"| S["跳过 ABS 段<br/>满刹车扭矩上限"]
    D -->|"false（AI 车）"| E["执行 ABS 调制"]
    C -->|"> 0"| E
    C -->|"≤ 0（低速）"| S
    E --> F["pulseBrakes 翻转 → 25 Hz 方波<br/>滑移超阈时施加释放相位"]
```

`pulseBrakes` 的两态状态机（翻转由物理帧驱动，无任何条件分支）：

```mermaid
stateDiagram-v2
    direction LR
    state "非释放相位：扭矩 = base" as P0
    state "释放相位：扭矩 = base × b" as P1
    [*] --> P0
    P0 --> P1: 下一物理帧（20 ms）
    P1 --> P0: 下一物理帧（20 ms）
```

### 2.3.2 速度因子

```math
\alpha_v \;=\; \mathrm{clamp}_{[0,1]}\!\left(\frac{\lVert\mathbf{v}\rVert - v_{\mathrm{low}}}{v_{\mathrm{full}} - v_{\mathrm{low}}}\right)
\;=\; \mathrm{clamp}_{[0,1]}\!\left(\frac{\lVert\mathbf{v}\rVert}{13.89}\right)
```

其中 $`v_{\mathrm{low}} = 0`$（`lowAbsDisableSpeed`，无写入者）、$`v_{\mathrm{full}} = 13.89\,\mathrm{m/s}`$
（`fullAbsEnableSpeed`，构造函数常数 0x415E3D71）。
即 50 km/h 以上 ABS 满强度，低于此速度按比例线性减弱 [V]。

```mermaid
xychart-beta
    title "速度因子随车速线性上升，50 km/h 起恒为 1"
    x-axis "车速 (m/s)" 0 --> 20
    y-axis "速度因子" 0 --> 1.1
    line [0.0, 0.036, 0.072, 0.108, 0.144, 0.18, 0.216, 0.252, 0.288, 0.324, 0.36, 0.396, 0.432, 0.468, 0.504, 0.54, 0.576, 0.612, 0.648, 0.684, 0.72, 0.756, 0.792, 0.828, 0.864, 0.9, 0.936, 0.972, 1.0, 1.0, 1.0, 1.0, 1.0, 1.0, 1.0, 1.0, 1.0, 1.0, 1.0, 1.0, 1.0]
```

### 2.3.3 组合摩擦圆权重（侧向让渡）

```math
\gamma = \mathrm{clamp}_{[0,1]}\!\left(1 - \frac{|\alpha|}{\alpha_{\max}}\right),
\qquad
\beta = \mathrm{clamp}_{[0,1]}\!\left(\frac{b}{0.3}\right),
\qquad
\Omega = \gamma + \beta\,(1-\gamma)
```

其中 $`\gamma`$ 度量侧向余量（侧偏角越接近峰值，纵向可用余量越少），
$`\beta`$ 为以硬编码常数 $`0.3`$ 归一化的制动偏置因子。
该权重实现**组合滑移管理**：侧滑增大时主动让渡纵向刹车力给侧向抓地，
属于对摩擦圆的合理利用而非冗余。

### 2.3.4 速度相关的刹车压力上限

```math
r = \mathrm{clamp}_{[0,1]}\!\left(\frac{\lVert\mathbf{v}\rVert}{80}\right)
```

其中 $`80`$ 为 `tempRearBrakeBalancerSpeed` 的构造函数默认值。

```math
p_{\mathrm{lim}} = p_0 + r\,(T_b - p_0)
```

```math
F_{\mathrm{base}} \;=\; p_{\mathrm{lim}} + r\,(T_b - p_{\mathrm{lim}})
\;=\; p_0 + (2r - r^2)\,(T_b - p_0)
```

即两段线性插值逼近满压上限。$`r \to 1`$（$`\ge 80\,\mathrm{m/s}`$）时 $`F_{\mathrm{base}} \to T_b`$；
低速时 $`F_{\mathrm{base}}`$ 显著低于 $`T_b`$。
$`p_0`$ 取驱动轮的 `legacyLowBrakePressureRear` 或非驱动轮的 `legacyLowBrakePressureFront`。

### 2.3.5 脉冲方波与滑移调制

`pulseBrakes` (0x408) 在 ABS 段内**每帧无条件翻转**
（`ldrb` → `eor w8, w8, #1` → `strb`），在 50 Hz 物理帧下构成 **25 Hz 方波、50% 占空比**。

```math
T \;=\;
\begin{cases}
F_{\mathrm{base}}\,\Omega, & |\sigma| \le 0.15 \\[4pt]
F_{\mathrm{base}}\,\Omega\cdot b, & |\sigma| > 0.15 \;\wedge\; \text{pulse} \\[4pt]
F_{\mathrm{base}}\,\Omega\cdot\Bigl(1 - \alpha_v\,\kappa\,k_P\,\bigl(|\sigma| - 0.15\bigr)\,\Delta t\Bigr), & |\sigma| > 0.15 \;\wedge\; \neg\,\text{pulse}
\end{cases}
```

其中 $`\kappa`$ 为驱动轮偏置派生因子（$`s_8`$），且 $`k_P \equiv 0`$（无写入者，§2.2.2），
故第三分支恒等于 $`F_{\mathrm{base}}\,\Omega`$——**非释放相位不存在连续比例抑制**。

```mermaid
xychart-beta
    title "制动扭矩方波调制时序（示意：释放相位深度取 0.5）"
    x-axis "物理帧序号" [0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11]
    y-axis "归一化制动扭矩" 0 --> 1.2
    bar [1.0, 0.5, 1.0, 0.5, 1.0, 0.5, 1.0, 0.5, 1.0, 0.5, 1.0, 0.5]
```

最终制动扭矩合成：

```math
\tau_{\mathrm{brake}} \;=\; T \cdot p_{\mathrm{brake}}
```

无 ABS 路径下为 $`\tau_0 = T_b \cdot p_{\mathrm{brake}}`$。

### 2.3.6 控制律汇总

```text
输入: p_brake (车辆刹车输入), σ, α, ‖v‖, pulse 状态
输出: τ_brake

1  T_temp ← T_b                          # 满刹车扭矩上限
2  α_v ← clamp01(‖v‖ / 13.89)
3  if ¬active(§2.3.1) then τ ← T_temp · p_brake; return
4  r      ← clamp01(‖v‖ / 80)
5  Ω      ← γ + β(1 − γ)                  # §2.3.3
6  F_base ← p_0 + (2r − r²)(T_b − p_0)    # §2.3.4
7  pulse  ← ¬pulse
8  if |σ| > 0.15 then
9      if pulse then T ← F_base·Ω·b
10     else          T ← F_base·Ω·(1 − α_v·κ·k_P·(|σ|−0.15)·Δt)   # k_P ≡ 0
11 else T ← F_base·Ω
12 return τ_brake ← T · p_brake
```

## 2.4 slipRatio 的语义分析

来自 `IRDSWheel.SlipRatio()`（0x1A7B244）的反汇编：

```math
\sigma \;=\;
\frac{-v_{L,z}}{\max\bigl(\lVert\mathbf{w}\rVert,\,1\bigr)}
\;\cdot\;
\mathrm{clamp}_{[0,1]}\!\left(\frac{c\,\bigl|v_{\mathrm{local},z}\bigr|}{8\,\Delta t}\right),
\qquad c = 0.02,\;\; \Delta t = \tfrac{1}{50}
```

- $`v_L`$（0x24C）：接地点相对地面的局部滑动速度（自由滚动 $`\approx 0`$，锁死 $`\approx -\lVert\mathbf{v}\rVert`$）；
- $`\lVert\mathbf{w}\rVert`$ 为轮速矢量模长（参数），低速由 $`\max(\cdot, 1)`$ 兜底；
- 低速衰减因子 $`\mathrm{clamp}_{[0,1]}(|v_{\mathrm{local},z}|\cdot 0.125)`$：$`v_{\mathrm{local},z} < 8\,\mathrm{m/s}`$ 时按比例压缩 $`\sigma`$，抑制低速误触发。

```mermaid
xychart-beta
    title "低速衰减因子：接地点局部速度低于 8 m/s 时按比例压缩滑移值"
    x-axis "接地点局部速度 (m/s)" 0 --> 9.6
    y-axis "衰减因子" 0 --> 1.1
    line [0.0, 0.025, 0.05, 0.075, 0.1, 0.125, 0.15, 0.175, 0.2, 0.225, 0.25, 0.275, 0.3, 0.325, 0.35, 0.375, 0.4, 0.425, 0.45, 0.475, 0.5, 0.525, 0.55, 0.575, 0.6, 0.625, 0.65, 0.675, 0.7, 0.725, 0.75, 0.775, 0.8, 0.825, 0.85, 0.875, 0.9, 0.925, 0.95, 0.975, 1.0, 1.0, 1.0, 1.0, 1.0, 1.0, 1.0, 1.0, 1.0]
```

**语义**：$`\sigma`$ 是归一化的接地点滑动速度——完全锁死时 $`\approx 1.0`$，自由滚动时为 0。
它与经典滑移率 $`(\omega r - v)/v`$ 同向不同式，但数量级等效：
**阈值常数 $`0.15`$ 等效于经典滑移率约 15%**。

## 2.5 轮胎模型与 ABS 的解耦

### 2.5.1 Pacejka 轮胎力模型

`IRDSWheel` 持有 `a[]`(0xB0)、`b[]`（0xC8）、`cCoefficients`（0xE0）系数组，
配合 `PseudoAtan`（0x1A7D91C）实现 Pacejka 魔术公式：

```math
F_x \;=\; D\,\sin\!\Bigl(C\,\arctan\!\bigl(B\,\sigma - E\,\bigl(B\,\sigma - \arctan(B\,\sigma)\bigr)\bigr)\Bigr)
```

相关方法：`CalcLongitudinalForce`（0x1A78EC0）、`CalcLateralForce`（0x1A79050）、
`CombinedForce`（0x1A79314）、`InitSlipMaxima`（0x1A796CC）、`UpdateMaxSlips`（0x1A7D020）。

### 2.5.2 `maxSlip` 动态峰值系统及其用途边界

`InitSlipMaxima` 构建 100 点"载重 → 峰值滑移"查找表（`slipR[]`/`slipA[]`，0x2A0/0x2A8），
`UpdateMaxSlips` 依据当前 `normalForce` 插值更新 $`s_{\max}`$。

然而对 $`s_{\max}`$ (0x1A8) 的**全部读者**扫描结果为：

| 读者 | 用途 |
|---|---|
| `IRDSCarVisuals.TireModelVisuals` 等 | 打滑烟尘、轮胎形变视觉 |
| `IRDSSoundController`（`CreateTireBumpSound` 等） | 打滑 / ABS 音效 |
| `InGameUIManager` 等 | UI |

**没有任何 ABS 控制代码读取 $`s_{\max}`$**——轮胎模型的动态峰值与 ABS 完全解耦 [V]。
ABS 使用的是与工况无关的编译期常数 $`0.15`$。
二者仅在"典型工况"下数值巧合地接近；载荷/胎温偏移时，ABS 工作点将系统性偏离真实峰值。

```mermaid
xychart-beta
    title "归一化纵向力—滑移曲线（Pacejka 简化式示意，非实测）与阈值 0.15 的相对位置"
    x-axis "σ" 0 --> 0.6
    y-axis "Fx (归一化)" 0 --> 1.1
    line [0.0, 0.196, 0.379, 0.54, 0.673, 0.778, 0.857, 0.914, 0.953, 0.978, 0.992, 0.999, 1.0, 0.997, 0.991, 0.983, 0.974, 0.964, 0.954, 0.943, 0.932, 0.922, 0.912, 0.902, 0.892, 0.882, 0.873, 0.864, 0.856, 0.848, 0.84, 0.832, 0.825, 0.818, 0.811, 0.805, 0.799, 0.793, 0.787, 0.782, 0.776, 0.771, 0.766, 0.762, 0.757, 0.753, 0.748, 0.744, 0.74, 0.736, 0.733, 0.729, 0.726, 0.722, 0.719, 0.716, 0.713, 0.71, 0.707, 0.704, 0.701]
```

示意曲线的峰值置于 $`\sigma \approx 0.12`$：阈值 $`0.15`$ 位于**峰后下降段**——
ABS 介入时轮胎通常已经越过峰值，控制器通过方波将滑移拉回，而非将工作点伺服锁定于峰值。

## 2.6 僵尸代码与僵尸字段

以下均经全文件指令级扫描确认 [V]：

| 名称 | 位置 | 状态 | 证据 |
|---|---|---|---|
| `HandleABS()` | 0x1A65258 | 死方法 | 全文件 bl/b 扫描 0 命中；模块钩子从不触发 |
| `ApplyDiffLockABS()` | 0x1A653D0 | 死方法 | 全文件 bl/b 扫描 0 命中（差速锁 ABS 未实现于运行时） |
| `absEnable` (0xC4) | CarControllInput | 无物理读者 | 仅死代码读取 |
| `ABSSlip` (0x30) | CarControllInput | 无物理读者 | `IRDSAerodynamicResistance.Execute` 调 `SetABSSlip` 写入，写入无效 |
| `absTriggered` (0xC8) | CarControllInput | 恒 false | 唯一写入者已死；`RoadForce` 读取它决定轮速积分分支（恒走积分路径） |
| `brakeReducerMultiplier` (0x388) | IRDSWheel | 死字段 | 全文件零访问 |
| `kP` (0x40C) | IRDSWheel | 恒 0 | 有读取（`RoadForce`）无写入，§2.3.5 第三分支因此退化为恒等 |

## 2.7 玩家设置链的断裂

```mermaid
flowchart LR
    UI["ABS 下拉框<br/>settingsHandler.ABS (0x128)"] -->|"acceptNewValues()"| PS["IRDSPlayerSettings<br/>enableABS (0x50) / abs (0x54)<br/>默认 true / 0.4"]
    PS -->|"SetPlayerSettings()<br/>@ 0x1A63788（原样拷贝）"| CI["absEnable (0xC4) / ABSSlip (0x30)"]
    CI -.->|"无任何物理读者 [V]"| X["链路断裂 ❌<br/>物理行为不受影响"]
```

每一传播环节均已验证：`acceptNewValues`（0x1A26A4C）写入设置对象；
`SetPlayerSettings`（0x1A63788）将 `abs` 原样拷贝至 `ABSSlip`（`str s0`，无变换）；
但两个终点字段在物理层**无读者**。**结论：游戏设置菜单中的 ABS 开关与等级
对物理行为无效**（仅可能影响 UI 的 ABS 指示灯 [?]）。物理 ABS 对玩家车永远处于
开启状态（`usesABS = true`），除非像模块一样直接改写轮子的 `usesABS`。

## 2.8 实际效果评估：贴极限与辅助过度

### 2.8.1 与理想滑移伺服的偏差来源

理想的极限刹车是**滑移伺服**：将滑移率连续稳定于 Pacejka 峰值 $`s_{\max}`$。
本实现的偏差来自三点：

1. **无滑移闭环**：$`k_P \equiv 0`$，非释放相位不存在连续比例抑制 [V]。
   控制器只有"全力 / $`\times b`$"两个状态，工作点在阈值两侧**极限环振荡**而非稳定于峰值；
2. **阈值固定、与 $`s_{\max}`$ 解耦** [V]：峰值随载荷与胎温漂移，阈值恒为 0.15；
3. **方波振荡的固有损失**：释放相位制动扭矩乘 $`b`$，稳态平均

```math
\bar{\tau}_{\mathrm{ABS}} \;=\; \frac{1+b}{2}\; F_{\mathrm{base}}\,\Omega\,p_{\mathrm{brake}}
```

（~~$`b`$ 为序列化值，具体数值未知~~ **2026-08-28 运行时实测定案 [V]：$`b = 0`$**（默认配平 $`\mathrm{bias}=60`$，见 §2.8.2 修正块）——pulse 帧完全泄压，方波平均恰为 50%。）

### 2.8.2 冗余的定量分解

压力上限模型（§2.3.4）在 $`p_0 = 0`$ 假设下的归一化占比：

```math
\frac{F_{\mathrm{base}} - p_0}{T_b - p_0} \;=\; 2r - r^2,
\qquad
r = \mathrm{clamp}_{[0,1]}\!\left(\frac{\lVert\mathbf{v}\rVert}{80}\right)
```

```mermaid
xychart-beta
    title "刹车压力上限占满压百分比随车速变化（低速下限取 0）"
    x-axis "车速 (km/h)" 0 --> 288
    y-axis "上限占比 (%)" 0 --> 110
    line [0.0, 4.1, 8.2, 12.1, 16.0, 19.7, 23.4, 27.0, 30.6, 34.0, 37.3, 40.6, 43.8, 46.8, 49.8, 52.7, 55.6, 58.3, 60.9, 63.5, 66.0, 68.4, 70.7, 72.9, 75.0, 77.0, 79.0, 80.9, 82.6, 84.3, 85.9, 87.5, 88.9, 90.2, 91.5, 92.7, 93.8, 94.7, 95.7, 96.5, 97.2, 97.9, 98.4, 98.9, 99.3, 99.6, 99.8, 100.0, 100.0]
```

该曲线是抛物线 $`2r - r^2`$（$`r`$ 为速度比）：50 km/h 处仅 32%、100 km/h 处 57%——
**制动区前半段的刹车压力被压到满压的一半以下，且与轮子是否打滑无关**。

以 50 km/h 工况为例（假设低速下限为零、释放深度 0.5、摩擦圆权重为 1），
ABS 激活期间平均可用的制动扭矩相对满压的构成：

```mermaid
pie showData
    title 50 km/h 制动扭矩构成（相对满压，示意）
    "低速压力上限直接削减" : 68
    "方波占空比损失" : 8
    "方波平均后实际可用" : 24
```

关键事实：**只要门控激活（$`s_{\mathrm{ABS}}`$ 且 $`\|\mathbf{v}\| > 0`$），
$`T`$ 即被重算为 $`F_{\mathrm{base}}\Omega \le T_b`$——与轮胎是否打滑无关** [V]。
真实 ABS 在低速时几乎不干预（低速车轮不易抱死），而此实现把"低速限压"做成
**无条件的压力上限**：50 km/h 时上限仅为满压的 ~32%（若 $`p_0 \approx 0`$），
且该削减不依赖任何打滑证据。

> **2026-08-28 运行时实测修正（模块 ABSdiag + 档位功能实装）**——上述"低速限压
> 是最大冗余来源"的归因**仅成立于低速段**，全段视角下已证伪并修正：
>
> 1. **$`b = 0`$ 实测定案**：`SetBrakeBiasValues`（0x1762BF4）完整计算式破解——
>    $`T_b`$ 前轮 $`= 75.0 \times \mathrm{bias}`$、后轮 $`= 75.0 \times (100-\mathrm{bias})`$；
>    $`b`$ 前轮 $`= \mathrm{clamp}_{[0,1]}((\mathrm{bias}-60)/10)\times 0.3`$（后轮对称）；
>    默认 $`\mathrm{bias}=60`$（中点）$`\Rightarrow`$ **前后轮 $`b`$ 全为 0**。
>    ABSdiag 运行时读回：$`T_b = 4500/3000`$（前/后，即 75×60 / 75×40）[V]、
>    $`b = 0.000`$ [V]——与计算式逐位吻合。
> 2. **$`p_0`$ 对高速段无贡献**：$`F_{\mathrm{base}} = p_0(1-r)^2 + (2r-r^2)T_b`$，
>    $`p_0`$ 权重 $`(1-r)^2`$ 高速趋零（150 km/h 仅 0.23）——"低速限压"不是
>    全段冗余的来源。
> 3. **全段过度保护的主因是 $`b=0`$ 方波泄压**：pulse 帧 $`T\times 0`$ 完全泄压，
>    方波在 $`[F_{\mathrm{base}}\Omega,\ 0]`$ 振荡，平均 $`0.5\,F_{\mathrm{base}}\Omega`$。
>    实测对照（用户）：开 ABS 打滑中平均 $`0.32\text{–}0.45\,T_b`$（100–250 km/h），
>    关 ABS 为 $`1.0\,T_b`$——**2.2–3 倍差距**，与"开 ABS 全段几乎不锁死 /
>    关 ABS 秒锁死"体感精确吻合 [V]。
> 4. **$`\sigma`$ 不是进出段条件**：进段由 usesABS/αv 决定，玩家车运动中
>    恒在 ABS 段内；$`|\sigma|>0.15`$（唯一比较点 0x1A7B760 fcmp/b.le）仅
>    切换"满压 $`F_{\mathrm{base}}\Omega`$ ↔ 泄压 $`\times b`$"相位 [V]。
>    pulse 相位乘法后**无任何二次 clamp**（0x1A7B7DC 直接 str）[V]。
> 5. **模块侧杠杆（v2 档位架构，2026-08-28 实装；制动压力 v6 修订，
>    2026-08-29 实机定案）**：针对上述冗余来源，模块提供两组正交滑条——
>    **干预强度**（绝对值覆写 per-wheel $`b`$，抬高方波平均缓解
>    "全段过度保护"）与**最大制动压力**（**v6：踏板行程重映射 + 原生封顶**——
>    早期"等比缩放 $`T_b`$"方案会联动压缩 $`F_{\mathrm{base}}`$ 速度-上限曲线，
>    实装输出 $`=\min(s\,T_b\,p,\ F_{\mathrm{base}}(v))`$：行程 0–100% 线性映射到
>    $`0\text{–}s\,T_b`$，任意车速允许的上限封顶保持原生曲线，交点
>    $`2r-r^2=s`$ 已实机精确复现（90% 档 188 km/h）[V]）；关闭 ABS 走
>    per-wheel `usesABS=false` 双重门控。档位模型与 v2→v6 演化史见
>    `ABS_LEVEL_DESIGN.md`，工程实现见 `MODULE_ABS_NOTES.md` §2b。

按影响排序的冗余来源分解：

| 来源 | 机制 | 定性量级 |
|---|---|---|
| 低速压力上限 | $`F_{\mathrm{base}} = p_0 + (2r - r^2)(T_b - p_0)`$，$`r = \lVert\mathbf{v}\rVert/80`$ | 低速区（$`< 100\,`$km/h）最为显著 [V] |
| 方波占空比 | 25 Hz 方波，释放相位 $`\times\, b`$ | 平均力 $`\times\,(1+b)/2`$ [V] |
| 侧向让渡 | $`\Omega = \gamma + \beta(1-\gamma)`$ | 合理设计（摩擦圆组合滑移管理），不计为冗余 |
| 无连续伺服 | $`k_P \equiv 0`$ | 非 pulse 相位无衰减项 [V] |

### 2.8.3 防锁死有效性

实测证据 [V]：开启 ABS 重刹车轮不抱死、车辆保持可控；关闭后车轮立即抱死。
机制自洽：释放相位每 40 ms 强制出现一次，车轮获得恢复转速的机会，
滑动速度不会无限增大——以制动距离换取**转向能力**（侧偏角可控），
与真实 ABS 的核心价值一致。

### 2.8.4 本篇结论

> Ala Mobile 的 ABS **不是将滑移伺服于最大抓地力点的控制器**，
> 而是"检测到滑动（$`|\sigma| > 0.15`$）即以 25 Hz 方波间歇泄压"的防锁死器。
> 其阈值恰位于典型峰值滑移附近，但执行方式粗糙（两态方波、$`k_P = 0`$、无峰值反馈），
> **且默认配平下释放深度 $`b = 0`$（pulse 帧完全泄压），全速域平均压力
> 被压到 $`0.5\,F_{\mathrm{base}}\Omega \approx 0.32\text{–}0.45\,T_b`$**。
> ~~叠加低速段与打滑无关的强力限压，综合抓地力冗余显著，且集中于 100 km/h
> 以下的制动区~~（2026-08-28 实测修正：$`p_0`$ 限压只作用于低速段——其权重
> $`(1-r)^2`$ 高速趋零；全段冗余的主因是 $`b=0`$ 方波，见 §2.8.2 修正块）。
> 它交换的是防抱死与转向保持，而非最短制动距离。

---

# 空气动力学与 DRS（待补充）

> **占位篇目**——逆向进行中，本篇将覆盖：
> - `IRDSAerodynamicResistance`（空气阻力模型，含 `SetABSSlip` 的异常调用点，待查）
> - `IRDSWing`：升力/阻力系数（`liftCoefficient`、`dragCoefficient`、`drsLiftMultiplier`），
>   `SetDRSLiftReduction` / `ResetDRSLiftReduction` / `MountNewWing`
> - `IRDSCarControllInput.drsToggle()`（0x1A64CC8）与 DRS 区间判定
> - 模块已实现的 auto DRS hook（`native/src/drs_hook.c`）所对应的游戏侧逻辑

# 3　车辆动力学：TC / ESC / 转向辅助

> 本篇回答四个问题：牵引力控制（TC）的执行体、感知来源与完整控制律；
> TC 的玩家设置链是否像 ABS 一样断裂（§2.7）；以及共享同一条电控管线的
> 电子稳定程序（ESC）与转向辅助（SteerHelp）的实际机制。
> 结论先行：**车辆级 TC / ESC / SteerHelp 全部是活代码**，与 ABS 的"死车辆级层"形成对照；
> TC 的削减上限为 85%，全速域活跃（0~40 km/h 起步段被 $`v_0 = 11.0`$ m/s
> 门控豁免；"79 km/h 高速关闭"实为维修区限速逻辑，赛道上不生效，§3.10 勘误），
> ESC 以单侧后轮制动纠正横摆。ESC/SteerHelp 的玩家设置链完整有效，
> TC 的参数链有效但其开关位被每帧重算（§3.7、§3.10）。

## 3.1 符号约定

| 符号 | 字段（偏移） | 含义 |
|---|---|---|
| $`\tau`$ | `_inputTorque` (0x174) | 过滤前的油门扭矩输入，$`\in[0,1]`$ |
| $`\tau'`$ | `actualInputTorque` (0x16C) | TC 合成后的实际驱动扭矩输入 |
| $`\sigma`$ | `IRDSWheel.slipRatio` (0x104) | 驱动轮滑移率（由 `RoadForce` 计算） |
| $`\bar\sigma`$ | `IRDSDrivetrain.slipRatio` (0xCC) | 驱动轮滑移率的传动系加权聚合 |
| $`\alpha`$ | `slipAngle` (0x170) | 轮胎侧偏角 |
| $`s_{\max}`$ | `maxSlip` (0x1A8) | 每轮峰值滑移归一化上限 |
| $`\alpha_{\max}`$ | `maxAngle` (0x1AC) | 每轮峰值侧偏角上限 |
| $`W`$ | — | 综合滑移指标 $`= \max\bigl(\lvert\sigma/s_{\max}\rvert,\ \lvert\alpha/\alpha_{\max}\rvert\bigr)`$ |
| $`\varepsilon`$ | `TCLSlip` (0x34) | TC 阈值参数（ctor 0.45；**运行时实测 0.40**，见 §3.7 注） |
| $`v_0`$ | `TCLminSPD` (0x38) | TC 最低工作车速（ctor 1.0 m/s；**运行时实测 11.0 m/s**，见 §3.7 注） |
| $`g`$ | `drivetrain.gear` (0xC0) | 当前挡位（0 = 空挡） |
| $`t`$ | `tclEnable` (0xC6) | TCL 门控开关 |
| $`c_T`$ | `.rodata` 0x929E7C | TC 补偿系数 $`= -0.85`$ |
| $`\beta`$ | `driftAngle` (0x70) | 车体侧偏角（度） |
| $`f_E`$ | `escFactor` (0x3C) | ESC 制动强度（默认 1.0） |
| $`k_S`$ | `steerHelp` (0x40) | 转向辅助强度（默认 0.01） |
| $`\Delta t`$ | — | 物理帧时长 $`= 1/50\,\mathrm{s}`$ |
| $`\rho`$ | `brakeFrictionTorque` (0x88) | 制动摩擦扭矩上限 |

## 3.2 电控管线架构

与 ABS 的"车辆级死代码、轮级活代码"格局相反，TC / ESC / SteerHelp 的车辆级实现
**正是活跃执行层**。`carController()`（玩家物理主入口）以固定顺序串联三个过滤
阶段，全部位于 `IRDSCarControllInput` 内 [V]：

| 阶段 | 方法 | 地址 | 调用点（carController 内偏移） |
|---|---|---|---|
| 入口 | `FixedUpdate` → 尾跳 `carController` | 0x1A64524 / 0x1A645CC | `b 0x1A645C4` |
| TC | `TractionFilter(accel)` | 0x1A64CE4 | +0xBC |
| SteerHelp | `SteerHelp(steer)` | 0x1A64E28 | +0x470 |
| ESC | `escFilter()` | 0x1A65090 | +0x5BC |

```mermaid
flowchart LR
    subgraph SENSE["感知层（每物理帧，IRDSWheel）"]
        RF["RoadForce 0x1A7B35C"] -->|"调用于 +0x71C"| SR["SlipRatio 0x1A7B244"]
        SR -->|"写入"| SIG["wheel.slipRatio 0x104<br/>wheel.slipAngle 0x170"]
    end
    subgraph DECIDE["决策与执行层（每物理帧，carController 0x1A645CC）"]
        TF["TractionFilter +0xBC<br/>滑移超限则削油门"] --> SH["SteerHelp +0x470<br/>转向辅助"]
        SH --> EF["escFilter +0x5BC<br/>侧偏超限则单轮制动"]
    end
    subgraph DRIVE["传动层（IRDSDrivetrain）"]
        DT["FixedUpdate<br/>聚合驱动轮 slipRatio"]
    end
    SIG -->|"poweredIRDSWheels"| TF
    DT -->|"slipRatio 0xCC"| IN2["移动端油门释放斜率"]
    TF --> TAU["actualInputTorque 0x16C<br/>→ drivetrain.throttle"]
```

三个过滤器**共享同一组感知字段**：TractionFilter 读取每轮的 $`\sigma`$ 与 $`\alpha`$，
SteerHelp 读取每轮的归一化量 `unitSlip`/`unitAngle`（0x3F8/0x3FC），
escFilter 读取车体速度合成的侧偏角 $`\beta`$。三者的门控位与触发位在
`IRDSCarControllInput` 中连续排布（0xC4–0xC7 与 0xC8–0xCB 各四字节）[V]。

## 3.3 滑移感知层：`IRDSWheel.SlipRatio`

TC 的感知输入由 `RoadForce` 在计算路面力时顺带产出：`RoadForce` 于自身偏移
+0x71C 处调用 `SlipRatio`，返回值经 $`[-1, \sigma_{\mathrm{clamp}}]`$ 钳制后写入
`wheel.slipRatio`（0x104）[V]（$`\sigma_{\mathrm{clamp}}`$ = `slipRatioClamp`，0x35C）。

`SlipRatio`（0x1A7B244，33 条指令）的反汇编直读如下 [V]。参数中的 `radius`
**未被使用**（加载后立即被覆盖），实际只依赖角速度与车轮局部速度：

```math
\mathrm{SlipRatio} \;=\;
\frac{-v_{z}^{\,\mathrm{local}}}{\max\bigl(|\omega_{\mathrm{mag}}|,\ 1\bigr)}
\;\cdot\;
\mathrm{clamp}_{01}\!\left(
\frac{|v_{z}^{\,\mathrm{vel}}|}{8\,\Delta t / K}
\right)
```

其中 $`v_z^{\mathrm{vel}}`$ = `velLocal.z`（0x268，车轮局部纵向速度）、
$`v_z^{\mathrm{L}}`$ = `LVelocity.z`（0x254）、$`\omega_{\mathrm{mag}}`$ 为传入的
角速度量值，归一化常数 $`K = 0.02`$（`.rodata` @ 0x929B70，与 $`\Delta t`$ 同量纲）[V]。
在默认物理帧率（$`\Delta t = 0.02\,\mathrm{s}`$）下分母退化为常数 8 m/s——
即滑移率随纵向速度在 0–8 m/s 区间线性开启，之后恒饱和。分母按 $`\Delta t`$
缩放意味着**该感知量随物理帧率变化**：帧率越低（$`\Delta t`$ 越大），饱和越慢 [V]。

传动系侧的聚合量 $`\bar\sigma`$（0xCC）由 `IRDSDrivetrain.FixedUpdate`
对全部驱动轮的 $`\sigma`$ 加权求和得出 [V]，仅用于移动端输入层（§3.6）。

## 3.4 TC 决策层：`TractionFilter` 控制律

`TractionFilter(accel)`（0x1A64CE4，约 90 条指令）是 TC 的完整决策体 [V]。
它每物理帧接收过滤前的油门输入 $`\tau`$，先无条件复位触发标记
`tclTriggered`（0xCA），再依次通过四道门控：

```mermaid
flowchart TD
    A["入口 tau"] --> R0["tclTriggered = false"]
    R0 --> G1{"carSpeed >= v0 ?"}
    G1 -->|"否"| PASS["直通返回 tau"]
    G1 -->|"是"| G2{"TCLSlip 不为 0 ?"}
    G2 -->|"否"| PASS
    G2 -->|"是"| G3{"tclEnable ?"}
    G3 -->|"否"| PASS
    G3 -->|"是"| G4{"gear 不为 1 ?"}
    G4 -->|"否"| PASS
    G4 -->|"是"| LOOP["遍历驱动轮<br/>W = 取每组比值中的较大者"]
    LOOP --> X["x = clamp01 以 1 减 TCLSlip 加权 W 再减 1"]
    X -->|"x = 0（轻度）"| CLAMP["返回 min 的截断值"]
    X -->|"x > 0（超限）"| CUT["tau 乘以削减因子<br/>tclTriggered = true"]
    CUT --> CLAMP
    CLAMP --> OUT["返回"]
```

令 $`W`$ 为全部驱动轮上的最大综合滑移指标（纵向与横向取大）：

```math
W \;=\; \max_{\mathrm{driven}}\;
\max\!\left( \left|\frac{\sigma}{s_{\max}}\right|,\;
\left|\frac{\alpha}{\alpha_{\max}}\right| \right)
```

四道门控的语义 [V]：

1. **低速豁免**：$`v_{\mathrm{car}} < v_0`$ 不干预。ctor 序列化默认 1.0 m/s，
   但**运行时真实值为 11.0 m/s**（玩家车 TCdiag 写前值实测，§3.7 注）——
   0~40 km/h 起步段 TC 完全不介入，这正是起步打滑区间的守门人。注意此门
   在读 $`\varepsilon`$ **之前**：只调阈值参数不影响低速段行为；
2. **阈值零值禁用**：$`\varepsilon = 0`$ 时直通（`TCLSlip` 提供了运行时开关语义）；
3. **开关门控**：`tclEnable` 为假不干预（由设置链写入，§3.7）；
4. ~~**一挡豁免**：$`g = 1`$ 时强制直通——起步加速不削油门~~（勘误见下）。

> **勘误（2026-08-28，换挡逻辑反汇编 + 实测）**：门控 4 豁免的**不是一挡而是空挡**。
> `IRDSDrivetrain.gear` 编码为 `{0: R, 1: N, 2: 一挡, 3: 二挡, …}`（UI 显示值 = gear − 1），
> 证据：`ShiftUp`（0x1A6CD88）从 gearWanted==0 升挡要求车速 ≤1 m/s 且增至 2 时触发专用
> 起步事件；`ShiftDown`（0x1A6CF0C）降挡地板为 1 且 gearWanted==2 处有速度特判；
> `changeGearToTarget`（0x1A6CC58）离开 gear==1 有 RPM 阈值检查。实测 TC 在 UI "1 挡"
> 期间活跃（gear=2）。故 TC 实为**全前进挡活跃**，仅空挡豁免。详见 TC_LEVEL_DESIGN.md §2b。

门控全部通过后计算削减因子。以 `s(x)` 记三次 smoothstep（反汇编内联展开，
无子程序调用）[V]：

```math
\mathrm{smoothstep}(x) = 3x^2 - 2x^3, \qquad
x = \mathrm{clamp}_{01}\!\bigl((1-\varepsilon)\,W - 1\bigr)
```

被滤后的油门为：

```math
\mathrm{filtered}(\tau) \;=\;
\min\bigl(\tau\cdot\bigl(1-\mathrm{smoothstep}(x)\bigr),\ 1\bigr),
\qquad \tau < 0 \Rightarrow 0
```

同时 `tclTriggered = true`。注意 $`x > 0`$ 才置位——**触发标记是削减动作的
副产物，而非独立判断** [V]。

## 3.5 执行层：补偿合成与 85% 上限

`carController` 在调用点 +0xBC 处并不直接采用 `TractionFilter` 的返回值，
而是将**被削减量按系数 $`c_T = -0.85`$（`.rodata` @ 0x929E7C）部分回补**后
写入 `actualInputTorque`（0x16C）[V]：

```math
\tau' \;=\; \mathrm{clamp}_{01}\Bigl(\tau + \bigl(\tau - \mathrm{filtered}\bigr)\cdot c_T\Bigr)
\;=\; \tau\cdot\Bigl(1 - 0.85\cdot\mathrm{smoothstep}(x)\Bigr)
```

（推导：$`\mathrm{filtered} \le \tau`$ 恒成立，削减量 $`\Delta = \tau\cdot\mathrm{smoothstep}(x)`$，代入即得。）合成路径中的空挡分支
（$`g = 0`$ 且自动挡时 `actualBrake`/`actualInputTorque` 互换）为挡位细节，
不影响控制律 [V]。

综合决策层与执行层，TC 对油门的**总削减率**（百分比）为：

```math
R(W) \;=\; 85\cdot\mathrm{smoothstep}\bigl(\mathrm{clamp}_{01}((1-\varepsilon)\,W - 1)\bigr)\ \%
```

削减窗口与上限（**运行时实测参数** $`\varepsilon = 0.40`$，§3.7 注）[V]：

```mermaid
---
config:
  xyChart:
    plotColorPalette: "#2563eb"
---
xychart-beta
    title "TC 削减率随综合滑移指标 W 的变化（运行时实测参数 ε=0.40）"
    x-axis "综合滑移指标 W（无量纲）" 0 --> 4
    y-axis "削减率（百分比）" 0 --> 90
    line [0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.1, 1.5, 4.5, 8.8, 14.3, 20.6, 27.5, 34.9, 42.5, 50.1, 57.5, 64.5, 70.7, 76.2, 80.5, 83.6, 84.9, 85.0, 85.0, 85.0, 85.0, 85.0, 85.0, 85.0]
```

（ctor 序列化默认 $`\varepsilon = 0.45`$ 的曲线形态相同，介入点 1.82 / 饱和点 3.64，窗口整体右移约 9%。）

三个结构特征 [V]：

1. **无干预平台**：$`W \le 1/(1-\varepsilon) \approx 1.67`$（运行时参数；ctor 值下
   为 1.82）时 TC 完全不介入——阈值不是"开始滑移"而是"滑移显著超过归一化峰值"；
2. **85% 上限**：即使轮子完全失控（$`W \to \infty`$），仍保留 15% 油门——
   TC 是**限幅器而非开关**，永远不会把油门清零；
3. **零时间常数**：从感知到执行全程瞬时，无斜坡、无迟滞、无积分器，
   `tclTriggered` 每帧无条件复位后由当帧削减动作重新置位。

## 3.6 输入层：移动端油门斜率调制

TC 在**输入层**还有第二条作用路径（`IRDSPlayerControls.CarControllerMobile`，
移动端专用输入循环）[V]。油门输入状态量以固定斜率积分：

- 上升沿：$`\dot\tau = \Delta t / \mathrm{throttleTime}`$（0x28）；
- 释放沿：以 $`\bar\sigma \ge 0.2`$（`.rodata` @ 0x929D84）为条件切换斜率 [V]：

```math
\dot\tau_{\mathrm{release}} \;=\;
\begin{cases}
1 / \mathrm{throttleReleaseTimeTraction} & \bar\sigma \ge 0.2 \\
1 / \mathrm{throttleReleaseTime} & \bar\sigma < 0.2
\end{cases}
```

即驱动轮平均滑移率超过 0.2 时，松油门的**回落速率切换到专用时间常数**
（0x34）——滑移越严重油门收得越快。这是与 §3.5 的瞬时比例削减互补的
**慢速斜率通道**。`throttleTimeTraction`（0x2C）字段在全 so 范围内无读者，
上升沿斜率不受 TC 影响（§3.11）[V]。

## 3.7 玩家设置链：TC 与 ESC 有效，ABS 断裂的对照

`IRDSPlayerSettings` 的电控字段经 `SetPlayerSettings`（0x1A63788）写入
`IRDSCarControllInput`，映射关系全部经反汇编确认 [V]：

| `IRDSPlayerSettings` 字段（偏移） | 写入目标（偏移） | 默认值（ctor 0x199DD78） | 运行时读者 |
|---|---|---|---|
| `enableABS` (0x50) | `absEnable` (0xC4) | true | **无（死字段）** |
| `abs` (0x54) | `ABSSlip` (0x30) | 0.4 | **无（死字段）** |
| `enableTCL` (0x45) | `tclEnable` (0xC6) | true | `TractionFilter` [V] |
| `tcl` (0x48) | `TCLSlip` (0x34) | 0.45 | `TractionFilter` [V] |
| `tclMinSpd` (0x4C) | `TCLminSPD` (0x38) | 1.0 m/s | `TractionFilter` [V] |
| `enableESC` (0x58) | `escEnable` (0xC5) | true | `escFilter` [V] |
| `esc` (0x5C) | `escFactor` (0x3C) | 1.0 | `escFilter` [V] |
| `enableSteerHelp` (0x60) | `steerHelpEnable` (0xC7) | true | `SteerHelp` [V] |
| `steerHelp` (0x64) | `steerHelp` (0x40) | 0.01 | `SteerHelp` [V] |

值得注意的是 `tcl` 与 `tclMinSpd` 的传值方式：`SetPlayerSettings` 以
**一条 8 字节双字装载指令同时写入两个相邻 float**（`ldr d0` / `stur d0`），
单一 float 偏移扫描会漏报这一传值路径 [V]。

> **运行时实测修正（2026-08-28，模块 TCdiag 写前值日志）**：玩家车进入赛道
> 后 `TractionFilter` 实例读到的实际参数为 $`\varepsilon = 0.40`$、
> $`v_0 = 11.0`$ m/s——**均与 ctor 序列化默认（0.45 / 1.0 m/s）不同**，即
> `SetPlayerSettings` 的调用方传入的值来自车辆/难度配置而非 ctor 常量。
> 该实测与用户体感精确交叉验证：起步 0~40 km/h TC 静默（$`v_0 = 11.0`$ m/s
> 门控）、约 50 km/h 才见首次介入（门控 + $`W`$ 累积）。另经 hook 写入实验
> 证实：**游戏不每帧重写这两个字段**（进赛道写入一次后即保持），任何对
> 它们的覆写都会持续生效直至下次 `SetPlayerSettings`。此二值为本篇公式与
> 削减窗口图的取值依据；ctor 值仅是出厂默认。

由此得到与 §2.7 相反的结论：ESC 与 SteerHelp 的玩家设置链**完整有效**——
`escEnable` 的全文件写入者仅 `SetPlayerSettings` 一处，`steerHelpEnable`
的写入者均为设置应用路径，链终点读者皆为每物理帧活跃的方法 [V]。
ABS 的断裂不是因为这条链不存在，而是因为链的终点（`absEnable`/`ABSSlip`）
的读者 `HandleABS` 本身是死方法。

**TC 的开关位是唯一例外**：`tclEnable` 除 `SetPlayerSettings` 外还有
`TractionControlDynamicAssist` 的三处每帧覆写（§3.10）——玩家设置写入的
值在下一次 Update 中被重算（高速段强制关闭、特定条件下强制开启）。
因此 TC 的参数（$`\varepsilon`$、$`v_0`$）经设置链传递且被 `TractionFilter`
真实读取 [V]，但 `enableTCL` 开关位的最终效果取决于管理器的重算结果，
游戏内设置项能否真正关掉 TC 需实测确认 [?]。

## 3.8 ESC 控制律

`escFilter`（0x1A65090，约 90 条指令）以**车体侧偏角**为判据执行单侧后轮
制动 [V]：

```math
\beta \;=\; 57.29578 \cdot \arctan2\bigl(v_{\mathrm{body},x},\ v_{\mathrm{body},z}\bigr)
\quad [\mathrm{deg}]
```

（换算常数即弧度→角度制；$`v_{\mathrm{body}}`$ = `bodyVelocity`，0x120 [V]。）
触发条件与干预量：

| 条件 | 判据 [V] |
|---|---|
| 使能 | `escEnable` 为真且 $`f_E \ne 0`$ |
| 车速 | $`v_{\mathrm{car}} > 8`$ m/s（低速豁免） |
| 触发 | $`\beta > +3^\circ`$ 或 $`\beta < -3^\circ`$ |
| 干预 | $`\mathrm{brake} = \min\bigl(f_E,\ 2000/\rho\bigr)`$ 写入单侧后轮 0xF0 |
| 方向 | $`\beta > 0`$ → 右后轮（`wheelRR`，0xB4）；$`\beta < 0`$ → 左后轮（`wheelRL`，0xB0） |
| 标记 | `escTriggered`（0xC9）置位 |

即：侧偏角超过 3° 时对**同侧后轮**施加制动，制动量由玩家设置强度 $`f_E`$
决定、以 $`2000/\rho`$ 为上限（$`2000`$ 为 `.rodata` 立即数 0x44FA0000）[V]。
单侧后轮制动产生反向横摆力矩，是道路车辆 ESC 的经典执行方式。

## 3.9 转向辅助

`SteerHelp(steer)`（0x1A64E28，约 160 条指令）是三者中最复杂的过滤器，
在转向输入上叠加两级修正 [V]：

1. **速度钳制**（`steerHelp = 0` 时仍生效的基础路径）：以
   $`\mathrm{clamp}_{01}(v_{\mathrm{car}}\cdot 3.6 / 700)`$（km/h 归一化）
   计算速度相关转向钳制系数并写入 `clampFactor`（0xCC）；
2. **侧偏反馈**（`steerHelp > 0` 且玩家车且 $`g \ne 0`$）：以全部轮子的
   `unitSlip`/`unitAngle`（0x3F8/0x3FC）均值为基底，当
   $`|\beta| > 1^\circ`$、横向速度为正且 $`v_{\mathrm{car}} > 3`$ m/s 时，
   按 $`\beta / (2\,\delta_{\max})`$（$`\delta_{\max}`$ = `maxSteerLock`，0xA0）
   反打方向，经 `.rodata` 步长常数（±0.01 / ±0.1）限幅 [V]。

输出写入 `clampFactor`（0xCC）并**回写共享字段 `driftAngle`（0x70）**——
与 `escFilter` 的读取形成管线内前后依赖：SteerHelp 先算 $`\beta`$，
escFilter 后用它做触发判据 [V]。

## 3.10 玩家车的 TCL 每帧重算器

`carModifier.TractionControlDynamicAssist`（0x176935C）的调用点位于
`carModifier.Update`（+0xAC）内 `playercar`（0x9C）门控之后——**仅对玩家车
每帧执行，AI 车辆不经过此函数** [V]。它对玩家车的 `tclEnable` 做三步重算 [V]：

1. **无条件先开**：每帧写入 `tclEnable = true`；
2. **条件关闭 A**：当（全局设置单例开关为真、其子对象整型字段 = 1、
   且玩家不在维修区 `intw._onPits` (0x21) = false）时写 false——
   单例谓词语义未解 [?]；
3. **条件关闭 B（高速禁用）**：玩家在赛道上（`PlayerGotOutOfTrack` 为假）且
   刚体速度模长 > 22 m/s（约 79 km/h，`.rodata` 立即数）且不在维修区时写 false。

~~即 TC 的实际生效区间被管理器限制为**低速段**：车速超过约 79 km/h 后即使
门控位活跃，`tclEnable` 也被每帧拉低，`TractionFilter` 的所有逻辑不再执行~~
（勘误见下：该分支实为维修区限速处理，正常赛道 TC 全速域活跃）。

该函数后半段混入与 TC 无关的**赛道状态逻辑**
（`PlayerGotOutOfTrack` → `odometerHandler.InvalidateLap` 圈速无效化 →
`IRDSCarControllerAI.OnPlayerRejoinTrack`），方法名与实际职责不对应，
属引擎的历史演化痕迹 [V]。

> **勘误（2026-08-28，实测 + 反汇编复核）**：本节"实际生效区间 ≈ 3.6–79 km/h"
> 的结论**过度普遍化**。指令级复核（libil2cpp.so 0x176935C–0x17696FC）表明：
> 高速关闭块被 `CheckTrackLimitRespected()`（0x17695A8）与第二 singleton 的
> 首字节双重门控，且块内调用 `setBrakeInput(1.0)`/`setThrottleInput(0.0)`
>（22 m/s ≈ 79 km/h，即 F1 维修区 80 km/h 限速）——该分支实为**维修区限速
> 处理**，并非全局 TC 截止。条件 A/B 的 singleton 谓词在正常赛道行驶下
> 实测未生效（玩家 100–130 km/h 仍观察到 TC 削油门），即**正常赛道 tclEnable
> 恒为 true，TC 全速域活跃**。步骤①每帧无条件写 true 亦使游戏内 TC 开关位
> （enableTCL）无法关闭 TC，游戏侧唯一关闭路径是下拉框把 `tcl` 写 0
>（触发 TractionFilter 门控 2）。详见 TC_LEVEL_DESIGN.md §2b。

## 3.11 僵尸代码与死字段

与 ABS 篇的判定方法一致（全文件调用图重建 + 字段访问扫描）[V]：

| 死项 | 证据 |
|---|---|
| `IRDSPlayerControls.tractionControl`（0x38，bool） | 类内全方法零读者 |
| `IRDSPlayerControls.throttleTimeTraction`（0x2C） | 全文件零读者（仅访问器） |
| `GetTCLSlip`/`SetTCLSlip`（0x1A62BCC/0x1A62BD4） | 全文件零调用者 |
| `GetTCLMinSPD`/`SetTCLMinSPD`（0x1A62BEC/0x1A62BF4） | 全文件零调用者 |
| `GetThrottleTimeTraction` 等访问器 | 仅被序列化/外部工具链路径引用，物理不经过 |

注意与 ABS 篇的层级对照：**车辆级**（`IRDSCarControllInput`）TC 是活的；
死掉的是**输入层** `IRDSPlayerControls` 中的一组 TC 字段——移动端真正的
释放斜率开关直接比较 $`\bar\sigma \ge 0.2`$（§3.6），绕过了这组字段 [V]。

## 3.12 特性总结：驱动侧与制动侧电控的对称性

TC（驱动侧）与 ABS（制动侧）在架构上互为镜像，但成熟度相反 [V]：

| 维度 | ABS（§2） | TC（§3） |
|---|---|---|
| 车辆级执行层 | 死代码（`HandleABS` 无调用者） | 活代码（每物理帧执行） |
| 真实执行体 | 轮级 `RoadForce` 方波脉冲 | 车辆级 `TractionFilter` 比例削减 |
| 削减形态 | 25 Hz 两态方波（间歇泄压） | 连续 smoothstep（3 次多项式） |
| 削减上限 | 制动压力可降至 0 | 油门残量恒 15% |
| 阈值语义 | 硬编码 0.15，与轮胎模型解耦 | 参数化 $`\varepsilon`$（运行时实测 0.40，ctor 0.45），经归一化窗口 |
| 玩家设置链 | 断裂（终点死字段） | 参数传递有效；开关位被每帧重算（§3.10） |
| 低速行为 | 与打滑无关的强限压（辅助过度主力） | $`v_0`$（运行时 11.0 m/s）以下与空挡豁免；赛道上全速域活跃（"79 关闭"为维修区逻辑，§3.10 勘误） |
| 时间特性 | 每帧翻转、无状态 | 零时间常数、瞬时比例 |

TC 的设计质量显著高于 ABS：参数化阈值、单调平滑削减、有界干预量、
瞬时无迟滞，且低速/起步策略合理。两者共用同一感知层（$`\sigma`$ 均出自
`RoadForce`），差异源于执行层级的历史保留状态——ABS 的车辆级路径
被轮级实现取代后沦为死代码，TC 的车辆级路径则被保留并接入了玩家设置链 [V]。

```mermaid
stateDiagram-v2
    direction LR
    state "TC 未干预" as IDLE
    state "TC 削减中" as CUT
    IDLE --> CUT : W 越过 1.67（运行时实测参数）<br/>且过四道门控
    CUT --> CUT : W 在 1.67 至 3.33 之间<br/>削减率随 W 连续爬升
    CUT --> IDLE : W 回落到阈值以下<br/>或车速低于 v0 或切回空挡
    note right of CUT
        每物理帧重新评估
        tclTriggered 先复位后置位
        满削减时油门残量 15%
    end note
```

> **本篇结论**：Ala Mobile 的 TC 是一个**阈值触发的瞬时比例控制器**——
> 以驱动轮滑移率/侧偏角的归一化最大值为判据，经 smoothstep 插值削减油门，
> 上限 85%、无时间常数、空挡与低速（运行时 $`v_0 = 11.0`$ m/s，即 0~40 km/h
> 起步段）豁免，**赛道上全速域活跃、无介入速度上限**（"79 km/h 高速关闭"
> 实为维修区限速辅助，赛道上不生效，§3.10 勘误）。其参数链传递有效且
> **运行时真实参数与 ctor 默认不同**
> （$`\varepsilon = 0.40`$ / $`v_0 = 11.0`$ m/s，实测见 §3.7 注），开关位被
> 每帧重算，游戏内设置能否关掉 TC 需实测。ESC 以 3° 侧偏角为判据做单侧
> 后轮制动，转向辅助在转向通道上叠加速度钳制与侧偏反馈。
> ESC/SteerHelp 的玩家设置链完整有效，与 ABS 的断裂形成对照。三者共享
> `carController` 管线与轮级感知字段，构成该游戏驾驶辅助的电控中枢。

# 传动与多线程轮子物理（待补充）

> **占位篇目**——本篇将覆盖 `IRDSDrivetrain`（引擎扭矩计算、换挡、离合、涡轮）
> 与 `multithreadWheelManager` 的 Jobs System 轮子物理管线
> （`BuildRaycastCommandsJob` / `GenerateAllWheelRaysJob` / `ComputeAveragedHitsJob`），
> 以及轮子物理与主线程（`RoadForce` 等）的同步边界。

---

# 附录

## 附录 A：ABS 篇证据置信度矩阵

| 发现 | 置信度 | 证据来源 |
|---|---|---|
| `HandleABS` / `ApplyDiffLockABS` 为死方法 | [V] | 全文件 bl/b 解码扫描 0 命中 + proxy hook 无日志 |
| `carController` 不含 ABS 逻辑 | [V] | 反汇编全文检索 |
| `FixedUpdate` 尾跳 `carController` | [V] | `b 0x1A645CC` |
| `RoadForce` 是 ABS 唯一执行体 | [V] | `usesABS`/`pulseBrakes`/`kP`/速度因子/阈值全部在此访问 |
| `usesABS` 为唯一 per-wheel 门控 | [V] | 全文件扫描：仅 `SettingsChanged` 写、`RoadForce` 读 |
| `usesABS=false` 且 `playercar` → 跳过 ABS | [V] | 反汇编分支 + 实测禁用生效 |
| 滑移阈值 0.15 硬编码 | [V] | `.rodata` 0x929A54 $`= -0.15`$ |
| `pulseBrakes` 每帧翻转（25 Hz 方波） | [V] | `eor w8, w8, #1` + `strb` |
| pulse 相位 $`\times b`$ | [V] | 反汇编分支 |
| $`k_P \equiv 0`$ | [V] | 全文件无写入 |
| 速度因子 $`\alpha_v = \mathrm{clamp}(\lVert v\rVert/13.89)`$ | [V] | ctor 默认 13.89 / 0 |
| 压力上限两段插值 | [V] | `F_base = p_0 + (2r−r²)(T_b−p_0)` |
| $`\sigma`$ 为归一化滑动速度 | [V] | `SlipRatio` 反汇编 |
| $`s_{\max}`$ 仅用于视觉/声音 | [V] | 全文件读者扫描 |
| 玩家设置链断裂 | [V] | `acceptNewValues → SetPlayerSettings →` 死字段 |
| `abs` 默认值 0.4 | [V] | `IRDSPlayerSettings..ctor`（0x3ECCCCCD） |
| `SettingsChanged` 触发时机 | [V] | 唯一调用者 `IRDSWheel$$Awake`（0x1A7A008）——装车写一次，运行时永不重写（2026-08-28 写入者全 so 扫描） |
| $`b`$、`legacyLowBrakePressure*` 实际值 | [V] | SetBrakeBiasValues 计算：$`b=0`$（bias=60）、$`p_0 = 780/520`$（bias×13）；ABSdiag 实测逐位吻合（2026-08-28） |
| 80（限压分母）的单位 | [?] | m/s 假设（Rigidbody.velocity 原始单位） |
| ~~HandleABS 被内联至 carController~~ | [X] | carController 反汇编无 ABS 逻辑；HandleABS 有完整方法体、无调用者 |
| ~~ABSSlip 为滑移率阈值~~ | [X] | 系（死设计中的）容差因子，且无读者 |
| ~~阈值定义于 Pacejka 峰值附近（动态）~~ | [X] | 真实阈值硬编码 0.15，与轮胎曲线解耦 |
| ~~`brakeReducerMultiplier` 渐进控制~~ | [X] | 死字段 |
| ~~速度区间线性渐进启用 ABS~~ | [X] | 修正为 $`\alpha_v`$ 门控（0 / 13.89）与另一路压力限值 |

## 附录 B：ABS 篇关键常数与地址表

| 名称 | 值 / 地址 | 出处 |
|---|---|---|
| 滑移阈值 | $`0.15`$（`.rodata` @ 0x929A54，存储为 $`-0.15`$） | [V] |
| 滑移归一化斜率 $`c`$ | 0.02（`.rodata` @ 0x929B70） | [V] |
| 偏置归一化除数 | 0.3（`.rodata` @ 0x929EAC） | [V] |
| `fullAbsEnableSpeed` | 13.89 m/s（0x415E3D71，ctor @ 0x1A7DCA8） | [V] |
| `lowAbsDisableSpeed` | 0（无写入者） | [V] |
| `tempRearBrakeBalancerSpeed` | 80.0（ctor） | [V] |
| 死设计车速门槛 | 15.0 m/s（`HandleABS` 内硬编码） | [V，死代码] |
| `IRDSPlayerSettings.abs` 默认值 | 0.4（ctor @ 0x199DD78） | [V] |
| 压力平滑常数 | 0.15（`.rodata` @ 0x9297B4） | [V] |
| 角度→弧度 | $`\pi/180`$（`.rodata` @ 0x929A14） | [V] |

## 附录 C：TC/ESC 篇证据置信度矩阵

| 发现 | 置信度 | 证据来源 |
|---|---|---|
| `carController` 串联 `TractionFilter`/`SteerHelp`/`escFilter` | [V] | 调用点偏移 +0xBC/+0x470/+0x5BC，全文件 bl 解码 |
| `TractionFilter` 四道门控（$`v_0`$/$`\varepsilon`$/$`t`$/一挡） | [V] | 反汇编分支链 0x1A64CE4 起 |
| 综合滑移指标 $`W = \max(\|\sigma/s_{\max}\|, \|\alpha/\alpha_{\max}\|)`$ | [V] | 驱动轮循环 `fdiv`/`fabs`/`fcsel gt` 序列 |
| 削减因子 `smoothstep`（3x²−2x³ 内联展开） | [V] | `fmov #3`/`fadd`/`fmul` 立即数序列 |
| 补偿系数 $`c_T = -0.85`$ | [V] | `.rodata` @ 0x929E7C（0xBF59999A） |
| 满削减残量 15% | [V] | 由 $`c_T`$ 代数导出 + 反汇编无其他路径 |
| `tclTriggered` 为削减副产物（先复位后置位） | [V] | `strb wzr` @ +0x14 与 `strb #1` @ +0x120 |
| `SlipRatio` 公式与 $`K = 0.02`$ | [V] | 反汇编 + `.rodata` @ 0x929B70 |
| `SlipRatio` 的 `radius` 参数未使用 | [V] | 加载后立即被覆盖 |
| 分母随 $`\Delta t`$ 缩放（`Time.fixedDeltaTime` 调用） | [V] | script.json 桩解析 0x32A5D34 |
| $`\bar\sigma`$ 为驱动轮加权聚合 | [V] | `IRDSDrivetrain.FixedUpdate` 循环累加 |
| 移动端释放斜率阈值 $`\bar\sigma \ge 0.2`$ | [V] | `.rodata` @ 0x929D84 + `CarControllerMobile` 分支 |
| TC/ESC/SteerHelp 设置链完整有效 | 修正 | ESC/SteerHelp：唯一写入者 `SetPlayerSettings`，读者活跃 [V]；`tclEnable` 另有 3 处每帧覆写（§3.10），`enableTCL` 开关最终效果 [?] |
| `TractionControlDynamicAssist` 仅玩家车执行 | [V] | 调用点前 `playercar` (0x9C) 门控，AI 车跳过 |
| $`tcl`$/$`tclMinSpd`$ 双字传递（单 float 扫描漏报） | [V] | `ldr d0`/`stur d0` @ 0x1A637B0 |
| `tcl`/`tclMinSpd`/`esc`/`steerHelp` 默认值 0.45/1.0/1.0/0.01 | [V] | ctor @ 0x199DD78 + `.rodata` @ 0x92A778 |
| 运行时真实参数 $`\varepsilon = 0.40`$ / $`v_0 = 11.0`$ m/s（≠ctor 默认） | [V] | 模块 TCdiag 写前值日志（2026-08-28 实机）+ 50 km/h 体感交叉验证 |
| 游戏**不每帧重写** `TCLSlip`/`TCLminSPD`（进赛道写一次后保持） | [V] | TCdiag 写前值恒等于上帧写入值（2026-08-28 实机） |
| `TractionFilter` 门控①（$`v_0`$）在读 $`\varepsilon`$ 之前 | [V] | `TractionFilter` 反汇编 0x1A64CE8-0x1A64CFC：0x38 fcmp/b.mi 先于 0x34 ldr |
| ESC 单侧后轮制动（$`\beta > 3^\circ`$，$`v > 8`$ m/s） | [V] | `escFilter` 反汇编全文 |
| $`\beta`$ 为角度制（57.29578 换算） | [V] | `.rodata` @ 0x929EB0 |
| ESC 制动量 $`\min(f_E, 2000/\rho)`$ | [V] | `.rodata` 立即数 0x44FA0000 = 2000 |
| SteerHelp 速度钳制 + 侧偏反馈两级结构 | [V] | 反汇编主路径 |
| SteerHelp 与 escFilter 共享 `driftAngle` 写/读 | [V] | 同偏移 0x70 的 str/ldr 顺序 |
| AI 车 TCL 条件剥夺 + 圈速逻辑混入 | [V] | `TractionControlDynamicAssist` 反汇编全文 |
| `tractionControl`/`throttleTimeTraction`/TC 访问器为死代码 | [V] | 全文件调用图 + 字段访问扫描 |
| $`\sigma`$、$`\alpha`$、`unitSlip`/`unitAngle` 的序列化实际值 | [?] | Unity 资产，静态不可得 |
| $`W`$ 阈值 1.67 / 3.33（运行时参数）的物理单位（滑移比 or 绝对滑移率） | [?] | 取决于 $`s_{\max}`$ 运行时值（序列化） |
| 非移动端（手柄/键盘）路径是否同样调释放斜率切换 | [?] | 仅确认 `CarControllerMobile`（移动端），桌面路径未逐指令验证 |
| ~~TC 车辆级层与 ABS 一样存在设置链断裂~~ | [X] | 读者 `TractionFilter` 为活方法，占位篇导语之疑已证伪 |
| ~~`TractionControlDynamicAssist` 是 TC 的强度调节器~~ | [X] | 实际为 AI 车开关管理 + 圈速无效化混合体 |
| ~~`escFilter` 制动量与侧偏角成正比~~ | [X] | 制动量 = `min(escFactor, 2000/ρ)`，与 $`\beta`$ 无关（$`\beta`$ 仅触发） |

## 附录 D：TC/ESC 篇关键常数与地址表

| 名称 | 值 / 地址 | 出处 |
|---|---|---|
| TC 补偿系数 $`c_T`$ | −0.85（`.rodata` @ 0x929E7C） | [V] |
| TC 阈值参数 $`\varepsilon`$（`tcl`） | 0.45（ctor @ 0x199DD78，`.rodata` @ 0x92A778 双字低半）；**运行时实测 0.40**（TCdiag 写前值） | [V] |
| TC 最低车速 $`v_0`$（`tclMinSpd`） | 1.0 m/s（ctor，`.rodata` @ 0x92A780 双字高半）；**运行时实测 11.0 m/s**（TCdiag 写前值） | [V] |
| `SlipRatio` 归一化常数 $`K`$ | 0.02（`.rodata` @ 0x929B70） | [V] |
| `SlipRatio` 饱和速度（默认帧率） | 8 m/s（`8·\Delta t/K`，$`\Delta t`$ = 0.02） | [V] |
| 移动端释放斜率切换阈值 | 0.2（`.rodata` @ 0x929D84，$`\bar\sigma`$） | [V] |
| ESC 侧偏角触发阈 | ±3°（`fmov #3.0` 立即数） | [V] |
| ESC 侧偏角换算 | 57.29578（`.rodata` @ 0x929EB0，弧度→度） | [V] |
| ESC 车速下限 | 8 m/s（`fmov #8.0` 立即数） | [V] |
| ESC 制动上限分子 | 2000.0（立即数 0x44FA0000） | [V] |
| SteerHelp 强度默认值 | 0.01（ctor，0x3C23D70A） | [V] |
| SteerHelp 速度归一化 | 3.6 / 700（`.rodata` @ 0x929E8C / 立即数 0x442F0000） | [V] |
| SteerHelp 步长常数 | ±0.01 / ±0.1（`.rodata` @ 0x929A64/0x929D40/0x9299C4/0x929D90） | [V] |
| `IRDSPlayerSettings` ctor | 0x199DD78 | [V] |
| `SetPlayerSettings` | 0x1A63788 | [V] |
| `TractionFilter` | 0x1A64CE4 | [V] |
| `escFilter` | 0x1A65090 | [V] |
| `SteerHelp` | 0x1A64E28 | [V] |
| `TractionControlDynamicAssist` | 0x176935C（调用者 `carModifier.Update`+0xAC） | [V] |
| `IRDSWheel.SlipRatio` | 0x1A7B244（调用者 `RoadForce`+0x71C） | [V] |
| `carController` 内 TC 调用点 | +0xBC（0x1A64688） | [V] |
| `IRDSDrivetrain.FixedUpdate` 聚合写入点 | +0x548 / +0x638（0xCC） | [V] |
---

# 4　计时赛圈速与赛道识别

> 本章解析游戏的圈速计时系统与赛道身份体系，对应模块功能
> `lap_hook`（计时赛有效圈速记录，log-only）。工程实现细节见
> `LAP_HOOK_NOTES.md`，16 赛道权威表见 `TRACK_IDENTIFICATION.md`。

## 4.1 计时系统架构

游戏圈速计时分三层：

| 层 | 载体 | 职责 |
|---|---|---|
| 计量层 | `IRDSStatistics`（单例，`IRDS.Game`） | 会话级：`absoluteFastestLap`（全场最快圈）/ `fastestTimeAuthor`（作者车号）/ `bestLapTimesInfoByCar`（Dictionary&lt;int, float[]&gt;，每车最佳分段） |
| 导航层 | `IRDSNavigateTWaypoints`（每车一份） | 单车级：`bestLapTimeInfo`（**当前圈**实时三分段，999.0=段未开始哨兵）/ 圈计数 / `OnLapCompleted` 事件族 |
| HUD 层 | `odometerHandler`（玩家车专用） | 圈段事件出口 `HandleSectorsTimes`：模块的唯一切入点 |

关键结构事实：`odometerHandler` 自带完整引用链（`stGUI`→IRDSManager→
`stadistics`→IRDSStatistics；`targetSpeed`→玩家车 `IRDSCarControllInput`→
`navigateTWp`），且持有 `champManager`（`ChampionshipManager`，会话类型标志）
——模块的全部读链都从该类出发，无需额外实例捕获 [V]。

## 4.2 `HandleSectorsTimes` 调用语义

签名：`void HandleSectorsTimes(int sectorOrder, float sectorTime, int sectorQuality, bool validLap, float totalLapTime = 0)`

静态判读（dump.cs）只能给出参数表；真实语义经实机三轮日志裁决（共 4 场会话、
十余圈样本）：

| 参数 | 最终语义 | 备注 |
|---|---|---|
| `sectorOrder` | **0-based**（0/1/2） | v1 按 1-based 判 `==3` 永不命中 [V] |
| `sectorTime` | 本段完成耗时（事件簇首帧） | 簇内后续帧缓涨 10–20ms |
| `sectorQuality` | 分段快慢色码（实测出现 0/2） | 与自己历史分段比较的 UI 色 [?] 精确取值表 |
| `validLap` | **持续状态位**：切弯/逆行即降 0 并保持到本圈结束 | 游戏原生判定，模块直接采信 [V] |
| `totalLapTime` | 仅 order==2 携带完整圈时（= S1+S2+S3）；order 0/1 恒 0 | C# 默认参数 0 的实际效果 [V] |

调用时序为**圈段过线事件簇**（过段后 HUD 刷新期连发数帧，非每帧轮询、
非单次事件）。圈完成信号 = `order==2` 事件本身；若等 order 2→0 回绕再判定，
回绕发生在下一圈 S1 过线（整段 S1 时长之后），会漏掉最后未过绕的圈 [V]。

双信号交叉验证：模块按 `order==2` 快照判定的最快有效圈与游戏
`IRDSStatistics.absoluteFastestLap` 三次会话完全同值（Monza 1:16.669、
MelbourneRifatta 1:22.967）[V]。注意游戏侧字段更新滞后于过圈
（`SubmitForFastestTime` 提交时机在过圈后到下一圈 S1 之间）。

## 4.3 赛道身份体系

- 移动端全部 GP 在单一外壳场景 `MobileScene` 下运行；`IRDSLevelLoadVariables.
  trackToRace` 取值恒为 `MobileScene`，**不含赛道身份** [V]（桌面端语义未验证）。
- 真实赛道身份 = **场景身份**：Built-in 0–15 在 `BuildSettings` 中连续排列
  （`buildIndex 2–17`），`CommonUtilities.GetGPIndex(int activeScene)` 为
  `return activeScene − *(static_obj+0x20)`（8.0.x 减数为 2）[V]。
- **8.1.0 Addressables DLC 赛道破坏了 buildIndex 单一链路** [V]：8.1.0 在 `tracksdlc0`
  bundle 新增 `Singapore` / `NewMelbourne` / `BarcellonaNew` / `Miami`（`gp_index 16–19`），
  通过 `Addressables.LoadSceneAsync(GlobalVariables.sceneToLoad)` 加载，不编入
  `BuildSettings` ⇒ `ActiveSceneBuildIndex = -1`、`GetGPIndex(-1) = -3` [V]。
- 全 20 条权威场景名与映射表见 `TRACK_IDENTIFICATION.md` [V]。
- 运行时探测链：`Photon.Pun.SceneManagerHelper.get_ActiveSceneName()`（全 20 条主判据，
  经 `il2cpp_runtime_invoke` 调用）+ `get_ActiveSceneBuildIndex()` / `CommonUtilities.GetGPIndex`
  （0–15 诊断交叉校验）[V]。

## 4.4 会话类型信号

圈速记录需要区分"计时赛"与其他会话（快速模式正赛、比赛周练习/排位/正赛）。
候选信号实测矩阵：

| 信号 | 计时赛 | 比赛周练习 | 快速模式正赛 | 判定力 |
|---|---|---|---|---|
| `odometerHandler.champManager`（引用存在性） | 非 NULL | 非 NULL | **NULL** | 结构信号 [V] |
| `ChampionshipManager.isTimeAttack` | 1 | 0 | 不可读（引用为 NULL） | 主判据 [V] |
| `IRDSStatistics.isRaceSession`（静态） | [?] | 0 | 1 | 旁证 [V] |
| `IRDSStatistics.isFreePracticeSession`（静态） | [?] | 1 | 0 | 旁证 [V] |
| `IRDSStatistics.timedSession`（静态） | [?] | 1 | 0 | **与字面义相反**（排位/练习=1），勿当"计时赛"判据 [V] |
| `IRDSLevelLoadVariables.raceModes` | 0 | 0 | 0 | 无区分力，排除 [V] |
| `odometerHandler.isQuali` | [?] | 1 | 0 | 语义"非正赛圈速 UI 状态"，非排位专属，弃用 [V] |

终版门禁：`champManager 非 NULL → 按 isTimeAttack 硬判`；
`champManager == NULL → 模式未知 → 挂起`。三路径实测正确 [V]。

## 4.5 载油量：计时赛里不构成圈速变量

> 这一节回答一个曾被认为会影响榜单公平性的问题：**载油量是否影响圈速？**
> 结论：计时赛里玩家改不了油量，且油量不进入车辆物理。两条独立理由，
> 任一条都足以关闭该议题。

### 4.5.1 油量的来源：按赛道长度硬算，非玩家设置

`AlaCarSetup.fuelLoaded`（`+0x4C`）在 `carModifier.Start` 中被写入，值来自
`CommonUtilities.ComputeFuelToLoad(raceLengthSetting, raceMode, trackIndex,
isRace, championshipSession, fuelPerKm)`（RVA `0x179B2E8`）。

`carModifier.Start` 在调用前先算一个合取位 `w21`，再据此选择
`raceMode` 实参（`0x1764520`–`0x1764588`）：

```asm
0x1764520: ldr  w10, [x8, #0xc8]      ; GlobalVariables.raceMode
0x1764524: cmp  w10, #2               ; == 2 ?
0x1764528: cset w10, eq
0x176452c: orr  w21, w21, w10         ; w21 |= (raceMode == 2)
0x1764534: cbz  w21, #0x176456c       ; w21 == 0 → 走 w4 = 5 分支
0x1764554: mov  w4, #6                ; 否则     → raceMode 实参 = 6
0x1764578: mov  w4, #5                ; 计时赛   → raceMode 实参 = 5
```

- **`raceMode == 2` 是游戏自身的计时赛判定**（`0x1764524` 的 `cmp w10,#2`）。
- 计时赛走 `w4 = 5` 分支，`ComputeFuelToLoad` 内 `w23 = 5` 落进
  `0x179b394` 路径：读 `GlobalVariables.static_fields + 0x40`
  （`trackSelStatus` 数组）→ `[trackIndex]` → `scvtf` 转 float → `fmul` 系数
  ⇒ **油量 = f(赛道长度)**，与玩家设置无关。
- 「按比赛长度枚举取 3 / 5 / 10 / 15 / 20 升」那条 jump table
  （`0x179b34c`，常量 `0x40400000`=3.0、`0x40a00000`=5.0、
  `0x41200000`=10.0、`0x41700000`=15.0、`0x41a00000`=20.0，
  超范围返回 `0`）只在 `raceMode ∉ {5,6}` 时命中——那是**正赛/生涯**路径。

⇒ 计时赛的油量是**赛道固有属性**，所有跑同一条赛道的人油量相同，
不构成榜单不公平。[V]

### 4.5.2 油量不进入车辆物理

`IRDSDrivetrain.fuelQty`（`+0x4C`，运行时油量）在整个 `dump.cs` 里
**只有一处字段声明、零方法引用**（`grep -n "fuelQty" dump.cs` 仅命中
`12948` 行），与 `carModifier.carUniqueID` 同型的裸字段。

`IRDSDrivetrain` 的字段集全是**传动系**量——`gearRatios`(0x60)、
`finalDriveRatio`(0x68)、`maxTorque`(0x74)、`rpm`(0xC4)、
`engineInertia`(0x98)、`slipRatio`(0xCC)、`turboRPM`(0x80) 等，
**不含任何质量字段**。⇒ 油量变化不改整车质量，自然不改加速/制动/过弯
性能。[?]

> 置信度说明：`0x4C` 这个偏移在 `.so` 里有 469 个浮点访问点，但多数属
> 其他类的同名偏移（`find_field_access_f.py` 只按偏移匹配、不区分类）。
> 要 100% 确认需 hook `IRDSDrivetrain` 的物理更新函数、比对油量满/空时
> 的加速度曲线。**但 4.5.1 已足够关闭议题，无需再做。**

### 4.5.3 对榜单公平性的意义

圈速榜不需要记录载油量：它不是玩家可调项，也不是跨玩家变量。
这一点与车型（`carId`，玩家可选、确实影响性能）形成对照——
**可选的才需要记录，固定的不需要**。

## 4.6 本篇结论

1. 游戏圈速计时的权威出口是 `odometerHandler.HandleSectorsTimes`：一个调用点
   同时提供分段计时、整圈计时与游戏原生有效圈判定，是外部读取圈速的最小接口。
2. 有效圈判定不应复算。游戏在切弯/逆行时维护的 `validLap` 位是判定的最终产物，
   复算赛道边界（赛车线宽度、四轮出界判定）的成本与误差远高于读 1 bit 结论。
3. 赛道身份体系是"外壳场景 + buildIndex 数学"而非独立场景命名——任何从
   场景名/LLV 字段直接取赛道名的路线都会得到 `MobileScene` 废值。
4. 会话类型是结构信号（哪个管理器被实例化）而非值信号——管理器字段值
   （raceModes/isQuali）在会话间不构成可靠区分。

## 附录 E：圈速篇证据置信度矩阵

| 结论 | 置信度 | 证据 |
|---|---|---|
| `sectorOrder` 0-based；`totalLapTime` 仅 order==2 携带完整圈时 | [V] | 三轮实机日志（4 场会话、十余圈，双信号交叉） |
| `validLap` 为持续状态位（切弯即降 0） | [V] | 圈段行 valid 翻转时序 + `LAPinv` 一致性 |
| 圈完成 = `order==2` 事件，回绕判定会延迟一圈 S1 | [V] | 第 5 圈"消失"事故 + 修复后四圈即时判定 |
| `trackToRace`='MobileScene'（不含赛道身份） | [V] | 3 场会话 LAPtrack 原文 |
| `GetGPIndex = activeScene − GP基址(2)` | [V] | 反汇编全文（14 条指令）+ 实机 buildIndex/gpIndex 对 |
| 16 场景表（buildIndex 2–17）与场景名 | [V] | BuildSettings 权威 + metadata 字面量 + 4/16 实机 LAPscene |
| 模块 best ≡ 游戏侧 `absoluteFastestLap` | [V] | 3 次同值（Monza/Monaco/MelbourneRifatta） |
| 门禁三路径（ta=1 记录 / ta=0 挂起 / NULL 挂起） | [V] | 4 场会话实测 |
| `timedSession` 在排位/练习=1 的语义 | [?] | sessBits=6 单点观测，内部规则未反汇编 |
| `sectorQuality` 精确取值表 | [?] | 实测仅出现 0/2 |
| 非计时赛会话中 `HandleSectorsTimes` 是否混入 AI 车事件 | [?] | 正赛样本中未见 AI 行，但样本量小；门禁挂起后不影响正确性 |
| LLV 单例每场景加载重建 Awake | [V] | 单次快速模式加载 4 次 LAPtrack（指针循环复用） |
| 计时赛油量由 `ComputeFuelToLoad` 按赛道长度算（`raceMode==2` 判定） | [V] | `carModifier.Start` 反汇编 `0x1764520`–`0x1764588` |
| `IRDSDrivetrain.fuelQty` 无 getter/setter（裸字段） | [V] | `grep -n "fuelQty" dump.cs` 仅字段声明 |
| 油量不进入车辆质量 ⇒ 不影响性能 | [?] | `IRDSDrivetrain` 字段集无质量字段（推断）；`0x4C` 有 469 个同偏移访问点未逐一归类 |

## 附录 F：圈速篇关键常数与地址表（8.0.4, 200146）

| 名称 | 值 / RVA | 出处 |
|---|---|---|
| `IRDSLevelLoadVariables.Awake` | 0x199DE28 | dump.cs（8.0.0→8.0.4 增量 +0xC2DC） |
| `odometerHandler.HandleSectorsTimes` | 0x1A0A1C4 | dump.cs（增量 +0xD598） |
| `CommonUtilities.GetGPIndex` | 0x17952F0 | dump.cs + 反汇编 |
| `CommonUtilities.ComputeFuelToLoad` | 0x179B2E8 | dump.cs + 反汇编 |
| `GlobalVariables.raceMode` / `trackSelStatus` / `sV` | 0xC8 / 0x40 / 0xA0 | dump.cs（静态字段） |
| `settingsValues._gameRaceLength` | 0x40 | dump.cs |
| `AlaCarSetup.fuelLoaded` / `IRDSDrivetrain.fuelQty` | 0x4C / 0x4C | dump.cs（不同类、同偏移） |
| `SceneManagerHelper.get_ActiveSceneName` | 0x2AED524 | dump.cs（Photon.Pun） |
| `SceneManagerHelper.get_ActiveSceneBuildIndex` | 0x2AFB85C | dump.cs |
| `IRDSLevelLoadVariables.trackToRace` | 0xB8 | dump.cs（实例字段） |
| `IRDSStatistics.absoluteFastestLap` / `fastestTimeAuthor` | 0xC0 / 0xC4 | dump.cs |
| `IRDSNavigateTWaypoints.bestLapTimeInfo` | 0x240 | dump.cs |
| `LapTimeInfo.sectorOne/Two/Three` | 0x10 / 0x14 / 0x18 | dump.cs |
| `odometerHandler.champManager` / `isQuali` / `timeAttackTimes` | 0x4D8 / 0x2A0 / 0x2E0 | dump.cs |
| `ChampionshipManager.isTimeAttack` | 0x20 | dump.cs |
| `IRDSLevelLoadVariables.raceModes` | 0x158 | dump.cs |
| GP 场景 buildIndex 区间 | 2–17（基址 2） | BuildSettings（data.unity3d） |
| il2cpp 导出（探测链依赖） | `il2cpp_class_from_name` 0x161E358、`il2cpp_class_get_method_from_name` 0x161E380、`il2cpp_runtime_invoke` 0x161EC74、`il2cpp_class_get_fields` 0x161E364、`il2cpp_field_static_get_value` 0x161EA3C、`il2cpp_domain_get*` 0x161E850/0x161E85C、`il2cpp_assembly_get_image` 0x161E320 | libil2cpp.so dynsym |

---

# 5　8.1.0 DLC 赛道加载与重开崩溃竞态

> 本文档分析基于 Ala Mobile `8.1.0`（`versionCode 200151`）`libil2cpp.so`（SHA256 `b199dfdd...`）、`libunity.so`（`8c703a84...`）、Addressables `catalog.json`，以及实机原生崩溃现场（`tombstone_19`）交叉验证。官方版 `split_config.arm64_v8a.apk` 与共存版共享完全相同的 `libil2cpp.so` 与 `libunity.so`，本缺陷属于**游戏原版引擎逻辑缺陷**。

## 5.1 场景载体分化（Built-in 0–15 vs Addressables DLC 16–19）

从 `8.1.0` 起，游戏将 4 条新 DLC 赛道（`Singapore`、`NewMelbourne`、`BarcellonaNew`、`Miami`）迁出内嵌 `BuildSettings`，全部打包至 CDN Addressables 远端资源包 `tracksdlc0_scenes_all_ca47f6b0ce187c74be69f5ac525b4b70.bundle`（实机 `UnityCache/Shared/.../__data` 为 `104,587,470` 字节，SHA256 `5772004bb3...` 与 CDN 原件一致）。

## 5.2 暂停重开卸载链路

在 DLC 赛道中通过暂停菜单点击「重新开始」（或退回前序过渡再热重开同一 DLC 赛道）时，游戏执行如下释放链路：

```
IRDS.UI.pauseHandler.Restart()                         [RVA 0x1A84CFC]
  └─ odometerHandler.ResetRace()                       [RVA 0x1A68ADC]
       ├─ 写 GlobalVariables.sceneToLoad (+0xE8)
       └─ SceneManager.LoadScene("loadingScene")       [RVA 0x1A68CA0]
            └─ AddressablesImpl.OnSceneUnloaded        [RVA 0x3199DE0]
                 └─ ReleaseScene (RefCount 2 → 1)

loaderHandler.<LoadYourAsyncScene>d__8.MoveNext()      [RVA 0x17EFFF8]
  └─ Addressables.Release<SceneInstance>(
       GlobalVariables.currentAddressableSceneHandle)  [RVA 0x17F0154] (RefCount 1 → 0)
       └─ SceneOp.Destroy()                            [RVA 0x323F1B8]
            └─ AssetBundleProvider.Release()           [RVA 0x323930C]
                 └─ AssetBundleResource.Unload()       [RVA 0x3238CC0]
                      └─ AssetBundle.UnloadAsync(true) [RVA 0x3238D48]
```

## 5.3 单帧等待竞态与误路由崩溃

`loaderHandler.<LoadYourAsyncScene>d__8.MoveNext()` 触发 `Addressables.Release`（异步发起 `AssetBundle.UnloadAsync(true)`）后，状态机**仅等待一帧** `yield return new WaitForEndOfFrame()`，随即调用：

- `Application.CanStreamedLevelBeLoaded(GlobalVariables.sceneToLoad)`（调用点 `0x17F01FC`，目标函数 `0x32E4688` — **全 `libil2cpp.so` 唯一调用点**）。

由于 `AssetBundle.UnloadAsync(true)` 尚未完成底层 bundle 解挂：

1. `Application.CanStreamedLevelBeLoaded` **仍然返回 `true`**；
2. 状态机据此误判定该场景可直接作为内建场景加载，分支进入 `LoadBuiltInScene()`（`SceneManager.LoadSceneAsync`，`0x17EFEEC`），跳过 `LoadAddressableScene()`（`Addressables.LoadSceneAsync`，`0x17EFB94`）；
3. 随后后台 `Loading.Preload` 线程推进异步卸载收尾，关闭 `tracksdlc0_scenes_all` 对应文件描述符（`tombstone_19` 的 `open files:` 列表已无该 bundle fd）；
4. 与此同时内建场景加载路径继续读取同一 bundle 归档流，触发 `libunity.so` 中 `CachedReader`（`0x605E34` / `0x605F1C`）越界检查 `end_pos > FileAccessor::GetFileLength()`：
   `The file 'archive:/CAB-e4cfaa6e515a7eaa74858d200027e7f0/CAB-fea6561da8efc0b5510ccf89457ed581.sharedAssets' is corrupted! ... [Position out of bounds!]`；
5. 引擎随后于 `libunity.so`（`0xD76614`，`lr` 邻近 `*618`）触发 `raise(SIGTRAP)` 原生崩溃。

## 5.4 Addressables 正常路径的同步护栏

当路由至正确的 `LoadAddressableScene()`（`Addressables.LoadSceneAsync`）时，`AssetBundleProvider.Provide` 会挂载跟踪 Addressables 内部的 `m_UnloadingBundles` 集合，等待前次 `UnloadAsync(true)` 彻底落地后再重新加载同一 bundle，避免卸载与重读并发。

## 5.5 本篇结论

1. `8.1.0` 四条 DLC 赛道的暂停重开闪退并非缓存损坏或外部修改所致，而是原版 `loaderHandler.<LoadYourAsyncScene>d__8` 只等待单帧就用 `CanStreamedLevelBeLoaded` 做路由裁决导致的经典 TOCTOU 竞态。[V]
2. `Application.CanStreamedLevelBeLoaded` 在整个游戏脚本域内仅有 `loaderHandler.<LoadYourAsyncScene>d__8` 一处调用点，将其对 Addressables DLC 场景的返回值收束为 `false`，即可强制绕回自带 `m_UnloadingBundles` 串行排队的 `LoadAddressableScene()` 路径。[V]
3. **`8.1.0 Beta 2`（`200153`）官方已原生修复本缺陷**：官方从 `libil2cpp.so` 中移除了 `UnityEngine.Application.CanStreamedLevelBeLoaded`，改为在 `loaderHandler.<LoadYourAsyncScene>d__8.MoveNext()`（`200153`: `0x180794C`）完成 `Addressables.Release<SceneInstance>` 与 `WaitForEndOfFrame` 后调用新增的 `loaderHandler.IsBuiltInScene()`（`200153`: `0x18072E8`，遍历 `SceneManager.sceneCountInBuildSettings` 与 `SceneUtility.GetScenePathByBuildIndex` 判定）。Addressables DLC 场景不在 BuildSettings 中，因此确定性进入 `LoadAddressableScene()`（`200153`: `0x1807254`），不再误走 `LoadBuiltInScene()` 触发卸载竞态。[V]

## 附录 G：DLC 重开篇证据置信度矩阵

| 结论 | 置信度 | 证据 |
|---|---|---|
| 官方版与共存版共享完全一致的 `libil2cpp.so` / `libunity.so` 与 CDN bundle | [V] | APK `sha256sum` 比对 + `MEIZU 20` 缓存 `__data` 校验 |
| `UnloadAsync(true)` + 单帧等待后 `CanStreamedLevelBeLoaded` 仍返 `true` 致误走 `LoadBuiltInScene` | [V] | `libil2cpp.so` 反汇编全链（`0x17EFFF8`–`0x3238D48`） |
| 唯一调用点在 `0x17F01FC`；强制返回 `false` 经 `LoadAddressableScene` 可消除崩溃 | [V] | 全 `.so` xref 核对 + 实机 `Miami` 暂停重开未再触发 `SIGTRAP` |
| `Loading.Preload` 崩溃现场为卸载后 `CachedReader` 越界触发 `SIGTRAP` | [V] | `tombstone_19` 堆栈 / `open files` + `libunity.so` `0x605E34`/`0xD76614` |
| `8.1.0 Beta 2 (200153)` 移除 `CanStreamedLevelBeLoaded` 并改用 `loaderHandler.IsBuiltInScene` 消除重开竞态 | [V] | `200153` `dump.cs` + `0x180794C` / `0x18072E8` / `0x1807254` 反汇编 |

## 附录 H：DLC 重开篇关键地址表（8.1.0, 200151 / Beta 2, 200153）

| 符号 / 字段 | RVA / 偏移 | 角色 |
|---|---|---|
| `IRDS.UI.pauseHandler.Restart` | `0x1A84CFC` | 暂停菜单重开入口 |
| `odometerHandler.ResetRace` / `LoadScene("loadingScene")` | `0x1A68ADC` / `0x1A68CA0` | 保存场景名并切入加载场景 |
| `GlobalVariables.sceneToLoad` | `+0xE8` | 待加载场景名字段 |
| `AddressablesImpl.OnSceneUnloaded` | `0x3199DE0` | `ReleaseScene`（RefCount 2→1） |
| `loaderHandler.<LoadYourAsyncScene>d__8.MoveNext` | `0x17EFFF8`（`200153`: `0x180794C`） | 场景异步加载状态机 |
| `Addressables.Release<SceneInstance>` 调用 / `CanStreamed` 调用点 | `0x17F0154` / `0x17F01FC` | 触发释放 & `200151` 唯一路由决策点 |
| `loaderHandler.IsBuiltInScene` | `200153`: `0x18072E8` | `Beta 2` 新增 BuildSettings 场景检查（取代 `CanStreamedLevelBeLoaded`） |
| `LoadBuiltInScene` / `LoadAddressableScene` 分支 | `0x17EFEEC` / `0x17EFB94`（`200153`: `0x1807254`） | 误走内建分支 vs Addressables 分支 |
| `SceneOp.Destroy` / `AssetBundleProvider.Release` | `0x323F1B8` / `0x323930C` | Addressables 场景/bundle 释放 |
| `AssetBundleResource.Unload` / `AssetBundle.UnloadAsync` | `0x3238CC0` / `0x3238D48` | 异步卸载 bundle（RefCount 1→0） |
| `GameDatabase.RegisterTrackDLC` | `0x1AB9864`（`200153` 已退役） | 登记 `TrackDLCManifest` DLC 场景名（`200151` 模块 hook 采集点） |
| `Application.CanStreamedLevelBeLoaded` | `0x32E4688`（`200153` 已移除） | `200151` 路由判断目标函数（模块 hook 拦截点） |
| `CachedReader` 越界检查 / `SIGTRAP` 崩溃点 | `0x605E34`·`0x605F1C` / `0xD76614` | `libunity.so` 崩溃现场 |

---

# 6　8.1.0 涂装与头盔材质及运行期重载机制

> 本文档分析基于 Ala Mobile `8.1.0`（`versionCode 200151`）`libil2cpp.so` 反汇编、`script.json` 与 `.rela.dyn` GOT 重定位解析及真机（`MEIZU_20` / `OPD2413`）运行期实测交叉验证。阐述游戏如何在材质属性、静态读取链与 `carModifier` 生命周期中消费自定义涂装、赛车服与头盔。

## 6.1 着色器真实属性名：`_MainTex1` 与 `_BumpMap1`

游戏用于车辆车身、赛车服及自定义头盔的着色器纹理槽位**不是** Unity 标准内置的 `"_MainTex"`：

1. 经 `.rela.dyn` 重定位表反向解析 GOT 指针（`0x3735650` → stringliteral `0x385c710`；`0x3739ff8` → stringliteral `0x385bc40`），确认运行期 `Material.SetTexture` / `GetTexture` 写入与读取的纹理属性名分别为 **`"_MainTex1"`**（反照率/自定义涂装）与 **`"_BumpMap1"`**（法线/高光相关）。
2. **`sharedMaterialsManager.AssignCorrectMaterials()` 的缓存跳过守卫（`0x1A90A10`）**：当 `raceLiveryCustomizer.liveryParts[]` 上对应渲染器的 `sharedMaterial` 仍持有非空 `"_MainTex1"` 或 `"_BumpMap1"`，且 `customizedLiveriesList` / `customizedDriverSuitesList` 仍有缓存纹理时，函数直接走早期跳过分支，不会重调 `SaveLoadManager.loadSetLivery` / `loadCustomSuit`。

## 6.2 `carModifier` 头盔替换单向性与快照需求

游戏原版逻辑仅面向“单次进赛道静态装配”，不具备运行期从自定义头盔直接卸回原厂头盔的能力：

1. 在 `carModifier.Start`（`0x17A6B84`）中，仅当自定义头盔开关字段 `switchHelmet`（`+0x2E8`）置位时，才通过 `Resources.Load` 将 `helmetGo` 的 `MeshFilter.sharedMesh` 替换为 `"customRaceHelmet"`、渲染器材质替换为 `"helmetCustomRace"` 并为其设置 `"_MainTex1"`，同时依 `playercar`（`+0x9C`）布尔值将 `localEulerAngles` 设作 `(+90f, 0, 0)`（玩家车）或 `(-90f, 0, 0)`（AI 车）。
2. **`carModifier` 自身不保留原厂头盔网格、材质与旋转角引用**；一旦进入赛中前已被替换成自定义头盔，运行期直接清除 `switchHelmet`/`customHelmetTex` 无法恢复原厂造型，必须在 `carModifier.Start` 进入原始替换前或首次刷新时，先对 `helmetGo` 的 `(sharedMesh, sharedMaterial, localEulerAngles)` 拍照并以 `GCHandle` 固定（`carModifier.OnDestroy` `0x17AF56C` 释放句柄）。

## 6.3 运行期全场景消费者矩阵

游戏内所有读涂装/赛车服/头盔的活跃组件可划分为七类场景脚本，均须在 Unity 主线程（`UnityMain`）调用其刷新方法：

| 组件类 | 职责与场景位置 | 关键依赖与刷新前提 |
|---|---|---|
| `customLiverySetter` | 车库/菜单车模车贴 | 须先过滤 `carDefinition != null`，再调用 `SetLivery()` |
| `DriversUpdater` | 车手界面队伍模型 | 激活对象且 `currentTeam >= 0`、`driversBodies != null`，调用 `UpdateDriversMaterials(currentTeam)` |
| `EnableCar` | 车库/展示台车手服与双头盔切换 | 清旧 `customSuitTexture` / `customHelmetTexture`；切回原厂时手动显隐 `driverHelmets[0/1]` 后调 `InitializeDriverMaterials()` |
| `DriverAppearance` | 车手外观展示 | 清旧 `customSuitTexture` / `customHelmetTexture` 后调 `InitializeDriverMaterials()` |
| `sharedMaterialsManager` + `raceLiveryCustomizer` | 赛中车贴与赛车服主管理器 | 须先逐一清空 `liveryParts[]`（`_MainTex1`+`_BumpMap1`）与 `driverParts[]`（`_MainTex1`）的 `sharedMaterial` 纹理属性及 `customizedDriverSuitesList` / `customizedLiveriesList`，再调 `AssignCorrectMaterials()` |
| `SetCustomHelmet` | 菜单/过渡场景独立头盔 | 按 `GlobalVariables.raceMode`（`2`→`GlobalVariables.currentDriver`；`0`→`ChampionshipData.currentDriver`；否则回落 `GetComponentInParent<carModifier>().carNumber`）取 `driverId`，清 `customHelmetTex` 后分流 `SetProperHelmet(driverId)` 或切回 `standardHelmet` |
| `carModifier` | 赛中全部实车（`!isSafetyCar`） | 以 `carNumber`（`+0x68`）作 `driverId`；自定义时载入 `customRaceHelmet` / `helmetCustomRace` 并写 `inst_mat._MainTex1` 与 `±90°` 旋转；切回原厂时还原快照 `(sharedMesh, sharedMaterial, localEulerAngles)` |

## 6.4 全局帧循环与切前台 hook 选型

- **`EventSystem.Update`（`0x3563C48`）**：`Rewired.Integration.UnityUI.RewiredEventSystem.Update`（`0x195E97C`）亦会直接调用基类 `EventSystem.Update`，在全游戏生命期（菜单/车库/赛道）恒定运行于 `UnityMain` 线程，可作为零轮询 FUSE 的场景重载调度入口。
- **`Rewired.InputManager_Base.OnApplicationFocus`（`0x2C70F88`）**：挂接于 `_dontDestroyOnLoad` 常驻输入管理器，用于替代指令体过短（仅 20 字节不宜安全 inline hook）的 `EventSystem.OnApplicationFocus`（`0x3563C34`），在用户从外部切回游戏焦点时置位一次 `stat`（含 `st_ino`）复检标记，避免每帧系统调用带来卡顿。

## 6.5 车队/车手名录解析链、原厂哨兵与存档隔离（8.1.0 Release, `200155`）

基于 `8.1.0` 正式版（`versionCode 200155`）`libil2cpp.so` 反汇编与 `datapack.unity3d` / `data.unity3d` 资源解析实证：

1. **原厂涂装哨兵 `"std"` `[V]`**：`CustomizedLiveries.GetLivery(teamId)`（`0x18E9268`）在未设置自定义涂装时返回字面量 **`"std"`**（GOT `0x3771cc8` → `0x389cc20`）；`customLiverySetter.SetLivery` 与 `sharedMaterialsManager.AssignCorrectMaterials` 均以 `"std"` 判定回落原厂材质。
2. **运行期读取漏斗 vs 编辑器持久化隔离 `[V]`**：
   - 所有车库 UI、赛前界面、积分榜与赛道内车队/车手名称、引擎名、国籍与 3 字母简写均汇聚至单一入口 **`AnagraphicCustomizationManager.GetResolvedTeam(teamId)`**（`0x17B6B60`；`GetResolvedTeamFromDriverId` 与 `GetResolvedDriverFromDriverId` 均内部转调它），返回 `ResolvedTeamData`（`+0x18 teamName`、`+0x20 engineName`、`+0x28 nationality`、`+0x30 driver1`、`+0x38 driver2`）与 `ResolvedDriverData`（四字段独立：`+0x10 firstName`、`+0x18 lastName`、`+0x20 shortName`、`+0x28 nationality`）。
   - 游戏内置车队/车手编辑器（`editCarsNamesHandler.Start` / `UpdateTeam`）走独立路径 **`GetTeamCustomization`**（`0x17B802C`）读写用户持久化 `CustomDatabase`。因此只拦截 `GetResolvedTeam`（并在强制原厂模式从 `GameDatabase.Instance.GetTeamById(teamId)` 还原原始数据）即可在不污染用户存档的前提下动态覆写全部展示文本。
3. **全游戏 47 处 `GetResolved*` 调用分类与 11 处全名上下文 `[V]`**：全 `.so` 调用图扫描实证 `AnagraphicCustomizationManager.GetResolved*` 共 47 处调用方，其中 16 处仅读 `shortName`（`ZHO`）、9 处仅读 `lastName`（`Zhou`）、11 处展示全名（`firstName + lastName`）：
   - `CarsMenuHandler.ChangeCar`（`0x17C8C7C`）与 `CarsMenuHandler.RefreshCarName`（`0x17C929C`）在同一方法内先以 `firstName + " " + lastName` 拼接全名，随后直接把 `rdd.lastName` 传入 **`CarsMenuHandler.ShowTheDriversInSelection(drvOne, drvTwo)`**（`0x17C962C`）设置车手选择按钮文案；若为姓前名后车手（如 `Zhou Guanyu`）在全名上下文临时交换 `firstName`/`lastName`，必须同步拦截 `ShowTheDriversInSelection` 将按钮参数映回姓氏（`"Zhou"`）。
   - 赛后/排位/锦标赛全部 5 处积分榜（`ResultsHandler.Start`、`ResultsHandler.arrangeDriverResults`、`QualifyResultsHandler.ShowChampionshipResults`、`ChampionshipManager.PopulatePreviousSessionResults`、`ChampionshipManager.arrangeDriverResults`）均汇聚至单一入口 **`StandingsManager.PopulateStandings`**（`0x181C140`，纯寄存器入参）。
   - 其余 5 处全名上下文为 `NameDisplayer.ShowNameNow`（`0x181DE24`）、`prerunHandler.retrieveCarAndDriverName`（`0x1AA1B14`）、`DriverFaceCustomizationManager.InitializeDriver`（`0x17D3280`）、`FaceEditorSuitLoader.Start`（`0x1AC9788`）与本地多人选人 **`LocalMultiplayerSelectionPlayer.SelectDriver`**（`0x17AA89C`）。
4. **双 `TextMeshProUGUI` 控件强调样式对齐（全场景 408B 资产 diff 实证）`[V]`**：
   - 全量扫描 `level2..30` 与 `resources.assets` 中拆分名/姓的 `TextMeshProUGUI` 序列化体（408B 逐字段 diff）证实：**全游戏仅存在 2 处双 TMP 姓名控件**，且二者成对控件之间**唯一不同**的序列化字段是 `tail+0xd8`（`m_fontStyle`）：
     - **领奖台**（`DriverFaceCustomizationManager.InitializeDriver` `0x17D3280`，`level30`）：`driversFirstNames[0..2]`（`+0x38`）= `0x00`（`Normal`），`driversLastNames[0..2]`（`+0x40`）= `0x10`（`UpperCase`）；
     - **积分榜**（`StandingUIEntry`，`resources.assets` / `level23`）：`firstNameTxt`（`+0x28`）= `0x00`（`Normal`），`lastNameTxt`（`+0x38`）= `0x01`（`Bold`）。
   - 其余 6 处单 TMP 全名展示均走普通 `String.Concat3(firstName, " ", lastName)` 无拆分样式。
   - 若仅交换 `firstName`/`lastName` 文案而不调整 `m_fontStyle`，领奖台会渲染为 `Zhou` / `GUANYU`、积分榜会把加粗落在 `Guanyu` 上；经 IL2CPP 反射调用 `TMPro.TMP_Text.set_fontStyle`（`0x32B59AC`，内部自动置 `m_havePropertiesChanged = true` `+0x370` 并调 `SetVerticesDirty()` + `SetLayoutDirty()`）幂等交换强调位（`0x01 | 0x10 | 0x20`）即可在领奖台呈现 `ZHOU` / `Guanyu`、在积分榜呈现粗体 `Zhou` / 常规 `Guanyu`。
5. **国旗精灵与 TMP 字体约束 `[V]`**：`datapack.unity3d :: country` 与 `data.unity3d` `ResourceManager` 共提供 **266 面**小写 ISO2 `flags/<iso2>` 精灵（覆盖全部 F1 历史车队与车手国籍）；游戏内置 TMP 字体图集对非 ASCII 拉丁变音字符（如 `Pérez`/`Hülkenberg`/`Räikkönen`）缺字或渲染严重失真，且车手 UI 布局要求严格两段 `FirstName LastName`（纯可打印 ASCII `0x20..0x7E`）。

## 6.6 车队官方配色管线（8.1.0 Release, `200155`）

1. **赛中配色唯一出口 `[V]`**：`LiveryColorManager.SetTeamColors(teamId, Color32 c1, Color32 c2)`（`0x1806E54`）承接全部三条赛道配色路径——`AssignCustomTeamColor`、`AssignCustomTeamColorSwitch` 与 `AssignStandardTeamColor`（当自定义贴图缺少 4px 角落色标时，`AssignCustomTeamColor` 亦自动回落 `AssignStandardTeamColor` → `SetTeamColors`）。
2. **车库/赛前配色入口 `[V]`**：车库与赛前 UI 消费 `customLiverySetter.teamColors[0..1]`（`+0x58`），由 `customLiverySetter.CheckCustomTeamColors` 填充；同时拦截 `SetTeamColors` 与 `CheckCustomTeamColors` 即可让现实涂装的 F1 官方主副色在全场景优先于贴图 4px 色标生效。

## 附录 I：涂装重载篇证据置信度矩阵

| 结论 | 置信度 | 证据 |
|---|---|---|
| 游戏材质读写 `"_MainTex1"` 与 `"_BumpMap1"` 而非 `"_MainTex"` | [V] | `.rela.dyn` `0x3735650` / `0x3739ff8` → `0x385c710` / `0x385bc40` + `sharedMaterialsManager` `0x1A90A10` 早期跳过实证 |
| `carModifier.Start`（`0x17A6B84`）单向替换 `customRaceHelmet` / `helmetCustomRace` 及 `±90°` 旋转 | [V] | `libil2cpp.so` 反汇编 + 双机（`MEIZU_20` / `OPD2413`）自定义↔原厂实测通过 |
| `EventSystem.OnApplicationFocus`（`0x3563C34`）仅 20B；改 hook `InputManager_Base.OnApplicationFocus`（`0x2C70F88`）+ `EventSystem.Update`（`0x3563C48`） | [V] | 反汇编长度核查 + 双机 `1.0.6 Beta 1` 真机实时切换实测 |
| `CustomizedLiveries.GetLivery` 原厂哨兵为 `"std"`；`GetResolvedTeam` 与 `GetTeamCustomization` 存档隔离；`ShowTheDriversInSelection` 与 `SetTeamColors` 出口完整覆盖 | [V] | `8.1.0` Release (`200155`) `libil2cpp.so` 反汇编（GOT `0x3771cc8` + 9 个新 RVA）+ `datapack.unity3d` 266 国旗统计 + `MEIZU_20` 实机验收通过 |
| 全游戏 47 处 `GetResolved*` 调用含 11 处全名（含 `StandingsManager.PopulateStandings` 单一漏斗与 `LocalMultiplayerSelectionPlayer.SelectDriver`）；全场景仅领奖台（`0x10`）与积分榜（`0x01`）为双 TMP 且仅 `m_fontStyle`（`tail+0xd8`）不同 | [V] | `200155` `libil2cpp.so` 全节调用图扫描 + `level2..30`/`resources.assets` 408B TMP 资产 diff + `MEIZU_20` 领奖台 `ZHOU`/`Guanyu` 与积分榜粗体 `Zhou` 实机验收通过 |

## 附录 J：涂装重载篇关键地址表（8.1.0, `200151` / `200155`）

| 符号 / 字段 | RVA / 偏移 | 角色 |
|---|---|---|
| `CustomizedLiveries.GetLivery` | `0x18D1C50` (`200151`) / `0x18E9268` (`200155`) | 车身涂装与质感查询入口（原厂返回 `"std"`） |
| `SaveLoadManager.loadSetLivery` / `loadCustomHelmet` / `loadCustomSuit` | `0x18FB9F8` / `0x18FBC08` / `0x18FBCE0` (`200151`) | 贴图纹理加载静态入口 |
| `importExportCustomLiveries.ExportLivery` | `0x1AD289C` (`200151`) | 原生相册导出（激活自定义/试用时拦截） |
| `UnityEngine.EventSystems.EventSystem.Update` | `0x3563C48` (`200151`) | `UnityMain` 全局场景刷新调度 hook |
| `Rewired.InputManager_Base.OnApplicationFocus` | `0x2C70F88` (`200151`) | `_dontDestroyOnLoad` 切前台配置重检 hook |
| `carModifier.Start` / `carModifier.OnDestroy` | `0x17A6B84` / `0x17AF56C` (`200151`) | 原厂头盔快照采集与句柄释放 |
| `carModifier.carNumber` / `playercar` / `switchHelmet` | `+0x68` / `+0x9C` / `+0x2E8` | 实车车手号、玩家标识与自定义头盔标志 |
| `AnagraphicCustomizationManager.GetResolvedTeam` / `GetTeamCustomization` | `0x17B6B60` / `0x17B802C` (`200155`) | 运行期车队/车手名录唯一漏斗 vs 内置编辑器持久化读写入口 |
| `LiveryColorManager.SetTeamColors` | `0x1806E54` (`200155`) | 赛中车队主副色统一写入出口 |
| `CarsMenuHandler.ChangeCar` / `RefreshCarName` / `ShowTheDriversInSelection` | `0x17C8C7C` / `0x17C929C` / `0x17C962C` (`200155`) | 车库切车、刷新车名与选车手按钮双消费入口 |
| `NameDisplayer.ShowNameNow` / `prerunHandler.retrieveCarAndDriverName` | `0x181DE24` / `0x1AA1B14` (`200155`) | 全名展示与赛前车名/车手名读取入口 |
| `DriverFaceCustomizationManager.InitializeDriver` / `FaceEditorSuitLoader.Start` | `0x17D3280` / `0x1AC9788` (`200155`) | 领奖台（双 TMP `driversFirstNames`/`driversLastNames` `+0x38/+0x40`）与赛车服预览全名展示入口 |
| `StandingsManager.PopulateStandings` / `LocalMultiplayerSelectionPlayer.SelectDriver` | `0x181C140` / `0x17AA89C` (`200155`) | 赛后/排位/总榜 5 处积分榜单一漏斗（`StandingUIEntry` `+0x28/+0x38`）与本地多人选人全名入口 |
| `TMPro.TMP_Text.set_fontStyle` | `0x32B59AC` (`200155`) | 双 TMP 强调位（`Bold=0x01` / `UpperCase=0x10`）幂等交换写入口 |

