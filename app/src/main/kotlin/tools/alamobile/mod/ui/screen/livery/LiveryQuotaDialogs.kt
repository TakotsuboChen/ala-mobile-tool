package tools.alamobile.mod.ui.screen.livery

import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tools.alamobile.mod.livery.LiveryClient
import tools.alamobile.mod.livery.LiveryConstants
import tools.alamobile.mod.livery.LiveryQuotaInfo
import tools.alamobile.mod.livery.LiveryStore
import tools.alamobile.mod.ui.SupportDialog
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import top.yukonga.miuix.kmp.theme.MiuixTheme.colorScheme
import java.util.Locale

@Stable
class LiveryQuotaFlowState {
    internal var quotaDialogMounted by mutableStateOf(false)
    internal var quotaDialogShow by mutableStateOf(false)
    internal var blockedRequiredBytes by mutableStateOf(0L)
    internal var overrideQuota by mutableStateOf<LiveryQuotaInfo?>(null)

    internal var supportDialogMounted by mutableStateOf(false)
    internal var supportDialogShow by mutableStateOf(false)

    internal var sponsorUploadMounted by mutableStateOf(false)
    internal var sponsorUploadShow by mutableStateOf(false)

    fun openQuotaInfo(quota: LiveryQuotaInfo? = null) {
        overrideQuota = quota
        blockedRequiredBytes = 0L
        quotaDialogMounted = true
        quotaDialogShow = true
    }

    fun openInsufficient(requiredBytes: Long, quota: LiveryQuotaInfo? = null) {
        overrideQuota = quota
        blockedRequiredBytes = requiredBytes.coerceAtLeast(1L)
        quotaDialogMounted = true
        quotaDialogShow = true
    }

    internal fun openSupportDialog() {
        supportDialogMounted = true
        supportDialogShow = true
    }

    internal fun openSponsorUploadDialog() {
        sponsorUploadMounted = true
        sponsorUploadShow = true
    }
}

@Composable
fun rememberLiveryQuotaFlowState(): LiveryQuotaFlowState = remember { LiveryQuotaFlowState() }

