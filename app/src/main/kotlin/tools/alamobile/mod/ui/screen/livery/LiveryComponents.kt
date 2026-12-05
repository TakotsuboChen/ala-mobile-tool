package tools.alamobile.mod.ui.screen.livery

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContract
import androidx.core.graphics.createBitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Brush
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import tools.alamobile.mod.livery.LiveryClient
import tools.alamobile.mod.livery.LiveryConstants
import tools.alamobile.mod.livery.LiveryStockPreviews
import tools.alamobile.mod.livery.LiveryStore
import tools.alamobile.mod.livery.LiveryTeamMeta
import tools.alamobile.mod.ui.MarkdownText
import tools.alamobile.mod.util.Logger
import top.yukonga.miuix.kmp.basic.Badge
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.BasicComponentDefaults
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.DropdownArrowEndAction
import top.yukonga.miuix.kmp.basic.DropdownDefaults
import top.yukonga.miuix.kmp.basic.DropdownEntry
import top.yukonga.miuix.kmp.basic.DropdownItem
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.InfiniteProgressIndicator
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import top.yukonga.miuix.kmp.popup.OverlayDropdownPopup
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.MiuixTheme.colorScheme

@Composable
private fun LiveryBitmapTile(
    bitmap: Bitmap?,
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 10.dp,
    bottomCornerRadius: Dp = cornerRadius,
    contentDescription: String? = null,
) {
    val imageBitmap = remember(bitmap) { bitmap?.asImageBitmap() }
    Box(
        modifier = modifier
            .clip(
                RoundedCornerShape(
                    topStart = cornerRadius,
                    topEnd = cornerRadius,
                    bottomStart = bottomCornerRadius,
                    bottomEnd = bottomCornerRadius,
                )
            )
            .background(colorScheme.secondaryContainer),
        contentAlignment = Alignment.Center,
    ) {
        if (imageBitmap != null) {
            Image(
                bitmap = imageBitmap,
                contentDescription = contentDescription,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
            )
        } else {
            Icon(
                imageVector = Icons.Rounded.Brush,
                contentDescription = null,
                tint = colorScheme.onSurfaceVariantSummary.copy(alpha = 0.5f),
                modifier = Modifier.size(28.dp),
            )
        }
    }
}

/**
 * 256×256 预览图异步加载组件（复用 LiveryClient LRU + disk 缓存；待审/草稿传 requiresAuth=true）。
 */
@Composable
fun LiveryPreviewImage(
    url: String,
    modifier: Modifier = Modifier,
    requiresAuth: Boolean = false,
    cornerRadius: Dp = 10.dp,
    bottomCornerRadius: Dp = cornerRadius,
    contentDescription: String? = null,
) {
    val context = LocalContext.current
    var bitmap by remember(url) { mutableStateOf(LiveryClient.peekPreviewCache(url)) }

    LaunchedEffect(url, requiresAuth) {
        if (url.isBlank()) {
            bitmap = null
            return@LaunchedEffect
        }
        val cached = LiveryClient.peekPreviewCache(url)
        if (cached != null) {
            bitmap = cached
            return@LaunchedEffect
        }
        bitmap = withContext(Dispatchers.IO) {
            LiveryClient.fetchPreviewBitmap(context, url, requiresAuth = requiresAuth)
        }
    }

    LiveryBitmapTile(
        bitmap = bitmap,
        modifier = modifier,
        cornerRadius = cornerRadius,
        bottomCornerRadius = bottomCornerRadius,
        contentDescription = contentDescription,
    )
}

/**
 * 本地选择图片 256×256 预览图异步加载组件（复用 [LiveryStore] 本地预览缓存）。
 */
