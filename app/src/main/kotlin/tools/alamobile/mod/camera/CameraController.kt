// SPDX-License-Identifier: Apache-2.0
package tools.alamobile.mod.camera

import android.content.Context
import tools.alamobile.mod.NativeBridge
import android.database.ContentObserver
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.widget.Toast
import tools.alamobile.mod.R
import java.util.concurrent.Executors
import kotlin.math.abs

internal class CameraController(context: Context, private val inGame: Boolean) : CameraEditorHost {
    private val app = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private val local = storageFor(app, inGame)
    private val configuration = local.session

    private companion object {
        val binder = CameraSyncQueue(Executors.newSingleThreadExecutor { task ->
            Thread(task, "AlaView-binder").apply { isDaemon = true }
        })
        val stores = mutableMapOf<String, LocalStorage>()

        fun storageFor(app: Context, inGame: Boolean): LocalStorage {
            val key = app.applicationInfo.dataDir
            return stores.getOrPut(key) { LocalStorage(app, inGame, key) }
        }

        fun call(app: Context, method: String, value: Bundle?): Bundle? = try {
            app.contentResolver.call(SETTINGS_URI, SETTINGS_PROTOCOL + method, null, value)
        } catch (_: SecurityException) {
            if (method == "read") Bundle().apply { putBoolean("denied", true) } else null
        } catch (_: RuntimeException) {
            null
        }

        fun notifySettings(app: Context) {
            runCatching { app.contentResolver.notifyChange(SETTINGS_URI, null) }
        }

        inline fun <reified T> decode(raw: String?): T? = raw
            ?.takeIf { it.length <= MAX_CONFIG_RESPONSE_CHARS }
            ?.let { runCatching { configurationJson.decodeFromString<T>(it) }.getOrNull() }
    }

    private class LocalStorage(app: Context, inGame: Boolean, val key: String) {
        private val handler = Handler(Looper.getMainLooper())
        val session = CameraConfigurationSession(
            CameraDatabase.forContext(app), !inGame,
            transport = { payload, done ->
                binder.offer("$key:configuration") {
                    val answer = call(app, "submitConfiguration", Bundle().apply {
                        putInt("configVersion", CONFIG_PROTOCOL_VERSION)
                        putString("command", payload)
                    })
                    done(decode<ConfigReply>(answer?.getString("receipt")))
                }
            },
            notify = { notifySettings(app) },
            post = { handler.post(it) },
            unavailable = {
                Toast.makeText(app, cameraText(app, R.string.camera_storage_retry,
                    "相机设置尚未保存。系统会重试，请保留应用。"), Toast.LENGTH_LONG).show()
            },
        )
    }

    private val values = Array(PROFILE_COUNT) { defaults(it) }
    private val hasProfile = BooleanArray(PROFILE_COUNT)
    private val quick = arrayOfNulls<FloatArray>(PROFILE_COUNT)
    private val previewOnly = arrayOfNulls<ConfigSlot>(PROFILE_COUNT)
    private var observed: ConfigSnapshot? = null
    private var availableProtocol = !inGame
    private var awaitingCompatibleView = false
    private var offline = inGame
    private val recheckLive = Runnable { fetch() }
    private var denied = false
    private var connectedLegacy: CameraConfiguration? = null
    private val configurationListener: () -> Unit = {
        displayConfiguration()
        if (inGame && waitingForOrigin && configuration.origin() != null) {
            waitingForOrigin = false
            fetch()
        }
    }
    private var waitingForOrigin = false
    private var hudCameraActive = false
    var unavailableReason = 0
        private set

    private var localEnabled = false
    private var initialized = false
    private var lifecycle = 0

    private var fetchQueued = false
    private var fetchAgain = false

    private var watching = false
    private var observing = false
    private var closed = false
    private var dragMode = -1
    private var dragBefore: CameraProfile? = null
    private var dragChange: ConfigChange.Profile? = null
    private var dragObserved: ConfigSnapshot? = null
    private var dragAspect: Double? = null
    private var activeMode = 0
    private var currentEpoch = 0
    private var liveMode = -1
    private var inPit = false
    private var racing = false
    private var ready = !inGame
    private var gameAngle: Float? = null
    private var actualAngle: Float? = null
    private var originalNear: Float? = null
    private var telemetry: Boolean? = null
    private var viewportAspect: Double? = null
    private var capabilities = 0
    private var lastStatusTime = 0L
    private var lastConnectionRetry = 0L
    private var enabledInGame = false
    var onChanged: (() -> Unit)? = null

