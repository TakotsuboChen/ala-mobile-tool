// SPDX-License-Identifier: Apache-2.0
package tools.alamobile.mod.camera

import kotlinx.serialization.encodeToString

import tools.alamobile.mod.config.ConfigProvider
import tools.alamobile.mod.util.COEXISTENCE_PKG
import android.content.Context
import android.os.Binder
import android.os.Bundle
import android.os.Process
import android.os.SystemClock
import org.json.JSONArray
import java.util.UUID
import kotlin.math.atan
import kotlin.math.roundToInt
import kotlin.math.tan

internal val SETTINGS_URI get() = ConfigProvider.cameraUri()

internal enum class CameraField(val label: String, val min: Float, val max: Float, val step: Float, val unit: String) {
    FOV("垂直 FOV", 10f, 150f, .1f, "°"),
    X("左右 X", -5f, 5f, .001f, "m"),
    Y("上下 Y", -5f, 5f, .001f, "m"),
    Z("前后 Z", -5f, 5f, .001f, "m"),
    PITCH("俯仰", -45f, 45f, .1f, "°"),
    YAW("偏航", -90f, 90f, .1f, "°"),
    ROLL("横滚", -30f, 30f, .1f, "°"),
    NEAR("近裁剪", .02f, 1f, .01f, "m"),
    ENABLED("动态视角", 0f, 1f, 1f, ""),
    STRENGTH("动态强度", 0f, 200f, 1f, "%"),
    SPEED_FOV("高速扩角", 0f, 30f, .5f, "°"),
    HORIZON("地平线锁定", 0f, 100f, 1f, "%"),
    LOOK_AHEAD("预瞄灵敏", 0f, 100f, 1f, "%"),
    INERTIA("过弯侧摆", 0f, 100f, 1f, "%"),
    ROAD_MOTION("路肩与颠簸", 0f, 100f, 1f, "%"),
    BRAKE("刹车前探", 0f, 100f, 1f, "%"),
    THROTTLE("加速后移", 0f, 100f, 1f, "%"),
    RETURN("回正时间", 100f, 900f, 10f, "ms"),
    FOV_START("变焦起点", 30f, 280f, 5f, "km/h"),
    FOV_END("变焦终点", 60f, 380f, 5f, "km/h"),
    LOOK_LIMIT("预瞄幅度", 0f, 20f, .1f, "°"),
    LOOK_RESPONSE("预瞄响应", 60f, 500f, 10f, "ms"),
    VIBRATION("滚动微振", 0f, 100f, 1f, "%"),
    LANDING("落地反馈", 0f, 100f, 1f, "%");

    fun normalize(value: Float): Float {
        if (!value.isFinite()) return 0f
        if ((this == FOV || this == NEAR) && value == 0f) return 0f
        val bounded = value.coerceIn(min, max)
        return ((bounded / step).roundToInt() * step).coerceIn(min, max)
    }
}

internal enum class CameraPart { POSITION, ORIENTATION, ALL, DYNAMICS }

internal enum class CameraPreset(val label: String) {
    STOCK("原厂 · 关闭所有调校"),
    STABLE("稳画 · 低幅度，优先稳定"),
    BALANCED("均衡 · 保留路感和视线反馈"),
    IMMERSIVE("沉浸 · 更明显的惯性和路感"),
    REAL_COCKPIT("真实座舱 · 横向路感与高速扩角"),
    COMPETITION("T-Cam 竞技 · 清晰视野，稳定回正"),
}