@Composable
fun LiveryLocalPreviewImage(
    filePath: String,
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 10.dp,
    bottomCornerRadius: Dp = cornerRadius,
    contentDescription: String? = null,
) {
    var bitmap by remember(filePath) { mutableStateOf(LiveryStore.peekLocalPreview(filePath)) }

    LaunchedEffect(filePath) {
        if (filePath.isBlank()) {
            bitmap = null
            return@LaunchedEffect
        }
        val cached = LiveryStore.peekLocalPreview(filePath)
        if (cached != null) {
            bitmap = cached
            return@LaunchedEffect
        }
        bitmap = withContext(Dispatchers.IO) {
            LiveryStore.loadLocalPreview(filePath)
        }
    }

    LiveryBitmapTile(
        bitmap = bitmap,
        modifier = modifier,
        cornerRadius = cornerRadius,
        bottomCornerRadius = bottomCornerRadius,
        contentDescription = contentDescription,
    )
}

/**
 * 游戏原厂默认涂装/赛车服/头盔预览图异步加载组件（复用 [LiveryStockPreviews] LRU 缓存）。
 */
@Composable
fun LiveryStockPreviewImage(
    teamId: Int,
    slotType: String,
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 10.dp,
    contentDescription: String? = null,
) {
    val context = LocalContext.current
    var bitmap by remember(teamId, slotType) {
        mutableStateOf(LiveryStockPreviews.peek(teamId, slotType))
    }

    LaunchedEffect(teamId, slotType) {
        if (bitmap != null) return@LaunchedEffect
        bitmap = withContext(Dispatchers.IO) {
            LiveryStockPreviews.load(context, teamId, slotType)
        }
    }

    LiveryBitmapTile(
        bitmap = bitmap,
        modifier = modifier,
        cornerRadius = cornerRadius,
        contentDescription = contentDescription,
    )
}

/**
 * 涂装空态 / 错误居中占位（对齐车手主页大奖赛 `GrandPrixPlaceholder` 规范：
 * 15sp、onBackground 0.5 alpha、水平与垂直双居中）。
 */
@Composable
fun LiveryEmptyState(
    message: String,
    modifier: Modifier = Modifier,
    color: Color = colorScheme.onBackground.copy(alpha = 0.5f),
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = message,
            fontSize = 15.sp,
            color = color,
            textAlign = TextAlign.Center,
        )
    }
}

/**
 * 免责声明与创作规范（与 PaddockGuideDialog 同模式：滑到底才可确认，不可点外部跳过）。
 */
@Composable
fun LiveryGuideDialog(
    show: Boolean,
    onAccept: () -> Unit,
    onDismissFinished: () -> Unit,
) {
    val scrollState = rememberScrollState()
    val hasRead by remember(scrollState) {
        derivedStateOf {
            scrollState.maxValue == 0 || scrollState.value >= scrollState.maxValue
        }
    }
    OverlayDialog(
        show = show,
        onDismissRequest = { },
        onDismissFinished = onDismissFinished,
        content = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = "免责声明与创作规范",
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )
                MarkdownText(
                    markdown = LiveryConstants.LIVERY_GUIDE_MARKDOWN,
                    modifier = Modifier.weight(1f, fill = false),
                    maxHeightFraction = 0.55f,
                    textSizeSp = 14f,
                    scrollState = scrollState,
                )
                TextButton(
                    text = if (hasRead) "我已阅读并同意" else "请先滑动阅读完整规范",
                    onClick = onAccept,
                    enabled = hasRead,
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
    )
}

/**
 * 复用 AvatarScreen 的非 GMS 自绘 PNG 文件/图片选择器（GET_CONTENT + OPEN_DOCUMENT）。
 */
data class LiveryPickerApp(
    val label: String,
    val icon: Bitmap?,
    val component: ComponentName,
    val action: String,
)