@Composable
fun LiveryQuotaFlowHost(
    state: LiveryQuotaFlowState,
    fallbackQuota: LiveryQuotaInfo? = null,
    onSubmittedSuccess: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var pendingAfterQuotaClose by remember { mutableStateOf(false) }

    var proofPickerTrigger by remember { mutableIntStateOf(0) }
    var selectedProof by remember { mutableStateOf<LiveryStore.LocalProofCheckResult?>(null) }
    var sponsorNote by remember { mutableStateOf("") }
    var submittingProof by remember { mutableStateOf(false) }

    val effectiveQuota = state.overrideQuota ?: fallbackQuota ?: LiveryQuotaInfo()
    val isBlocked = state.blockedRequiredBytes > 0L

    if (state.quotaDialogMounted) {
        OverlayDialog(
            show = state.quotaDialogShow,
            title = if (isBlocked) "本月下载流量不足" else "下载流量与服务器说明",
            onDismissRequest = {
                pendingAfterQuotaClose = false
                state.quotaDialogShow = false
            },
            onDismissFinished = {
                state.quotaDialogMounted = false
                if (pendingAfterQuotaClose) {
                    pendingAfterQuotaClose = false
                    state.openSupportDialog()
                }
            },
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
                        if (isBlocked) {
                            Text(
                                text = "本次下载/更新还需 ${LiveryConstants.formatMb2(state.blockedRequiredBytes)}，当前本月仅剩 ${LiveryConstants.formatMb2(effectiveQuota.remainingBytes)}，无法完整下载。",
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = Color(0xFFE53935),
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }

                        Text(
                            text = "涂装市场全部资源均免费分享，但海量高清涂装图片与全站高防加速节点、云端对象存储及 CDN 回源流量每月都会产生高昂开销（均为个人自费维持）。\n为了保证服务器能长期稳定地为所有车手提供服务，系统按自然月（每月 1 日 00:00 自动重置）分配个人下载流量额度。",
                            fontSize = 13.sp,
                            color = colorScheme.onSurfaceVariantSummary,
                            modifier = Modifier.fillMaxWidth(),
                        )

                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(colorScheme.secondaryContainer)
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                text = "本月下载额度：",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = colorScheme.onSurface,
                            )
                            if (effectiveQuota.unlimited) {
                                Text(
                                    text = "无限制（审核员）",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = colorScheme.primary,
                                )
                            } else {
                                val sponsorYuanStr = String.format(Locale.US, "%.2f", effectiveQuota.sponsorTotalCents / 100.0)
                                Text(
                                    text = "剩余 ${LiveryConstants.formatMb2(effectiveQuota.remainingBytes)} / 共 ${LiveryConstants.formatMb2(effectiveQuota.limitBytes)}",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = colorScheme.onSurface,
                                )
                                Text(
                                    text = "· 基础额度：${effectiveQuota.baseQuotaMb}MB/月",
                                    fontSize = 12.sp,
                                    color = colorScheme.onSurfaceVariantSummary,
                                )
                                Text(
                                    text = "· 贡献提升：已通过 ${effectiveQuota.contribCount} 次上传（+${LiveryConstants.formatMb2(effectiveQuota.contribBonusBytes)}/月）",
                                    fontSize = 12.sp,
                                    color = colorScheme.onSurfaceVariantSummary,
                                )
                                Text(
                                    text = "· 赞助提升：累计赞助 ¥$sponsorYuanStr（+${LiveryConstants.formatMb2(effectiveQuota.sponsorBonusBytes)}/月）",
                                    fontSize = 12.sp,
                                    color = colorScheme.onSurfaceVariantSummary,
                                )
                            }
                        }

                        Text(
                            text = "如何永久提升每月流量：\n· 每成功贡献 1 次涂装，永久 +${effectiveQuota.contribBonusMb}MB/月\n· 每赞助 1 元，永久 +${effectiveQuota.sponsorBonusMbPerYuan}MB/月",
                            fontSize = 13.sp,
                            color = colorScheme.onSurface,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        TextButton(
                            text = "我已了解",
                            onClick = {
                                pendingAfterQuotaClose = false
                                state.quotaDialogShow = false
                            },
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(
                            text = "支持开发",
                            onClick = {
                                pendingAfterQuotaClose = true
                                state.quotaDialogShow = false
                            },
                            colors = ButtonDefaults.textButtonColorsPrimary(),
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            },
        )
    }

    if (state.supportDialogMounted) {
        SupportDialog(
            show = state.supportDialogShow,
            onRequestClose = { state.supportDialogShow = false },
            onDismissFinished = {
                state.supportDialogMounted = false
            },
            secondaryButtonText = "上传赞助证明",
            onSecondaryClick = {
                state.openSponsorUploadDialog()
            },
        )
    }

    if (state.sponsorUploadMounted) {
        OverlayDialog(
            show = state.sponsorUploadShow,
            title = "上传赞助证明",
            onDismissRequest = {
                if (!submittingProof) {
                    state.sponsorUploadShow = false
                }
            },
            onDismissFinished = {
                state.sponsorUploadMounted = false
                if (!submittingProof) {
                    selectedProof = null
                    sponsorNote = ""
                }
            },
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
                        Text(
                            text = "请上传付款记录截图，需清晰包含：金额、时间、订单号。",
                            fontSize = 13.sp,
                            color = colorScheme.onSurfaceVariantSummary,
                            modifier = Modifier.fillMaxWidth(),
                        )

                        val picked = selectedProof
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(colorScheme.secondaryContainer)
                                .clickable(enabled = !submittingProof) {
                                    proofPickerTrigger++
                                }
                                .padding(12.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (picked != null && picked.previewBitmap != null) {
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Image(
                                        bitmap = picked.previewBitmap.asImageBitmap(),
                                        contentDescription = "已选赞助证明截图",
                                        modifier = Modifier
                                            .size(120.dp)
                                            .clip(RoundedCornerShape(10.dp)),
                                        contentScale = ContentScale.Crop,
                                    )
                                    Text(
                                        text = "已选择截图 · 点击更换",
                                        fontSize = 12.sp,
                                        color = colorScheme.primary,
                                    )
                                }
                            } else {
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Add,
                                        contentDescription = "选择赞助证明截图",
                                        tint = colorScheme.primary,
                                        modifier = Modifier.size(28.dp),
                                    )
                                    Text(
                                        text = "点击选择赞助截图",
                                        fontSize = 12.5.sp,
                                        color = colorScheme.onSurface,
                                    )
                                }
                            }
                        }

                        TextField(
                            value = sponsorNote,
                            onValueChange = { if (it.length <= 300) sponsorNote = it },
                            label = "审核备注（可选）",
                            singleLine = false,
                            maxLines = 3,
                            enabled = !submittingProof,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }

                    Spacer(modifier = Modifier.height(2.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        TextButton(
                            text = "取消",
                            onClick = { if (!submittingProof) state.sponsorUploadShow = false },
                            enabled = !submittingProof,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(
                            text = if (submittingProof) "提交中…" else "提交证明",
                            onClick = {
                                val proof = selectedProof ?: return@TextButton
                                val imgBytes = proof.bytes ?: return@TextButton
                                submittingProof = true
                                scope.launch {
                                    val res = withContext(Dispatchers.IO) {
                                        LiveryClient.submitSponsorProof(
                                            imageBytes = imgBytes,
                                            mimeType = proof.mimeType,
                                            fileName = proof.fileName,
                                            note = sponsorNote,
                                        )
                                    }
                                    submittingProof = false
                                    when (res) {
                                        is LiveryClient.Result.Ok -> {
                                            Toast.makeText(
                                                context,
                                                "已提交赞助证明，可在反馈中心查看进度",
                                                Toast.LENGTH_LONG,
                                            ).show()
                                            selectedProof = null
                                            sponsorNote = ""
                                            state.sponsorUploadShow = false
                                            onSubmittedSuccess?.invoke()
                                        }
                                        is LiveryClient.Result.Err -> {
                                            Toast.makeText(context, res.message, Toast.LENGTH_LONG).show()
                                        }
                                    }
                                }
                            },
                            enabled = !submittingProof && selectedProof?.bytes != null,
                            colors = ButtonDefaults.textButtonColorsPrimary(),
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            },
        )
    }

    LiveryPngPickerHost(
        requestTrigger = proofPickerTrigger,
        title = "选择赞助证明截图",
        onPicked = { uri ->
            scope.launch {
                val checked = withContext(Dispatchers.IO) {
                    LiveryStore.readAndValidateSponsorProof(context, uri)
                }
                if (checked.error != null || checked.bytes == null) {
                    Toast.makeText(context, checked.error ?: "截图读取失败", Toast.LENGTH_LONG).show()
                } else {
                    selectedProof = checked
                }
            }
        },
    )
}