internal interface CameraEditorHost {
    fun mode(): Int
    fun profileKey(): Int = mode()
    fun session(): Int
    fun value(field: CameraField): Float
    fun set(field: CameraField, value: Float)
    fun observeEdit(): CameraObservedEdit? = null
    fun namedPresetEdit(name: String): SavedCamera? = null
    fun confirmEdit(observation: CameraObservedEdit, change: ConfigChange.Profile) = Unit
    fun confirmPresetEdit(observation: CameraObservedEdit, change: ConfigChange.Preset, done: (Boolean) -> Unit) = done(false)
    fun beginEdit()
    fun endEdit()
    fun canEdit(): Boolean
    fun canUndo(): Boolean
    fun undo()
    fun canUndoPreset(): Boolean = false
    fun canRedoPreset(): Boolean = false
    fun undoPreset() = Unit
    fun redoPreset() = Unit
    fun followsDefaults(): Boolean = false
    fun restoreInheritance() = Unit
    fun canSaveConfiguration(): Boolean = true
    fun configurationStatus(): String? = null
    fun configurationStatuses(): List<String> = listOfNotNull(configurationStatus())
    fun unresolvedConfigurations(): List<String> = emptyList()
    fun recoveryLabel(payload: String): String = payload
    fun recoveryDetail(payload: String): String = ""
    fun prepareConfigurationRetry(payload: String): (() -> Unit)? = null
    fun discardConfiguration(payload: String) = Unit
    fun hasLegacyRecovery(): Boolean = false
    fun recoverLegacyProfile() = Unit
    fun legacyPresetNames(): List<String> = emptyList()
    fun recoverLegacyPreset(name: String) = Unit
    fun canRedo(): Boolean = false
    fun redo() = Unit
    fun hasQuickSave(): Boolean = false
    fun quickSave() = Unit
    fun quickLoad() = Unit
    fun profileLabel(): String? = null
    fun reset()
    fun reset(viewportAspect: Double?) = reset()
    fun preview(active: Boolean)
    fun canPreview(): Boolean = false
    fun effectiveFov(): Float? = null
    fun gameFov(): Float? = null
    fun gameNear(): Float? = null
    fun vehicleTelemetry(): Boolean? = null
    fun supports(field: CameraField): Boolean
    fun template()
    fun templateName(): String? = VIEW_NAMES.getOrNull(mode())?.takeIf { mode() != OTHER }
    fun presets(): List<CameraPreset> =
        if (templateName() == null) emptyList() else listOf(CameraPreset.BALANCED)
    fun recommendedPreset(): CameraPreset? = null
    fun applyPreset(preset: CameraPreset) { if (preset == CameraPreset.BALANCED) template() }
    fun applyPreset(preset: CameraPreset, viewportAspect: Double?) = applyPreset(preset)
    fun save(name: String, part: CameraPart, seen: String? = null, done: (Boolean) -> Unit)
    fun presetVersion(name: String): String?
    fun presetConflicts(): List<String> = emptyList()
    fun presetConflictId(name: String): String? = null
    fun discardPresetConflict(name: String, seen: String, done: (Boolean) -> Unit) = done(false)
    fun renamePresetConflict(name: String, newName: String, seen: String, done: (Boolean) -> Unit) = done(false)
    fun savedNames(): List<String>
    fun load(name: String): Boolean
    fun canDeletePresets(): Boolean = false
    fun deletePreset(name: String, seen: String, done: (Boolean) -> Unit) = done(false)
}

