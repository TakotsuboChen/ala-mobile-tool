package tools.alamobile.mod.ui.navigation3

import android.os.Parcelable
import top.yukonga.miuix.kmp.nav.core.NavKey
import kotlinx.parcelize.Parcelize
import kotlinx.serialization.Serializable

/**
 * 照搬 KernelSU `Routes.kt`，裁剪到 Ala Mobile 需要的目标：
 * - `Main` 是入口（承载 pager + 底栏）
 * - 三个 page 作为 NavKey 供 entryProvider 映射（实际渲染由 pager 驱动，这里用于二级页面 push）
 * - `About` 是独立的二级页面
 */
@Serializable
sealed interface Route : NavKey, Parcelable {
    @Parcelize
    @Serializable
    data object Main : Route

    @Parcelize
    @Serializable
    data object Overview : Route

    @Parcelize
    @Serializable
    data object Configure : Route

    @Parcelize
    @Serializable
    data object Settings : Route

    @Parcelize
    @Serializable
    data object Paddock : Route

    @Parcelize
    @Serializable
    data object Avatar : Route

    /**
     * 账号设置（2026-10-20）：更换头像 / 修改用户名（各 30 天一次）+
     * 屏蔽缺失配置的圈速记录（一次性、不可撤销）。
     * 入口 = 围场主页「围场指南」下方的独立卡。
     */
    @Parcelize
    @Serializable
    data object AccountSettings : Route

    /**
     * 车手主页（2026-10-18）：`userId` = 服务端 users.id。
     * 从围场主页信息卡 / 排行榜任意一行点进来，展示该车手的全量圈速记录。
     */
    @Parcelize
    @Serializable
    data class Driver(val userId: String) : Route

    @Parcelize
    @Serializable
    data object About : Route

    // ── 配置页 Hub 的二级页（配置首页六张入口卡片）──
    @Parcelize
    @Serializable
    data object ConfigureGeneral : Route

    @Parcelize
    @Serializable
    data object ConfigureControls : Route

    @Parcelize
    @Serializable
    data object ConfigureOverlay : Route

    @Parcelize
    @Serializable
    data object ConfigureCurves : Route

    @Parcelize
    @Serializable
    data object Livery : Route

    @Parcelize
    @Serializable
    data class LiveryDetail(val packId: String) : Route

    @Parcelize
    @Serializable
    data object LiveryEdit : Route

    @Parcelize
    @Serializable
    data class LiveryEditEra(val era: Int) : Route

    @Parcelize
    @Serializable
    data object LiveryDownloads : Route

    @Parcelize
    @Serializable
    data object LiveryUpload : Route

    @Parcelize
    @Serializable
    data class LiveryUploadComposer(
        val prefillSubmissionId: String? = null,
        val prefillTargetPackId: String? = null,
        val prefillCategory: String? = null,
        val prefillEra: Int? = null,
        val prefillYear: Int? = null,
        val prefillGpId: Int? = null,
    ) : Route

    @Parcelize
    @Serializable
    data object LiveryUploadPreview : Route

    @Parcelize
    @Serializable
    data object LiveryMyFeedbacks : Route

    @Parcelize
    @Serializable
    data object LiveryModeration : Route

    @Parcelize
    @Serializable
    data class LiveryModerationDetail(val submissionId: String) : Route

    @Parcelize
    @Serializable
    data object ConfigureMisc : Route
}