    private val observer = object : ContentObserver(main) {
        override fun onChange(selfChange: Boolean) = fetch()
    }

    init {
        if (inGame) capabilities = runCatching { NativeBridge.getCameraCapabilities() }.getOrDefault(0)
    }
    fun start() {
        if (watching || closed) return
        watching = true
        lifecycle++
        configuration.listen(configurationListener)
        registerObserver()
        fetch()
    }

    fun stop() {
        endEdit()

        if (!watching) return
        watching = false
        configuration.unlisten(configurationListener)
        lifecycle++
        fetchQueued = false
        fetchAgain = false
        main.removeCallbacks(recheckLive)
        main.removeCallbacksAndMessages(observer)
        if (observing) runCatching { app.contentResolver.unregisterContentObserver(observer) }
        observing = false
        if (inGame) {
            sendLive(-1)
            NativeBridge.setCustomViewEnabled(false)
            enabledInGame = false
        }
    }

    fun close() {
        if (closed) return
        stop()
        closed = true

        onChanged = null
    }

    fun chooseMode(mode: Int) {
        if (inGame || mode !in values.indices) return
        selectMode(mode)
        onChanged?.invoke()
    }

    fun enabled() = localEnabled
    fun settingsReady() = initialized

    fun setEnabled(selected: Boolean, done: () -> Unit) {
        if (inGame || closed || !initialized) { done(); return }
        submit(ConfigAction(listOf(ConfigChange.Enabled(selected)), ENABLED_SCOPE), done = { done() })
    }
    fun liveProfile() = liveMode
    fun selectedProfile() = activeMode

    fun setViewport(width: Int, height: Int) {
        if (!inGame || width <= 0 || height <= 0) return
        val ratio = width.toDouble() / height
        if (viewportAspect?.let { abs(ratio - it) < .01 } == true) return
        viewportAspect = ratio
        var changed = false
        for (mode in values.indices) {
            if (!hasProfile[mode] && updateProfile(mode, false, fallback(mode))) changed = true
        }
        if (changed) onChanged?.invoke()
    }
    fun exportBackup(done: (CameraBackup?) -> Unit) {
        endEdit()
        done(observed?.state?.backup())
    }

    fun liveModeName(): String? = if (liveMode < 0) null else
        "${CAR_NAMES[carOf(liveMode)]} · ${VIEW_NAMES[viewOf(liveMode)]}"

    fun refreshGame(): Boolean {
        if (!inGame) return false
        val timestamp = SystemClock.elapsedRealtime()
        if (timestamp - lastConnectionRetry >= 4_500L) retryConnection()
        val result = if (enabledInGame) NativeBridge.getRaceCameraStatus() else null
        val previousRace = racing
        val previousMode = activeMode
        val previousReady = ready
        val previousEpoch = currentEpoch
        val previousPit = inPit
        val previousCapabilities = capabilities
        val previousTelemetry = telemetry
        val previousHudCameraActive = hudCameraActive
        hudCameraActive = result?.getOrNull(10) == 1f
        unavailableReason = result?.getOrNull(11)?.toInt() ?: 0
        val epoch = NativeBridge.getRaceCameraSessionEpoch()
        racing = result != null && result.size >= 9 && result[0] == 1f
        ready = racing && result?.get(1) == 1f && unavailableReason == 0
        if (previousEpoch != epoch) {
            endEdit()
            currentEpoch = epoch
            quick.fill(null)
        }
        if (ready && result != null) {
            val mode = result[3].toInt()
            val car = result[6].toInt()
            if (mode in 0 until VIEW_COUNT && car in CAR_NAMES.indices) selectMode(profileOf(car, mode))
            gameAngle = result[4].takeIf { it.isFinite() && it > 0f && it < 180f }
            actualAngle = result[5].takeIf { it.isFinite() && it > 0f && it < 180f }
            inPit = result[7] == 1f
            originalNear = result[8].takeIf { it.isFinite() && it > 0f }
            telemetry = result.getOrNull(9)?.let { it == 1f }?.takeUnless { inPit }
            capabilities = NativeBridge.getCameraCapabilities()
        } else {
            gameAngle = null
            actualAngle = null
            originalNear = null
            telemetry = null
            inPit = false
        }
        if (previousMode != activeMode || previousRace != racing || previousReady != ready || previousPit != inPit ||
            previousCapabilities != capabilities ||
            (ready && timestamp - lastStatusTime >= 2_000L)
        ) {
            lastStatusTime = timestamp
            sendLive(if (ready) activeMode else -1)
        }
        if (previousRace != racing || previousReady != ready || previousMode != activeMode || previousEpoch != currentEpoch ||
            previousPit != inPit || previousCapabilities != capabilities || previousTelemetry != telemetry ||
            previousHudCameraActive != hudCameraActive) {
            onChanged?.invoke()
        }
        return racing
    }