internal const val COCKPIT = 0
internal const val T_CAM = 1
internal const val CHASE = 2
internal const val OTHER = 3
internal const val T_CAM_ALT = 4
internal const val VIEW_COUNT = 5
internal val VIEW_NAMES = listOf("驾驶舱", "T-Cam 1", "追尾", "其他视角", "T-Cam 2")
internal val CAR_NAMES = listOf("通用", "2022", "2026")
internal val PROFILE_COUNT = VIEW_COUNT * CAR_NAMES.size
internal fun viewOf(profile: Int) = profile % VIEW_COUNT
internal fun carOf(profile: Int) = profile / VIEW_COUNT
internal fun profileOf(car: Int, view: Int) = car * VIEW_COUNT + view
internal val ALL_FIELDS = CameraField.entries.fold(0) { bits, field -> bits or (1 shl field.ordinal) }
internal const val LEGACY_FIELD_COUNT = 20
internal const val FOV_RANGE_MIN_GAP = 20f
private const val PROFILE_KEY = "tuning-v2.view."
private const val PENDING_KEY = "tuning-v2.pending."
private const val PENDING_ID_KEY = "tuning-v3.pending-id."
private const val INHERIT_KEY = "tuning-v2.inherited."
internal const val INHERIT_PROFILE = -1
internal const val MAX_PRESETS = 32
internal const val SETTINGS_PROTOCOL = "tuning-v3/"
internal fun maskFor(part: CameraPart): Int = when (part) {
    CameraPart.POSITION -> arrayOf(CameraField.FOV, CameraField.X, CameraField.Y, CameraField.Z, CameraField.NEAR)
        .fold(0) { mask, field -> mask or (1 shl field.ordinal) }
    CameraPart.ORIENTATION -> arrayOf(CameraField.PITCH, CameraField.YAW, CameraField.ROLL)
        .fold(0) { mask, field -> mask or (1 shl field.ordinal) }
    CameraPart.ALL -> ALL_FIELDS
    CameraPart.DYNAMICS -> ALL_FIELDS and ((1 shl CameraField.ENABLED.ordinal) - 1).inv()
}

internal fun defaults(profile: Int, viewportAspect: Double? = null): FloatArray =
    cameraPreset(profile, focusPreset(viewOf(profile)) ?: CameraPreset.BALANCED, viewportAspect)
        .also { it[CameraField.ENABLED.ordinal] = 0f }

internal fun fieldValue(values: FloatArray, field: CameraField) = values[field.ordinal]

internal fun convertFov(degrees: Float, axisRatio: Double): Float =
    Math.toDegrees(2.0 * atan(tan(Math.toRadians(degrees.toDouble()) / 2.0) * axisRatio)).toFloat()

internal fun constrainSpeedRange(values: FloatArray, mask: Int = ALL_FIELDS) {
    val start = CameraField.FOV_START.ordinal
    val end = CameraField.FOV_END.ordinal
    if (values[end] - values[start] >= FOV_RANGE_MIN_GAP) return
    if ((mask and (1 shl end)) == 0) values[start] = values[end] - FOV_RANGE_MIN_GAP
    else values[end] = values[start] + FOV_RANGE_MIN_GAP
}

internal data class SavedCamera(val mask: Int, val values: FloatArray)
internal data class CameraProfile(val custom: Boolean, val values: FloatArray)
internal data class CameraBackup(
    val profiles: Map<Int, CameraProfile>,
    val presets: Map<String, SavedCamera>? = null,
    val profilePatches: Map<Int, SavedCamera> = emptyMap(),
    val removedPresets: Set<String> = emptySet(),
)

internal data class PendingCameraProfile(val id: String, val mask: Int, val values: FloatArray?)

internal fun cameraEnabledByDefault(state: Map<String, Any>): Boolean = state["enabled"] as? Boolean ?: true

// An unset policy value is resolved on read. The v5 history and revision remain authoritative.
internal fun CameraConfiguration.viewEnabled(): Boolean = enabled || ENABLED_SCOPE !in stamps

internal fun legacyViewEnabledStamp(epoch: String): ConfigStamp {
    val id = UUID.nameUUIDFromBytes("$epoch/view-enabled".toByteArray(Charsets.UTF_8)).toString()
    return ConfigStamp(id, id)
}

internal data class CameraLocalView(
    val enabled: Boolean,
    val profiles: List<FloatArray?>,
    val presets: CameraPresetView,
)

internal data class CameraProfilePull(
    val profiles: List<FloatArray?>,
    val recover: Map<Int, FloatArray>,
)

internal class CameraStore(private val data: CameraData) {
    val named = CameraPresetSync(data)
    constructor(context: Context) : this(CameraDatabase.forContext(context))

