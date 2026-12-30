// ═══════════════════════════════════════════════════════════════════════════
// lap_hook.c — 计时赛有效圈速监听（log-only，无 UI、不干预游戏行为）
//
// 信号链（全部字段已由 8.0.4 dump.cs 实证，见 OffsetTable.kt）：
//   IRDSLevelLoadVariables::Awake → 捕获 LLV 单例（DontDestroyOnLoad 常驻），
//     trackToRace(0xB8, IL2CPP string) = 赛道名（游戏中 16 条 GP 赛道，
//     stringliteral: Australian/Austrian/Bahrain/Belgian/Brazilian/British/
//     Canadian/Chinese/Emirates/German/Hungarian/Italian/Japanese/Monaco/
//     Motorvalley/Spanish GP）。
//   odometerHandler::HandleSectorsTimes(sectorOrder, sectorTime,
//     sectorQuality, validLap, totalLapTime) — 游戏自己的圈段事件，
//     validLap 是游戏切弯/逆行判定的最终产物，模块直接采信不复算。
//
// 对照读链（全部从回调 this 出发，回调中对象必存活，无悬空指针风险）：
//   odometerHandler+0xF8 stGUI (IRDSManager)
//     → +0x68 stadistics (IRDSStatistics)
//       → absoluteFastestLap(0xC0) / fastestTimeAuthor(0xC4)
//   odometerHandler+0xE8 targetSpeed (IRDSCarControllInput，玩家车)
//     → +0xF0 navigateTWp (IRDSNavigateTWaypoints)
//       → bestLapTimeInfo(0x240, LapTimeInfo*)
//         → sectorOne/Two/Three (0x10/0x14/0x18)
//
// 红线自查：纯透传只读，不写任何游戏字段，AI 车零影响；指令级拦截未使用，
// 无 FPSIMD 污染问题（见 docs/MODULE_ABS_NOTES §2c）。
// ⚠️ 记录门禁红线：**只记计时赛（TimeAttack），其他会话一律挂起**——
//    非计时赛 session 中 LAPgate 首行提示 + 全部 LAP 各行不打。用户需求
//    定案（2026-08-31）：正赛 LM 被误记为 LAPinv 一例即证明必须 gate。
//
// 实机已裁决（2026-08-31，165 行 LAP 日志）：
//   - HandleSectorsTimes 是**圈段过线事件簇**调用（过段后 HUD 刷新期连发
//     数帧）：order 0/1/2 各自过段时触发；sectorOrder 0-based。
//   - order==2 事件本身即"圈完成"：totalLapTime 携带完整圈时（= S1+S2+S3），
//     order 0/1 的 totalLap 恒 0。圈完成判定在此刻做，不等 order 2→0 回绕
//     （回绕在下一圈 S1 过线才发生——第一版在此吃了 30s+ 延迟假象）。
//   - validLap 是持续状态位（切弯即降 0 并保持到本圈结束）。
//   - trackToRace = 'MobileScene'（场景名，非赛道名）——16 赛道识别需另接
//     信号源（候选：CommonUtilities.GetGPIndex(activeScene) / 场景
//     buildIndex，待反汇编）。
//   - IRDSStatistics.absoluteFastestLap 有值（author=4），但更新滞后于
//     圈完成（SubmitForFastestTime 提交时机待查）。
//   - IRDSNavigateTWaypoints.bestLapTimeInfo(0x240) 是"当前圈实时分段"，
//     999.0 = 段未开始哨兵，非历史最佳。
// ═══════════════════════════════════════════════════════════════════════════
#include "lap_hook.h"
#include "livery_hook.h"
#include "native_log.h"
#include "crash_hook.h"
// 本圈车型快照要用 pedal_hook 的探针 getter（proxy_car_controller 每物理帧
// 刷新的 carModifier 缓存）。圈边界读一次即可，不引入新的采样点。
#include "pedal_hook.h"
#include <dlfcn.h>
#include <elf.h>
#include <inttypes.h>
#include <link.h>
#include <math.h>
#include <stdbool.h>
#include <stdint.h>
#include <stdio.h>
#include <string.h>

#define LOG_TAG "AlaMobileTool"
#define LOGI(...) NLOGI(__VA_ARGS__)
#define LOGW(...) NLOGW(__VA_ARGS__)
#define LOGE(...) NLOGE(__VA_ARGS__)

#include "shadowhook.h"

// ── IL2CPP 内存布局 ──
#define IL2CPP_STRING_LENGTH_OFFSET 0x10
#define IL2CPP_STRING_CHARS_OFFSET  0x14

// ── 实例字段偏移（8.1.0 / 200151 dump.cs 实证）──
#define OFF_LLV_TRACK_TO_RACE         0xB8    // IRDSLevelLoadVariables.trackToRace (string)
#define OFF_ODOMETER_ST_GUI           0xF8    // odometerHandler.stGUI (IRDSManager) — 8.1.0 -8
#define OFF_ODOMETER_TARGET_SPEED     0xE8    // odometerHandler.targetSpeed (IRDSCarControllInput) — 8.1.0 -8
#define OFF_ODOMETER_CHAMP_MANAGER    0x4D8   // odometerHandler.champManager (ChampionshipManager) — 8.1.0 -8
#define OFF_CHAMP_IS_TIME_ATTACK      0x20    // ChampionshipManager.isTimeAttack (bool)
#define OFF_ODOMETER_IS_QUALI         0x2A8   // odometerHandler.isQuali (bool)
#define OFF_ODOMETER_TA_TIMES         0x2E8   // odometerHandler.timeAttackTimes (List<float>)
#define OFF_LLV_RACE_MODES            0x158   // IRDSLevelLoadVariables.raceModes (enum int)
#define OFF_LIST_SIZE                 0x18    // IL2CPP List<T>.size (int32)
#define OFF_MANAGER_STADISTICS        0x68    // IRDSManager.stadistics (IRDSStatistics)
#define OFF_STATS_ABS_FASTEST_LAP     0xC0    // IRDSStatistics.absoluteFastestLap (float)
#define OFF_STATS_FASTEST_AUTHOR      0xC4    // IRDSStatistics.fastestTimeAuthor (int)
#define OFF_CAR_INPUTS_NAVIGATE_WP    0xF0    // IRDSCarControllInput.navigateTWp (IRDSNavigateTWaypoints)
#define OFF_NAV_BEST_LAP_TIME_INFO    0x248   // IRDSNavigateTWaypoints.bestLapTimeInfo (LapTimeInfo*，8.1.1 +0x8)
#define OFF_LAP_INFO_SECTOR_ONE       0x10    // LapTimeInfo.sectorOne (float)
#define OFF_LAP_INFO_SECTOR_TWO       0x14    // LapTimeInfo.sectorTwo (float)
#define OFF_LAP_INFO_SECTOR_THREE     0x18    // LapTimeInfo.sectorThree (float)

typedef void *(*orig_llv_awake_t)(void *this, void *method_info);
typedef void *(*orig_handle_sectors_t)(void *this, int sector_order, float sector_time,
                                       int sector_quality, uint8_t valid_lap,
                                       float total_lap_time, void *method_info);

static lap_hook_config_t g_config = {0};

// LLV 单例实例（LLV.Awake hook 捕获，Unity 主线程写；HandleSectorsTimes
// 同在主线程读——同线程无竞态，volatile 仅防编译器跨调用缓存）。
static void *volatile g_llv = NULL;

// 会话（赛道）最佳有效圈。0 = 尚无有效圈（float 正值域内用 0 做哨兵，
// 真·+inf 在 32 位浮点下与 NaN 比较有坑）。LLV.Awake（场景重载/换赛道）
// 重置——与游戏"重新开始"语义对齐。
static volatile float g_best_valid_lap = 0.0f;

// ── 圈事件节流状态（实机 2026-08-31/09-01 两轮裁决：HandleSectorsTimes
// 是**圈段过线事件簇**调用（过段后 HUD 刷新期连发数帧），sectorOrder
// 0-based；order==2 事件本身即"圈完成"，totalLapTime 携带完整圈时，
// order 0/1 的 totalLap 恒 0；validLap 为持续状态位，切弯即降 0）。
// - 日志只在**圈段边界或有效位翻转**时打（每圈 ~4 行，防洪水）；
// - 圈完成判定 = order==2 事件首次出现（不等 2→0 回绕 —— 回绕发生在
//   下一圈 S1 过线，会延迟 30s+ 才消费，第二轮五圈的第 5 圈因此"消失"）。
static int g_last_order = -1;
static int g_last_valid = -1;
static char g_track_name[64] = "?";              // 最近一次读到的 trackToRace（ASCII 摘录）
static volatile int32_t g_current_gp_index = -1; // LAPscene 探测结果（0..19，-1=未知）

// ── 围场上传单槽缓冲 ──
// order==2 有效圈边界写入 (gp_index, lap_ms, 辅助配置)；Java 层 1Hz 轮询
// lap_poll_upload() 取走。单槽 + seq 校验：写侧只进（seq 递增），读侧消费后
// 置 consumed；圈完成分钟级一遇，丢槽概率可忽略（轮询窗口 1s vs 事件间隔 30s+）。
// version_code 由 Java 层自填（native 不读游戏版本——VersionGate 已在 Java 判定）。
static volatile int32_t g_upload_seq = 0;        // 事件序号（0=无待传）
static volatile int32_t g_upload_gp = -1;
static volatile int32_t g_upload_lap_ms = 0;
static volatile int32_t g_upload_consumed_seq = 0;  // Java 已消费到的 seq
// 本圈要上报的辅助配置码（0 = 整圈不一致或未推配置 → 记缺失）。
// 只在 order==2 事件内写入，与 lap_ms 同批发布。
static volatile int32_t g_upload_assist[5] = {0, 0, 0, 0, 0};

// ── 本圈车型 + 调教快照（2026-10-26）──
// 与 g_upload_assist 同批：圈边界写入，随后 g_upload_seq++ 发布。
// 车型走 pedal_hook 的探针 getter（proxy_car_controller 每物理帧刷新缓存），
// 调教走静态字段 GlobalVariables.currentCarSetup（零 hook）。
//
// ⚠️ 与辅助配置的 epoch 一致性检测**无关**：车型在赛道内不会变（换车要退场），
//    调教对象在赛道内稳定（唯一写入点 ApplyCurrentSetupPreRun 全在"进赛道前"
//    路径）——两者天然是"整圈一致"的，不需要快照比对。
// ⚠️ 缺失用独立标志（has_setup / car_id < 0）表达，不用"数值等于哨兵"——
//    浮点值域连续，任何数值哨兵都可能撞上合法值。
static volatile int32_t g_upload_car_id = -1;
static volatile int32_t g_upload_car_era = -1;
static volatile int32_t g_upload_has_setup = 0;
// 顺序与 lap_upload_t 的 setup_* 字段一一对应（见下 enum）。
enum {
    US_FRONT_WING = 0, US_REAR_WING,
    US_FRONT_RIDE, US_REAR_RIDE,
    US_BRAKE_BIAS,
    US_FRONT_STIFF, US_REAR_STIFF,
    US_FRONT_ROLLBAR, US_REAR_ROLLBAR,
    US_FRONT_CAMBER, US_REAR_CAMBER,
    US_FRONT_TOE, US_REAR_TOE,
    US_COUNT
};
static volatile float g_upload_setup[US_COUNT] = {0};

