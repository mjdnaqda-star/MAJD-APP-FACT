package com.agon.app.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.agon.app.data.*
import com.agon.app.ui.components.*
import com.agon.app.ui.theme.Success
import com.agon.app.ui.theme.Warning
import com.agon.app.viewmodel.AppViewModel

/**
 * شاشة «متابعة العمليات» المركزية الموحدة:
 * تعرض نفس العملية المترابطة عبر جميع الأدوار وفق صلاحية كل دور وعزل البئر،
 * مع التصفية الـ 12 الكاملة وسلسلة المساءلة الكاملة (من أنشأ/راجع/اعتمد/نفّذ/استلم + قبل وبعد).
 */
@Composable
fun OperationsHubScreen(vm: AppViewModel, onNavigate: (String) -> Unit) {
    val s by vm.state.collectAsState()
    var selectedFilter by remember { mutableStateOf(OperationFilter.ALL) }
    var search by remember { mutableStateOf("") }
    var expandedOpId by remember { mutableStateOf<String?>(null) }

    val allScoped = remember(s, vm.role, vm.session?.userId, vm.wellId) {
        vm.centralOperations(OperationFilter.ALL)
    }
    val filtered = remember(allScoped, selectedFilter, search) {
        val byFilter = allScoped.filter { CentralOperations.matchesFilter(it, selectedFilter) }
        val q = search.trim()
        if (q.isBlank()) byFilter
        else byFilter.filter { op ->
            op.operationId.contains(q, ignoreCase = true) ||
                op.voucherNumber.contains(q, ignoreCase = true) ||
                op.operationType.contains(q, ignoreCase = true) ||
                op.beneficiaryName.contains(q, ignoreCase = true) ||
                op.createdByName.contains(q, ignoreCase = true) ||
                op.approvedByName.contains(q, ignoreCase = true) ||
                op.executorNames.any { it.contains(q, ignoreCase = true) }
        }
    }

    val awaitingCount = remember(allScoped, s, vm.role, vm.session?.userId) {
        val uid = vm.session?.userId ?: ""
        allScoped.count { it.isAwaitingActor(s, uid, vm.role) }
    }
    val completedCount = allScoped.count { it.stage == OperationStage.COMPLETED }
    val overdueCount = allScoped.count { it.isOverdue }

    FormScreen(
        "متابعة العمليات الموحدة",
        "طبقة ربط مركزية للعمليات بدون تكرار · محكومة بصلاحية ${vm.role?.label() ?: "-"}"
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            StatCard("العمليات المرئية", allScoped.size.toString(), Icons.Default.Timeline, Modifier.weight(1f))
            StatCard("تنتظر إجراءك", awaitingCount.toString(), Icons.Default.PendingActions, Modifier.weight(1f))
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            StatCard("المكتملة", completedCount.toString(), Icons.Default.CheckCircle, Modifier.weight(1f))
            StatCard("المتأخرة", overdueCount.toString(), Icons.Default.Warning, Modifier.weight(1f))
        }

        AppCard {
            SectionTitle("تصفية العمليات", Icons.Default.FilterList)
            ChipSelector(
                items = OperationFilter.entries.map { it.labelAr },
                selected = selectedFilter.labelAr,
                onSelect = { lbl ->
                    selectedFilter = OperationFilter.entries.first { it.labelAr == lbl }
                },
                modifier = Modifier.testTag("ops_hub_filter_chips")
            )
            AppTextField(
                value = search,
                onValueChange = { search = it },
                label = "بحث برقم العملية / السند / المستفيد / المنشئ / المنفّذ",
                modifier = Modifier.testTag("ops_hub_search"),
                icon = Icons.Default.Search
            )
        }

        SectionTitle("النتائج (${filtered.size})", Icons.Default.ListAlt)
        if (filtered.isEmpty()) {
            EmptyState("لا توجد عمليات مطابقة للتصفية ضمن صلاحيات دورك حالياً.", Icons.Default.Timeline)
        } else {
            filtered.forEach { op ->
                val stageColor = when (op.stage) {
                    OperationStage.COMPLETED -> Success
                    OperationStage.REJECTED, OperationStage.CANCELLED -> MaterialTheme.colorScheme.error
                    OperationStage.PUMPING_ACTIVE, OperationStage.TRANSFERRED_TO_PUMPING -> MaterialTheme.colorScheme.primary
                    else -> Warning
                }
                AppCard(modifier = Modifier.testTag("op_card_${op.operationId}")) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                "${op.operationType} · ${op.voucherNumber.ifBlank { op.operationId }}",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.primary
                            )
                            Text(
                                "معرّف الربط: ${op.operationId}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            StatusChip(op.stage.labelAr, stageColor)
                            if (op.isOverdue) {
                                StatusChip("عملية متأخرة", MaterialTheme.colorScheme.error)
                            }
                        }
                    }

                    if (op.beneficiaryName.isNotBlank()) {
                        InfoRow("المستفيد / الطرف", op.beneficiaryName)
                    }
                    InfoRow(
                        "المنشئ",
                        "${op.createdByName.ifBlank { "-" }} (${op.creatorRole?.label() ?: "مستخدم"})"
                    )
                    if (op.reviewedByName.isNotBlank() && op.reviewedBy != op.approvedBy) {
                        InfoRow("المراجع", op.reviewedByName)
                    }
                    if (op.approvedByName.isNotBlank()) {
                        InfoRow("المعتمد الأول", op.approvedByName)
                    }
                    if (op.coApprovedByName.isNotBlank()) {
                        InfoRow("التوقيع الثاني", op.coApprovedByName)
                    }
                    if (op.executorNames.isNotEmpty()) {
                        InfoRow("المنفّذون", op.executorNames.joinToString("، "))
                    }
                    if (op.receivedByName.isNotBlank()) {
                        InfoRow("المستلم المخزني", op.receivedByName)
                    }
                    if (op.isWaterSale || op.isPurchase) {
                        InfoRow(
                            "الكمية (أصل / منفذ / متبقي)",
                            "${op.originalQty} / ${op.executedQty} / ${op.remainingQty} ${op.unit}"
                        )
                    }
                    if (op.isWaterSale && op.deliveredQty > 0) {
                        InfoRow("المسلّم للمستفيد", "${op.deliveredQty} ${op.unit}")
                    }
                    if (op.isConsolidated) {
                        InfoRow("الأثر المالي", "مُرحّل إلى السند الأصلي (بدون تكرار)", valueColor = MaterialTheme.colorScheme.primary)
                    } else if (op.amount > 0L) {
                        InfoRow(
                            "المبلغ / المدفوع / المتبقي",
                            "${formatMoney(op.amount)} / ${formatMoney(op.paidAmount)} / ${formatMoney(op.remainingAmount)} ${op.currency.code()}"
                        )
                    }
                    InfoRow("الحالة التشغيلية", op.statusLabel)
                    InfoRow("تاريخ الإنشاء", formatTime(op.createdAt))
                    InfoRow(
                        "المسؤول عن المرحلة التالية",
                        op.nextResponsibleRole?.label() ?: "لا يوجد (عملية منتهية)",
                        valueColor = if (op.nextResponsibleRole != null) MaterialTheme.colorScheme.primary else Success
                    )

                    val isExpanded = expandedOpId == op.operationId
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = { expandedOpId = if (isExpanded) null else op.operationId },
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                        ) {
                            Icon(if (isExpanded) Icons.Default.ExpandLess else Icons.Default.History, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(if (isExpanded) "إخفاء التسلسل" else "تسلسل المراحل (${op.transitions.size})")
                        }
                        if (op.voucherId != null && vm.canNavigate(Routes.VOUCHER_DETAIL)) {
                            Button(
                                onClick = {
                                    vm.selectVoucher(op.voucherId)
                                    onNavigate(Routes.VOUCHER_DETAIL)
                                },
                                modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                            ) {
                                Text("تفاصيل السند")
                                Spacer(Modifier.width(4.dp))
                                Icon(Icons.AutoMirrored.Filled.ArrowForward, null, Modifier.size(18.dp))
                            }
                        }
                    }

                    if (isExpanded) {
                        HorizontalDivider(Modifier.padding(vertical = 4.dp))
                        SectionTitle("سجل الانتقالات والمساءلة", Icons.Default.Timeline)
                        if (op.transitions.isEmpty()) {
                            Text("لا توجد انتقالات إضافية مسجلة بعد.", style = MaterialTheme.typography.bodySmall)
                        } else {
                            op.transitions.forEach { t ->
                                AppCard {
                                    InfoRow(t.title, formatTime(t.at))
                                    InfoRow("المنفّذ / الدور", "${t.actorName.ifBlank { "-" }} · ${t.actorRole?.label() ?: "-"}")
                                    InfoRow("الانتقال", "${t.fromStage} ← ${t.toStage}")
                                    if (t.qtyBefore != null && t.qtyAfter != null) {
                                        InfoRow("الكمية قبل / بعد", "${t.qtyBefore} ← ${t.qtyAfter}")
                                    }
                                    if (t.detail.isNotBlank()) {
                                        Text(t.detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