    private fun selectMode(mode: Int) {
        if (mode == activeMode) return
        endEdit()
        activeMode = mode
        if (!inGame) currentEpoch++
    }

    override fun mode() = viewOf(activeMode)
    override fun profileKey() = activeMode
    override fun session() = currentEpoch
    override fun value(field: CameraField) = fieldValue(values[activeMode], field)
    override fun gameFov() = gameAngle
    override fun gameNear() = originalNear
    override fun vehicleTelemetry() = telemetry
    override fun profileLabel(): String = listOfNotNull(
        VIEW_NAMES[mode()], CAR_NAMES[carOf(activeMode)].takeIf { carOf(activeMode) != 0 },
        "维修区".takeIf { inGame && inPit },
    ).joinToString(" · ")
    override fun effectiveFov() = actualAngle
    override fun canEdit() = !closed && initialized && (!inGame || ready && !inPit)
    override fun canPreview() = inGame && canEdit() && !hudCameraActive
    override fun supports(field: CameraField): Boolean = when (field) {
        CameraField.NEAR -> (!inGame && liveMode < 0) || capabilities and 1 != 0
        CameraField.ROAD_MOTION, CameraField.LANDING -> mode() != OTHER &&
            ((!inGame && liveMode < 0) || capabilities and 4 != 0)
        CameraField.VIBRATION -> mode() == COCKPIT &&
            ((!inGame && liveMode < 0) || capabilities and 4 != 0)
        CameraField.SPEED_FOV, CameraField.HORIZON, CameraField.INERTIA, CameraField.LOOK_AHEAD,
        CameraField.BRAKE, CameraField.THROTTLE, CameraField.RETURN, CameraField.FOV_START,
        CameraField.FOV_END, CameraField.LOOK_LIMIT, CameraField.LOOK_RESPONSE,
        CameraField.ENABLED, CameraField.STRENGTH -> mode() != OTHER &&
            ((!inGame && liveMode < 0) || capabilities and 2 != 0)
        else -> true
    }
    override fun canUndo() = history(profileScope(activeMode), false)
    override fun canRedo() = history(profileScope(activeMode), true)
    override fun canUndoPreset() = history(PRESET_SCOPE, false)
    override fun canRedoPreset() = history(PRESET_SCOPE, true)
    override fun hasQuickSave() = quick[activeMode] != null
    override fun followsDefaults() = !hasProfile[activeMode]
    override fun canSaveConfiguration() = availableProtocol && !awaitingCompatibleView && !denied && observed != null
    override fun configurationStatus(): String? = configurationStatus(includeConflicts = true)

    override fun configurationStatuses(): List<String> {
        val status = configurationStatus(includeConflicts = false)
        if (denied || inGame && !availableProtocol && !offline) return listOfNotNull(status)
        val count = configuration.pending()
        return listOfNotNull(
            "保存中".takeIf { configuration.busy() },
            "待同步 $count 项".takeIf { count > 0 },
            "模块暂未响应".takeIf { inGame && offline },
            status.takeIf { !configuration.busy() && count == 0 && !(inGame && offline) },
        ).distinct()
    }

    fun appConfigurationStatus(): List<String> = listOfNotNull(
        configurationStatus(includeConflicts = false),
        pendingStatus().takeIf { configuration.busy() },
    ).distinct()

    private fun pendingStatus(): String? {
        val count = configuration.pending()
        if (count == 0) return null
        return if (inGame && offline) "模块暂未响应 · 待同步 $count 项"
        else "待同步到模块 · $count 项"
    }