// ── 整圈辅助配置一致性检测（**逐维** epoch 快照法）──
//
// 目标：判断"这一整圈里玩家的踏板/TC/ABS 配置有没有变过"。配置是离散枚举
// （不可能连续变化），所以只需检测**变更事件**，不必逐帧采样。
//
// 为什么用 epoch 计数器而不是逐个字段比对：配置变了又改回原值时，逐字段比
// 对会判"没变"（属于碰运气式漏判）；epoch 单调递增能抓住任何一次变更历史。
//
// ⚠️ **2026-10-30 改为逐维计数**（此前是单一全局 epoch）：旧的单计数器让
//    "圈中只改了 ABS"也把踏板与 TC 一起判成缺失——三项一起丢，用户看到的是
//    整圈「配置缺失」并被屏蔽。现在每个逻辑维度各自计数，只有真正变过的维度
//    才记「无效」，其余照常上报。**逻辑维度是 3 个不是 5 个**：TC/ABS 各由
//    (mode, strength) 两列构成，但展示层早已折叠成单一档位（`default` ≡
//    `custom/stock`，见服务端 `collapse_mode`），故按折叠后的生效档位比对。
//
// 边界语义：boundary_epoch[k] 表示"当前这一圈的起点时，第 k 维的配置版本"。
//   - LLV.Awake（= 场景加载 = 第一圈开始）时快照；
//   - 每次 order==2 事件（= 上一圈结束 = 下一圈开始）时快照；
//   - 圈完成时逐维比对 cur_epoch[k] == boundary_epoch[k]，不等则该维记无效。
// 单写者：全部在主线程（Java 的 lap_set_assist_config 走 JNI，任意线程——故
// 该函数对字段写用简单比较 + 赋值，与主线程读的竞态后果仅是"某一圈被判不一致"，
// 属于安全侧的误判，不会错误地宣称一致）。
//
// 维度下标（与 g_assist_cfg 的前 3 个逻辑维对应，见 ASSIST_DIM_*）。
enum { ASSIST_DIM_PEDAL = 0, ASSIST_DIM_TC = 1, ASSIST_DIM_ABS = 2, ASSIST_DIM_COUNT = 3 };

// 该维「无效」哨兵码：配置拿到了，但本圈中途变过 ⇒ 不可采信。
// ⚠️ 与 0（缺失 = 根本没拿到）必须区分——展示层据此分别渲染「无效」与「缺失」。
// 负值不会与任何合法码（>= 1）或缺失（0）冲突。
#define LAP_ASSIST_CODE_INVALID (-1)

static volatile int32_t g_assist_cfg[5] = {0, 0, 0, 0, 0};
// 逐维「折叠后的生效档位」——变更检测的比对基准（见 lap_set_assist_config）。
static volatile int32_t g_assist_eff[ASSIST_DIM_COUNT] = {0, 0, 0};
static volatile int32_t g_assist_epoch[ASSIST_DIM_COUNT] = {0, 0, 0};
static volatile int32_t g_assist_boundary_epoch[ASSIST_DIM_COUNT] = {0, 0, 0};

// ── 本圈「模块踏板实际使用占比」（2026-10-25）──
//
// 背景：`pedal_mode` 上报的是**设置值**，但服务端把它理解成"这一圈实际用了
// 什么输入方式"（`score.rs`：`pedal_linear = matches!(pedal_mode, "single"|
// "dual")` → +10% 加成，注释写着"原生按键（'off'）不算线性踏板"）。于是
// 「设置选了双踏板、但这一圈全程用游戏原生按键」会被白送 10% 加成——排行榜
// 公平性问题（实机日志 2026-10-24：pedalMode=DUAL + hideGamePedals=false +
// 跑圈期间零 `pedal[` 事件 → 上传 dual）。
//
// 修法：按**物理事实**判定——本圈有多少物理帧里模块真的在向游戏写踏板值。
// 判定源是 pedal_hook.c 的 `g_throttle_active`/`g_brake_active`（只在 overlay
// 的 JNI setter 里翻，是"模块正在控踏板"的电平），每物理帧采样累加。
//
// 为什么用帧占比而不是"碰过一次就算"：历史日志 212 圈里 99 圈 0%、96 圈
// ≥90%，中间地带仅 17 圈（且多为换圈间隙手指没松的假象）——双峰分布说明
// 两种输入方式互斥。阈值 50% 落在最宽的空档（40~50% 为 0 圈），语义也最
// 直白：「本圈过半时间是模块在控踏板」。
//
// 总帧数天然只统计真正在跑圈的时段——物理帧在暂停/结算/读盘时停推，故
// 无需额外做暂停门控（与 slip_feedback 的停滞看门狗同理）。
#define PEDAL_USAGE_MIN_PCT 50
#define NATIVE_ASSIST_HIGH_PCT 95
#define NATIVE_ASSIST_LOW_PCT  5

static volatile int32_t g_pedal_active_frames = 0;   // 本圈模块控踏板的帧数
static volatile int32_t g_native_slider_frames = 0;  // 本圈官版双线性滑条启用的帧数（8.1.1+）
static volatile int32_t g_native_tc_on_frames = 0;   // 本圈游戏原生 TC 开启帧数（8.1.1+）
static volatile int32_t g_native_abs_on_frames = 0;  // 本圈游戏原生 ABS 开启帧数（8.1.1+）
static volatile int32_t g_pedal_total_frames = 0;    // 本圈物理帧总数
static volatile int32_t g_last_native_tc_on = 1;     // 最近观测的游戏原生 TC 开关
static volatile int32_t g_last_native_abs_on = 1;    // 最近观测的游戏原生 ABS 开关

static void *g_llv_awake_stub = NULL;
static void *g_llv_awake_orig = NULL;
static void *g_handle_sectors_stub = NULL;
static void *g_handle_sectors_orig = NULL;

static volatile int g_hooks_installed = 0;

// ═══════════════════════════════════════════════════════════════════════════
// Module base + ELF symbol lookup（与 hide_pedals_hook.c 同款)
// ═══════════════════════════════════════════════════════════════════════════
typedef struct { const char *name; uintptr_t base; } find_module_ctx_t;

static int find_module_callback(struct dl_phdr_info *info, size_t size, void *data) {
    (void) size;
    find_module_ctx_t *ctx = (find_module_ctx_t *) data;
    if (info->dlpi_name != NULL && strstr(info->dlpi_name, ctx->name) != NULL) {
        ctx->base = (uintptr_t) info->dlpi_addr;
        return 1;
    }
    return 0;
}

static uintptr_t get_module_base(const char *module_name) {
    find_module_ctx_t ctx = {.name = module_name, .base = 0};
    dl_iterate_phdr(find_module_callback, &ctx);
    return ctx.base;
}

// 遍历 dynsym 找 il2cpp 导出符号（与 hide_pedals_hook.c 逐字同款，生产验证）。
static void *find_il2cpp_export(const char *name) {
    uintptr_t base = get_module_base("libil2cpp.so");
    if (base == 0) return NULL;
    Elf64_Ehdr *ehdr = (Elf64_Ehdr *) base;
    Elf64_Phdr *phdr = (Elf64_Phdr *) (base + ehdr->e_phoff);
    Elf64_Dyn *dyn = NULL;
    for (int i = 0; i < ehdr->e_phnum; i++) {
        if (phdr[i].p_type == PT_DYNAMIC) { dyn = (Elf64_Dyn *) (base + phdr[i].p_vaddr); break; }
    }
    if (dyn == NULL) return NULL;
    Elf64_Sym *symtab = NULL; const char *strtab = NULL; uint32_t *gnu_hash = NULL;
    for (Elf64_Dyn *d = dyn; d->d_tag != DT_NULL; d++) {
        switch (d->d_tag) {
            case DT_SYMTAB: symtab = (Elf64_Sym *) (base + d->d_un.d_ptr); break;
            case DT_STRTAB: strtab = (const char *) (base + d->d_un.d_ptr); break;
            case DT_GNU_HASH: gnu_hash = (uint32_t *) (base + d->d_un.d_ptr); break;
        }
    }
    if (symtab == NULL || strtab == NULL || gnu_hash == NULL) return NULL;
    uint32_t nbuckets = gnu_hash[0], symoffset = gnu_hash[1], bloom_size = gnu_hash[2];
    uint64_t *bloom = (uint64_t *) (gnu_hash + 4);
    uint32_t *buckets = (uint32_t *) (bloom + bloom_size);
    uint32_t *chain = buckets + nbuckets;
    uint32_t max_symidx = 0;
    for (uint32_t i = 0; i < nbuckets; i++) if (buckets[i] > max_symidx) max_symidx = buckets[i];
    if (max_symidx >= symoffset) {
        uint32_t ci = max_symidx - symoffset;
        while ((chain[ci] & 1) == 0) ci++;
        max_symidx = symoffset + ci;
    }
    for (uint32_t i = 0; i <= max_symidx; i++) {
        Elf64_Sym *sym = &symtab[i];
        if (sym->st_name == 0 || ELF64_ST_TYPE(sym->st_info) != STT_FUNC) continue;
        if (strcmp(strtab + sym->st_name, name) == 0) return (void *) (base + sym->st_value);
    }
    return NULL;
}

// ═══════════════════════════════════════════════════════════════════════════
// IL2CPP runtime API（赛道身份探测用）——官方导出，runtime_invoke 全程
// 走 IL2CPP 机制，避开 Unity 方法直调坑（get_gameObject 直调返回 this）。
// ═══════════════════════════════════════════════════════════════════════════
typedef void *(*il2cpp_domain_get_t)(void);
typedef void **(*il2cpp_domain_get_assemblies_t)(void *domain, size_t *size);
typedef void *(*il2cpp_assembly_get_image_t)(void *assembly);
typedef void *(*il2cpp_class_from_name_t)(void *image, const char *ns, const char *name);
typedef void *(*il2cpp_class_get_method_from_name_t)(void *klass, const char *name, int argc);
typedef void *(*il2cpp_runtime_invoke_t)(void *method, void *obj, void **params, void **exc);

typedef void *(*il2cpp_class_get_fields_t)(void *klass, void **iter);
typedef const char *(*il2cpp_field_get_name_t)(void *field);
typedef void (*il2cpp_field_static_get_value_t)(void *field, void *value);

static il2cpp_domain_get_t               g_domain_get;
static il2cpp_domain_get_assemblies_t    g_domain_get_assemblies;
static il2cpp_assembly_get_image_t       g_assembly_get_image;
static il2cpp_class_from_name_t          g_class_from_name;
static il2cpp_class_get_method_from_name_t g_class_get_method;
static il2cpp_runtime_invoke_t           g_runtime_invoke;
static il2cpp_class_get_fields_t         g_class_get_fields;
static il2cpp_field_get_name_t           g_field_get_name;
static il2cpp_field_static_get_value_t   g_field_static_get_value;

