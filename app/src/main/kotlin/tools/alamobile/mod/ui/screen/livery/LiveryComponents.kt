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
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Brush
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs
import kotlin.math.min
import tools.alamobile.mod.livery.LiveryClient
import tools.alamobile.mod.livery.LiveryConstants
import tools.alamobile.mod.livery.LiveryStockPreviews
import tools.alamobile.mod.livery.LiveryStore
import tools.alamobile.mod.livery.LiveryTeamMeta
import tools.alamobile.mod.ui.MarkdownText
import tools.alamobile.mod.ui.util.isTabletContainer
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
internal fun liveryDialogBodyMaxHeight(fraction: Float = 0.55f): Dp =
    (LocalConfiguration.current.screenHeightDp.dp * fraction).coerceAtLeast(200.dp)

@Composable
internal fun liveryDropdownMaxHeight(): Dp =
    minOf(360.dp, (LocalConfiguration.current.screenHeightDp.dp * 0.5f).coerceAtLeast(220.dp))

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
                            .heightIn(max = liveryDialogBodyMaxHeight())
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
    subtitle: String? = null,
) {
    Column(modifier = modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
        Text(
            text = title,
            fontSize = 17.sp,
            fontWeight = FontWeight.Bold,
            color = colorScheme.onBackground,
        )
        if (!subtitle.isNullOrBlank()) {
            Text(
                text = subtitle,
                fontSize = 12.sp,
                color = colorScheme.primary,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
    }
}

internal val LIVERY_REFRESH_TEXTS = listOf("下拉刷新", "松手刷新", "刷新中…", "刷新完成")

internal val LIVERY_PENALTY_KIND_LABELS = listOf("仅删除不处罚", "上传冷却期", "永久封禁涂装功能", "全站封号")
internal val LIVERY_PENALTY_KIND_VALUES = listOf("none", "cooldown", "livery_ban", "paddock_ban")
internal val LIVERY_PACK_RULING_PENALTY_LABELS = listOf("上传冷却期", "永久封禁涂装功能", "全站封号")
internal val LIVERY_PACK_RULING_PENALTY_VALUES = listOf("cooldown", "livery_ban", "paddock_ban")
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
            val needAuth = requiresAuth ?: (url.contains("/v1/liveries/submissions/") || url.contains("/v1/liveries/feedbacks/"))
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
fun LiveryWithdrawPackDialog(
    show: Boolean,
    packTitle: String,
    draftOptionLabel: String = "保存到草稿",
    description: String = "撤回下架后该涂装将立即从市场移除；您可以选择将当前涂装槽位保存为草稿以便后续编辑更新，或彻底删除。",
    submitting: Boolean = false,
    onDismissRequest: () -> Unit,
    onDismissFinished: () -> Unit,
    onConfirm: (saveToDraft: Boolean) -> Unit,
) {
    var saveToDraft by remember(show, packTitle) { mutableStateOf(true) }

    OverlayDialog(
        show = show,
        title = "撤回下架",
        onDismissRequest = { if (!submitting) onDismissRequest() },
        onDismissFinished = onDismissFinished,
        content = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .heightIn(max = liveryDialogBodyMaxHeight())
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (packTitle.isNotBlank()) {
                        Text(
                            text = "涂装：$packTitle",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = colorScheme.onSurface,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    Text(
                        text = description,
                        fontSize = 13.sp,
                        color = colorScheme.onSurfaceVariantSummary,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        listOf(
                            true to draftOptionLabel,
                            false to "彻底删除",
                        ).forEach { (optionVal, label) ->
                            val selected = saveToDraft == optionVal
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 56.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(
                                        if (selected) colorScheme.primary.copy(alpha = 0.12f)
                                        else colorScheme.secondaryContainer,
                                    )
                                    .clickable(enabled = !submitting) { saveToDraft = optionVal }
                                    .padding(horizontal = 16.dp, vertical = 14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = label,
                                    fontSize = 15.sp,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                    color = if (optionVal) colorScheme.onSurface else Color(0xFFE53935),
                                )
                                if (selected) {
                                    Icon(
                                        imageVector = Icons.Rounded.Check,
                                        contentDescription = null,
                                        tint = colorScheme.primary,
                                        modifier = Modifier.size(20.dp),
                                    )
                                }
                            }
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    TextButton(
                        text = "取消",
                        onClick = { if (!submitting) onDismissRequest() },
                        enabled = !submitting,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(
                        text = if (submitting) "处理中…" else "确认撤回",
                        onClick = { if (!submitting) onConfirm(saveToDraft) },
                        enabled = !submitting,
                        colors = ButtonDefaults.textButtonColorsPrimary(),
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        },
    )
}

@Composable
fun LiveryProofFullImageDialog(
    show: Boolean,
    fullUrl: String,
    onDismissRequest: () -> Unit,
    onDismissFinished: () -> Unit,
) {
    LiveryProofFullImageDialog(
        show = show,
        urls = if (fullUrl.isBlank()) emptyList() else listOf(fullUrl),
        initialIndex = 0,
        onDismissRequest = onDismissRequest,
        onDismissFinished = onDismissFinished,
    )
}

@Composable
fun LiveryProofFullImageDialog(
    show: Boolean,
    urls: List<String>,
    initialIndex: Int = 0,
    onDismissRequest: () -> Unit,
    onDismissFinished: () -> Unit,
) {
    val validUrls = remember(urls) { urls.filter { it.isNotBlank() } }

    LaunchedEffect(show) {
        if (!show) {
            onDismissFinished()
        }
    }

    if (!show || validUrls.isEmpty()) return

    val scope = rememberCoroutineScope()
    val pagerState = rememberPagerState(
        initialPage = initialIndex.coerceIn(0, validUrls.lastIndex),
        pageCount = { validUrls.size },
    )
    var currentPageZoomed by remember { mutableStateOf(false) }
    var isDismissDragging by remember { mutableStateOf(false) }
    var dismissProgress by remember { mutableFloatStateOf(0f) }
    var isDismissing by remember { mutableStateOf(false) }
    val entryProgress = remember { Animatable(0f) }
    val tapDismissScale = remember { Animatable(0.92f) }

    LaunchedEffect(Unit) {
        launch { entryProgress.animateTo(1f, tween(durationMillis = 160)) }
        launch { tapDismissScale.animateTo(1f, tween(durationMillis = 160)) }
    }

    LaunchedEffect(pagerState.currentPage) {
        currentPageZoomed = false
        isDismissDragging = false
        dismissProgress = 0f
    }

    fun triggerAnimatedClose() {
        if (isDismissing) return
        isDismissing = true
        scope.launch {
            launch { tapDismissScale.animateTo(0.90f, tween(durationMillis = 150)) }
            entryProgress.animateTo(0f, tween(durationMillis = 150))
            onDismissRequest()
        }
    }

    Dialog(
        onDismissRequest = { triggerAnimatedClose() },
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        val dialogWindow = (LocalView.current.parent as? DialogWindowProvider)?.window
        LaunchedEffect(dialogWindow) {
            dialogWindow?.apply {
                setDimAmount(0f)
                setWindowAnimations(0)
            }
        }

        val backdropAlpha = ((1f - dismissProgress) * entryProgress.value).coerceIn(0f, 1f)
        val overlayAlpha = ((1f - dismissProgress * 2.8f) * entryProgress.value).coerceIn(0f, 1f)

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = backdropAlpha)),
        ) {
            HorizontalPager(
                state = pagerState,
                userScrollEnabled = !currentPageZoomed && !isDismissDragging && !isDismissing,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        val s = tapDismissScale.value
                        scaleX = s
                        scaleY = s
                        alpha = entryProgress.value
                    },
            ) { page ->
                FullScreenZoomableProofPage(
                    url = validUrls[page],
                    isActivePage = pagerState.currentPage == page,
                    onZoomedChanged = { zoomed ->
                        if (pagerState.currentPage == page) {
                            currentPageZoomed = zoomed
                        }
                    },
                    onDismissDragChanged = { dragging, progress ->
                        if (pagerState.currentPage == page) {
                            isDismissDragging = dragging
                            dismissProgress = progress.coerceIn(0f, 1f)
                        }
                    },
                    onTapClose = { triggerAnimatedClose() },
                    onImmediateDismiss = {
                        if (!isDismissing) {
                            isDismissing = true
                            onDismissRequest()
                        }
                    },
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 12.dp)
                    .align(Alignment.TopCenter)
                    .graphicsLayer { alpha = overlayAlpha },
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (validUrls.size > 1) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(Color.Black.copy(alpha = 0.55f))
                            .padding(horizontal = 12.dp, vertical = 5.dp),
                    ) {
                        Text(
                            text = "${pagerState.currentPage + 1} / ${validUrls.size}",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            color = Color.White,
                        )
                    }
                } else {
                    Spacer(modifier = Modifier.size(1.dp))
                }
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.55f))
                        .clickable(enabled = !isDismissing) { triggerAnimatedClose() },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "关闭预览",
                        tint = Color.White,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }
    }
}