    fun enabled(): Boolean = data.read { cameraEnabledByDefault(it) }
    fun setEnabled(selected: Boolean) = data.write { it["enabled"] = selected }

    private fun read(state: Map<String, Any>, mode: Int): FloatArray? = runCatching {
        val raw = state["$PROFILE_KEY$mode"] as? String ?: return null
        decode(JSONArray(raw))
    }.getOrNull()

    fun read(mode: Int): FloatArray? = data.read { read(it, mode) }
    fun editorView(game: Boolean): CameraLocalView = data.write { state ->
        CameraLocalView(cameraEnabledByDefault(state), List(PROFILE_COUNT) { read(state, it) }, named.editorView(state, game))
    }
    private fun inherited(state: Map<String, Any>, mode: Int) = state["$INHERIT_KEY$mode"] == true
    fun inherited(mode: Int) = data.read { inherited(it, mode) }

    fun write(mode: Int, mask: Int, incoming: FloatArray, queued: Boolean = false): FloatArray =
        data.write { state -> write(state, mode, mask, incoming, queued) }

    private fun write(state: MutableMap<String, Any>, mode: Int, mask: Int, incoming: FloatArray, queued: Boolean): FloatArray {
        val existing = read(state, mode)
        val parent = if (mode == viewOf(mode)) null else read(state, viewOf(mode))
        val result = checkNotNull(CameraProfileEdit(mask, incoming).apply(mode, existing, parent))
        setEditedProfile(state, mode, mask, result, queued)
        return result
    }

    private fun setEditedProfile(
        state: MutableMap<String, Any>, mode: Int, mask: Int, result: FloatArray, queued: Boolean,
    ) {
        state.putProfile(mode, CameraProfile(true, result))
        if (queued) {
            val previous = pending(state, mode)
            state.queue(mode, if (previous == INHERIT_PROFILE) ALL_FIELDS else previous or mask)
        }
    }

    fun inherit(mode: Int, queued: Boolean = false) = data.write { state -> inherit(state, mode, queued) }

    private fun inherit(state: MutableMap<String, Any>, mode: Int, queued: Boolean) {
        state.putProfile(mode, CameraProfile(false, defaults(mode)))
        if (queued) state.queue(mode, INHERIT_PROFILE)
    }

    fun saveEdits(edits: Map<Int, CameraProfileEdit>, game: Boolean) = data.write { state ->
        val initial = List(PROFILE_COUNT) { read(state, it) }
        val updated = applyCameraEdits(initial, edits)
        for ((mode, edit) in edits) {
            val result = updated[mode]
            if (result == null) inherit(state, mode, game)
            else setEditedProfile(state, mode, edit.mask, result, game)
        }
    }

    fun mergeProfiles(snapshot: Bundle): CameraProfilePull = data.write { state ->
        val recover = linkedMapOf<Int, FloatArray>()
        val profiles = List(PROFILE_COUNT) { mode ->
            val local = read(state, mode)
            val queued = pending(state, mode)
            val remote = snapshot.getFloatArray("view.$mode")?.takeIf(::validValues)?.copyOf()
            when {
                queued == INHERIT_PROFILE -> null
                remote != null -> {
                    if (queued != 0 && local != null) {
                        for (index in remote.indices) if ((queued and (1 shl index)) != 0) remote[index] = local[index]
                        constrainSpeedRange(remote, queued)
                    }
                    if (local?.contentEquals(remote) != true) write(state, mode, ALL_FIELDS, remote, false)
                    else local
                }
                queued != 0 -> local
                snapshot.getBoolean("inherit.$mode") -> {
                    if (local != null || !inherited(state, mode)) inherit(state, mode, false)
                    null
                }
                else -> local?.also { recover[mode] = it }
            }
        }
        CameraProfilePull(profiles, recover)
    }
    fun recover(mode: Int, values: FloatArray): Boolean = data.write { state ->
        if (read(state, mode) != null || inherited(state, mode)) return@write false
        val result = FloatArray(values.size) { CameraField.entries[it].normalize(values[it]) }
        constrainSpeedRange(result)
        state.putProfile(mode, CameraProfile(true, result))
        true
    }