// IRDSStatistics 静态模式三布尔（isRaceSession/isFreePracticeSession/timedSession）
// 的 FieldInfo 缓存——LAPmode 诊断行与未来终版 gate 的信号源。
static void *g_f_race = NULL;    // isRaceSession
static void *g_f_fp = NULL;      // isFreePracticeSession
static void *g_f_timed = NULL;   // timedSession
// GlobalVariables（游戏全局模式身份证，dump.cs:37457-37480）——模式入口 UI
// 选定后写入的静态位。isGrandFestival 是 GRAND FESTIVAL 快速模式专用位；
// championshipData 静态引用指向 ChampionshipData 实例（生涯/比赛周会话编号）。
static void *g_f_gf = NULL;      // GlobalVariables.isGrandFestival
static void *g_f_israce = NULL;  // GlobalVariables.isRace
static void *g_f_ismp = NULL;    // GlobalVariables.isMultiplayerMatch
static void *g_f_champ_data = NULL; // GlobalVariables.championshipData (ChampionshipData*)
static void *g_f_race_mode = NULL;   // GlobalVariables.raceMode (int, 8.1.0=0xE0)
static int g_mode_resolved = 0;  // FieldInfo 解析完成标记（含失败）

// ── 本圈调教（setup）FieldInfo（2026-10-26，验证用）──
// 与 LAPcar 同构：只读 + 打日志，**不参与上传**（上传契约未定）。
// 见 docs/notes/CAR_SETUP.md。
static void *g_f_current_setup = NULL;  // GlobalVariables.currentCarSetup (AlaCarSetup*)
// 本次圈边界采到的 carModifier.currentBrakeBiasFront（诊断一致性校验用）。
// < 0 = 本次没采到（无 carModifier），跳过校验。
static float g_diag_live_brake_bias = -1.0f;
static int g_setup_resolved = 0;        // 0=未做 1=成功 2=失败（防每圈重扫）

static void *g_m_scene_name = NULL;    // SceneManagerHelper.get_ActiveSceneName
static void *g_m_scene_idx = NULL;     // SceneManagerHelper.get_ActiveSceneBuildIndex
static void *g_m_gp_index = NULL;      // CommonUtilities.GetGPIndex(int)

// 前向声明（定义在文件下方 string helpers 区）
static void il2cpp_string_read_ascii(void *il2cpp_str, char *out, int out_len);

static int g_probe_state = 0;  // 0=未做 1=成功 2=失败（防每圈重试风暴；Awake 重置）

// 模式门禁状态：正赛/排位等非计时赛会话挂起记录。g_mode_skip_logged 只打
// 一次挂起提示（防洪水）；从非计时赛切回计时赛时复位并清最佳圈（模式间
// 数据互不污染）。champManager==NULL 时不判模式（保持记录）——宁可漏 gate，
// 不可把 champManager 引用链未就绪的计时赛全部堵死。
static int g_mode_skip_logged = 0;
static int g_mode_gated = 0;   // 当前事件是否处于挂起态（本事件点判得）
// LAPsession 诊断行双门控：
// - g_session_diag_logged = LLV.Awake 行（场景加载瞬间，无驾驶数据）；
// - g_sector_diag_logged  = 首个圈段事件行（带 odometer 链真实值）。
// 两行各自单发防洪水；玩家只进赛道不驾驶 = 只有 Awake 行（采样最省时）。
static int g_session_diag_logged = 0;
static int g_sector_diag_logged = 0;

static void resolve_il2cpp_api(void) {
    if (g_runtime_invoke != NULL) return;
    g_domain_get = (il2cpp_domain_get_t) find_il2cpp_export("il2cpp_domain_get");
    g_domain_get_assemblies = (il2cpp_domain_get_assemblies_t) find_il2cpp_export("il2cpp_domain_get_assemblies");
    g_assembly_get_image = (il2cpp_assembly_get_image_t) find_il2cpp_export("il2cpp_assembly_get_image");
    g_class_from_name = (il2cpp_class_from_name_t) find_il2cpp_export("il2cpp_class_from_name");
    g_class_get_method = (il2cpp_class_get_method_from_name_t) find_il2cpp_export("il2cpp_class_get_method_from_name");
    g_runtime_invoke = (il2cpp_runtime_invoke_t) find_il2cpp_export("il2cpp_runtime_invoke");
    g_class_get_fields = (il2cpp_class_get_fields_t) find_il2cpp_export("il2cpp_class_get_fields");
    g_field_get_name = (il2cpp_field_get_name_t) find_il2cpp_export("il2cpp_field_get_name");
    g_field_static_get_value = (il2cpp_field_static_get_value_t) find_il2cpp_export("il2cpp_field_static_get_value");
    LOGI("lap_hook: il2cpp api domain=%p asms=%p img=%p cls=%p getm=%p invoke=%p",
         (void *) g_domain_get, (void *) g_domain_get_assemblies, (void *) g_assembly_get_image,
         (void *) g_class_from_name, (void *) g_class_get_method, (void *) g_runtime_invoke);
}

// ── 解析 IRDSStatistics 的三个静态模式布尔 FieldInfo（一次性；找齐/失败
//    都置 g_mode_resolved 防每圈重扫）。静态布尔经 il2cpp_field_static_
//    get_value 读取——IRDSStatistics 在比赛场景必然已初始化（[?] 若
//    static_fields 未就绪，读取值可能为 0，诊断行可观测）。
static void resolve_mode_signals(void) {
    if (g_mode_resolved) return;
    if (g_class_from_name == NULL || g_class_get_fields == NULL ||
        g_field_get_name == NULL || g_field_static_get_value == NULL) {
        g_mode_resolved = 1;   // 导出缺失 → sessBits 恒 -1，不重试
        return;
    }
    size_t n = 0;
    void **asms = g_domain_get_assemblies(g_domain_get(), &n);
    if (asms == NULL) { g_mode_resolved = 1; return; }
    for (size_t i = 0; i < n && (g_f_race == NULL || g_f_gf == NULL); i++) {
        void *image = g_assembly_get_image(asms[i]);
        if (image == NULL) continue;
        if (g_f_race == NULL) {
            void *klass = g_class_from_name(image, "IRDS.Game", "IRDSStatistics");
            if (klass != NULL) {
                void *iter = NULL;
                void *field;
                while ((field = g_class_get_fields(klass, &iter)) != NULL) {
                    const char *fn = g_field_get_name(field);
                    if (fn == NULL) continue;
                    if (strcmp(fn, "isRaceSession") == 0) g_f_race = field;
                    else if (strcmp(fn, "isFreePracticeSession") == 0) g_f_fp = field;
                    else if (strcmp(fn, "timedSession") == 0) g_f_timed = field;
                    if (g_f_race != NULL && g_f_fp != NULL && g_f_timed != NULL) break;
                }
                LOGI("lap_hook: IRDSStatistics fields resolved: race=%p fp=%p timed=%p",
                     g_f_race, g_f_fp, g_f_timed);
            }
        }
        if (g_f_gf == NULL) {
            void *klass = g_class_from_name(image, "", "GlobalVariables");
            if (klass != NULL) {
                void *iter = NULL;
                void *field;
                while ((field = g_class_get_fields(klass, &iter)) != NULL) {
                    const char *fn = g_field_get_name(field);
                    if (fn == NULL) continue;
                    if (strcmp(fn, "isGrandFestival") == 0) g_f_gf = field;
                    else if (strcmp(fn, "isRace") == 0) g_f_israce = field;
                    else if (strcmp(fn, "isMultiplayerMatch") == 0) g_f_ismp = field;
                    else if (strcmp(fn, "championshipData") == 0) g_f_champ_data = field;
                    else if (strcmp(fn, "raceMode") == 0) g_f_race_mode = field;
                    if (g_f_gf != NULL && g_f_israce != NULL &&
                        g_f_ismp != NULL && g_f_champ_data != NULL &&
                        g_f_race_mode != NULL) break;
                }
                LOGI("lap_hook: GlobalVariables fields resolved: gf=%p israce=%p ismp=%p champData=%p raceMode=%p",
                     g_f_gf, g_f_israce, g_f_ismp, g_f_champ_data, g_f_race_mode);
            }
        }
    }
    g_mode_resolved = 1;
}

// ChampionshipData 会话标识字段的实例偏移（dump.cs:36254-36292 实证）。
// championshipData 静态引用在生涯/比赛周会话非 NULL；快速模式/GF 预期为
// NULL（未实测，诊断行可观测）。
#define OFF_CD_CURRENT_SESSION 0x4C   // ChampionshipData.currentSession (int)
#define OFF_CD_ROUND_NUMBER    0x38   // ChampionshipData.roundNumber (int)
#define OFF_CD_CURRENT_TRACK   0x48   // ChampionshipData.currentTrack (int)
#define OFF_CD_FULL_QUALI      0x2B   // ChampionshipData.fullQuali (bool)
// ChampionshipData.currentCarSetup (AlaCarSetup*, dump.cs `// 0x68`)。
// `ApplyCurrentSetupPreRun` 在 simpleRace=false（= raceMode==3 或
// ChampionshipManager 的两个调用方）时写这里，**不写** GlobalVariables+0x10。
#define OFF_CD_CURRENT_SETUP   0x68

// ── AlaCarSetup 字段偏移（dump.cs:35891-35909 + ApplyCurrentSetupPreRun
//    0x18B05E8 反汇编双向对拍实证，2026-10-26）──
// 对拍方式：ApplyCurrentSetupPreRun 从 SetupManager 的滑条读值（blr 到
// Slider.get_value）后逐字段 str 进新建的 AlaCarSetup 实例，读端偏移 →
// 写端偏移的配对关系与 dump.cs 的字段声明完全一致：
//   [x21,#0x140]AdvancedBrakeBias → [x20,#0x20]brakeBias
//   [x21,#0x0F0]AdvancedFrontStiffness → [x20,#0x24]frontSuspensionStiffness
//   [x21,#0x100]AdvancedFrontRollbar  → [x20,#0x2C]frontSuspensionRollbar
//   [x21,#0x110]AdvancedFrontCamber   → [x20,#0x34]frontCamber
//   [x21,#0x120]AdvancedFrontToe      → [x20,#0x3C]frontToe
//   [x21,#0x130]AdvancedFrontRide     → [x20,#0x44]frontRideHeight
//   [x21,#0x0E0]AdvancedFrontWingSlider → [x20,#0x18]frontWingAero
// ⚠️ 存的是 float **原始值**，与 UI 显示值（如「80」「﹣3.5°」）的换算
//    关系未实测——探针输出的就是原始 float，换算待日志对照后定。
#define OFF_SETUP_FRONT_WING_AERO          0x18
#define OFF_SETUP_REAR_WING_AERO           0x1C
#define OFF_SETUP_BRAKE_BIAS               0x20
#define OFF_SETUP_FRONT_SUSP_STIFFNESS     0x24
#define OFF_SETUP_REAR_SUSP_STIFFNESS      0x28
#define OFF_SETUP_FRONT_SUSP_ROLLBAR       0x2C
#define OFF_SETUP_REAR_SUSP_ROLLBAR        0x30
#define OFF_SETUP_FRONT_CAMBER             0x34
#define OFF_SETUP_REAR_CAMBER              0x38
#define OFF_SETUP_FRONT_TOE                0x3C
#define OFF_SETUP_REAR_TOE                 0x40
#define OFF_SETUP_FRONT_RIDE_HEIGHT        0x44
#define OFF_SETUP_REAR_RIDE_HEIGHT         0x48

