package tools.alamobile.mod.ui.viewmodel

import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tools.alamobile.mod.PaddockClient
import tools.alamobile.mod.livery.LiveryClient
import tools.alamobile.mod.livery.LiveryStore

/**
 * 围场页状态与动作。登录/注册走 PaddockClient（阻塞 IO → Dispatchers.IO）。
 * AndroidViewModel(application) 与 ConfigViewModel 同模式拿 Context。
 *
 * 提示出口：一次性事件走 [toast] SharedFlow（UI 层 collect 后 Toast 展示），
 * 不再在页面上常驻 message 卡片。
 */
class PaddockViewModel(application: android.app.Application) : AndroidViewModel(application) {

    data class UiState(
        val loggedIn: Boolean = false,
        val username: String = "",
        val userId: String = "",          // 服务端 user_id（头像 URL 用）
        val regSeq: Long = 0,            // 车手 ID（服务端 login 响应 reg_seq）
        val totalPoints: Long = 0,        // 计时赛总积分（GET /v1/me，登录响应为 0 待刷新）
        /** 版本化头像 URL（/v1/me 下发，?v=avatar_version）；空串=无头像。个人卡缓存失效靠它。 */
        val avatarUrl: String = "",
        val needsAvatar: Boolean = false, // 注册后首次登录 → 引导上传头像
        val loading: Boolean = false,
        // 登录表单（注册共用：新流程注册=用户名+密码+弹窗复制指令，登录=同名同密直登）
        val loginName: String = "",
        val loginPass: String = "",
        // 注册弹窗（OverlayDialog 常驻组合树）：非空 = 展示申请指令
        val regDialogCommand: String = "",
        // 忘记密码表单（S4：群里找 bot 要重置码 → 回填码+新密码）
        val showReset: Boolean = false,
        val resetCode: String = "",
        val resetPass: String = "",
        // 忘记用户名弹窗（纯说明，无表单：群里发指令，bot 按群身份回用户名）
        val showQueryName: Boolean = false,
        // 围场指南弹窗：手动查看 + 首次自动弹出（已登录主页未读过时）共用同一状态
        val showGuide: Boolean = false,
    )

    private val _uiState = MutableStateFlow(UiState(loggedIn = PaddockClient.hasToken()))
    val uiState: StateFlow<UiState> = _uiState.asStateFlow()

    init {
        // 清理超期审核试用槽，避免 1 小时到期或残留覆盖涂装一直生效。
        LiveryStore.purgeExpiredTrialIfLocalExpired()
        // 重进模块恢复登录态：token 在内存/daemon 里但 username/regSeq/积分只有服务端知道。
        // 401（token 失效）→ 清登录态回到核验表单；网络问题 → 保持基础卡片。
        if (_uiState.value.loggedIn) {
            refresh()
        }
    }

    /**
     * 手动刷新（进入围场页/下拉刷新共用入口）：拉 /v1/me 恢复/更新 username/积分/
     * 版本化头像 URL + 补传本地待传队列。401 → 自动登出；网络问题 → 保留现状。
     * 重复触发安全（每次都是一次轻量 GET，不做去重——进页+下拉连点是合理诉求）。
     * @param onDone 刷新流程结束回调（无论成败，下拉刷新指示器收起用）；可 null。
     */
    fun refresh(onDone: (() -> Unit)? = null) {
        viewModelScope.launch {
            try {
                val me = withContext(Dispatchers.IO) { PaddockClient.fetchMe() }
                if (me.ok) {
                    LiveryStore.reconcileTrialOverride(
                        isModerator = me.isLiveryModerator,
                        activeClaimedSubId = me.activeClaimedSubmissionId,
                        activeClaimExpiresAtMs = me.activeClaimExpiresAtMs,
                    )
                    if (me.isLiveryModerator) {
                        LiveryStore.updateModPendingFromCatalog(
                            subsCount = me.modPendingSubmissions,
                            feedbacksCount = me.modPendingFeedbacks,
                        )
                    } else {
                        LiveryStore.clearModeratorBadges()
                    }
                    refreshLiveryBadgesAsync()
                    _uiState.update {
                        it.copy(
                            username = me.username,
                            userId = me.userId,
                            regSeq = me.regSeq,
                            totalPoints = me.totalPoints,
                            needsAvatar = !me.hasAvatar,
                            avatarUrl = me.avatarUrl,
                        )
                    }
                } else if (me.needRelogin) {
                    PaddockClient.clearAuth()
                    LiveryStore.clearModeratorBadges()
                    LiveryStore.clearTrialOverride()
                    _uiState.update { UiState() }
                }
                // 补传本地待传队列：队列此前只有 uploadLap 成功一条 drain 路径，
                // "先跑圈后登录/NPatch token 未进 daemon"的圈永远出不去（用户日志
                // 实证）。围场页是用户唯一必到的恢复入口，进页即补传（IO 线程）。
                PaddockClient.drainPendingQueueOnEntry()
            } finally {
                onDone?.invoke()
            }
        }
    }