private enum class ProofGestureMode {
    UNDECIDED,
    HORIZONTAL_PAGER,
    DRAG_DISMISS,
    TRANSFORM,
}

@Composable
private fun FullScreenZoomableProofPage(
    url: String,
    isActivePage: Boolean,
    onZoomedChanged: (Boolean) -> Unit,
    onDismissDragChanged: (dragging: Boolean, progress: Float) -> Unit,
    onTapClose: () -> Unit,
    onImmediateDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    var loading by remember(url) { mutableStateOf(true) }
    var fullBmp by remember(url) { mutableStateOf<Bitmap?>(null) }
    var scale by remember(url) { mutableFloatStateOf(1f) }
    var offsetX by remember(url) { mutableFloatStateOf(0f) }
    var offsetY by remember(url) { mutableFloatStateOf(0f) }
    var dragOffsetX by remember(url) { mutableFloatStateOf(0f) }
    var dragOffsetY by remember(url) { mutableFloatStateOf(0f) }
    var dragScale by remember(url) { mutableFloatStateOf(1f) }
    var dragAlpha by remember(url) { mutableFloatStateOf(1f) }
    var isClosing by remember(url) { mutableStateOf(false) }
    var activeAnimJob by remember(url) { mutableStateOf<Job?>(null) }
    var boxSize by remember { mutableStateOf(IntSize.Zero) }

    val dismissThresholdPx = remember(boxSize, density) {
        val maxDist = with(density) { 140.dp.toPx() }
        val minDist = with(density) { 90.dp.toPx() }
        if (boxSize.height > 0) {
            min(boxSize.height * 0.16f, maxDist).coerceAtLeast(minDist)
        } else {
            with(density) { 120.dp.toPx() }
        }
    }
    val extraDismissSlidePx = remember(density) { with(density) { 120.dp.toPx() } }
    val minFlingDropPx = remember(density) { with(density) { 28.dp.toPx() } }
    val maxProgressDragPx = remember(boxSize, density) {
        if (boxSize.height > 0) {
            (boxSize.height * 0.45f).coerceAtLeast(with(density) { 240.dp.toPx() })
        } else {
            with(density) { 320.dp.toPx() }
        }
    }

    LaunchedEffect(url) {
        loading = true
        fullBmp = withContext(Dispatchers.IO) { LiveryClient.fetchFullProofBitmap(url) }
        loading = false
    }

    LaunchedEffect(isActivePage) {
        if (!isActivePage) {
            activeAnimJob?.cancel()
            activeAnimJob = null
            scale = 1f
            offsetX = 0f
            offsetY = 0f
            dragOffsetX = 0f
            dragOffsetY = 0f
            dragScale = 1f
            dragAlpha = 1f
            isClosing = false
        }
    }

    LaunchedEffect(isActivePage, scale) {
        if (isActivePage) {
            onZoomedChanged(scale > 1.02f)
        }
    }

    fun clampOffset(rawX: Float, rawY: Float, targetScale: Float): Offset {
        if (targetScale <= 1.02f || boxSize.width <= 0 || boxSize.height <= 0) return Offset.Zero
        val boxW = boxSize.width.toFloat()
        val boxH = boxSize.height.toFloat()
        val bmp = fullBmp
        val (dispW, dispH) = if (bmp != null && bmp.width > 0 && bmp.height > 0) {
            val fit = min(boxW / bmp.width, boxH / bmp.height)
            (bmp.width * fit) to (bmp.height * fit)
        } else {
            boxW to boxH
        }
        val maxX = ((dispW * targetScale - boxW) / 2f).coerceAtLeast(0f)
        val maxY = ((dispH * targetScale - boxH) / 2f).coerceAtLeast(0f)
        return Offset(rawX.coerceIn(-maxX, maxX), rawY.coerceIn(-maxY, maxY))
    }

    fun animateZoomTo(targetScale: Float, targetOffset: Offset) {
        activeAnimJob?.cancel()
        val s0 = scale
        val x0 = offsetX
        val y0 = offsetY
        activeAnimJob = scope.launch {
            animate(
                initialValue = 0f,
                targetValue = 1f,
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioNoBouncy,
                    stiffness = Spring.StiffnessMediumLow,
                ),
            ) { f, _ ->
                scale = s0 + (targetScale - s0) * f
                offsetX = x0 + (targetOffset.x - x0) * f
                offsetY = y0 + (targetOffset.y - y0) * f
            }
            scale = targetScale
            offsetX = targetOffset.x
            offsetY = targetOffset.y
        }
    }

    fun launchSnapBackDismiss(currentProgress: Float) {
        activeAnimJob?.cancel()
        val startX = dragOffsetX
        val startY = dragOffsetY
        val startDragScale = dragScale
        activeAnimJob = scope.launch {
            animate(
                initialValue = 0f,
                targetValue = 1f,
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioNoBouncy,
                    stiffness = Spring.StiffnessMediumLow,
                ),
            ) { f, _ ->
                dragOffsetX = startX * (1f - f)
                dragOffsetY = startY * (1f - f)
                dragScale = startDragScale + (1f - startDragScale) * f
                onDismissDragChanged(true, currentProgress * (1f - f))
            }
            dragOffsetX = 0f
            dragOffsetY = 0f
            dragScale = 1f
            onDismissDragChanged(false, 0f)
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .onSizeChanged { boxSize = it }
            .pointerInput(url) {
                detectTapGestures(
                    onTap = {
                        if (isClosing) return@detectTapGestures
                        if (scale > 1.02f) {
                            animateZoomTo(1f, Offset.Zero)
                        } else {
                            onTapClose()
                        }
                    },
                    onDoubleTap = { tapPos ->
                        if (isClosing) return@detectTapGestures
                        if (scale > 1.05f) {
                            animateZoomTo(1f, Offset.Zero)
                        } else {
                            val targetScale = 2.5f
                            val center = Offset(boxSize.width / 2f, boxSize.height / 2f)
                            val rawOffset = (center - tapPos) * (targetScale - 1f)
                            val clamped = clampOffset(rawOffset.x, rawOffset.y, targetScale)
                            animateZoomTo(targetScale, clamped)
                        }
                    },
                )
            }
            .pointerInput(url) {
                val touchSlop = viewConfiguration.touchSlop
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    if (isClosing) return@awaitEachGesture
                    activeAnimJob?.cancel()
                    activeAnimJob = null

                    var mode = ProofGestureMode.UNDECIDED
                    var accumDx = 0f
                    var accumDy = 0f
                    var dragProgress = (dragOffsetY / maxProgressDragPx).coerceIn(0f, 0.85f)
                    val velocityTracker = VelocityTracker()
                    velocityTracker.addPosition(down.uptimeMillis, down.position)

                    do {
                        val event = awaitPointerEvent(PointerEventPass.Main)
                        val activeChanges = event.changes.filter { it.pressed }
                        val pointerCount = activeChanges.size

                        activeChanges.firstOrNull()?.let { primary ->
                            velocityTracker.addPosition(primary.uptimeMillis, primary.position)
                        }

                        if (pointerCount >= 2) {
                            if (mode == ProofGestureMode.DRAG_DISMISS || dragOffsetY > 0f || dragOffsetX != 0f) {
                                dragOffsetX = 0f
                                dragOffsetY = 0f
                                dragScale = 1f
                                dragProgress = 0f
                                onDismissDragChanged(false, 0f)
                            }
                            mode = ProofGestureMode.TRANSFORM
                        }

                        when (mode) {
                            ProofGestureMode.UNDECIDED -> {
                                val pan = event.calculatePan()
                                accumDx += pan.x
                                accumDy += pan.y
                                val distSq = accumDx * accumDx + accumDy * accumDy
                                if (distSq > touchSlop * touchSlop) {
                                    if (scale > 1.02f) {
                                        mode = ProofGestureMode.TRANSFORM
                                        val clamped = clampOffset(offsetX + accumDx, offsetY + accumDy, scale)
                                        offsetX = clamped.x
                                        offsetY = clamped.y
                                        event.changes.forEach { it.consume() }
                                    } else if (accumDy > 0f && abs(accumDy) > abs(accumDx) * 1.15f) {
                                        mode = ProofGestureMode.DRAG_DISMISS
                                        dragOffsetX += accumDx
                                        dragOffsetY = (dragOffsetY + accumDy).coerceAtLeast(0f)
                                        dragProgress = (dragOffsetY / maxProgressDragPx).coerceIn(0f, 0.85f)
                                        dragScale = (1f - 0.42f * dragProgress).coerceIn(0.55f, 1f)
                                        onDismissDragChanged(true, dragProgress)
                                        event.changes.forEach { it.consume() }
                                    } else {
                                        mode = ProofGestureMode.HORIZONTAL_PAGER
                                    }
                                }
                            }
                            ProofGestureMode.HORIZONTAL_PAGER -> Unit
                            ProofGestureMode.DRAG_DISMISS -> {
                                val delta = activeChanges.firstOrNull()?.positionChange() ?: Offset.Zero
                                dragOffsetX += delta.x
                                dragOffsetY = (dragOffsetY + delta.y).coerceAtLeast(0f)
                                dragProgress = (dragOffsetY / maxProgressDragPx).coerceIn(0f, 0.85f)
                                dragScale = (1f - 0.42f * dragProgress).coerceIn(0.55f, 1f)
                                onDismissDragChanged(true, dragProgress)
                                event.changes.forEach { it.consume() }
                            }
                            ProofGestureMode.TRANSFORM -> {
                                val zoomChange = event.calculateZoom()
                                val panChange = event.calculatePan()
                                val newScale = (scale * zoomChange).coerceIn(0.85f, 5f)
                                scale = newScale
                                if (newScale <= 1.02f) {
                                    offsetX = 0f
                                    offsetY = 0f
                                } else {
                                    val clamped = clampOffset(offsetX + panChange.x, offsetY + panChange.y, newScale)
                                    offsetX = clamped.x
                                    offsetY = clamped.y
                                }
                                event.changes.forEach { it.consume() }
                            }
                        }
                    } while (event.changes.any { it.pressed })

                    when (mode) {
                        ProofGestureMode.DRAG_DISMISS -> {
                            val velY = velocityTracker.calculateVelocity().y
                            val shouldDismiss = dragOffsetY >= dismissThresholdPx ||
                                (velY > 900f && dragOffsetY >= minFlingDropPx)
                            if (shouldDismiss) {
                                isClosing = true
                                val startX = dragOffsetX
                                val startY = dragOffsetY
                                val startDragScale = dragScale
                                val startProgress = dragProgress
                                val targetX = startX * 1.15f
                                val targetY = startY + extraDismissSlidePx
                                val targetScale = 0.35f
                                activeAnimJob = scope.launch {
                                    try {
                                        animate(
                                            initialValue = 0f,
                                            targetValue = 1f,
                                            animationSpec = tween(durationMillis = 160),
                                        ) { f, _ ->
                                            dragOffsetX = startX + (targetX - startX) * f
                                            dragOffsetY = startY + (targetY - startY) * f
                                            dragScale = startDragScale + (targetScale - startDragScale) * f
                                            dragAlpha = (1f - f).coerceIn(0f, 1f)
                                            onDismissDragChanged(true, startProgress + (1f - startProgress) * f)
                                        }
                                    } finally {
                                        onImmediateDismiss()
                                    }
                                }
                            } else {
                                launchSnapBackDismiss(dragProgress)
                            }
                        }
                        ProofGestureMode.TRANSFORM -> {
                            if (scale < 1.04f) {
                                animateZoomTo(1f, Offset.Zero)
                            } else {
                                val clamped = clampOffset(offsetX, offsetY, scale)
                                if (clamped.x != offsetX || clamped.y != offsetY) {
                                    animateZoomTo(scale, clamped)
                                }
                            }
                        }
                        else -> {
                            if (dragOffsetX != 0f || dragOffsetY != 0f || dragScale != 1f) {
                                launchSnapBackDismiss(dragProgress)
                            }
                        }
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        val bmp = fullBmp
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val combinedScale = scale * dragScale
                    scaleX = combinedScale
                    scaleY = combinedScale
                    translationX = offsetX + dragOffsetX
                    translationY = offsetY + dragOffsetY
                    alpha = dragAlpha
                },
            contentAlignment = Alignment.Center,
        ) {
            when {
                bmp != null -> {
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = "证明截图大图",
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
                        fontSize = 14.sp,
                        color = Color.White.copy(alpha = 0.78f),
                    )
                }
            }
        }
    }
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
                    maxHeight = maxHeight ?: liveryDropdownMaxHeight(),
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