    private fun configurationStatus(includeConflicts: Boolean): String? = when {
        denied -> "当前游戏安装尚未授权"
        inGame && !availableProtocol && !offline -> "模块版本不兼容 · 仅本地预览"
        configuration.busy() -> "正在保存到本机"
        configuration.pending() > 0 -> pendingStatus()
        includeConflicts && configuration.conflicts().isNotEmpty() -> "待处理的配置冲突 · ${configuration.conflicts().size} 项"
        inGame && offline -> "模块暂未响应 · 本地预览"
        configuration.legacy()?.let { observed != null && legacyAvailable(it) } == true -> "本机有旧版配置可恢复"
        else -> null
    }

    private fun legacyAvailable(legacy: CameraConfiguration) =
        legacy.slots[activeMode].let { it.values != null || it.inherited } || legacy.presets.isNotEmpty()

    private fun fallback(mode: Int): FloatArray {
        val parent = viewOf(mode)
        if (parent != mode && hasProfile[parent]) return values[parent].copyOf()
        return defaults(mode, viewportAspect)
    }

    override fun set(field: CameraField, value: Float) {
        if (!canEdit()) return
        val next = (dragChange?.values?.toFloatArray() ?: values[activeMode].copyOf())
        next[field.ordinal] = field.normalize(value)
        replace(next, 1 shl field.ordinal)
    }

    override fun observeEdit(): CameraObservedEdit? {
        if (!canEdit()) return null
        return CameraObservedEdit(observed.takeIf { canSaveConfiguration() }, activeMode, viewportAspect, values[activeMode].toList())
    }

    override fun namedPresetEdit(name: String): SavedCamera? = visiblePresets()[name]?.saved()

    override fun confirmEdit(observation: CameraObservedEdit, change: ConfigChange.Profile) {
        if (!canEdit() || activeMode != observation.mode || change.mode != observation.mode) return
        preview(false)
        val seen = observation.snapshot
        if (seen == null) {
            if (!canSaveConfiguration()) finishProfile(change, null)
        } else {
            submit(ConfigAction(listOf(change), profileScope(change.mode)), base = seen)
        }
    }

    override fun confirmPresetEdit(observation: CameraObservedEdit, change: ConfigChange.Preset, done: (Boolean) -> Unit) {
        if (!canEdit() || observation.mode != activeMode || !validPresetName(change.name)) {
            done(false)
            return
        }
        submit(ConfigAction(listOf(change), PRESET_SCOPE), base = observation.snapshot, done = done)
    }

    override fun beginEdit() {
        if (dragBefore == null && canEdit()) {
            dragMode = activeMode
            dragBefore = CameraProfile(hasProfile[activeMode], values[activeMode].copyOf())
            dragObserved = observed.takeIf { canSaveConfiguration() }
            dragAspect = viewportAspect
        }
    }

    override fun endEdit() {
        val before = dragBefore ?: return
        val mode = dragMode
        val change = dragChange
        val base = dragObserved
        dragBefore = null
        dragChange = null
        dragObserved = null
        dragAspect = null
        dragMode = -1
        if (change != null && !before.values.contentEquals(values[mode])) finishProfile(change, base)
        else displayConfiguration()
    }

    override fun undo() = moveHistory(profileScope(activeMode), false)
    override fun redo() = moveHistory(profileScope(activeMode), true)
    override fun undoPreset() = moveHistory(PRESET_SCOPE, false)
    override fun redoPreset() = moveHistory(PRESET_SCOPE, true)

    private fun history(scope: String, redo: Boolean) =
        canSaveConfiguration() && observed?.history?.entry(scope, redo) != null

    private fun moveHistory(scope: String, redo: Boolean) {
        endEdit()
        if (!canEdit()) return
        val entry = observed?.history?.entry(scope, redo) ?: return
        submit(ConfigAction(scope = scope, historyTarget = entry.id, redo = redo))
    }

    override fun restoreInheritance() {
        if (!canEdit()) return
        endEdit()
        finishProfile(ConfigChange.Profile(activeMode, INHERIT_PROFILE), observed)
    }

    override fun quickSave() {
        if (canEdit()) quick[activeMode] = values[activeMode].copyOf()
    }

    override fun quickLoad() {
        if (!canEdit()) return
        val saved = quick[activeMode] ?: return
        endEdit()
        val before = values[activeMode].copyOf()
        replace(saved, ALL_FIELDS)
        quick[activeMode] = before
    }