    private fun refreshLiveryBadgesAsync() {
        val appCtx = getApplication<android.app.Application>()
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                LiveryStore.refreshDownloadBadgeFromLocal(appCtx)
                LiveryClient.checkDownloadedUpdates(appCtx)
                LiveryStore.refreshDownloadBadgeFromLocal(appCtx)
            }
            launch {
                runCatching {
                    val subRes = LiveryClient.fetchMySubmissions()
                    if (subRes is LiveryClient.Result.Ok) {
                        LiveryStore.updateUploadBadge(appCtx, submissions = subRes.data)
                    }
                }
            }
            launch {
                runCatching {
                    val fbRes = LiveryClient.fetchMyFeedbacks()
                    if (fbRes is LiveryClient.Result.Ok) {
                        LiveryStore.updateFeedbackBadge(appCtx, fbRes.data.sentItems, fbRes.data.receivedItems)
                    }
                }
            }
        }
    }

    /** 一次性提示事件（错误/成功文案），UI collect 后 Toast。 */
    private val _toast = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val toast: SharedFlow<String> = _toast.asSharedFlow()

    fun setLoginName(v: String) = _uiState.update { it.copy(loginName = v) }
    fun setLoginPass(v: String) = _uiState.update { it.copy(loginPass = v) }
    fun setResetCode(v: String) = _uiState.update { it.copy(resetCode = v) }
    fun setResetPass(v: String) = _uiState.update { it.copy(resetPass = v) }

    /**
     * 本地格式校验（与服务端 auth.rs 规则逐字一致）：不通过返回提示文案，通过返回 null。
     * 用户名：非空、首尾无空格、仅字母数字汉字、单空格分隔且不在开头/结尾。
     * 密码：≥8 位且同时含数字和字母。
     */
    private fun validateFormat(name: String, pass: String): String? {
        if (name.isNotEmpty() && (name != name.trim(' '))) return "用户名不能以空格开头或结尾"
        if (name.isBlank()) return "用户名不能为空"
        var prevSpace = false
        name.forEachIndexed { i, ch ->
            if (ch == ' ') {
                if (prevSpace || i == 0) return "用户名空格使用不当"
            } else {
                val ok = ch.code in '0'.code..'9'.code || ch.code in 'a'.code..'z'.code ||
                    ch.code in 'A'.code..'Z'.code || ch in '一'..'鿿'
                if (!ok) return "用户名仅支持汉字、字母、数字"
                prevSpace = false
            }
        }
        if (name.endsWith(" ")) return "用户名不能以空格结尾"
        if (pass.length < 8 || pass.none { it.isDigit() } || pass.none { it.isLetter() }) {
            return "密码至少 8 位，且须同时包含数字和字母"
        }
        return null
    }

    fun login() {
        val s = _uiState.value
        if (s.loading) return
        validateFormat(s.loginName.trim(), s.loginPass)?.let {
            _toast.tryEmit(it)
            return
        }
        _uiState.update { it.copy(loading = true) }
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                PaddockClient.login(s.loginName.trim(), s.loginPass)
            }
            _uiState.update {
                when {
                    result.ok -> it.copy(
                        loading = false, loggedIn = true,
                        username = s.loginName.trim(),
                        userId = result.userId,
                        regSeq = result.regSeq,
                        needsAvatar = result.needsAvatar,
                    )
                    else -> it.copy(loading = false)
                }
            }
            _toast.tryEmit(if (result.ok) "登录成功" else result.message)
            // 登录响应不含积分 → 补拉 /v1/me（也顺带校正服务端真实 username/reg_seq）
            if (result.ok) refreshMe()
        }
    }

    /** 重拉 /v1/me 刷新 username/积分/头像状态（401 时自动登出）。与进页刷新同实现。 */
    private fun refreshMe() = refresh()

    /**
     * 注册：用户名+密码 → 服务端生成 pending 会话（哈希密码+发号）→ 弹窗展示申请指令。
     * 群内 bot 校验成功即建号；之后用户回模块用同一账号密码直接登录。
     */
    fun register() {
        val s = _uiState.value
        if (s.loading) return
        validateFormat(s.loginName.trim(), s.loginPass)?.let {
            _toast.tryEmit(it)
            return
        }
        _uiState.update { it.copy(loading = true) }
        viewModelScope.launch {
            val (ok, msg) = withContext(Dispatchers.IO) {
                PaddockClient.registerRequest(s.loginName.trim(), s.loginPass)
            }
            _uiState.update {
                if (ok) it.copy(loading = false, regDialogCommand = msg)
                else it.copy(loading = false)
            }
            if (!ok) _toast.tryEmit(msg)
        }
    }

    /** 注册弹窗关闭（onDismissFinished 里清理；复制指令在 UI 层完成）。 */
    fun dismissRegDialog() = _uiState.update { it.copy(regDialogCommand = "") }

    fun logout() {
        PaddockClient.clearAuth()
        LiveryStore.clearModeratorBadges()
        LiveryStore.clearTrialOverride()
        _uiState.update { UiState() }
    }

    /** 占位功能（大奖赛/娱乐匹配）点击提示。 */
    fun toastDev() = _toast.tryEmit("开发中，敬请期待！")

    fun markAvatarDone() = _uiState.update { it.copy(needsAvatar = false) }

    // ── 忘记密码（S4）──────────────────────────────────────

    fun setShowReset(v: Boolean) = _uiState.update { it.copy(showReset = v) }

    fun setShowQueryName(v: Boolean) = _uiState.update { it.copy(showQueryName = v) }

    fun setShowGuide(v: Boolean) = _uiState.update { it.copy(showGuide = v) }

    fun submitReset() {
        val s = _uiState.value
        if (s.loading) return
        if (s.resetCode.isBlank()) {
            _toast.tryEmit("请填写重置码")
            return
        }
        if (s.resetPass.length < 8 || s.resetPass.none { it.isDigit() } || s.resetPass.none { it.isLetter() }) {
            _toast.tryEmit("密码至少 8 位，且须同时包含数字和字母")
            return
        }
        _uiState.update { it.copy(loading = true) }
        viewModelScope.launch {
            val err = withContext(Dispatchers.IO) {
                PaddockClient.resetByCode(s.resetCode, s.resetPass)
            }
            _uiState.update {
                if (err == null) it.copy(loading = false, showReset = false, resetCode = "", resetPass = "")
                else it.copy(loading = false)
            }
            _toast.tryEmit(err ?: "密码已重置，请用新密码登录")
        }
    }
}