// ── carModifier 上「实际生效」的派生字段（诊断用，8.1.0 移至 0x3EC）──
// `HandleCarSetup` 把 setup.brakeBias(+0x20) 写进这里
// （8.1.0 0x17a62a4 `ldr s0,[x20,#0x20]` → `str s0,[x19,#0x3ec]`），
// 用它和 currentCarSetup.brakeBias 对比即可判定后者是不是真正生效的源。
#define OFF_CM_CURRENT_BRAKE_BIAS          0x3EC

// ── 解析 GlobalVariables.currentCarSetup 的 FieldInfo（一次性；成功/失败
//    都置位防每圈重扫）。这是**静态字段**（8.1.0 static_fields +0x20），走
//    il2cpp_field_static_get_value 直接取值，不需要任何实例指针链，也
//    不需要 hook——与上面 championshipData 同一套机制。
//    写入时机：ApplyCurrentSetupPreRun（进赛道前），三个调用方全是
//    「进赛道前」路径（ChampionshipManager.GetToTrackFromSession /
//    ApplySetupAndGoToTrack / prerunHandler.LoadTrackNow）⇒ 赛道内该
//    对象稳定不变，圈边界读一次即可。
static void resolve_setup_field(void) {
    if (g_setup_resolved) return;
    if (g_class_from_name == NULL || g_class_get_fields == NULL ||
        g_field_get_name == NULL || g_field_static_get_value == NULL ||
        g_domain_get == NULL || g_domain_get_assemblies == NULL ||
        g_assembly_get_image == NULL) {
        g_setup_resolved = 2;   // 导出缺失 → 不重试
        return;
    }
    size_t n = 0;
    void **asms = g_domain_get_assemblies(g_domain_get(), &n);
    if (asms == NULL) { g_setup_resolved = 2; return; }
    for (size_t i = 0; i < n; i++) {
        void *image = g_assembly_get_image(asms[i]);
        if (image == NULL) continue;
        void *klass = g_class_from_name(image, "", "GlobalVariables");
        if (klass == NULL) continue;
        void *iter = NULL;
        void *field;
        while ((field = g_class_get_fields(klass, &iter)) != NULL) {
            const char *fn = g_field_get_name(field);
            if (fn == NULL) continue;
            if (strcmp(fn, "currentCarSetup") == 0) {
                g_f_current_setup = field;
                break;
            }
        }
        if (g_f_current_setup != NULL) break;
    }
    g_setup_resolved = (g_f_current_setup != NULL) ? 1 : 2;
    LOGI("lap_hook: GlobalVariables.currentCarSetup resolved: %p (state=%d)",
         g_f_current_setup, g_setup_resolved);
}

// ── LAPsetup / LAPcar 快照：读一次、写上传快照、打诊断行（2026-10-26）──
// 圈边界调用。两件事合一：① 把车型 + 14 个 setup float 写进 g_upload_* 快照
// （供 Java 轮询上传）；② 打日志供实机对拍。
//
// ⚠️ 打的是 **AlaCarSetup 里的原始 float**，且**存的就是 UI 显示值本身**
//    （下压力 65.0 不是 0.65，外倾角 -3.0 度不是弧度）——实机 2026-10-26
//    Monza 对拍确认。服务端与模块都不做量纲换算，只在展示时格式化。
// ⚠️ setup 为 NULL（尚未进赛道 / 该模式不写此字段）时 has_setup 记 0，
//    打一行说明便于区分「读不到」与「读到了但值不对」。
static void lap_snapshot_car_setup(const char *lap_buf) {
    // ── 车型 ──
    // 探针未采到时 getter 返回 -1 ⇒ 原样上报为缺失（服务端存 NULL）。
    g_upload_car_id = (int32_t) pedal_get_car_unique_id();
    g_upload_car_era = (int32_t) pedal_get_car_era();
    LOGI("LAPcar: carId=%d era=%d (lap %s, track='%s')",
         g_upload_car_id, g_upload_car_era, lap_buf, g_track_name);

    // ── 一致性校验：读到的 setup 是否等于车上实际生效的值（2026-10-26 定案后保留）──
    //
    // 为什么保留：这条探针抓出过一次**静默错误**——`currentCarSetup` 一直有输出，
    // 但输出的是 `AlaCarSetup..ctor` 的默认常量（从未被填充）。"有日志" ≠ "读对了"，
    // 只有和车上实际生效值对拍才能发现。升版后若 `ApplyCurrentSetupPreRun` 的
    // 分叉逻辑变化，这里会立刻告警。
    //
    // `carModifier.HandleCarSetup` 把 setup.brakeBias(+0x20) 直写
    // `currentBrakeBiasFront`(0x3D4)（`0x1762d14 ldr s0,[x20,#0x20]; str s0,[x19,#0x3d4]`）
    // ⇒ 两者必须相等。不等 = 读错了源。
    //
    // ⚠️ 只在**不一致**时打日志：正常情况下零输出，不会稀释 2MB 滚动日志。
    void *cm = pedal_get_car_modifier();
    if (cm != NULL) {
        float live_brake_bias = *(volatile float *) ((uintptr_t) cm + OFF_CM_CURRENT_BRAKE_BIAS);
        // 读到的 brake 在下面填充，这里先记下指针供末尾比对。
        g_diag_live_brake_bias = live_brake_bias;
    } else {
        g_diag_live_brake_bias = -1.0f;   // 无 carModifier = 跳过校验
    }

    // ── 调教 ──
    //
    // ⚠️ **两个存储位置，按 raceMode 选**（2026-10-26 实机定案）：
    //   `ApplyCurrentSetupPreRun(simpleRace)` 在 `0x18b089c: tbz w19,#0` 分叉：
    //     simpleRace = true  → `GlobalVariables + 0x10`（str x20,[x0,#0x10]!）
    //     simpleRace = false → `ChampionshipData + 0x68`（str x20,[x0,#0x68]!）
    //   而唯一传 true 的调用方是 `prerunHandler.LoadTrackNow`，它算的是
    //   `simpleRace = (raceMode != 3)`；另两个调用方（ChampionshipManager 的
    //   GetToTrackFromSession / ApplySetupAndGoToTrack）硬传 false。
    //
    // ⇒ **`raceMode == 3` 时写的是 `ChampionshipData+0x68`，
    //    `GlobalVariables.currentCarSetup` 根本不会被写**，它保持
    //   `AlaCarSetup..ctor` 的默认常量（65/58/60/50/50/50/50/-3/-1.5/-0.05/0.15/40/40）。
    //
    // 实机证据（2026-10-26 14:38，Monza，raceMode=3）：
    //   `currentBrakeBiasFront=50.000`（carModifier 上实际生效值，来自 HandleCarSetup）
    //   vs `currentCarSetup.brake=60.000`（默认构造值）——两者不同，证明读错了源。
    //
    // 策略：**先读 `ChampionshipData+0x68`，为空再回落 `GlobalVariables+0x20`**。
    // 不按 raceMode 硬分支，是因为 raceMode 的取值语义在不同上下文不一致
    // （见 CLAUDE.md 里 `raceMode==2` 那条），用"哪份非空"作判据更稳。
    resolve_setup_field();
    void *setup = NULL;
    const char *setup_src = "none";
    // ① 冠军赛/raceMode==3 路径
    if (g_f_champ_data != NULL) {
        void *champ = NULL;
        g_field_static_get_value(g_f_champ_data, &champ);
        if (champ != NULL) {
            void *cd_setup = *(void *volatile *) ((uintptr_t) champ + OFF_CD_CURRENT_SETUP);
            if (cd_setup != NULL) {
                setup = cd_setup;
                setup_src = "championshipData+0x68";
            }
        }
    }
    // ② 回落：非冠军赛路径
    if (setup == NULL && g_f_current_setup != NULL) {
        g_field_static_get_value(g_f_current_setup, &setup);
        if (setup != NULL) setup_src = "globalVariables+0x20";
    }
    if (setup == NULL) {
        g_upload_has_setup = 0;
        LOGI("LAPsetup: no setup object (global=%p resolved=%d, champData=%p, lap %s)",
             g_f_current_setup, g_setup_resolved, g_f_champ_data, lap_buf);
        return;
    }
    LOGI("LAPsetup: reading from %s (lap %s)", setup_src, lap_buf);
    const uintptr_t base = (uintptr_t) setup;
    float fw_aero  = *(volatile float *) (base + OFF_SETUP_FRONT_WING_AERO);
    float rw_aero  = *(volatile float *) (base + OFF_SETUP_REAR_WING_AERO);
    float ride_f   = *(volatile float *) (base + OFF_SETUP_FRONT_RIDE_HEIGHT);
    float ride_r   = *(volatile float *) (base + OFF_SETUP_REAR_RIDE_HEIGHT);
    float brake    = *(volatile float *) (base + OFF_SETUP_BRAKE_BIAS);
    float stiff_f  = *(volatile float *) (base + OFF_SETUP_FRONT_SUSP_STIFFNESS);
    float stiff_r  = *(volatile float *) (base + OFF_SETUP_REAR_SUSP_STIFFNESS);
    float roll_f   = *(volatile float *) (base + OFF_SETUP_FRONT_SUSP_ROLLBAR);
    float roll_r   = *(volatile float *) (base + OFF_SETUP_REAR_SUSP_ROLLBAR);
    float camber_f = *(volatile float *) (base + OFF_SETUP_FRONT_CAMBER);
    float camber_r = *(volatile float *) (base + OFF_SETUP_REAR_CAMBER);
    float toe_f    = *(volatile float *) (base + OFF_SETUP_FRONT_TOE);
    float toe_r    = *(volatile float *) (base + OFF_SETUP_REAR_TOE);

    // 写上传快照（顺序必须与 US_* 枚举一致）。
    g_upload_setup[US_FRONT_WING]    = fw_aero;
    g_upload_setup[US_REAR_WING]     = rw_aero;
    g_upload_setup[US_FRONT_RIDE]    = ride_f;
    g_upload_setup[US_REAR_RIDE]     = ride_r;
    g_upload_setup[US_BRAKE_BIAS]    = brake;
    g_upload_setup[US_FRONT_STIFF]   = stiff_f;
    g_upload_setup[US_REAR_STIFF]    = stiff_r;
    g_upload_setup[US_FRONT_ROLLBAR] = roll_f;
    g_upload_setup[US_REAR_ROLLBAR]  = roll_r;
    g_upload_setup[US_FRONT_CAMBER]  = camber_f;
    g_upload_setup[US_REAR_CAMBER]   = camber_r;
    g_upload_setup[US_FRONT_TOE]     = toe_f;
    g_upload_setup[US_REAR_TOE]      = toe_r;
    g_upload_has_setup = 1;

    LOGI("LAPsetup: aero=%.3f/%.3f ride=%.3f/%.3f brake=%.3f "
         "stiff=%.3f/%.3f rollbar=%.3f/%.3f camber=%.3f/%.3f toe=%.3f/%.3f (lap %s)",
         fw_aero, rw_aero, ride_f, ride_r, brake,
         stiff_f, stiff_r, roll_f, roll_r, camber_f, camber_r, toe_f, toe_r,
         lap_buf);

    // ── 一致性校验（只在不等时告警，正常零输出）──
    // 读到的 brake 必须等于 carModifier 上实际生效的 currentBrakeBiasFront。
    // 不等 ⇒ 又读错了源（例如游戏升版改了 ApplyCurrentSetupPreRun 的分叉）。
    if (g_diag_live_brake_bias >= 0.0f) {
        float diff = brake - g_diag_live_brake_bias;
        if (diff < 0.01f && diff > -0.01f) {
            /* 一致，静默 */
        } else {
            LOGW("LAPsetup: MISMATCH brake=%.3f vs carModifier=%.3f (src=%s, lap %s) "
                 "— 读到的调教与车上实际生效值不符，检查 ApplyCurrentSetupPreRun 分叉",
                 brake, g_diag_live_brake_bias, setup_src, lap_buf);
        }
    }
}