    fun prepareImport(backup: CameraBackup): ((done: (Boolean) -> Unit) -> Unit)? {
        endEdit()
        val seen = observed ?: return null
        val changes = backup.profiles.map { (mode, profile) ->
            if (profile.custom) ConfigChange.Profile(mode, ALL_FIELDS, profile.values.toList())
            else ConfigChange.Profile(mode, INHERIT_PROFILE)
        } + backup.profilePatches.map { (mode, patch) ->
            ConfigChange.Profile(mode, patch.mask, patch.values.toList())
        } + backup.removedPresets.map { name -> ConfigChange.Preset(name, null) } +
            backup.presets.orEmpty().map { (name, preset) ->
            ConfigChange.Preset(name, ConfigPreset(preset.mask, preset.values.toList()))
        }
        if (changes.isEmpty()) return null
        var submitted = false
        return { done ->
            if (!submitted) {
                submitted = true
                submit(ConfigAction(changes, IMPORT_SCOPE), base = seen, done = done)
            }
        }
    }

    override fun reset() = reset(null)

    override fun reset(viewportAspect: Double?) {
        if (!canEdit()) return
        endEdit()
        preview(false)
        replace(defaults(activeMode, viewportAspect), ALL_FIELDS)
    }

    override fun preview(active: Boolean) {
        if (!inGame || (active && !canPreview())) return
        NativeBridge.setRaceCameraPreview(active, currentEpoch)
    }

    override fun template() = applyPreset(recommendedPreset() ?: CameraPreset.BALANCED)
    override fun recommendedPreset() = focusPreset(mode())

    override fun presets(): List<CameraPreset> {
        recommendedPreset()?.let { return listOf(it) }
        if (mode() == OTHER) return listOf(CameraPreset.STOCK)
        return listOf(CameraPreset.BALANCED, CameraPreset.STABLE, CameraPreset.IMMERSIVE, CameraPreset.STOCK)
    }

    override fun applyPreset(preset: CameraPreset) = applyPreset(preset, null)

    override fun applyPreset(preset: CameraPreset, viewportAspect: Double?) {
        if (!canEdit() || preset !in presets()) return
        endEdit()
        replace(cameraPreset(activeMode, preset, viewportAspect), ALL_FIELDS)
    }

    override fun save(name: String, part: CameraPart, seen: String?, done: (Boolean) -> Unit) {
        endEdit()
        val label = name.trim()
        if (!validPresetName(label) || presetVersion(label) != seen) { done(false); return }
        val change = ConfigChange.Preset(label, ConfigPreset(maskFor(part), values[activeMode].toList()))
        submit(ConfigAction(listOf(change), PRESET_SCOPE), done = done)
    }

    private fun visiblePresets() = (connectedLegacy ?: observed?.state ?: configuration.legacy())?.presets.orEmpty()
    override fun savedNames() = visiblePresets().keys.sorted()
    override fun canDeletePresets() = canSaveConfiguration()
    override fun presetVersion(name: String) = observed?.state?.takeIf { name in it.presets }
        ?.version(CameraConfigurationReducer.presetKey(name))

    override fun presetConflicts() = presetConflictCommands().keys.toList()
    override fun presetConflictId(name: String) = presetConflictCommands()[name]?.first?.payload
    override fun renamePresetConflict(name: String, newName: String, seen: String, done: (Boolean) -> Unit) {
        val (entry, preset) = presetConflictCommands()[name] ?: return done(false)
        if (entry.payload != seen || preset.value == null || !validPresetName(newName) ||
            newName in visiblePresets()) return done(false)
        submit(ConfigAction(listOf(preset.copy(name = newName)), PRESET_SCOPE), resolving = seen, done = done)
    }

    override fun discardPresetConflict(name: String, seen: String, done: (Boolean) -> Unit) {
        if (presetConflictId(name) != seen) return done(false)
        configuration.discard(seen)
        done(true)
    }

    private fun presetConflictCommands() = configuration.conflicts().mapNotNull { entry ->
        val preset = conflictAction(entry)?.changes?.singleOrNull() as? ConfigChange.Preset ?: return@mapNotNull null
        preset.name to (entry to preset)
    }.toMap()

    override fun deletePreset(name: String, seen: String, done: (Boolean) -> Unit) {
        if (presetVersion(name) != seen) { done(false); return }
        submit(ConfigAction(listOf(ConfigChange.Preset(name, null)), PRESET_SCOPE), done = done)
    }

