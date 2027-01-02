package tools.alamobile.mod.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import tools.alamobile.mod.PaddockClient
import tools.alamobile.mod.offsets.OffsetTable
import tools.alamobile.mod.util.Logger

/**
 * 计时赛排行榜二级页 ViewModel（绑定 `Route.Paddock` 导航条目生命周期）。
 *
 * 为什么必须把状态从 `LeaderboardScreen` 的局部 `remember` 迁到这里（2026-11-29）：
 * - 在 `NavDisplay` 中点击某行进入 `Route.Driver`（车手主页）时，`Route.Paddock` 退出组合，
 *   所有局部 `remember` 状态全部销毁；从车手主页返回时 `LeaderboardScreen` 重新进入组合，
 *   导致页签/赛道/版本重置回默认「积分总榜」、重新拉取第 1 页并触发 `requestScrollToItem(0)` 回顶。
 * - `ConfigActivity` 已为 `NavDisplay` 挂载 `rememberViewModelStoreNavEntryDecorator()`：
 *   `Route.Paddock` 在栈内（含跳转 `Route.Driver` 期间）ViewModel 持续存活，返回时即刻呈现
 *   离开前的页签、筛选条件、已翻页列表数据及 `enterSettled=true`（不阻塞 500ms 转场等待，避免
 *   首帧只有「加载中…」把 `LazyListState` 恢复的滚动索引 clamp 成 0）；退出排行榜回到围场主页
 *   出栈时 ViewModel 自动销毁，下次点进排行榜重新拉取最新数据。
 */
class LeaderboardViewModel : ViewModel() {

    data class VisibleBoard(
        val tabIndex: Int = 0,
        val track: Int = 0,
        val version: Int = 0,
        /** 赛道榜辅助筛选：0=全部 1=零辅助（仅赛道榜生效） */
        val assistMode: Int = 0,
        /** 赛道榜车型筛选：0=全部 1=主动空力(car_era=1) 2=地面效应(car_era=0)（仅筛选，与积分无关） */
        val carEraIndex: Int = 0,
    )

    data class UiState(
        /** 0=积分榜 1=赛道榜 */
        val tabIndex: Int = 0,
        /** 赛道榜参数（gp_index 0..19，与 `TRACK_NAMES` 索引一致；默认 0 = 阿尔伯特公园（旧）） */
        val selectedTrack: Int = 0,
        /** 赛道榜车型筛选（0=全部 1=主动空力 2=地面效应），默认「全部」（与积分无关）。 */
        val trackCarEraIndex: Int = 0,
        /** 赛道榜辅助筛选（0=全部 1=零辅助），默认「全部」。 */
        val trackAssistMode: Int = 0,
        /** 积分榜版本选择（0=全部 1=当前最新 2=8.1.0 3=8.0.6 4=8.0.4），默认「全部」。 */
        val pointsVersion: Int = 0,
        /** 赛道榜版本选择（同上映射），默认当前最新。 */
        val trackVersion: Int = 1,
        val points: List<PaddockClient.PointsEntry> = emptyList(),
        val pointsTotal: Int = 0,
        val trackBoard: PaddockClient.TrackBoard? = null,
        /** 首次进入（无旧内容可保留）才显示「加载中…」；之后切条件保留旧内容，返回时保持 true。 */
        val everLoaded: Boolean = false,
        /** 翻页中（底部指示器用）；与首屏 loading 分开，避免翻页时整页闪「加载中…」。 */
        val loadingMore: Boolean = false,
        /**
         * 初次进入页面转场（miuix NavDriver 500ms）稳态标志：
         * 首次入场 500ms 后置 true；从车手主页返回时保持 true，首帧直接渲染已有榜单行。
         */
        val enterSettled: Boolean = false,
        /** 实际渲染的榜单四元组 `(tabIndex, track, version, assistMode)`，配合两阶段切换在淡出后提交。 */
        val visibleBoard: VisibleBoard = VisibleBoard(),
        /** 切换序号：仅在切筛选或下拉刷新时递增，配合 UI `rememberSaveable` 消费序号防返回时重放闪烁。 */
        val switchSeq: Int = 0,
        /** 滚动归位序号：仅在切筛选或下拉刷新完成时递增，配合 UI `rememberSaveable` 消费序号防返回时回顶。 */
        val scrollResetSeq: Int = 0,
        val isRefreshing: Boolean = false,
        /** 筛选代次：每次切条件/刷新 +1，用于丢弃过期在途响应并驱动翻页 effect。 */
        val filterEpoch: Int = 0,
    ) {
        val selectedVersion: Int get() = if (tabIndex == 0) pointsVersion else trackVersion
        val currentSize: Int get() = if (tabIndex == 0) points.size else trackBoard?.entries?.size ?: 0
        val currentTotal: Int get() = if (tabIndex == 0) pointsTotal else trackBoard?.total ?: 0
    }