private class DirectedPngPickerContract(
    private val target: () -> LiveryPickerApp?,
) : ActivityResultContract<String, Uri?>() {
    override fun createIntent(context: Context, input: String): Intent {
        val app = target() ?: error("未选择目标应用")
        return Intent(app.action)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType(input)
            .setComponent(app.component)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    override fun parseResult(resultCode: Int, intent: Intent?): Uri? {
        if (resultCode != Activity.RESULT_OK) return null
        return intent?.data
    }
}

private fun Drawable.toPickerBitmap(): Bitmap {
    val w = intrinsicWidth.takeIf { it > 0 } ?: 96
    val h = intrinsicHeight.takeIf { it > 0 } ?: 96
    val bmp = createBitmap(w, h)
    val canvas = Canvas(bmp)
    setBounds(0, 0, canvas.width, canvas.height)
    draw(canvas)
    return bmp
}

fun collectLiveryPngPickers(context: Context): List<LiveryPickerApp> {
    val pm = context.packageManager
    val byPackage = LinkedHashMap<String, LiveryPickerApp>()
    val actions = listOf(Intent.ACTION_OPEN_DOCUMENT, Intent.ACTION_GET_CONTENT)
    for (action in actions) {
        val intent = Intent(action)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType("image/*")
        val resolved = try {
            pm.queryIntentActivities(intent, 0)
        } catch (e: Throwable) {
            Logger.w("LiveryPicker", "queryIntentActivities($action) failed: ${e.message}")
            emptyList()
        }
        for (info in resolved) {
            val pkg = info.activityInfo.packageName
            if (pkg == context.packageName) continue
            byPackage.getOrPut(pkg) {
                val appInfo = try {
                    pm.getApplicationInfo(pkg, 0)
                } catch (_: Throwable) {
                    null
                }
                val label = appInfo?.loadLabel(pm)?.toString()?.ifBlank { null }
                    ?: info.loadLabel(pm).toString().ifBlank { pkg }
                val icon = try {
                    appInfo?.loadIcon(pm)?.toPickerBitmap()
                } catch (_: Throwable) {
                    null
                }
                LiveryPickerApp(
                    label = label,
                    icon = icon,
                    component = ComponentName(pkg, info.activityInfo.name),
                    action = action,
                )
            }
        }
    }
    return byPackage.values.sortedBy { it.label.lowercase() }
}

@Composable
fun LiveryPngPickerHost(
    requestTrigger: Int,
    title: String = "选择图片",
    onPicked: (Uri) -> Unit,
) {
    val context = LocalContext.current
    var pickerMounted by remember { mutableStateOf(false) }
    var pickerShow by remember { mutableStateOf(false) }
    var apps by remember { mutableStateOf<List<LiveryPickerApp>>(emptyList()) }
    val selectedApp = remember { mutableStateOf<LiveryPickerApp?>(null) }

    val launcher = rememberLauncherForActivityResult(
        contract = remember { DirectedPngPickerContract { selectedApp.value } },
    ) { uri ->
        if (uri != null) onPicked(uri)
    }

    LaunchedEffect(requestTrigger) {
        if (requestTrigger > 0) {
            apps = collectLiveryPngPickers(context)
            if (apps.isEmpty()) {
                Toast.makeText(context, "未找到可用的文件管理器或相册应用", Toast.LENGTH_LONG).show()
            } else {
                pickerMounted = true
                pickerShow = true
            }
        }
    }

    if (pickerMounted) {
        OverlayDialog(
            show = pickerShow,
            onDismissRequest = { pickerShow = false },
            onDismissFinished = { pickerMounted = false },
            content = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = title,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 8.dp),
                    )
                    Column(
                        modifier = Modifier
                            .weight(1f, fill = false)
                            .verticalScroll(rememberScrollState()),
                    ) {
                        apps.forEach { app ->
                            BasicComponent(
                                title = app.label,
                                insideMargin = PaddingValues(vertical = 10.dp, horizontal = 12.dp),
                                startAction = {
                                    val icon = app.icon
                                    if (icon != null) {
                                        Image(
                                            bitmap = icon.asImageBitmap(),
                                            contentDescription = null,
                                            modifier = Modifier
                                                .padding(end = 12.dp)
                                                .size(32.dp),
                                            contentScale = ContentScale.Fit,
                                        )
                                    } else {
                                        Spacer(Modifier.size(width = 44.dp, height = 1.dp))
                                    }
                                },
                                onClick = {
                                    selectedApp.value = app
                                    pickerShow = false
                                    try {
                                        launcher.launch("image/*")
                                    } catch (e: Throwable) {
                                        Logger.w("LiveryPicker", "启动 ${app.label} 失败: ${e.message}")
                                        Toast.makeText(context, "无法打开 ${app.label}", Toast.LENGTH_SHORT).show()
                                    }
                                },
                            )
                        }
                    }
                    TextButton(
                        text = "取消",
                        onClick = { pickerShow = false },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
        )
    }
}

