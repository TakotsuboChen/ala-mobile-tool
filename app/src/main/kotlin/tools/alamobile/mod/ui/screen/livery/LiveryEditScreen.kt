package tools.alamobile.mod.ui.screen.livery

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.add
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Check
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tools.alamobile.mod.livery.DownloadedSlotRecord
import tools.alamobile.mod.livery.EquippedSlotRecord
import tools.alamobile.mod.livery.LiveryClient
import tools.alamobile.mod.livery.LiveryConstants
import tools.alamobile.mod.livery.LiveryStore
import tools.alamobile.mod.livery.LiveryTeamMeta
import tools.alamobile.mod.ui.ActiveAeroIcon
import tools.alamobile.mod.ui.GroundEffectIcon
import tools.alamobile.mod.ui.navigation3.LocalNavigator
import tools.alamobile.mod.ui.navigation3.Route
import tools.alamobile.mod.ui.theme.LocalEnableBlur
import tools.alamobile.mod.ui.util.BlurredBar
import tools.alamobile.mod.ui.util.rememberBlurBackdrop
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TopAppBar
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.basic.ArrowUpDown
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.MiuixTheme.colorScheme
import top.yukonga.miuix.kmp.utils.overScrollVertical
import top.yukonga.miuix.kmp.utils.scrollEndHaptic

private data class SlotPickerTarget(
    val team: LiveryTeamMeta,
    val slotType: String,
)