/**
 * 槽位图片正下方的紧凑型 Miuix 下拉框（与四宫格单列同宽，复用原生 `OverlayDropdownPopup`）。
 */
@Composable
fun LiveryCompactSlotDropdown(
    items: List<String>,
    selectedIndex: Int,
    placeholder: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    maxHeight: Dp? = null,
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
    val hapticFeedback = LocalHapticFeedback.current
    val currentHapticFeedback by rememberUpdatedState(hapticFeedback)
    val itemsNotEmpty = entry.items.isNotEmpty()
    val actualEnabled = enabled && itemsNotEmpty
    val dropdownColors = DropdownDefaults.dropdownColors()
    val selectedText = entry.items.firstOrNull { it.selected }?.text
    val textColor = when {
        !actualEnabled -> colorScheme.disabledOnSecondaryVariant
        selectedText != null -> colorScheme.onSurface
        else -> colorScheme.onSurfaceVariantActions
    }
    val arrowColor = if (actualEnabled) {
        colorScheme.onSurfaceVariantActions
    } else {
        colorScheme.disabledOnSecondaryVariant
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(colorScheme.secondaryContainer)
            .clickable(
                enabled = actualEnabled,
                role = Role.DropdownList,
                onClick = {
                    val next = !isDropdownExpanded.value
                    isDropdownExpanded.value = next
                    if (next) {
                        currentHapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                    }
                },
            ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 10.dp, end = 6.dp, top = 7.dp, bottom = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = selectedText ?: placeholder,
                modifier = Modifier.weight(1f),
                fontSize = 12.5.sp,
                fontWeight = if (selectedText != null) FontWeight.Medium else FontWeight.Normal,
                color = textColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            DropdownArrowEndAction(actionColor = arrowColor)
        }
        if (itemsNotEmpty) {
            OverlayDropdownPopup(
                entry = entry,
                show = isDropdownExpanded.value,
                onDismiss = { isDropdownExpanded.value = false },
                onDismissFinished = { },
                maxHeight = maxHeight ?: liveryDropdownMaxHeight(),
                dropdownColors = dropdownColors,
                renderInRootScaffold = renderInRootScaffold,
                collapseOnSelection = true,
            )
        }
    }
}