    private val _uiState = MutableStateFlow(UiState())
    val uiState: StateFlow<UiState> = _uiState.asStateFlow()

    private var firstPageJob: Job? = null
    private var loadMoreJob: Job? = null

    init {
        viewModelScope.launch {
            delay(NAV_ENTER_SETTLE_MILLIS)
            _uiState.update { it.copy(enterSettled = true) }
        }
        reloadBoard(incrementSwitch = false, resetScroll = false)
    }

    fun selectTab(newTab: Int) {
        if (newTab == _uiState.value.tabIndex) return
        _uiState.update { it.copy(tabIndex = newTab) }
        reloadBoard(incrementSwitch = true, resetScroll = true)
    }

    fun selectTrack(newTrack: Int) {
        if (newTrack == _uiState.value.selectedTrack) return
        _uiState.update { it.copy(selectedTrack = newTrack) }
        reloadBoard(incrementSwitch = true, resetScroll = true)
    }

    fun selectTrackAssist(newAssistMode: Int) {
        if (newAssistMode == _uiState.value.trackAssistMode) return
        _uiState.update { it.copy(trackAssistMode = newAssistMode) }
        reloadBoard(incrementSwitch = true, resetScroll = true)
    }

    fun selectTrackCarEra(newCarEraIndex: Int) {
        if (newCarEraIndex == _uiState.value.trackCarEraIndex) return
        _uiState.update { it.copy(trackCarEraIndex = newCarEraIndex) }
        reloadBoard(incrementSwitch = true, resetScroll = true)
    }

    fun selectVersion(newVersion: Int) {
        val cur = _uiState.value
        if (newVersion == cur.selectedVersion) return
        _uiState.update { s ->
            if (s.tabIndex == 0) s.copy(pointsVersion = newVersion)
            else s.copy(trackVersion = newVersion)
        }
        reloadBoard(incrementSwitch = true, resetScroll = true)
    }

    fun refresh() {
        _uiState.update { it.copy(isRefreshing = true) }
        reloadBoard(incrementSwitch = true, resetScroll = true)
    }

    /** 切换淡出结束（或中途离页兜底）时将 `visibleBoard` 对齐到当前最新筛选条件。 */
    fun commitVisibleBoard() {
        _uiState.update { s ->
            val target = VisibleBoard(s.tabIndex, s.selectedTrack, s.selectedVersion, s.trackAssistMode, s.trackCarEraIndex)
            if (s.visibleBoard == target) s else s.copy(visibleBoard = target)
        }
    }

    fun loadMore() {
        val snap = _uiState.value
        if (!snap.everLoaded || snap.loadingMore || snap.currentSize >= snap.currentTotal) return
        loadMoreJob?.cancel()
        val epoch = snap.filterEpoch
        val tab = snap.tabIndex
        val track = snap.selectedTrack
        val verIdx = snap.selectedVersion
        val assistMode = snap.trackAssistMode
        val carEraIdx = snap.trackCarEraIndex
        val offset = snap.currentSize
        val total = snap.currentTotal

        _uiState.update { it.copy(loadingMore = true) }
        loadMoreJob = viewModelScope.launch {
            try {
                val v = versionCodeAt(verIdx)
                Logger.i(TAG_BOARD, "load more: offset=$offset size=$offset total=$total")
                if (tab == 0) {
                    val page = withContext(Dispatchers.IO) {
                        PaddockClient.fetchPointsBoard(v, offset = offset)
                    }
                    _uiState.update { s ->
                        if (s.filterEpoch != epoch || !page.ok) s
                        else if (page.entries.isEmpty()) s.copy(pointsTotal = s.points.size)
                        else s.copy(points = s.points + page.entries, pointsTotal = page.total)
                    }
                } else {
                    val page = withContext(Dispatchers.IO) {
                        PaddockClient.fetchTrackBoard(
                            gpIndex = track,
                            version = v,
                            zeroAssistOnly = assistMode == 1,
                            carEra = carEraAt(carEraIdx),
                            offset = offset,
                        )
                    }
                    _uiState.update { s ->
                        if (s.filterEpoch != epoch || page == null) s
                        else {
                            val prev = s.trackBoard?.entries.orEmpty()
                            val nextBoard = if (page.entries.isEmpty()) {
                                s.trackBoard?.copy(total = prev.size)
                            } else {
                                page.copy(entries = prev + page.entries)
                            }
                            s.copy(trackBoard = nextBoard)
                        }
                    }
                }
            } finally {
                // ⚠️ 必须放 finally：避免在途翻页因切换筛选被取消时 loadingMore 永远卡在 true。
                _uiState.update { s -> if (s.loadingMore) s.copy(loadingMore = false) else s }
            }
        }
    }