@Composable
fun LiveryEditScreen() {
    val navigator = LocalNavigator.current
    val scrollBehavior = MiuixScrollBehavior()
    val backdrop = rememberBlurBackdrop(LocalEnableBlur.current)
    val barColor = if (backdrop != null) Color.Transparent else colorScheme.surface

    Scaffold(
        topBar = {
            BlurredBar(backdrop) {
                TopAppBar(
                    title = "涂装编辑",
                    color = barColor,
                    scrollBehavior = scrollBehavior,
                    navigationIcon = {
                        Icon(
                            Icons.AutoMirrored.Rounded.ArrowBack,
                            modifier = Modifier
                                .padding(12.dp)
                                .clickable { navigator.pop() },
                            contentDescription = "返回",
                        )
                    },
                )
            }
        },
        popupHost = { },
        contentWindowInsets = WindowInsets.systemBars.add(WindowInsets.displayCutout).only(WindowInsetsSides.Horizontal),
    ) { innerPadding ->
        Box(modifier = if (backdrop != null) Modifier.layerBackdrop(backdrop) else Modifier) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .scrollEndHaptic()
                    .overScrollVertical()
                    .nestedScroll(scrollBehavior.nestedScrollConnection),
                contentPadding = PaddingValues(
                    start = 12.dp,
                    end = 12.dp,
                    top = innerPadding.calculateTopPadding() + 12.dp,
                    bottom = innerPadding.calculateBottomPadding() + 24.dp,
                ),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                overscrollEffect = null,
            ) {
                item {
                    Card(modifier = Modifier.fillMaxWidth()) {
                        ArrowPreference(
                            title = "主动空力车型",
                            summary = "11 支车队 · 44 个槽位",
                            startAction = {
                                Icon(
                                    imageVector = ActiveAeroIcon,
                                    contentDescription = null,
                                    modifier = Modifier.padding(end = 6.dp),
                                    tint = colorScheme.onBackground,
                                )
                            },
                            onClick = { navigator.push(Route.LiveryEditEra(LiveryConstants.ERA_ACTIVE_AERO)) },
                        )
                    }
                }
                item {
                    Card(modifier = Modifier.fillMaxWidth()) {
                        ArrowPreference(
                            title = "地面效应车型",
                            summary = "10 支车队 · 40 个槽位",
                            startAction = {
                                Icon(
                                    imageVector = GroundEffectIcon,
                                    contentDescription = null,
                                    modifier = Modifier.padding(end = 6.dp),
                                    tint = colorScheme.onBackground,
                                )
                            },
                            onClick = { navigator.push(Route.LiveryEditEra(LiveryConstants.ERA_GROUND_EFFECT)) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun LiveryEditEraScreen(era: Int) {
    val navigator = LocalNavigator.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val scrollBehavior = MiuixScrollBehavior()
    val backdrop = rememberBlurBackdrop(LocalEnableBlur.current)
    val barColor = if (backdrop != null) Color.Transparent else colorScheme.surface

    var equippedMap by remember { mutableStateOf<Map<String, EquippedSlotRecord>>(emptyMap()) }
    var pickerTarget by remember { mutableStateOf<SlotPickerTarget?>(null) }
    var slotCandidates by remember { mutableStateOf<List<DownloadedSlotRecord>>(emptyList()) }
    var dialogMounted by remember { mutableStateOf(false) }
    var dialogShow by remember { mutableStateOf(false) }
    var localPickTarget by remember { mutableStateOf<SlotPickerTarget?>(null) }
    var localPickerTrigger by remember { mutableIntStateOf(0) }
    var localBusy by remember { mutableStateOf(false) }
    val driverMetaCheckedPacks = remember { mutableSetOf<String>() }

    suspend fun ensureDriverMetaForPack(packId: String) {
        if (packId.isBlank() || !driverMetaCheckedPacks.add(packId)) return
        val res = withContext(Dispatchers.IO) { LiveryClient.fetchPackDetail(packId, context = context) }
        if (res is LiveryClient.Result.Ok) {
            withContext(Dispatchers.IO) {
                LiveryStore.syncPackDriverMeta(context, packId, res.data.items)
            }
        }
    }

    suspend fun reloadState() {
        equippedMap = withContext(Dispatchers.IO) { LiveryStore.loadEquippedMap(context) }
    }

    LaunchedEffect(era) {
        val loaded = withContext(Dispatchers.IO) { LiveryStore.loadEquippedMap(context) }
        equippedMap = loaded
        val missingPackIds = loaded.values
            .filter {
                !it.isLocal &&
                    it.era == era &&
                    (it.slotType == LiveryConstants.SLOT_HELMET_1 || it.slotType == LiveryConstants.SLOT_HELMET_2) &&
                    it.driverName.isBlank() &&
                    it.packId.isNotBlank()
            }
            .map { it.packId }
            .distinct()
        if (missingPackIds.isNotEmpty()) {
            missingPackIds.forEach { pid -> ensureDriverMetaForPack(pid) }
            equippedMap = withContext(Dispatchers.IO) { LiveryStore.loadEquippedMap(context) }
        }
    }

    LiveryPngPickerHost(
        requestTrigger = localPickerTrigger,
        title = "选择本地图片",
        onPicked = { uri ->
            if (localBusy) return@LiveryPngPickerHost
            val target = localPickTarget ?: return@LiveryPngPickerHost
            scope.launch {
                localBusy = true
                try {
                    val err = withContext(Dispatchers.IO) {
                        LiveryStore.equipLocalSlot(
                            context = context,
                            era = target.team.era,
                            teamId = target.team.teamId,
                            slotType = target.slotType,
                            uri = uri,
                        )
                    }
                    if (err == null) {
                        equippedMap = withContext(Dispatchers.IO) { LiveryStore.loadEquippedMap(context) }
                    } else {
                        Toast.makeText(context, err, Toast.LENGTH_LONG).show()
                    }
                } finally {
                    localBusy = false
                }
            }
        },
    )

    val teams = remember(era) { LiveryConstants.teamsForEra(era) }

    Scaffold(
        topBar = {
            BlurredBar(backdrop) {
                TopAppBar(
                    title = LiveryConstants.eraLongName(era),
                    color = barColor,
                    scrollBehavior = scrollBehavior,
                    navigationIcon = {
                        Icon(
                            Icons.AutoMirrored.Rounded.ArrowBack,
                            modifier = Modifier
                                .padding(12.dp)
                                .clickable { navigator.pop() },
                            contentDescription = "返回",
                        )
                    },
                )
            }
        },
        popupHost = { },
        contentWindowInsets = WindowInsets.systemBars.add(WindowInsets.displayCutout).only(WindowInsetsSides.Horizontal),
    ) { innerPadding ->
        Box(modifier = if (backdrop != null) Modifier.layerBackdrop(backdrop) else Modifier) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .scrollEndHaptic()
                    .overScrollVertical()
                    .nestedScroll(scrollBehavior.nestedScrollConnection),
                contentPadding = PaddingValues(
                    start = 12.dp,
                    end = 12.dp,
                    top = innerPadding.calculateTopPadding() + 8.dp,
                    bottom = innerPadding.calculateBottomPadding() + 24.dp,
                ),
                overscrollEffect = null,
            ) {
                items(teams, key = { it.teamId }) { team ->
                    LiveryTeamSectionHeader(title = team.teamName)
                    LiveryDynamicSlotGridCard(slotTypes = LIVERY_SLOT_ORDER) { slotType, cellModifier ->
                        val cur = equippedMap[LiveryConstants.slotKey(era, team.teamId, slotType)]
                        LiveryEditSlotGridCell(
                            modifier = cellModifier,
                            teamId = team.teamId,
                            slotType = slotType,
                            equipped = cur,
                            onOpenPicker = {
                                scope.launch {
                                    val candidates = withContext(Dispatchers.IO) {
                                        LiveryStore.findDownloadedItemsForSlot(
                                            context,
                                            era,
                                            team.teamId,
                                            slotType,
                                        )
                                    }
                                    pickerTarget = SlotPickerTarget(team, slotType)
                                    slotCandidates = candidates
                                    dialogMounted = true
                                    dialogShow = true
                                }
                            },
                        )
                    }
                    Spacer(Modifier.height(12.dp))
                }
            }
        }
    }

    if (dialogMounted && pickerTarget != null) {
        val target = pickerTarget!!
        val currentKey = LiveryConstants.slotKey(target.team.era, target.team.teamId, target.slotType)
        val currentEquipped = equippedMap[currentKey]

        OverlayDialog(
            show = dialogShow,
            onDismissRequest = { dialogShow = false },
            onDismissFinished = { dialogMounted = false },
            content = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "${target.team.teamName} · ${LiveryConstants.slotDisplayLabel(target.slotType, currentEquipped?.driverName.orEmpty())}",
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 6.dp),
                    )
                    Column(
                        modifier = Modifier
                            .weight(1f, fill = false)
                            .heightIn(max = liveryDialogBodyMaxHeight())
                            .verticalScroll(rememberScrollState()),
                    ) {
                        BasicComponent(
                            title = "选择本地图片",
                            enabled = !localBusy,
                            onClick = {
                                localPickTarget = target
                                dialogShow = false
                                localPickerTrigger++
                            },
                        )

                        if (currentEquipped != null && currentEquipped.isLocal) {
                            BasicComponent(
                                endActions = {
                                    Icon(Icons.Rounded.Check, contentDescription = null, tint = colorScheme.primary)
                                },
                                onClick = { dialogShow = false },
                            ) {
                                Text(
                                    text = currentEquipped.displayTitle,
                                    fontSize = MiuixTheme.textStyles.headline1.fontSize,
                                    fontWeight = FontWeight.Medium,
                                    color = colorScheme.onBackground,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }

                        BasicComponent(
                            title = "原厂默认",
                            endActions = {
                                if (currentEquipped == null) {
                                    Icon(Icons.Rounded.Check, contentDescription = null, tint = colorScheme.primary)
                                }
                            },
                            onClick = {
                                scope.launch {
                                    val ok = withContext(Dispatchers.IO) {
                                        LiveryStore.clearSlot(context, target.team.era, target.team.teamId, target.slotType)
                                    }
                                    reloadState()
                                    dialogShow = false
                                    if (!ok) {
                                        Toast.makeText(
                                            context,
                                            "写入游戏目录失败，请确认所有文件访问权限",
                                            Toast.LENGTH_SHORT,
                                        ).show()
                                    }
                                }
                            },
                        )

                        slotCandidates.forEach { cand ->
                            val selected = currentEquipped != null && !currentEquipped.isLocal && currentEquipped.itemId == cand.itemId
                            BasicComponent(
                                title = cand.packTitle,
                                endActions = {
                                    if (selected) {
                                        Icon(Icons.Rounded.Check, contentDescription = null, tint = colorScheme.primary)
                                    }
                                },
                                onClick = {
                                    scope.launch {
                                        val ok = withContext(Dispatchers.IO) {
                                            LiveryStore.equipSlot(context, cand)
                                        }
                                        if (ok && cand.driverName.isBlank() &&
                                            (cand.slotType == LiveryConstants.SLOT_HELMET_1 || cand.slotType == LiveryConstants.SLOT_HELMET_2)
                                        ) {
                                            ensureDriverMetaForPack(cand.packId)
                                        }
                                        reloadState()
                                        dialogShow = false
                                        if (!ok) {
                                            Toast.makeText(
                                                context,
                                                "同步到游戏目录失败，请确认所有文件访问权限",
                                                Toast.LENGTH_SHORT,
                                            ).show()
                                        }
                                    }
                                },
                            )
                        }
                    }
                    Row(modifier = Modifier.fillMaxWidth()) {
                        TextButton(
                            text = "关闭",
                            onClick = { dialogShow = false },
                            colors = ButtonDefaults.textButtonColorsPrimary(),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            },
        )
    }
}

@Composable
private fun LiveryEditSlotGridCell(
    teamId: Int,
    slotType: String,
    equipped: EquippedSlotRecord?,
    onOpenPicker: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = LiveryConstants.slotDisplayLabel(slotType, equipped?.driverName.orEmpty()),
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
                .background(colorScheme.secondaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            if (equipped != null) {
                if (equipped.isLocal) {
                    LiveryLocalPreviewImage(
                        filePath = equipped.previewUrl,
                        modifier = Modifier.fillMaxSize(),
                        cornerRadius = 12.dp,
                        contentDescription = equipped.displayTitle,
                    )
                } else {
                    LiveryPreviewImage(
                        url = equipped.previewUrl,
                        modifier = Modifier.fillMaxSize(),
                        cornerRadius = 12.dp,
                        contentDescription = equipped.packTitle,
                    )
                }
                if (slotType == LiveryConstants.SLOT_LIVERY && !equipped.isLocal) {
                    val finishBadge = "${if (equipped.paintMetallic == 1) "金属" else "实色"}/${if (equipped.finishMatte == 1) "哑光" else "亮面"}"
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
            } else {
                LiveryStockPreviewImage(
                    teamId = teamId,
                    slotType = slotType,
                    modifier = Modifier.fillMaxSize(),
                    cornerRadius = 12.dp,
                    contentDescription = "原厂默认",
                )
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(colorScheme.secondaryContainer)
                .clickable(onClick = onOpenPicker)
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = equipped?.displayTitle ?: "原厂默认",
                fontSize = 12.5.sp,
                color = if (equipped != null) colorScheme.onSurface else colorScheme.onSurfaceVariantSummary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Icon(
                imageVector = MiuixIcons.Basic.ArrowUpDown,
                contentDescription = null,
                tint = colorScheme.onSurfaceVariantActions,
                modifier = Modifier.size(width = 10.dp, height = 16.dp),
            )
        }
    }
}