// ── LAPsession 诊断行：把全部候选模式信号一次打齐，供各模式采样表落定
//    终版 gate 组合（champManager 链在快速模式正赛实测为 NULL，单信号
//    不可靠——见 2026-08-31 Shanghai 正赛误记事件）。
//
// ⚠️ 触发时机 = LLV.Awake（场景加载瞬间，无需驾驶）。odometer 实例链
//    （champ/isQuali/taCount）在 Awake 时尚不可得，打 -1 占位——这些字段
//    已有 [V] 实测结论，采样只需静态信号集（进赛道即出，玩家可立即退出）。
static void lapmode_diag(void *odometer, void *champ, int is_ta, const char *phase) {
    int rm = -1, iq = -1, ta_n = -1, sess = -1;
    int gv = -1, cd_session = -1, cd_round = -1, cd_track = -1, cd_fullquali = -1;
    if (g_llv != NULL) {
        rm = (int) *(volatile int32_t *) ((uintptr_t) g_llv + OFF_LLV_RACE_MODES);
    }
    if (odometer != NULL) {
        iq = *(uint8_t *) ((uintptr_t) odometer + OFF_ODOMETER_IS_QUALI) ? 1 : 0;
        void *list = *(void *volatile *) ((uintptr_t) odometer + OFF_ODOMETER_TA_TIMES);
        if (list != NULL) {
            ta_n = (int) *(volatile int32_t *) ((uintptr_t) list + OFF_LIST_SIZE);
        }
    }
    if (g_f_race != NULL && g_f_fp != NULL && g_f_timed != NULL) {
        uint8_t r = 0, f = 0, t = 0;
        g_field_static_get_value(g_f_race, &r);
        g_field_static_get_value(g_f_fp, &f);
        g_field_static_get_value(g_f_timed, &t);
        sess = (r ? 1 : 0) | (f ? 2 : 0) | (t ? 4 : 0);
        // bit0=isRaceSession bit1=isFreePracticeSession bit2=timedSession
    }
    // GlobalVariables 位（gf/isRace/isMP）+ championshipData 实例字段。
    // isMultiplayerMatch 兼带 1 位（0/1），三位置一个字节避免行过长。
    if (g_f_gf != NULL && g_f_israce != NULL && g_f_ismp != NULL && g_f_champ_data != NULL) {
        uint8_t gf = 0, israce = 0, ismp = 0;
        void *champ_data = NULL;
        g_field_static_get_value(g_f_gf, &gf);
        g_field_static_get_value(g_f_israce, &israce);
        g_field_static_get_value(g_f_ismp, &ismp);
        g_field_static_get_value(g_f_champ_data, &champ_data);
        gv = (gf ? 4 : 0) | (israce ? 2 : 0) | (ismp ? 1 : 0);
        // bit0=isMultiplayerMatch bit1=isRace bit2=isGrandFestival
        if (champ_data != NULL) {
            cd_session = (int) *(volatile int32_t *) ((uintptr_t) champ_data + OFF_CD_CURRENT_SESSION);
            cd_round = (int) *(volatile int32_t *) ((uintptr_t) champ_data + OFF_CD_ROUND_NUMBER);
            cd_track = (int) *(volatile int32_t *) ((uintptr_t) champ_data + OFF_CD_CURRENT_TRACK);
            cd_fullquali = *(uint8_t *) ((uintptr_t) champ_data + OFF_CD_FULL_QUALI) ? 1 : 0;
        }
    }
    LOGI("LAPsession[%s]: ta=%d champ=%p isQuali=%d taCount=%d sessBits=%d "
         "gvBits=%d cdSess=%d cdRound=%d cdTrack=%d fullQuali=%d raceModes=%d",
         phase, is_ta, champ, iq, ta_n, sess, gv, cd_session, cd_round,
         cd_track, cd_fullquali, rm);
}

// ── MethodInfo 解析：遍历全部程序集找两个类的目标方法（lazy 一次性）。
//    il2cpp_class_from_name 找不到返回 NULL（不抛异常），遍历安全。
static void resolve_track_methods(void) {
    if (g_runtime_invoke == NULL) return;
    if (g_m_scene_name != NULL && g_m_scene_idx != NULL && g_m_gp_index != NULL) return;

    size_t n = 0;
    void **asms = g_domain_get_assemblies(g_domain_get(), &n);
    if (asms == NULL) return;
    for (size_t i = 0; i < n; i++) {
        void *image = g_assembly_get_image(asms[i]);
        if (image == NULL) continue;

        if (g_m_scene_name == NULL || g_m_scene_idx == NULL) {
            void *klass = g_class_from_name(image, "Photon.Pun", "SceneManagerHelper");
            if (klass != NULL) {
                g_m_scene_name = g_class_get_method(klass, "get_ActiveSceneName", 0);
                g_m_scene_idx = g_class_get_method(klass, "get_ActiveSceneBuildIndex", 0);
                LOGI("lap_hook: SceneManagerHelper resolved in image #%zu (name=%p idx=%p)",
                     i, g_m_scene_name, g_m_scene_idx);
            }
        }
        if (g_m_gp_index == NULL) {
            void *klass = g_class_from_name(image, "", "CommonUtilities");
            if (klass != NULL) {
                g_m_gp_index = g_class_get_method(klass, "GetGPIndex", 1);
                LOGI("lap_hook: CommonUtilities.GetGPIndex resolved in image #%zu (%p)", i, g_m_gp_index);
            }
        }
        if (g_m_scene_name != NULL && g_m_scene_idx != NULL && g_m_gp_index != NULL) break;
    }
}

// 取静态无参 int 方法的 unbox 结果（Il2CppObject: klass 8 + monitor 8 + data @0x10）。
static int invoke_static_int(void *method, void **exc_out) {
    void *exc = NULL;
    void *boxed = g_runtime_invoke(method, NULL, NULL, &exc);
    if (exc_out != NULL) *exc_out = exc;
    if (boxed == NULL || exc != NULL) return -1;
    return *(int32_t *) ((uintptr_t) boxed + 0x10);
}

// 8.1.0 全 20 条官方赛道 Scene.name → gp_index 权威映射表：
//   0..15 : base.apk BuildSettings (buildIndex 2..17)
//   16..19: tracksdlc0 Addressables DLC (buildIndex == -1，GetGPIndex == -3)
static const char *const kTrackSceneNames[20] = {
    "MelbourneRifatta", // 0  🇦🇺 阿尔伯特公园赛道（旧）
    "Shangai",          // 1  🇨🇳 上海国际赛车场
    "Sakhir",           // 2  🇧🇭 巴林国际赛车场
    "Imola",            // 3  🇮🇹 伊莫拉赛道
    "Barcellona",       // 4  🇪🇸 加泰罗尼亚赛道（旧）
    "Monaco",           // 5  🇲🇨 摩纳哥赛道
    "Montreal",         // 6  🇨🇦 吉尔·维伦纽夫赛道
    "a1Ring",           // 7  🇦🇹 红牛环赛道
    "Silverstone",      // 8  🇬🇧 银石赛道
    "Hockenheim",       // 9  🇩🇪 霍根海姆赛道
    "Hungaroring",      // 10 🇭🇺 亨格罗宁赛道
    "Spa",              // 11 🇧🇪 斯帕-弗朗科尔尚赛道
    "Monza",            // 12 🇮🇹 蒙扎国家赛车场
    "Suzuka",           // 13 🇯🇵 铃鹿赛道
    "Interlagos",       // 14 🇧🇷 英特拉格斯赛道
    "Dubai",            // 15 🇦🇪 迪拜赛车场
    "Singapore",        // 16 🇸🇬 滨海湾市街赛道
    "NewMelbourne",     // 17 🇦🇺 阿尔伯特公园赛道（新）
    "BarcellonaNew",    // 18 🇪🇸 加泰罗尼亚赛道（新）
    "Miami",            // 19 🇺🇸 迈阿密国际赛道
};

static int map_scene_name_to_gp_index(const char *scene) {
    if (scene == NULL || scene[0] == '\0') return -1;
    for (int i = 0; i < 20; i++) {
        if (strcmp(scene, kTrackSceneNames[i]) == 0) {
            return i;
        }
    }
    return -1;
}

// ── 赛道身份探测（一次性/场景变更后重跑）：
//    全 20 条统一走 SceneManagerHelper.get_ActiveSceneName() 精确映射；
//    buildIndex + CommonUtilities.GetGPIndex(buildIndex) 仅留作 0..15 诊断交叉校验。
static void probe_track_identity(void) {
    if (g_probe_state != 0) return;
    if (g_runtime_invoke == NULL) resolve_il2cpp_api();
    if (g_runtime_invoke == NULL) { g_probe_state = 2; return; }
    resolve_track_methods();
    if (g_m_scene_name == NULL) {
        LOGI("LAPscene: probe unavailable (ActiveSceneName not resolved, gp=%p)", g_m_gp_index);
        g_probe_state = 2;
        return;
    }

    char scene[64] = "?";
    void *exc = NULL;
    void *str = g_runtime_invoke(g_m_scene_name, NULL, NULL, &exc);
    if (str != NULL && exc == NULL) {
        il2cpp_string_read_ascii(str, scene, sizeof(scene));
    }
    int mapped_gp = map_scene_name_to_gp_index(scene);

    int build_index = (g_m_scene_idx != NULL) ? invoke_static_int(g_m_scene_idx, NULL) : -1;
    int api_gp_idx = -1;
    if (build_index >= 0 && g_m_gp_index != NULL) {
        void *exc2 = NULL;
        int32_t bi = build_index;
        void *params[] = { &bi };
        void *boxed = g_runtime_invoke(g_m_gp_index, NULL, params, &exc2);
        if (boxed != NULL && exc2 == NULL) {
            api_gp_idx = *(int32_t *) ((uintptr_t) boxed + 0x10);
        }
    }

    LOGI("LAPscene: scene='%s' gpIndex=%d (buildIndex=%d apiGp=%d)",
         scene, mapped_gp, build_index, api_gp_idx);
    if (mapped_gp >= 0 && mapped_gp <= 15 && api_gp_idx >= 0 && api_gp_idx != mapped_gp) {
        LOGW("LAPscene: cross-check mismatch! scene='%s' mapped=%d vs apiGp=%d",
             scene, mapped_gp, api_gp_idx);
    }

    // 记录当前赛道身份供上传链取用（gpIndex 0..19 有效；-1 = 探测失败不上传）
    g_current_gp_index = (mapped_gp >= 0 && mapped_gp <= 19) ? (int32_t) mapped_gp : -1;
    if (scene[0] != '\0' && strcmp(scene, "?") != 0) {
        snprintf(g_track_name, sizeof(g_track_name), "%s", scene);
    }
    g_probe_state = 1;
}