@Composable
fun LiveryStatusPill(
    text: String,
    containerColor: Color,
    contentColor: Color,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .background(containerColor)
            .padding(horizontal = 6.dp, vertical = 2.dp),
    ) {
        Text(
            text = text,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            color = contentColor,
        )
    }
}

/**
 * 涂装数字红点角标（复用 Miuix 原生 [Badge]）。
 */
@Composable
fun LiveryNumericBadge(
    count: Int,
    modifier: Modifier = Modifier,
) {
    if (count <= 0) return
    Badge(modifier = modifier) {
        Text(
            text = if (count > 99) "99+" else count.toString(),
            maxLines = 1,
        )
    }
}

/**
 * 涂装编辑 / 上传预览车队区块大标题（浅色纯黑、深色纯白，17sp 粗体）。
 */
@Composable
fun LiveryTeamSectionHeader(
    title: String,
    modifier: Modifier = Modifier,
) {
    Text(
        text = title,
        fontSize = 17.sp,
        fontWeight = FontWeight.Bold,
        color = colorScheme.onBackground,
        modifier = modifier.padding(horizontal = 16.dp, vertical = 8.dp),
    )
}

internal val LIVERY_REFRESH_TEXTS = listOf("下拉刷新", "松手刷新", "刷新中…", "刷新完成")

internal val LIVERY_PENALTY_KIND_LABELS = listOf("仅删除不处罚", "上传冷却期", "永久封禁涂装功能", "全站封号")
internal val LIVERY_PENALTY_KIND_VALUES = listOf("none", "cooldown", "livery_ban", "paddock_ban")
internal val FEEDBACK_PENALTY_LABELS = listOf("反馈冷却期", "永久封禁反馈功能")
internal val FEEDBACK_PENALTY_VALUES = listOf("feedback_cooldown", "feedback_ban")
internal val COOLDOWN_DAY_OPTIONS = listOf(3, 7, 15, 30)

/**
 * 纯图片横向可滑动预览条（无下方车队/槽位文字图注）。
 */
@Composable
fun LiveryPurePreviewStrip(
    urls: List<String>,
    modifier: Modifier = Modifier,
    itemSize: Dp = 76.dp,
    requiresAuth: Boolean? = null,
    onImageClick: ((index: Int, url: String) -> Unit)? = null,
) {
    if (urls.isEmpty()) return
    LazyRow(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        itemsIndexed(urls, key = { idx, url -> "$idx:$url" }) { idx, url ->
            val needAuth = requiresAuth ?: url.contains("/v1/liveries/submissions/")
            LiveryPreviewImage(
                url = url,
                requiresAuth = needAuth,
                modifier = Modifier
                    .size(itemSize)
                    .then(
                        if (onImageClick != null) {
                            Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { onImageClick(idx, url) }
                        } else {
                            Modifier
                        }
                    ),
            )
        }
    }
}