    override fun load(name: String): Boolean {
        if (!canEdit()) return false
        val record = visiblePresets()[name] ?: return false
        endEdit()
        replace(record.values.toFloatArray(), record.mask)
        return true
    }

    override fun unresolvedConfigurations(): List<String> = configuration.conflicts().map { it.payload }
    override fun recoveryLabel(payload: String): String {
        val action = configuration.conflicts().firstOrNull { it.payload == payload }?.let(::conflictAction)
        return when (val change = action?.changes?.singleOrNull()) {
            is ConfigChange.Profile -> "${CAR_NAMES[carOf(change.mode)]} · ${VIEW_NAMES[viewOf(change.mode)]}"
            is ConfigChange.Preset -> "预设 ${change.name}"
            is ConfigChange.Enabled -> "启用相机设置"
            null -> if (action?.historyTarget != null) "撤销或重做" else "导入备份"
        }
    }

    override fun recoveryDetail(payload: String): String {
        val entry = configuration.conflicts().firstOrNull { it.payload == payload } ?: return ""
        val command = decode<ConfigCommand>(entry.payload) ?: return ""
        val step = entry.dependency?.let { command.dependencies?.getOrNull(it) }
        val reason = when (step) {
            is ConfigDependency.Branch -> "首次定制所见的继承基准已变化。"
            is ConfigDependency.StoredSlot -> "操作覆盖或清除的整套机位已变化。"
            is ConfigDependency.Fields -> "操作读取的字段或配置来源已变化。"
            is ConfigDependency.Name -> "同名预设已变化。"
            is ConfigDependency.History -> "当前历史可还原的效果已变化，请从当前历史重新选择。"
            is ConfigDependency.Enabled -> "模块启用状态已变化。"
            null -> when (entry.code) {
                ConfigResult.UPGRADE_UNKNOWN -> "旧版本操作的提交结果无法确认。"
                ConfigResult.ORIGIN_CHANGED -> "授权安装身份已变化，原操作已保留。"
                else -> "请核对当前模块配置后选择是否提交。"
            }
        }
        val change = command.action.changes.getOrNull(entry.dependency ?: 0)
        val candidate = when (change) {
            is ConfigChange.Profile -> when (change.mask) {
                INHERIT_PROFILE -> "原操作为恢复继承"
                ALL_FIELDS -> "原操作为应用整套机位"
                else -> CameraField.entries.filter { change.mask and (1 shl it.ordinal) != 0 }
                    .joinToString("、") { field -> "${field.label} ${change.values[field.ordinal]}${field.unit}" }
            }
            is ConfigChange.Preset -> if (change.value == null) "移除 ${change.name}" else "保存 ${change.name}"
            is ConfigChange.Enabled -> if (change.value) "启用相机设置" else "停用相机设置"
            null -> ""
        }
        return listOf(reason, candidate).filter(String::isNotBlank).joinToString("\n")
    }

    override fun prepareConfigurationRetry(payload: String): (() -> Unit)? {
        val entry = configuration.conflicts().firstOrNull { it.payload == payload } ?: return null
        val action = conflictAction(entry) ?: return null
        val seen = observed ?: return null
        if (!canSaveConfiguration() || action.historyTarget != null) return null
        return {
            if (observed != seen) message("配置已刷新，请重新打开冲突详情。")
            else submit(action, base = seen, resolving = payload)
        }
    }

    override fun discardConfiguration(payload: String) = configuration.discard(payload)

    override fun hasLegacyRecovery() = canSaveConfiguration() &&
        configuration.legacy()?.slots?.get(activeMode)?.let { it.values != null || it.inherited } == true

    override fun recoverLegacyProfile() {
        val mode = activeMode
        val profile = configuration.legacy()?.slots?.get(mode) ?: return
        val change = if (profile.values != null) ConfigChange.Profile(mode, ALL_FIELDS, profile.values)
        else ConfigChange.Profile(mode, INHERIT_PROFILE)
        finishProfile(change, observed)
    }

    override fun legacyPresetNames() = if (canSaveConfiguration()) configuration.legacy()?.presets?.keys.orEmpty().sorted()
        else emptyList()

    override fun recoverLegacyPreset(name: String) {
        val value = configuration.legacy()?.presets?.get(name) ?: return
        submit(ConfigAction(listOf(ConfigChange.Preset(name, value)), PRESET_SCOPE))
    }