// ═══════════════════════════════════════════════════════════════════════════
// IL2CPP string 读取：UTF-16 → ASCII 摘录（非 ASCII 字符以 '?' 占位）。
// 只在 Unity 主线程 hook 回调内调用，str 指针由当前调用链保证存活。
// ═══════════════════════════════════════════════════════════════════════════
static void il2cpp_string_read_ascii(void *il2cpp_str, char *out, int out_len) {
    if (out == NULL || out_len <= 0) return;
    out[0] = '\0';
    if (il2cpp_str == NULL) return;   // NULL → 空串（trackToRace 未赋值时可能为 null）
    int32_t length = *(int32_t *) ((uintptr_t) il2cpp_str + IL2CPP_STRING_LENGTH_OFFSET);
    if (length < 0 || length > 1024) return;  // 畸形长度（悬空指针的典型症状）→ 放弃
    uint16_t *chars = (uint16_t *) ((uintptr_t) il2cpp_str + IL2CPP_STRING_CHARS_OFFSET);
    int n = (length < out_len - 1) ? length : out_len - 1;
    for (int i = 0; i < n; i++) {
        out[i] = (chars[i] >= 0x20 && chars[i] < 0x7F) ? (char) chars[i] : '?';
    }
    out[n] = '\0';
}

static inline float read_float(void *base, uintptr_t offset) {
    if (base == NULL || offset == 0) return 0.0f;
    return *(volatile float *) ((uintptr_t) base + offset);
}

static inline void *read_ptr(void *base, uintptr_t offset) {
    if (base == NULL || offset == 0) return NULL;
    return *(void *volatile *) ((uintptr_t) base + offset);
}

// 秒 → "m:ss.mmm"（与游戏 FormatLapTime 视觉对齐；自己格式化，不调 il2cpp）。
static const char *fmt_lap_time(float seconds, char *buf, int buf_len) {
    if (buf == NULL || buf_len <= 0) return "";
    if (!(seconds > 0.0f) || seconds > 3600.0f) {
        // 负数/NaN/超一小时都视为无效（待验证阶段 totalLapTime=0 常见）
        snprintf(buf, buf_len, "--:---");
        return buf;
    }
    int total_ms = (int) (seconds * 1000.0f + 0.5f);
    int m = total_ms / 60000;
    int s = (total_ms % 60000) / 1000;
    int ms = total_ms % 1000;
    snprintf(buf, buf_len, "%d:%02d.%03d", m, s, ms);
    return buf;
}

// ═══════════════════════════════════════════════════════════════════════════
// Hook 回调
// ═══════════════════════════════════════════════════════════════════════════

// IRDSLevelLoadVariables::Awake() — 捕获单例 + 新会话重置。
// LLV 是 DontDestroyOnLoad 单例：正常一次游戏会话只触发一两次（启动/被销毁
// 重建）。日志一条不会洪水。
static void proxy_llv_awake(void *this, void *method_info) {
    // 提前解析模式信号以区分 Grand Festival（双年代混跑），赛道场景载入初期即触发多线程预解码。
    resolve_il2cpp_api();
    resolve_mode_signals();
    uint8_t is_gf = 0;
    if (g_f_gf != NULL && g_field_static_get_value != NULL) {
        g_field_static_get_value(g_f_gf, &is_gf);
    }
    livery_notify_race_scene_loading(is_gf != 0);
    g_llv = this;
    // 新会话/场景重建：最佳圈 + 节流 + 模式门禁状态全部归零，赛道探测重跑。
    // g_track_name 不在此填值（trackToRace='MobileScene' 是废签）——真名由
    // probe_track_identity（LAPscene）成功后写入。
    g_best_valid_lap = 0.0f;  // 0 = "尚无有效圈"（float 正值域哨兵，见声明处）
    g_last_order = -1;
    g_last_valid = -1;
    g_probe_state = 0;
    g_mode_skip_logged = 0;
    g_mode_gated = 0;
    g_session_diag_logged = 0;
    g_sector_diag_logged = 0;
    // 新会话 = 第一圈的起点：配置版本快照（**逐维**）。**不重置 epoch 本身**
    // （它是配置的变更历史计数，与游戏会话无关；Java 推配置时仍会照常递增）。
    for (int k = 0; k < ASSIST_DIM_COUNT; k++) {
        g_assist_boundary_epoch[k] = g_assist_epoch[k];
    }
    // 踏板与原生辅助采样计数同样归零（新会话 = 第一圈起点）。
    g_pedal_active_frames = 0;
    g_native_slider_frames = 0;
    g_native_tc_on_frames = 0;
    g_native_abs_on_frames = 0;
    g_pedal_total_frames = 0;
    char track[64];
    il2cpp_string_read_ascii(*(void **) ((uintptr_t) this + OFF_LLV_TRACK_TO_RACE),
                             track, sizeof(track));
    LOGI("LAPtrack: LLV captured, trackToRace='%s' (this=%p)", track, this);

    // LAPsession 单发行：场景加载瞬间打（模式静态信号此时已定死——
    // GlobalVariables / championshipData / IRDSStatistics 三布尔）。玩家
    // 进赛道即可退出下一个，无需驾驶；odometer 链字段打 -1（不可得）。
    {
        resolve_il2cpp_api();
        resolve_mode_signals();
        lapmode_diag(NULL, NULL, -1, "awake");
        g_session_diag_logged = 1;
    }

    typedef void (*orig_t)(void *, void *);
    if (g_llv_awake_orig != NULL) {
        ((orig_t) g_llv_awake_orig)(this, method_info);
    }
}