@Composable
fun LiveryProofFullImageDialog(
    show: Boolean,
    fullUrl: String,
    onDismissRequest: () -> Unit,
    onDismissFinished: () -> Unit,
) {
    var loading by remember(fullUrl) { mutableStateOf(true) }
    var fullBmp by remember(fullUrl) { mutableStateOf<Bitmap?>(null) }

    LaunchedEffect(fullUrl, show) {
        if (!show || fullUrl.isBlank()) return@LaunchedEffect
        loading = true
        fullBmp = withContext(Dispatchers.IO) { LiveryClient.fetchFullProofBitmap(fullUrl) }
        loading = false
    }

    OverlayDialog(
        show = show,
        title = "原创作品证明",
        onDismissRequest = onDismissRequest,
        onDismissFinished = onDismissFinished,
        content = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 180.dp, max = 420.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(colorScheme.secondaryContainer),
                    contentAlignment = Alignment.Center,
                ) {
                    val bmp = fullBmp
                    when {
                        bmp != null -> {
                            Image(
                                bitmap = bmp.asImageBitmap(),
                                contentDescription = "原创作品证明大图",
                                modifier = Modifier.fillMaxSize(),
                                contentScale = ContentScale.Fit,
                            )
                        }
                        loading -> {
                            InfiniteProgressIndicator()
                        }
                        else -> {
                            Text(
                                text = "证明截图加载失败",
                                fontSize = 13.sp,
                                color = colorScheme.onSurfaceVariantSummary,
                            )
                        }
                    }
                }
                TextButton(
                    text = "关闭",
                    onClick = onDismissRequest,
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
    )
}

/**
 * 为长值文本（如车队名 + 已选计数）预留充足右侧空间的下拉行组件：
 * 对齐 Miuix `OverlayDropdownPreference` 交互与弹窗定位，解除 `BasicComponent` 右侧 60% 上限以免文本提前折行。
 */
@Composable
fun LiveryWideValueDropdownRow(
    items: List<String>,
    selectedIndex: Int,
    title: String,
    modifier: Modifier = Modifier,
    placeholder: String? = null,
    maxHeight: Dp? = null,
    enabled: Boolean = true,
    renderInRootScaffold: Boolean = true,
    onSelectedIndexChange: ((Int) -> Unit)? = null,
) {
    val entry = remember(items, selectedIndex, onSelectedIndexChange) {
        DropdownEntry(
            items.mapIndexed { index, item ->
                DropdownItem(
                    text = item,
                    selected = index == selectedIndex,
                    onClick = { onSelectedIndexChange?.invoke(index) },
                )
            },
        )
    }
    val isDropdownExpanded = remember { mutableStateOf(false) }
    val isHoldDown = remember { mutableStateOf(false) }
    val hapticFeedback = LocalHapticFeedback.current
    val currentHapticFeedback by rememberUpdatedState(hapticFeedback)
    val itemsNotEmpty = entry.items.isNotEmpty()
    val actualEnabled = enabled && itemsNotEmpty
    val titleColors = BasicComponentDefaults.titleColor()
    val dropdownColors = DropdownDefaults.dropdownColors()
    val actionColor = if (actualEnabled) {
        colorScheme.onSurfaceVariantActions
    } else {
        colorScheme.disabledOnSecondaryVariant
    }

    BasicComponent(
        modifier = modifier,
        insideMargin = BasicComponentDefaults.InsideMargin,
        role = Role.DropdownList,
        holdDownState = isHoldDown.value,
        enabled = actualEnabled,
        onClick = {
            if (actualEnabled) {
                val next = !isDropdownExpanded.value
                isDropdownExpanded.value = next
                if (next) {
                    isHoldDown.value = true
                    currentHapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                }
            }
        },
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = title,
                fontSize = MiuixTheme.textStyles.headline1.fontSize,
                fontWeight = FontWeight.Medium,
                color = if (actualEnabled) titleColors.color else titleColors.disabledColor,
            )
            val selectedText = entry.items.firstOrNull { it.selected }?.text ?: placeholder.orEmpty()
            Text(
                text = selectedText,
                modifier = Modifier
                    .weight(1f)
                    .padding(start = 12.dp, end = 8.dp),
                fontSize = MiuixTheme.textStyles.body2.fontSize,
                color = actionColor,
                textAlign = TextAlign.End,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            DropdownArrowEndAction(actionColor = actionColor)
            if (itemsNotEmpty) {
                OverlayDropdownPopup(
                    entry = entry,
                    show = isDropdownExpanded.value,
                    onDismiss = { isDropdownExpanded.value = false },
                    onDismissFinished = { isHoldDown.value = false },
                    maxHeight = maxHeight,
                    dropdownColors = dropdownColors,
                    renderInRootScaffold = renderInRootScaffold,
                    collapseOnSelection = true,
                )
            }
        }
    }
}