    private fun conflictAction(entry: ConfigConflict) = decode<ConfigCommand>(entry.payload)?.action

    private fun replace(next: FloatArray, mask: Int) {
        val mode = activeMode
        val aspect = if (dragBefore != null) dragAspect else viewportAspect
        val change = ConfigChange.Profile(mode, mask, next.toList(), aspect)
        val current = values[mode]
        val nextPreview = checkNotNull(CameraProfileEdit(mask, next, aspect).apply(mode, current, null))
        if (dragBefore != null) {
            dragChange = change
            updateProfile(mode, true, nextPreview)
        } else {
            if (mask != ALL_FIELDS && current.contentEquals(nextPreview)) return
            finishProfile(change, observed)
        }
    }

    private fun finishProfile(change: ConfigChange.Profile, base: ConfigSnapshot?) {
        if (canSaveConfiguration() && base != null) {
            submit(ConfigAction(listOf(change), profileScope(change.mode)), base = base)
        } else if (inGame && !denied) {
            val mode = change.mode
            val next = if (change.mask == INHERIT_PROFILE) null else CameraProfileEdit(
                change.mask, change.values.toFloatArray(), change.aspect,
            ).apply(mode, values[mode], null)
            previewOnly[mode] = ConfigSlot(next?.toList(), next == null)
            displayConfiguration()
        }
    }

    private fun submit(
        action: ConfigAction,
        base: ConfigSnapshot? = observed,
        resolving: String? = null,
        done: (Boolean) -> Unit = {},
    ) {
        if (base == null || !canSaveConfiguration() || !configuration.stage(base, action, resolving, done)) {
            message("当前无法提交配置，请处理同步队列或检查连接。")
            displayConfiguration()
            done(false)
        }
    }

    private fun updateProfile(mode: Int, custom: Boolean, next: FloatArray): Boolean {
        if (hasProfile[mode] == custom && values[mode].contentEquals(next)) return false
        hasProfile[mode] = custom
        values[mode] = next
        if (inGame) apply(mode)
        return true
    }

    private fun apply(mode: Int) {
        val pose = values[mode]
        fun get(field: CameraField) = fieldValue(pose, field)
        NativeBridge.setRaceCameraProfile(
            mode, get(CameraField.FOV), get(CameraField.X), get(CameraField.Y), get(CameraField.Z),
            get(CameraField.PITCH), get(CameraField.YAW), get(CameraField.ROLL),
            if (get(CameraField.ENABLED) != 0f) get(CameraField.STRENGTH) / 100f else 0f,
            get(CameraField.SPEED_FOV), get(CameraField.HORIZON) / 100f, get(CameraField.LOOK_AHEAD) / 100f,
            get(CameraField.INERTIA) / 100f, get(CameraField.ROAD_MOTION) / 100f, get(CameraField.NEAR),
            get(CameraField.BRAKE) / 100f, get(CameraField.THROTTLE) / 100f,
            get(CameraField.RETURN) / 1000f, get(CameraField.FOV_START), get(CameraField.FOV_END),
            get(CameraField.LOOK_LIMIT), get(CameraField.LOOK_RESPONSE) / 1000f,
            get(CameraField.VIBRATION) / 100f, get(CameraField.LANDING) / 100f)
    }

    private fun registerObserver() {
        if (observing) return
        observing = runCatching { app.contentResolver.registerContentObserver(SETTINGS_URI, false, observer) }.isSuccess
    }

    private fun retryConnection() {
        lastConnectionRetry = SystemClock.elapsedRealtime()
        registerObserver()
        fetch()
    }