    private fun reloadBoard(incrementSwitch: Boolean, resetScroll: Boolean) {
        firstPageJob?.cancel()
        loadMoreJob?.cancel()
        val next = _uiState.updateAndGet { s ->
            s.copy(
                filterEpoch = s.filterEpoch + 1,
                loadingMore = false,
                switchSeq = if (incrementSwitch) s.switchSeq + 1 else s.switchSeq,
            )
        }
        firstPageJob = viewModelScope.launch {
            try {
                val v = versionCodeAt(next.selectedVersion)
                val pointsPage = if (next.tabIndex == 0) {
                    withContext(Dispatchers.IO) { PaddockClient.fetchPointsBoard(v, offset = 0) }
                } else null
                val trackPage = if (next.tabIndex != 0) {
                    withContext(Dispatchers.IO) {
                        PaddockClient.fetchTrackBoard(
                            gpIndex = next.selectedTrack,
                            version = v,
                            zeroAssistOnly = next.trackAssistMode == 1,
                            carEra = carEraAt(next.trackCarEraIndex),
                            offset = 0,
                        )
                    }
                } else null

                _uiState.update { s ->
                    if (s.filterEpoch != next.filterEpoch) return@update s
                    s.copy(
                        points = if (pointsPage != null && pointsPage.ok) pointsPage.entries else s.points,
                        pointsTotal = if (pointsPage != null && pointsPage.ok) pointsPage.total else s.pointsTotal,
                        trackBoard = trackPage ?: s.trackBoard,
                        everLoaded = true,
                        isRefreshing = false,
                        visibleBoard = if (!incrementSwitch) {
                            VisibleBoard(next.tabIndex, next.selectedTrack, next.selectedVersion, next.trackAssistMode, next.trackCarEraIndex)
                        } else {
                            s.visibleBoard
                        },
                        scrollResetSeq = if (resetScroll) s.scrollResetSeq + 1 else s.scrollResetSeq,
                    )
                }
            } finally {
                _uiState.update { s ->
                    if (s.filterEpoch == next.filterEpoch && s.isRefreshing) s.copy(isRefreshing = false) else s
                }
            }
        }
    }

    companion object {
        /** 页面进入转场时长（miuix NavDriverSpec.PROGRAMMATIC_DURATION_MILLIS，契约值勿随意改）。 */
        private const val NAV_ENTER_SETTLE_MILLIS = 500L
        private const val TAG_BOARD = "Leaderboard"

        /**
         * 纯版本码映射表（下标 = spinner 序号 - 1）；哨兵「所有版本」由 `versionIndex == 0` 判断，
         * 勿把 0 混进数组——曾致选最新版发 `version=0`（服务端空榜）后方错位的 bug。
         */
        val VERSION_CODES = arrayOf(OffsetTable.PADDOCK_VERSION_CODE, 200151, 200150, 200146)

        fun versionCodeAt(versionIndex: Int): Int? =
            if (versionIndex == 0) null else VERSION_CODES.getOrNull(versionIndex - 1)

        /** 赛道榜车型下标 → 服务端 car_era 枚举（0=全部→null, 1=主动空力→1, 2=地面效应→0）。 */
        fun carEraAt(carEraIndex: Int): Int? = when (carEraIndex) {
            1 -> 1
            2 -> 0
            else -> null
        }
    }
}