    private fun pending(state: Map<String, Any>, mode: Int): Int {
        val pending = state["$PENDING_KEY$mode"] as? Int ?: 0
        return if (pending == INHERIT_PROFILE) pending else pending and ALL_FIELDS
    }

    fun pending(mode: Int): Int = data.read { pending(it, mode) }

    private fun MutableMap<String, Any>.queue(mode: Int, mask: Int) {
        this["$PENDING_KEY$mode"] = mask
        this["$PENDING_ID_KEY$mode"] = UUID.randomUUID().toString()
    }

    fun pendingProfile(mode: Int): PendingCameraProfile? = data.write { state -> pendingProfile(state, mode) }

    fun pendingProfiles(): Map<Int, PendingCameraProfile> = data.write { state ->
        (0 until PROFILE_COUNT).mapNotNull { mode -> pendingProfile(state, mode)?.let { mode to it } }.toMap()
    }

    private fun pendingProfile(state: MutableMap<String, Any>, mode: Int): PendingCameraProfile? {
        val mask = pending(state, mode)
        if (mask == 0) return null
        val values = if (mask == INHERIT_PROFILE) null else read(state, mode) ?: return null
        // Old pending masks may lack a request ID.
        val id = state["$PENDING_ID_KEY$mode"] as? String ?: UUID.randomUUID().toString().also {
            state["$PENDING_ID_KEY$mode"] = it
        }
        return PendingCameraProfile(id, mask, values)
    }

    fun acknowledgeProfile(mode: Int, id: String): Boolean = data.write { state -> acknowledgeProfile(state, mode, id) }

    fun acknowledgeProfiles(accepted: Map<Int, PendingCameraProfile>) = data.write { state ->
        for ((mode, edit) in accepted) acknowledgeProfile(state, mode, edit.id)
    }

    private fun acknowledgeProfile(state: MutableMap<String, Any>, mode: Int, id: String): Boolean {
        if (state["$PENDING_ID_KEY$mode"] != id || pending(state, mode) == 0) return false
        state.remove("$PENDING_KEY$mode")
        state.remove("$PENDING_ID_KEY$mode")
        return true
    }
    fun names() = named.names()
    fun presets() = named.presets()
    fun load(name: String) = named.load(name)

    fun backup(): CameraBackup = data.read { state ->
        val profiles = linkedMapOf<Int, CameraProfile>()
        for (mode in 0 until PROFILE_COUNT) {
            val exact = read(state, mode)
            val fallback = profiles[viewOf(mode)]?.takeIf { it.custom }?.values ?: defaults(mode)
            profiles[mode] = CameraProfile(exact != null, exact ?: fallback.copyOf())
        }
        CameraBackup(profiles, named.presets(state))
    }

    fun legacyConfiguration(state: Map<String, Any>, epoch: String) = CameraConfiguration(
        epoch = epoch,
        slots = List(PROFILE_COUNT) { mode ->
            ConfigSlot(readLegacyValues(state, mode), inherited(state, mode))
        },
        presets = named.presets(state).mapValues { (_, value) -> ConfigPreset(value.mask, value.values.toList()) },
        enabled = cameraEnabledByDefault(state),
        stamps = named.presets(state).keys.mapNotNull { name ->
            ((state["tuning-v3.saved-version." + name] as? String)?.takeIf(::validVersion)
                ?: UUID.nameUUIDFromBytes("$epoch/$name".toByteArray(Charsets.UTF_8)).toString()).let {
                CameraConfigurationReducer.presetKey(name) to ConfigStamp(it, it)
            }
        }.toMap() + if (state["enabled"] is Boolean) mapOf(ENABLED_SCOPE to legacyViewEnabledStamp(epoch)) else emptyMap(),
    )