// odometerHandler::HandleSectorsTimes(int sectorOrder, float sectorTime,
//   int sectorQuality, bool validLap, float totalLapTime) — 圈段过线事件簇。
// 实机语义：sectorOrder 0-based；sectorTime=完成段耗时；totalLapTime 仅
// order==2（圈完成事件）携带整圈累计；validLap 为持续状态位。
// 日志策略（防洪水）：
//   LAPlap   = 圈段边界（order 翻转）或有效位（validLap）变化时打
//   LAPbest  = 圈完成且有效且更快 —— 会话最快有效圈
//   LAPdone  = 圈完成且有效但未破纪录
//   LAPinv   = 圈完成但无效 —— 判定材料
// 读链全部从 this / g_llv（单例）出发，回调中对象必存活。
static void proxy_odometer_handle_sectors_times(void *this, int sector_order,
                                                float sector_time, int sector_quality,
                                                uint8_t valid_lap, float total_lap_time,
                                                void *method_info) {
    // 每帧路径纯透传——先让游戏逻辑完成再落日志（日志在边界分支内，非每帧）。
    typedef void (*orig_t)(void *, int, float, int, uint8_t, float, void *);
    if (g_handle_sectors_orig != NULL) {
        ((orig_t) g_handle_sectors_orig)(this, sector_order, sector_time,
                                         sector_quality, valid_lap, total_lap_time,
                                         method_info);
    } else {
        return;  // orig 未装上时不做任何读链（防御：半安装状态）
    }

    if (this == NULL) return;

    // ══ 模式门禁：只记计时赛（TimeAttack）══
    // 信号链 v2（v1 的"champ==NULL 放行"兜底已证伪：快速模式正赛的
    // odometerHandler.champManager 为 NULL，正赛圈被误记——2026-08-31
    // Shanghai 事件）。v2 语义：
    //   champ 非 NULL → 按 isTimeAttack 硬判（0=挂起 1=记录）
    //   champ == NULL → **模式未知 = 挂起**（宁缺勿滥，正赛绝不能再进日志）
    // LAPsession 诊断行 = 会话首个圈段事件单发（含计时赛路径，模式间对照
    // 用同一格式）——模式信号进赛道时已定死，无需等圈完成采样。
    {
        void *champ = *(void *volatile *) ((uintptr_t) this + OFF_ODOMETER_CHAMP_MANAGER);
        int is_ta = (champ != NULL)
                ? (*(uint8_t *) ((uintptr_t) champ + OFF_CHAMP_IS_TIME_ATTACK) ? 1 : 0)
                : -1;

        if (!g_sector_diag_logged) {
            // 首个圈段事件：补打带 odometer 链真实值的模式信号行
            //（Awake 时 champ/isQuali 不可得，此处为对照补全，单发防洪水）
            resolve_il2cpp_api();
            resolve_mode_signals();
            lapmode_diag(this, champ, is_ta, "sector");
            g_sector_diag_logged = 1;
        }

        if (is_ta <= 0) {
            g_mode_gated = 1;
            g_last_order = -1;
            g_last_valid = -1;
            if (!g_mode_skip_logged) {
                LOGI("LAPgate: non-TimeAttack session, lap logging suspended (is_ta=%d)", is_ta);
                g_mode_skip_logged = 1;
            }
            return;
        }
        if (g_mode_gated) {
            // 从非计时赛切回计时赛（同一游戏进程内连续跑）：清旧挂起
            // 状态与最佳圈，保证记录从计时赛会话干净起步。
            g_mode_gated = 0;
            g_mode_skip_logged = 0;
            g_best_valid_lap = 0.0f;
            g_probe_state = 0;
            LOGI("LAPgate: TimeAttack session detected, logging resumed");
        }
    }

    // ── 圈段边界 / 有效位变化检测（节流核心）──
    int order_changed = (sector_order != g_last_order);
    int valid_changed = ((int) valid_lap != g_last_valid);
    g_last_order = sector_order;
    g_last_valid = (int) valid_lap;

    // ══ 圈完成事件：order==2 首次出现且携带完整圈时 = 过圈瞬间 ══
    // （收到即判定，不等 2→0 回绕——回绕在下一圈 S1 过线才发生）
    if (order_changed && sector_order == 2 && total_lap_time > 0.0f) {
        // 圈边界 = 本圈结束 **同时是** 下一圈的起点。先把"本圈起点时的配置版本"
        // 取到局部变量（供下面的比对用），再把 boundary 推进到当前值——
        // 顺序颠倒会让本圈的比对退化成恒真（自己和自己比）。
        // 无效圈也推进：下一圈仍然从此刻开始。
        int32_t lap_start_epoch[ASSIST_DIM_COUNT];
        for (int k = 0; k < ASSIST_DIM_COUNT; k++) {
            lap_start_epoch[k] = g_assist_boundary_epoch[k];
            g_assist_boundary_epoch[k] = g_assist_epoch[k];
        }
        // 踏板与原生辅助帧数：本圈快照取到局部变量（供下面判定 + 日志用），
        // 然后立即归零开始计下一圈。**无效圈也必须归零**——本圈统计到此为止。
        int32_t lap_pedal_active = g_pedal_active_frames;
        int32_t lap_native_slider = g_native_slider_frames;
        int32_t lap_native_tc_on = g_native_tc_on_frames;
        int32_t lap_native_abs_on = g_native_abs_on_frames;
        int32_t lap_pedal_total = g_pedal_total_frames;
        g_pedal_active_frames = 0;
        g_native_slider_frames = 0;
        g_native_tc_on_frames = 0;
        g_native_abs_on_frames = 0;
        g_pedal_total_frames = 0;
        if (valid_lap) {
            float cur_best = g_best_valid_lap;
            if (cur_best <= 0.0f) cur_best = 1.0e9f;  // 0 = 无有效圈
            char now_buf[16];
            fmt_lap_time(total_lap_time, now_buf, sizeof(now_buf));
            if (total_lap_time < cur_best) {
                g_best_valid_lap = total_lap_time;
                if (cur_best >= 1.0e9f) {
                    LOGI("LAPbest: NEW BEST VALID LAP %s (track='%s', first valid lap)",
                         now_buf, g_track_name);
                } else {
                    char prev_buf[16];
                    fmt_lap_time(cur_best, prev_buf, sizeof(prev_buf));
                    LOGI("LAPbest: NEW BEST VALID LAP %s (prev %s, track='%s')",
                         now_buf, prev_buf, g_track_name);
                }
            } else {
                char prev_buf[16];
                fmt_lap_time(cur_best, prev_buf, sizeof(prev_buf));
                LOGI("LAPdone: valid lap %s (session best %s, track='%s')",
                     now_buf, prev_buf, g_track_name);
            }
            // ── 围场上传通道：有效圈（无论是否破会话纪录）都抛给 Java 层 ──
            // 定案「每有效圈都上传」。gp_index 未知（探测失败）时不上传。
            // 定案：无物理阈值拒收（全放行）——validLap 位是唯一有效性门槛。
            if (g_current_gp_index >= 0) {
                int32_t ms = (int32_t) (total_lap_time * 1000.0f + 0.5f);
                // ── 辅助配置：**逐维**上报（2026-10-30 改）──
                //
                // 旧实现是"整圈任何一维变过 → 五维全 0 = 缺失"，导致用户只在
                // 圈中动了 ABS，踏板与 TC 也一起丢失、整圈被屏蔽。现在每个逻辑
                // 维各自比对 epoch：变过的维记 INVALID（哨兵码），其余照常上报。
                //
                // 为什么比 epoch 而不是比"圈起点值 vs 圈完成值"：用户改成 A 再
                // 改回原值，两端比对会判"没变"——epoch 单调递增能抓住变更历史。
                //
                // 维度归属（5 个码 → 3 个逻辑维）：
                //   [0] pedal        → 踏板维
                //   [1] tc_mode, [2] tc_strength   → TC 维（成对）
                //   [3] abs_mode, [4] abs_strength → ABS 维（成对）
                // mode 与 strength 必须成对标记：服务端 `is_assist_missing` 逐列
                // 判空，只标一半会被当成"管理端补录写了一半"的残缺状态。
                int changed_dims = 0;
                for (int k = 0; k < ASSIST_DIM_COUNT; k++) {
                    if (g_assist_epoch[k] != lap_start_epoch[k]) changed_dims |= (1 << k);
                }

                if (changed_dims & (1 << ASSIST_DIM_PEDAL)) {
                    // 踏板维：配置中途变过 ⇒ 无法确定这一圈算哪种输入方式。
                    // ⚠️ 不沿用"按帧占比推断"——占比只能证明"模块有没有在写
                    //    踏板"，证明不了"这一圈到底算单踏板还是双踏板"。安全侧
                    //    取 INVALID。
                    g_upload_assist[0] = LAP_ASSIST_CODE_INVALID;
                    LOGI("LAPcfg: pedal dim changed mid-lap → INVALID (lap %s)", now_buf);
                } else {
                    int32_t cfg_pedal = g_assist_cfg[0];
                    g_upload_assist[0] = cfg_pedal;
                    int native_slider_pct = (lap_pedal_total > 0)
                            ? (int) ((int64_t) lap_native_slider * 100 / lap_pedal_total)
                            : 0;
                    // ── 踏板维按**实际使用**修正（2026-10-25 / 2026-12-30 8.1.1 官版滑条）──
                    // 1) 模块设为 single/dual（2/3）且模块活跃帧 >= 50% → 按模块模式上报；
                    // 2) 模块活跃帧 < 50% 或模块设为 off（1）：若 8.1.1 官版双线性滑条
                    //    启用帧占比 >= 50% → 记为 dual（3，双踏板），否则记为 off（1，原生按键）。
                    if (cfg_pedal == 2 || cfg_pedal == 3) {
                        int used_pct = (lap_pedal_total > 0)
                                ? (int) ((int64_t) lap_pedal_active * 100 / lap_pedal_total)
                                : 0;
                        if (lap_pedal_total <= 0) {
                            g_upload_assist[0] = LAP_ASSIST_CODE_INVALID;
                            LOGI("LAPcfg: pedal frames=0 → INVALID (cfg=%d, lap %s)",
                                 cfg_pedal, now_buf);
                        } else if (used_pct >= PEDAL_USAGE_MIN_PCT) {
                            LOGI("LAPcfg: pedal usage mod=%d/%d (%d%%) >= %d%% → report %d (lap %s)",
                                 lap_pedal_active, lap_pedal_total, used_pct,
                                 PEDAL_USAGE_MIN_PCT, cfg_pedal, now_buf);
                        } else if (native_slider_pct >= PEDAL_USAGE_MIN_PCT) {
                            g_upload_assist[0] = 3;  // dual（官版线性双踏板）
                            LOGI("LAPcfg: mod=%d%% < %d%%, nativeSlider=%d/%d (%d%%) >= %d%% → report dual(3) (cfg=%d, lap %s)",
                                 used_pct, PEDAL_USAGE_MIN_PCT,
                                 lap_native_slider, lap_pedal_total, native_slider_pct,
                                 PEDAL_USAGE_MIN_PCT, cfg_pedal, now_buf);
                        } else {
                            g_upload_assist[0] = 1;  // off（原生按键）
                            LOGI("LAPcfg: pedal usage mod=%d/%d (%d%%) nativeSlider=%d%% < %d%% → report off (cfg=%d, lap %s)",
                                 lap_pedal_active, lap_pedal_total, used_pct, native_slider_pct,
                                 PEDAL_USAGE_MIN_PCT, cfg_pedal, now_buf);
                        }
                    } else if (cfg_pedal == 1 && lap_pedal_total > 0 && native_slider_pct >= PEDAL_USAGE_MIN_PCT) {
                        g_upload_assist[0] = 3;  // dual（官版线性双踏板）
                        LOGI("LAPcfg: nativeSlider=%d/%d (%d%%) >= %d%% → report dual(3) (cfg=off, lap %s)",
                             lap_native_slider, lap_pedal_total, native_slider_pct,
                             PEDAL_USAGE_MIN_PCT, now_buf);
                    } else {
                        LOGI("LAPcfg: pedal usage mod=%d/%d nativeSlider=%d%% (cfg=%d, no correction)",
                             lap_pedal_active, lap_pedal_total, native_slider_pct, cfg_pedal);
                    }
                }

                // TC / ABS：两列成对上报或成对标无效。
                // 当模块选「不修改」(mode==1) 时，按本圈游戏原生 TC/ABS 开关状态决定：
                //   >=95% 开 → default/stock（最高）；<=5% 关 → custom/off（关）；中间 → invalid（中途切换）。
                // 当模块选「自定义」(mode==2) 时，模块强覆盖游戏设置，直接按模块档位上报。
                const int tc_ok  = !(changed_dims & (1 << ASSIST_DIM_TC));
                const int abs_ok = !(changed_dims & (1 << ASSIST_DIM_ABS));
                if (!tc_ok) {
                    g_upload_assist[1] = LAP_ASSIST_CODE_INVALID;
                    g_upload_assist[2] = LAP_ASSIST_CODE_INVALID;
                } else if (g_assist_cfg[1] == 1 && lap_pedal_total > 0) {
                    int tc_pct = (int) ((int64_t) lap_native_tc_on * 100 / lap_pedal_total);
                    if (tc_pct >= NATIVE_ASSIST_HIGH_PCT) {
                        g_upload_assist[1] = 1;  // default → 最高
                        g_upload_assist[2] = 5;  // stock
                    } else if (tc_pct <= NATIVE_ASSIST_LOW_PCT) {
                        g_upload_assist[1] = 2;  // custom
                        g_upload_assist[2] = 1;  // off（关）
                    } else {
                        g_upload_assist[1] = LAP_ASSIST_CODE_INVALID;
                        g_upload_assist[2] = LAP_ASSIST_CODE_INVALID;
                    }
                    LOGI("LAPcfg: TC pass-through nativeOn=%d/%d (%d%%) → report (%d,%d) (lap %s)",
                         lap_native_tc_on, lap_pedal_total, tc_pct,
                         g_upload_assist[1], g_upload_assist[2], now_buf);
                } else {
                    g_upload_assist[1] = g_assist_cfg[1];
                    g_upload_assist[2] = g_assist_cfg[2];
                }

                if (!abs_ok) {
                    g_upload_assist[3] = LAP_ASSIST_CODE_INVALID;
                    g_upload_assist[4] = LAP_ASSIST_CODE_INVALID;
                } else if (g_assist_cfg[3] == 1 && lap_pedal_total > 0) {
                    int abs_pct = (int) ((int64_t) lap_native_abs_on * 100 / lap_pedal_total);
                    if (abs_pct >= NATIVE_ASSIST_HIGH_PCT) {
                        g_upload_assist[3] = 1;  // default → 最高
                        g_upload_assist[4] = 5;  // stock
                    } else if (abs_pct <= NATIVE_ASSIST_LOW_PCT) {
                        g_upload_assist[3] = 2;  // custom
                        g_upload_assist[4] = 1;  // off（关）
                    } else {
                        g_upload_assist[3] = LAP_ASSIST_CODE_INVALID;
                        g_upload_assist[4] = LAP_ASSIST_CODE_INVALID;
                    }
                    LOGI("LAPcfg: ABS pass-through nativeOn=%d/%d (%d%%) → report (%d,%d) (lap %s)",
                         lap_native_abs_on, lap_pedal_total, abs_pct,
                         g_upload_assist[3], g_upload_assist[4], now_buf);
                } else {
                    g_upload_assist[3] = g_assist_cfg[3];
                    g_upload_assist[4] = g_assist_cfg[4];
                }

                if (changed_dims) {
                    LOGI("LAPcfg: config changed mid-lap → %s%s%s marked INVALID "
                         "(epochs %d/%d/%d vs lap-start %d/%d/%d, lap %s)",
                         (changed_dims & 1) ? "pedal " : "",
                         (changed_dims & 2) ? "tc " : "",
                         (changed_dims & 4) ? "abs" : "",
                         g_assist_epoch[0], g_assist_epoch[1], g_assist_epoch[2],
                         lap_start_epoch[0], lap_start_epoch[1], lap_start_epoch[2],
                         now_buf);
                } else {
                    LOGI("LAPcfg: assist config consistent whole lap (lap %s)", now_buf);
                }
                g_upload_gp = g_current_gp_index;
                g_upload_lap_ms = ms;
                // ── 本圈车型 + 调教：圈边界读一次（2026-10-26）──
                // 读到的值写进 g_upload_* 快照，由紧随其后的 g_upload_seq++
                // 发布（数据先写、序号后写 = 读侧看到新 seq 时数据已就绪）。
                // 车型走 pedal_hook 探针缓存；调教走静态字段 currentCarSetup。
                lap_snapshot_car_setup(now_buf);
                g_upload_seq++;   // volatile 递增单写者（主线程）——发布序：先写数据后写 seq
            } else {
                LOGI("LAPup: skip upload (gp_index unknown)");
            }
        } else {
            char inv_buf[16];
            fmt_lap_time(total_lap_time, inv_buf, sizeof(inv_buf));
            LOGI("LAPinv: lap completed but INVALID time=%s (track='%s')",
                 inv_buf, g_track_name);
        }
        return;  // 圈完成行已含全部对照数据，跳过冗余 LAPlap 行
    }

    // ══ 边界/翻转行（每圈至多 3 行 + 有效位翻转行）══
    // 首次边界事件顺带做一次赛道身份探测（主线程，runtime_invoke 安全）
    probe_track_identity();
    if (order_changed || valid_changed) {
        // 对照读链：stGUI(0xF8) → stadistics(0x68) → absoluteFastestLap / author
        void *manager = *(void *volatile *) ((uintptr_t) this + OFF_ODOMETER_ST_GUI);
        float abs_fastest = 0.0f;
        int author = -1;
        if (manager != NULL) {
            void *stats = *(void *volatile *) ((uintptr_t) manager + OFF_MANAGER_STADISTICS);
            if (stats != NULL) {
                abs_fastest = read_float(stats, OFF_STATS_ABS_FASTEST_LAP);
                author = (int) *(volatile int32_t *) ((uintptr_t) stats + OFF_STATS_FASTEST_AUTHOR);
            }
        }

        // 玩家车当前圈实时分段（实机裁决：bestLapTimeInfo 是"当前圈分段"，
        // 999.0 = 段未开始的哨兵值，勿当历史最佳解读）
        float cur_s1 = 0.0f, cur_s2 = 0.0f, cur_s3 = 0.0f;
        void *target_speed = *(void *volatile *) ((uintptr_t) this + OFF_ODOMETER_TARGET_SPEED);
        if (target_speed != NULL) {
            void *nav = *(void *volatile *) ((uintptr_t) target_speed + OFF_CAR_INPUTS_NAVIGATE_WP);
            if (nav != NULL) {
                void *lap_info = *(void *volatile *) ((uintptr_t) nav + OFF_NAV_BEST_LAP_TIME_INFO);
                if (lap_info != NULL) {
                    cur_s1 = read_float(lap_info, OFF_LAP_INFO_SECTOR_ONE);
                    cur_s2 = read_float(lap_info, OFF_LAP_INFO_SECTOR_TWO);
                    cur_s3 = read_float(lap_info, OFF_LAP_INFO_SECTOR_THREE);
                }
            }
        }

        char lap_buf[16], abs_buf[16];
        fmt_lap_time(total_lap_time, lap_buf, sizeof(lap_buf));
        fmt_lap_time(abs_fastest, abs_buf, sizeof(abs_buf));
        LOGI("LAPlap: order=%d time=%.3f qual=%d valid=%d totalLap=%s "
             "absFastest=%s(author=%d) pCur=%.1f/%.1f/%.1f track='%s'",
             sector_order, sector_time, sector_quality, (int) valid_lap,
             lap_buf, abs_buf, author, cur_s1, cur_s2, cur_s3, g_track_name);
    }
}