internal fun resolveLiveryPreviewTeams(
    packKind: String,
    era: Int?,
    presentEras: Set<Int>,
    singleTeamId: Int?,
): Pair<Boolean, List<LiveryTeamMeta>> {
    if (packKind == "single") {
        val teams = listOfNotNull(singleTeamId?.let { LiveryConstants.findTeam(it) })
        return false to teams
    }
    val isCrossEra = presentEras.size > 1 || (era == null && presentEras.isEmpty())
    val teams = if (isCrossEra) {
        LiveryConstants.teamsForEra(LiveryConstants.ERA_ACTIVE_AERO) +
            LiveryConstants.teamsForEra(LiveryConstants.ERA_GROUND_EFFECT)
    } else {
        val onlyEra = presentEras.firstOrNull() ?: era ?: LiveryConstants.ERA_ACTIVE_AERO
        LiveryConstants.teamsForEra(onlyEra)
    }
    return isCrossEra to teams
}

internal fun resolvePopulatedPreviewTeams(
    populatedTeamPairs: Set<Pair<Int, Int>>,
): Pair<Boolean, List<LiveryTeamMeta>> {
    val isCrossEra = populatedTeamPairs.asSequence().map { it.first }.toSet().size > 1
    val ordered = LiveryConstants.teamsForEra(LiveryConstants.ERA_ACTIVE_AERO) +
        LiveryConstants.teamsForEra(LiveryConstants.ERA_GROUND_EFFECT)
    val filtered = ordered.filter { (it.era to it.teamId) in populatedTeamPairs }
    return isCrossEra to filtered
}

internal val LIVERY_SLOT_ORDER = listOf(
    LiveryConstants.SLOT_LIVERY,
    LiveryConstants.SLOT_SUIT,
    LiveryConstants.SLOT_HELMET_1,
    LiveryConstants.SLOT_HELMET_2,
)