    private fun readLegacyValues(state: Map<String, Any>, mode: Int): List<Float>? {
        val raw = state["$PROFILE_KEY$mode"] ?: return null
        if (raw !is String) throw CameraStorageException("Invalid legacy camera profile $mode")
        val saved = JSONArray(raw)
        val count = saved.length()
        if (count !in listOf(15, LEGACY_FIELD_COUNT, CameraField.entries.size)) {
            throw CameraStorageException("Invalid legacy camera profile size for $mode")
        }
        val values = defaults(mode)
        for (field in CameraField.entries.take(count)) {
            val candidate = saved.getDouble(field.ordinal).toFloat()
            if (!candidate.isFinite()) throw CameraStorageException("Invalid legacy camera field for $mode")
            values[field.ordinal] = field.normalize(candidate)
        }
        if (count == LEGACY_FIELD_COUNT) values[CameraField.FOV_END.ordinal] = 315f
        constrainSpeedRange(values)
        return values.toList()
    }

    fun writeSyncSnapshot(output: Bundle) = data.write { state ->
        for (mode in 0 until PROFILE_COUNT) {
            val values = read(state, mode)
            if (values != null) output.putFloatArray("view.$mode", values)
            else if (inherited(state, mode)) output.putBoolean("inherit.$mode", true)
        }
        val records = Bundle()
        for ((name, preset) in named.serverSnapshot(state)) {
            records.putBundle(name, Bundle().apply {
                putString("version", preset.version)
                putInt("mask", preset.value.mask)
                putFloatArray("values", preset.value.values)
            })
        }
        output.putBoolean("enabled", cameraEnabledByDefault(state))
        output.putBundle("saved", records)
        output.putBoolean("presetDurable", true)
        output.putBoolean("presetsAuthoritative", named.authoritative(state))
    }

    fun restore(backup: CameraBackup): Boolean = try {
        data.write { state ->
            for ((mode, profile) in backup.profiles) state.putProfile(mode, profile)
            backup.presets?.let { named.replaceServerPresets(state, it) }
        }
        true
    } catch (_: CameraStorageException) {
        false
    }

    private fun MutableMap<String, Any>.putProfile(mode: Int, profile: CameraProfile) {
        if (profile.custom) {
            this["$PROFILE_KEY$mode"] = JSONArray().also { j -> profile.values.forEach { j.put(it.toDouble()) } }.toString()
            remove("$INHERIT_KEY$mode")
        } else {
            remove("$PROFILE_KEY$mode")
            this["$INHERIT_KEY$mode"] = true
        }
    }

    private fun decode(json: JSONArray): FloatArray? {
        if (json.length() != CameraField.entries.size) return null
        val values = defaults(COCKPIT)
        for (i in values.indices) {
            val raw = json.getDouble(i).toFloat()
            if (!raw.isFinite()) return null
            values[i] = CameraField.entries[i].normalize(raw)
        }
        return values
    }
}


internal fun validMask(mask: Int) = mask != 0 && (mask and ALL_FIELDS) == mask

internal fun validValues(values: FloatArray) =
    values.size == CameraField.entries.size && values.all(Float::isFinite)

internal fun validPresetName(name: String) =
    name == name.trim() && name.length in 1..40 && name.none { it.isISOControl() }


internal const val LIVE_CAMERA_TTL_MS = 5_000L

internal class CameraSettingsEndpoint(private val context: Context) {
    private val authority = CameraAuthority(CameraDatabase.forContext(context))
    private val trust = GameTrust(context)
    private var liveMode = -1
    private var livePit = false
    private var liveAt = 0L
    private var capabilities = 0
    private var liveInstallation: GameInstallation? = null