// ═══════════════════════════════════════════════════════════════════════════
// 安装
// ═══════════════════════════════════════════════════════════════════════════
bool lap_install_hooks(const lap_hook_config_t *config) {
    if (config == NULL) return false;
    if (g_hooks_installed) return true;

    g_config = *config;
    g_best_valid_lap = 0.0f;

    uintptr_t base = get_module_base("libil2cpp.so");
    if (base == 0) {
        LOGE("lap_hook: libil2cpp.so not loaded yet");
        return false;
    }
    LOGI("lap_hook: libil2cpp.so base=0x%" PRIxPTR, base);

    if (g_config.llv_awake_offset != 0) {
        uintptr_t target = base + g_config.llv_awake_offset;
        g_llv_awake_stub = shadowhook_hook_sym_addr(
                (void *) target,
                (void *) proxy_llv_awake,
                (void **) &g_llv_awake_orig);
        if (g_llv_awake_stub == NULL) {
            int err = shadowhook_get_errno();
            LOGE("shadowhook_hook_sym_addr(LLV.Awake) failed: %d (%s)",
                 err, shadowhook_to_errmsg(err));
        } else {
            LOGI("lap_hook: hooked IRDSLevelLoadVariables.Awake at 0x%" PRIxPTR, target);
            crash_hook_register("LLV.Awake", (void *) target);
        }
    }

    if (g_config.odometer_handle_sectors_times_offset != 0) {
        uintptr_t target = base + g_config.odometer_handle_sectors_times_offset;
        g_handle_sectors_stub = shadowhook_hook_sym_addr(
                (void *) target,
                (void *) proxy_odometer_handle_sectors_times,
                (void **) &g_handle_sectors_orig);
        if (g_handle_sectors_stub == NULL) {
            int err = shadowhook_get_errno();
            LOGE("shadowhook_hook_sym_addr(HandleSectorsTimes) failed: %d (%s)",
                 err, shadowhook_to_errmsg(err));
        } else {
            LOGI("lap_hook: hooked odometerHandler.HandleSectorsTimes at 0x%" PRIxPTR, target);
            crash_hook_register("HandleSectorsTimes", (void *) target);
        }
    }

    bool ok = (g_llv_awake_stub != NULL) && (g_handle_sectors_stub != NULL);
    if (ok) {
        g_hooks_installed = 1;
        LOGI("lap_hook: all hooks installed (log-only, no gameplay writes)");
    }
    return ok;
}
// ═══════════════════════════════════════════════════════════════════════════
// 围场上传通道（Java 轮询出口）
// ═══════════════════════════════════════════════════════════════════════════
// 有未消费的有效圈事件时返回 true 并填充出参（gpIndex 0..15 / lapMs 毫秒），
// Java 侧随后调 lapUploadMarkConsumed() 确认消费。单槽语义：同一时刻最多
// 一个待传圈；Java 1Hz 轮询 + 事件分钟级间隔 ⇒ 实践中不会覆盖。
bool lap_poll_upload(lap_upload_t *out) {
    if (out == NULL) return false;
    int32_t seq = g_upload_seq;
    if (seq == 0 || seq == g_upload_consumed_seq) return false;  // 无新事件
    out->lap_seq = seq;
    out->gp_index = g_upload_gp;
    out->lap_ms = g_upload_lap_ms;
    out->pedal_mode = g_upload_assist[0];
    out->tc_mode = g_upload_assist[1];
    out->tc_strength = g_upload_assist[2];
    out->abs_mode = g_upload_assist[3];
    out->abs_strength = g_upload_assist[4];
    // 车型 + 调教快照（与上面同批发布，读侧看到新 seq 时已就绪）。
    out->car_id = g_upload_car_id;
    out->car_era = g_upload_car_era;
    out->has_setup = g_upload_has_setup;
    out->setup_front_wing_aero   = g_upload_setup[US_FRONT_WING];
    out->setup_rear_wing_aero    = g_upload_setup[US_REAR_WING];
    out->setup_front_ride_height = g_upload_setup[US_FRONT_RIDE];
    out->setup_rear_ride_height  = g_upload_setup[US_REAR_RIDE];
    out->setup_brake_bias        = g_upload_setup[US_BRAKE_BIAS];
    out->setup_front_stiffness   = g_upload_setup[US_FRONT_STIFF];
    out->setup_rear_stiffness    = g_upload_setup[US_REAR_STIFF];
    out->setup_front_rollbar     = g_upload_setup[US_FRONT_ROLLBAR];
    out->setup_rear_rollbar      = g_upload_setup[US_REAR_ROLLBAR];
    out->setup_front_camber      = g_upload_setup[US_FRONT_CAMBER];
    out->setup_rear_camber       = g_upload_setup[US_REAR_CAMBER];
    out->setup_front_toe         = g_upload_setup[US_FRONT_TOE];
    out->setup_rear_toe          = g_upload_setup[US_REAR_TOE];
    return true;
}

void lap_mark_upload_consumed(int32_t lap_seq) {
    if (lap_seq > g_upload_consumed_seq) g_upload_consumed_seq = lap_seq;
}

// ── 本圈模块踏板使用采样（由 pedal_hook.c 的 proxy_fixed_update 每物理帧调）──
//
// 调用点必须在**玩家车白名单分支内**（AI 车的 FixedUpdate 同样会调到这里，
// 若不加白名单，AI 帧会把分母刷大、把真实占比稀释掉）。
//
// 开销：一次自增 + 一次条件自增，50Hz × 1 辆车，可忽略。
void lap_note_frame_signals(int mod_pedal_active, int native_slider_active,
                            int native_tc_on, int native_abs_on) {
    g_pedal_total_frames++;
    if (mod_pedal_active) g_pedal_active_frames++;
    if (native_slider_active) g_native_slider_frames++;
    if (native_tc_on) g_native_tc_on_frames++;
    if (native_abs_on) g_native_abs_on_frames++;
    g_last_native_tc_on = native_tc_on ? 1 : 0;
    g_last_native_abs_on = native_abs_on ? 1 : 0;
}

void lap_note_pedal_frame(int pedal_active) {
    lap_note_frame_signals(pedal_active, 0, 1, 1);
}

#define ASSIST_STRENGTH_OFF_CODE   1
#define ASSIST_STRENGTH_STOCK_CODE 5

static inline int32_t collapse_mode(int32_t mode, int32_t strength, int32_t native_on) {
    if (mode <= 0) return 0;              // 缺失
    if (mode == 1) return native_on ? ASSIST_STRENGTH_STOCK_CODE : ASSIST_STRENGTH_OFF_CODE;
    return strength;                      // custom → 用真实档位
}

void lap_set_assist_config(int pedal_mode, int tc_mode, int tc_strength,
                           int abs_mode, int abs_strength) {
    int32_t next[5] = {pedal_mode, tc_mode, tc_strength, abs_mode, abs_strength};
    for (int i = 0; i < 5; i++) {
        if (g_assist_cfg[i] != next[i]) g_assist_cfg[i] = next[i];
    }

    // 逐维比对**折叠后的生效档位**（不是原始列），只有真正变过的维度才 +1。
    int32_t eff[ASSIST_DIM_COUNT] = {
        pedal_mode,
        collapse_mode(tc_mode, tc_strength, g_last_native_tc_on),
        collapse_mode(abs_mode, abs_strength, g_last_native_abs_on),
    };
    int changed_dims = 0;
    for (int k = 0; k < ASSIST_DIM_COUNT; k++) {
        if (g_assist_eff[k] != eff[k]) {
            g_assist_eff[k] = eff[k];
            g_assist_epoch[k]++;
            changed_dims |= (1 << k);
        }
    }
    if (!changed_dims) return;
    LOGI("LAPcfg: assist config updated pedal=%d tcm=%d tcs=%d absm=%d abss=%d "
         "(changed dims=%s%s%s, epochs=%d/%d/%d)",
         pedal_mode, tc_mode, tc_strength, abs_mode, abs_strength,
         (changed_dims & 1) ? "pedal " : "",
         (changed_dims & 2) ? "tc " : "",
         (changed_dims & 4) ? "abs" : "",
         g_assist_epoch[0], g_assist_epoch[1], g_assist_epoch[2]);
}

