// ═══════════════════════════════════════════════════════════════════════════
// dlc_guard_hook.h — 修复 DLC 更新检查超时卡加载（enableFixDlcStuck）
//
// 8.1.0 完整因果链：
//   1) Addressables settings.json 将 m_CatalogRequestsTimeout 设为 0（且
//      InitializationOperation.Execute 直接内联写入 AddressablesImpl+0x20），
//      导致 TextDataProvider / BinaryDataProvider / BundledCatalog 发出的目录请求
//      不调 UnityWebRequest.set_timeout，weak/blocked CDN 下永久挂起。
//   2) IntroLogoManager.<LoadSequence>d__15.MoveNext() 在 state 4..7 yield return
//      四个子协程（SynchronizeCatalogs → CheckForNewDLCs → CarsDLCManager →
//      TracksDLCManager），在 state 8/9 循环检查 CarsDLCManager.IsSynchronizing(+0x48)。
//
// 本模块协同：
//   - hook WebRequestQueue.QueueRequest()：对非 .bundle 元数据强制 set_timeout(10)
//   - hook IntroLogoManager.<LoadSequence>d__15.MoveNext()：保留 state 8/9 卡死兜底
//   注：8.1.0 Beta 2 (200153) 已移除 Application.CanStreamedLevelBeLoaded 并通过
//   loaderHandler.IsBuiltInScene 原生修复 DLC 赛道暂停重开闪退，不再挂相关 hook。
// ═══════════════════════════════════════════════════════════════════════════
#ifndef DLC_GUARD_HOOK_H
#define DLC_GUARD_HOOK_H

#include <stdbool.h>
#include <stdint.h>

typedef struct {
    /** 修复 DLC 更新检查超时卡加载总开关（配置项 enableFixDlcStuck，默认开）。 */
    bool enable_fix_dlc_stuck;
    /** IntroLogoManager.<LoadSequence>d__15.MoveNext() 的 RVA。 */
    uintptr_t intro_load_sequence_move_next_offset;
    /** AddressablesImpl.set_CatalogRequestsTimeout(int) 的 RVA。 */
    uintptr_t addressables_set_catalog_timeout_offset;
    /** WebRequestQueue.QueueRequest(UnityWebRequest) 的 RVA。 */
    uintptr_t web_request_queue_request_offset;
    /** UnityEngine.Networking.UnityWebRequest.get_url() 的 RVA。 */
    uintptr_t unity_web_request_get_url_offset;
    /** UnityEngine.Networking.UnityWebRequest.set_timeout(int) 的 RVA。 */
    uintptr_t unity_web_request_set_timeout_offset;
} dlc_guard_hook_config_t;

/** 安装 hook。hook 恒装上（开关在回调内判），返回是否成功。 */
bool dlc_guard_install_hooks(const dlc_guard_hook_config_t *config);

/** 卸载 hook。 */
void dlc_guard_uninstall_hooks(void);

/**
 * 运行时开关（不重装 hook）。语义 = 配置项 enableFixDlcStuck 的运行时同步，
 * 配置广播到达后调用，游戏运行中拨开关立即生效。
 */
void dlc_guard_set_active(int active);

#endif // DLC_GUARD_HOOK_H