    @Synchronized
    fun call(method: String, extras: Bundle?, caller: String?): Bundle? {
        val uid = Binder.getCallingUid()
        val own = uid == Process.myUid()
        val game = if (!own && caller == COEXISTENCE_PKG) trust.trustedCaller(uid) else null
        if (!own && game == null) throw SecurityException("Camera settings require an approved game installation")
        if (!method.startsWith(SETTINGS_PROTOCOL)) return null
        val input = extras ?: Bundle.EMPTY
        val output = Bundle()
        var changed = false
        try {
            when (method.removePrefix(SETTINGS_PROTOCOL)) {
                "read" -> {
                    val origin = input.getString("origin")?.takeIf(::validVersion)
                    val peer = game?.identity ?: "module"
                    val snapshot = authority.read(peer, origin ?: "")
                    val config = snapshot.state
                    output.putBoolean("enabled", config.viewEnabled())
                    for ((mode, profile) in config.slots.withIndex()) {
                        if (profile.values != null) output.putFloatArray("view.$mode", profile.values.toFloatArray())
                        else if (profile.inherited) output.putBoolean("inherit.$mode", true)
                    }
                    val presets = Bundle()
                    for ((name, item) in config.presets) presets.putBundle(name, Bundle().apply {
                        putInt("mask", item.mask)
                        putFloatArray("values", item.values.toFloatArray())
                        putString("version", config.version(CameraConfigurationReducer.presetKey(name)))
                    })
                    output.putBundle("saved", presets)
                    output.putBoolean("presetsAuthoritative", true)
                    if (origin != null && input.getInt("configVersion") == CONFIG_PROTOCOL_VERSION) {
                        output.putInt("configVersion", CONFIG_PROTOCOL_VERSION)
                        output.putString("configuration", configurationJson.encodeToString(snapshot))
                    }
                    val remaining = (LIVE_CAMERA_TTL_MS - (SystemClock.elapsedRealtime() - liveAt)).coerceIn(0, LIVE_CAMERA_TTL_MS)
                    val active = liveInstallation != null && remaining > 0 &&
                        liveInstallation == (game ?: trust.trusted())
                    output.putInt("mode", if (active) liveMode else -1)
                    output.putLong("liveRemainingMs", if (active && liveMode >= 0) remaining else 0L)
                    output.putBoolean("pit", active && livePit)
                    output.putInt("capabilities", if (active) capabilities else 0)
                }
                "submitConfiguration" -> {
                    if (input.getInt("configVersion") != CONFIG_PROTOCOL_VERSION) {
                        output.putBoolean("upgradeRequired", true)
                        return output
                    }
                    val payload = input.getString("command") ?: return null
                    val reply = authority.submit(game?.identity ?: "module", payload) ?: return null
                    changed = reply.committed
                    output.putString("receipt", configurationJson.encodeToString(reply))
                }
                "write", "recover", "inherit", "save", "deletePreset", "mutatePresetDurable" -> {
                    output.putBoolean("ok", false)
                    output.putBoolean("saved", false)
                    output.putBoolean("deleted", false)
                    output.putBoolean("upgradeRequired", true)
                }
                "live" -> {
                    if (game == null) return null
                    val next = input.getInt("mode", -1)
                    if (next !in -1 until PROFILE_COUNT) return null
                    val nextCapabilities = input.getInt("capabilities", 0) and 0xff
                    val pit = input.getBoolean("pit")
                    changed = game != liveInstallation || next != liveMode || pit != livePit || capabilities != nextCapabilities ||
                        SystemClock.elapsedRealtime() - liveAt >= LIVE_CAMERA_TTL_MS
                    liveMode = next
                    livePit = pit
                    capabilities = nextCapabilities
                    liveInstallation = game
                    liveAt = SystemClock.elapsedRealtime()
                }
                else -> return null
            }
        } catch (failure: CameraStorageException) {
            tools.alamobile.mod.util.Logger.w("AlaMobileTool", "Camera settings transaction unavailable", failure)
            return null
        }
        if (changed) runCatching { context.contentResolver.notifyChange(SETTINGS_URI, null) }
        return output
    }
}