@Composable
fun LiveryDynamicSlotGridCard(
    slotTypes: List<String>,
    rowOverlay: (@Composable BoxScope.(rowSlots: List<String>, slotColumns: Int) -> Unit)? = null,
    cellContent: @Composable (slotType: String, modifier: Modifier) -> Unit,
) {
    val slotColumns = if (isTabletContainer()) 4 else 2
    val rows = remember(slotTypes, slotColumns) { slotTypes.chunked(slotColumns) }
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            rows.forEach { rowSlots ->
                Box(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        rowSlots.forEach { slotType ->
                            cellContent(slotType, Modifier.weight(1f))
                        }
                        val trailingEmpty = slotColumns - rowSlots.size
                        if (trailingEmpty > 0) {
                            repeat(trailingEmpty) {
                                Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                    rowOverlay?.invoke(this, rowSlots, slotColumns)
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
    driverName: String = "",
    compareDriverName: String? = null,
    titleSubtitle: String? = null,
    reserveTitleSubtitleSpace: Boolean = false,
    subtitle: String? = null,
    changeDetails: List<String> = emptyList(),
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

    val displayDriverName = if (showOld && compareDriverName != null) compareDriverName else driverName
    val slotDisplayText = LiveryConstants.slotDisplayLabel(slotType, displayDriverName)
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (!titleSubtitle.isNullOrBlank() || reserveTitleSubtitleSpace) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 38.dp),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(1.dp),
                ) {
                    Text(
                        text = slotDisplayText,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        color = colorScheme.onSurface,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (!titleSubtitle.isNullOrBlank()) {
                        Text(
                            text = titleSubtitle,
                            fontSize = 11.sp,
                            lineHeight = 14.sp,
                            color = colorScheme.onSurfaceVariantSummary,
                            textAlign = TextAlign.Center,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        } else {
            Text(
                text = slotDisplayText,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                color = colorScheme.onSurface,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth(),
            )
        }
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
                    contentDescription = slotDisplayText,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop,
                )
            } else if (!displayUrl.isNullOrBlank()) {
                LiveryPreviewImage(
                    url = displayUrl,
                    requiresAuth = displayReqAuth,
                    modifier = Modifier.fillMaxSize(),
                    cornerRadius = 12.dp,
                    contentDescription = slotDisplayText,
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
                val finishBadge = LiveryConstants.finishDisplayLabel(displayMetallic, displayMatte)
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
        val effectiveDetails = buildList {
            if (!subtitle.isNullOrBlank()) add(subtitle)
            changeDetails.forEach { line ->
                if (line.isNotBlank() && line !in this) add(line)
            }
        }
        if (effectiveDetails.isNotEmpty()) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                effectiveDetails.forEach { line ->
                    Text(
                        text = line,
                        fontSize = 11.sp,
                        lineHeight = 14.sp,
                        color = colorScheme.primary,
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
}