    fun fetch() {
        if (!watching || closed) return

        val origin = configuration.origin()
        if (inGame && origin == null) { waitingForOrigin = true; return }
        if (fetchQueued) { fetchAgain = true; return }
        fetchQueued = true
        if (!inGame) configuration.refreshAuthority()
        val session = lifecycle
        binder.offer("${local.key}:read:${System.identityHashCode(this)}") {
            val answer = call(app, "read", origin?.takeIf { inGame }?.let {
                Bundle().apply {
                    putInt("configVersion", CONFIG_PROTOCOL_VERSION)
                    putString("origin", it)
                }
            })
            val snapshot = if (inGame && answer?.getInt("configVersion") == CONFIG_PROTOCOL_VERSION) {
                decode<ConfigSnapshot>(answer.getString("configuration"))
            } else null
            val legacy = if (inGame && snapshot == null && answer != null && !answer.getBoolean("denied")) {
                legacyView(answer)
            } else null
            main.post {
                if (session != lifecycle || !watching || closed) return@post
                fetchQueued = false
                val retry = fetchAgain
                fetchAgain = false
                if (inGame) {
                    offline = answer == null
                    denied = answer?.getBoolean("denied") == true
                    val refreshingPreview = snapshot != null && (!availableProtocol || awaitingCompatibleView ||
                        snapshot.state.epoch != observed?.state?.epoch || previewOnly.any { it != null })
                    if (!offline) availableProtocol = snapshot != null
                    awaitingCompatibleView = refreshingPreview
                    connectedLegacy = legacy
                    if (refreshingPreview) {
                        previewOnly.fill(null)
                        // A gesture started in compatibility preview has no v5 observation.
                        dragBefore = null
                        dragMode = -1
                        dragChange = null
                        dragObserved = null
                        dragAspect = null
                    }
                    configuration.compatible(snapshot != null, snapshot) {
                        if (session == lifecycle && refreshingPreview) {
                            awaitingCompatibleView = false
                            displayConfiguration()
                        }
                    }
                    val selected = !denied && (answer?.getBoolean("enabled")
                        ?: (observed?.state ?: configuration.legacy())?.viewEnabled() ?: false)
                    if (enabledInGame != selected) {
                        enabledInGame = selected
                        NativeBridge.setCustomViewEnabled(selected)
                    }
                    displayConfiguration()
                } else {
                    val next = answer?.getInt("mode", -1) ?: -1
                    val nextCapabilities = if (next >= 0) answer?.getInt("capabilities") ?: 0 else 0
                    main.removeCallbacks(recheckLive)
                    if (next >= 0) {
                        val remaining = answer?.getLong("liveRemainingMs", LIVE_CAMERA_TTL_MS) ?: LIVE_CAMERA_TTL_MS
                        main.postDelayed(recheckLive, remaining.coerceIn(250L, LIVE_CAMERA_TTL_MS))
                    }
                    if (next != liveMode || nextCapabilities != capabilities) {
                        liveMode = next
                        capabilities = nextCapabilities
                        onChanged?.invoke()
                    }
                }
                if (retry) fetch()
            }
        }
    }

    private fun legacyView(answer: Bundle): CameraConfiguration {
        val records = answer.getBundle("saved")
        val presets = if (records == null || records.keySet().size > MAX_PRESETS) emptyMap() else {
            records.keySet().mapNotNull { name ->
                val item = records.getBundle(name) ?: return@mapNotNull null
                val values = item.getFloatArray("values") ?: return@mapNotNull null
                val mask = item.getInt("mask")
                if (!validPresetName(name) || !validValues(values) || !validMask(mask)) null
                else name to ConfigPreset(mask, values.toList())
            }.toMap()
        }
        return CameraConfiguration("", slots = List(PROFILE_COUNT) { mode ->
            ConfigSlot(answer.getFloatArray("view.$mode")?.takeIf(::validValues)?.toList(),
                answer.getBoolean("inherit.$mode"))
        }, presets = presets, enabled = answer.getBoolean("enabled"))
    }

    private fun displayConfiguration() {
        observed = configuration.snapshot()
        val state = if (inGame && !availableProtocol && connectedLegacy != null) connectedLegacy
        else observed?.state ?: configuration.legacy()
        val initial = !initialized
        initialized = state != null
        localEnabled = if (state === connectedLegacy) state?.enabled == true else state?.viewEnabled() == true
        for (mode in values.indices) {
            if (dragMode == mode) continue
            val slot = previewOnly[mode] ?: state?.slots?.get(mode)
            val exact = slot?.values
            val updated = updateProfile(mode, exact != null, exact?.toFloatArray() ?: fallback(mode))
            if (initial && initialized && inGame && !updated) apply(mode)
        }
        onChanged?.invoke()
    }

    private fun sendLive(mode: Int) {
        val flags = capabilities
        val pit = inPit
        binder.offer("${local.key}:live") {
            call(app, "live", Bundle().apply { putInt("mode", mode); putInt("capabilities", flags); putBoolean("pit", pit) })
        }
    }
    private fun message(text: String) {
        if (!closed) Toast.makeText(app, text, Toast.LENGTH_LONG).show()
    }
}