@Composable
fun LiveryDynamicSlotGridCard(
    slotTypes: List<String>,
    cellContent: @Composable (slotType: String, modifier: Modifier) -> Unit,
) {
    val rows = remember(slotTypes) { slotTypes.chunked(2) }
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            rows.forEach { rowSlots ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    rowSlots.forEach { slotType ->
                        cellContent(slotType, Modifier.weight(1f))
                    }
                    if (rowSlots.size == 1) {
                        Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

/**
 * 上传预览 / 审核预览 / 详情页 共用四宫格只读槽位单元格（居中槽位标题 + 1:1 预览或占位 + 状态胶囊 + 车贴材质角标 + 长按对比原图）。
 */
@Composable
fun LiveryPreviewSlotGridCell(
    slotType: String,
    hasContent: Boolean,
    bitmap: Bitmap?,
    remoteUrl: String?,
    requiresAuth: Boolean,
    paintMetallic: Int,
    finishMatte: Int,
    modifier: Modifier = Modifier,
    changeBadge: String? = null,
    changeBadgeColor: Color = Color(0xFF1E88E5),
    isRemovedDefault: Boolean = false,
    removedLabel: String = "已移除",
    comparePreviewUrl: String? = null,
    compareRequiresAuth: Boolean = false,
    comparePaintMetallic: Int? = null,
    compareFinishMatte: Int? = null,
    enableLongPressCompare: Boolean = false,
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val canCompare = enableLongPressCompare && !comparePreviewUrl.isNullOrBlank()
    var comparingOld by remember(comparePreviewUrl, canCompare) { mutableStateOf(false) }

    LaunchedEffect(comparePreviewUrl, canCompare, compareRequiresAuth) {
        if (canCompare && !comparePreviewUrl.isNullOrBlank()) {
            withContext(Dispatchers.IO) {
                LiveryClient.fetchPreviewBitmap(context, comparePreviewUrl, requiresAuth = compareRequiresAuth)
            }
        }
    }

    val compareGestureModifier = if (canCompare) {
        Modifier.pointerInput(comparePreviewUrl, canCompare) {
            val touchSlopSq = viewConfiguration.touchSlop * viewConfiguration.touchSlop
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                val startPos = down.position
                var cancelled = false
                val timedOut = withTimeoutOrNull(240L) {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Main)
                        val change = event.changes.firstOrNull { it.id == down.id }
                        if (change == null || !change.pressed || change.isConsumed) {
                            cancelled = true
                            break
                        }
                        val dx = change.position.x - startPos.x
                        val dy = change.position.y - startPos.y
                        if (dx * dx + dy * dy > touchSlopSq) {
                            cancelled = true
                            break
                        }
                    }
                } == null
                if (timedOut && !cancelled) {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    comparingOld = true
                    try {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Main)
                            event.changes.forEach {
                                if (it.pressed) it.consume()
                            }
                            if (event.changes.none { it.pressed }) break
                        }
                    } finally {
                        comparingOld = false
                    }
                }
            }
        }
    } else {
        Modifier
    }

    val showOld = comparingOld && !comparePreviewUrl.isNullOrBlank()
    val displayHasContent = if (showOld) true else (hasContent && !isRemovedDefault)
    val displayBitmap = if (showOld) null else bitmap
    val displayUrl = if (showOld) comparePreviewUrl else remoteUrl
    val displayReqAuth = if (showOld) compareRequiresAuth else requiresAuth
    val displayMetallic = if (showOld) (comparePaintMetallic ?: paintMetallic) else paintMetallic
    val displayMatte = if (showOld) (compareFinishMatte ?: finishMatte) else finishMatte
    val displayBadge = if (showOld) "原图对比" else changeBadge
    val displayBadgeBg = if (showOld) Color.Black.copy(alpha = 0.72f) else changeBadgeColor.copy(alpha = 0.90f)

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = LiveryConstants.slotLabel(slotType),
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            color = colorScheme.onSurface,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth(),
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .clip(RoundedCornerShape(12.dp))
                .background(colorScheme.secondaryContainer)
                .then(compareGestureModifier),
            contentAlignment = Alignment.Center,
        ) {
            if (!displayHasContent) {
                Text(
                    text = if (isRemovedDefault) removedLabel else "未上传",
                    fontSize = 12.sp,
                    color = colorScheme.onSurfaceVariantSummary.copy(alpha = 0.7f),
                )
            } else if (displayBitmap != null) {
                Image(
                    bitmap = displayBitmap.asImageBitmap(),
                    contentDescription = LiveryConstants.slotLabel(slotType),
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop,
                )
            } else if (!displayUrl.isNullOrBlank()) {
                LiveryPreviewImage(
                    url = displayUrl,
                    requiresAuth = displayReqAuth,
                    modifier = Modifier.fillMaxSize(),
                    cornerRadius = 12.dp,
                    contentDescription = LiveryConstants.slotLabel(slotType),
                )
            } else {
                Text(
                    text = "已选择",
                    fontSize = 12.sp,
                    color = colorScheme.onSurfaceVariantSummary,
                )
            }

            if (!displayBadge.isNullOrBlank() && (displayHasContent || isRemovedDefault)) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(6.dp)
                        .clip(CircleShape)
                        .background(displayBadgeBg)
                        .padding(horizontal = 7.dp, vertical = 2.dp),
                ) {
                    Text(
                        text = displayBadge,
                        color = Color.White,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                    )
                }
            }

            if (slotType == LiveryConstants.SLOT_LIVERY && displayHasContent) {
                val finishBadge = "${if (displayMetallic == 1) "金属" else "实色"}/${if (displayMatte == 1) "哑光" else "亮面"}"
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(6.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(Color.Black.copy(alpha = 0.56f))
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                ) {
                    Text(
                        text = finishBadge,
                        color = Color.White,
                        fontSize = 10.sp,
                    )
                }
            }
        }
    }
}
