#ifndef ALA_TRACK_LIMITS_HOOK_H
#define ALA_TRACK_LIMITS_HOOK_H

#include <stdbool.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

/**
 * 显示赛道边界（showTrackLimits）。
 *
 * 经 8.1.0 正式版 (200155) libil2cpp.so 与 libunity.so 反汇编实证：
 *   - 游戏唯一判定玩家是否尊重赛道边界（carModifier.observesTrackLimit @ 0x538，
 *     驱动删圈 InvalidateLap 与正赛警告/罚时）的依据是 multithreadWheelManager 在
 *     Start() 中收集的 trackColliderIds（0x188，全部 sharedMaterial == trackMaterial
 *     的物理 MeshCollider，包含主赛道沥青、部分赛道的合法路肩 Cordoli_Legal、隧道
 *     与维修区沥青）。
 *   - 所有赛道 Mesh 均标记 isReadable=false，但每个 MeshCollider 对应的 PhysX
 *     PxShape（native+0x48）-> PxTriangleMeshGeometry（vt+0x80）-> Gu::TriangleMesh
 *     在 CPU 内存永久常驻完整顶点与三角形索引。
 *   - 本模块在 multithreadWheelManager.Start() 后懒构建（开关关时零开销）：实时读取
 *     全部 TrackMaterial 碰撞网格，按世界坐标构建 2D 空间网格并自动剔除沥青/路肩/
 *     维修区之间的内部接缝与网格重叠裂纹，生成单个静态 3D 贴地蓝带 Mesh（宽 14cm、
 *     外沿精确对齐物理边界、向合法区内侧铺开防穿护墙、抬高 3.5cm 防 Z-fighting、
 *     纯蓝 #0088FF、单 DrawCall 零每帧 CPU 消耗），支持赛道内热切换。
 */
typedef struct {
    uintptr_t mwm_start_offset;          // multithreadWheelManager.Start()
    uintptr_t mwm_fixed_update_offset;   // multithreadWheelManager.FixedUpdate()
    uintptr_t mwm_on_destroy_offset;     // multithreadWheelManager.OnDestroy()
    uintptr_t mwm_find_collider_offset;  // multithreadWheelManager.FindColliderByInstanceID(int)
    bool initial_enabled;                // 初始开关状态（默认 false）
} track_limits_hook_config_t;

bool track_limits_install_hooks(const track_limits_hook_config_t *config);
void track_limits_uninstall_hooks(void);

/** 运行时开关热切换（单一事实源，线程安全，赛道内即时生效）。 */
void track_limits_set_active(int active);

#ifdef __cplusplus
}
#endif

#endif // ALA_TRACK_LIMITS_HOOK_H
