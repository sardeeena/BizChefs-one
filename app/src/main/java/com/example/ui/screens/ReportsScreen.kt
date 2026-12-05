package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.domain.model.*
import com.example.ui.components.*
import com.example.ui.theme.BrandGold
import com.example.ui.theme.BrandGoldInk
import com.example.ui.theme.bizChefs
import com.example.ui.viewmodel.DashboardUiState

@Composable
fun ReportsScreen(
    state: DashboardUiState,
    onSelectBusiness: (String?) -> Unit,
    onLogFinancialRecord: (String, LedgerEntryType, String, String, String) -> Unit,
    onCreateBusiness: (String, String, String, String) -> Unit
) {
    val palette = MaterialTheme.bizChefs
    var selectedPeriod by rememberSaveable { mutableStateOf(PerformancePeriod.THIS_MONTH) }
    var showLogEntry by remember { mutableStateOf(false) }
    var showCreateBusiness by remember { mutableStateOf(false) }

    val groupedByCurrency = remember(state.scopedRecords) {
        state.scopedRecords.groupBy { it.currency }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.background),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.reports_title),
                        style = MaterialTheme.typography.headlineSmall,
                        color = palette.textPrimary
                    )
                    Text(
                        text = stringResource(R.string.reports_subtitle),
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textSecondary
                    )
                }
                Button(
                    onClick = {
                        if (state.businesses.isEmpty()) showCreateBusiness = true else showLogEntry = true
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = BrandGold,
                        contentColor = BrandGoldInk
                    ),
                    modifier = Modifier
                        .testTag("reports_add_record_btn")
                        .minimumInteractiveComponentSize()
                ) {
                    Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.biz_add_record))
                }
            }
        }

        if (state.businesses.isNotEmpty()) {
            item {
                BusinessScopeSelector(
                    businesses = state.businesses,
                    selectedBusinessId = state.session.selectedBusinessId,
                    allBusinessesLabel = stringResource(R.string.home_all_businesses),
                    onSelect = onSelectBusiness
                )
            }
        }

        item {
            BusinessPerformanceChartCard(
                records = state.scopedRecords,
                selectedPeriod = selectedPeriod,
                onSelectPeriod = { selectedPeriod = it },
                onLogEntryClick = {
                    if (state.businesses.isEmpty()) showCreateBusiness = true else showLogEntry = true
                }
            )
        }

        item {
            SectionHeader(title = stringResource(R.string.reports_ledger_totals))
        }

        if (groupedByCurrency.isEmpty()) {
            item {
                EmptyStateCard(
                    icon = Icons.Outlined.AccountBalance,
                    message = stringResource(R.string.home_empty_performance),
                    ctaLabel = if (state.businesses.isEmpty()) {
                        stringResource(R.string.action_new_business)
                    } else {
                        stringResource(R.string.biz_add_record)
                    },
                    onCtaClick = {
                        if (state.businesses.isEmpty()) showCreateBusiness = true else showLogEntry = true
                    }
                )
            }
        } else {
            items(groupedByCurrency.entries.toList(), key = { it.key }) { (currency, entries) ->
                val revenue = entries
                    .filter { it.entryType == LedgerEntryType.REVENUE || it.entryType == LedgerEntryType.INVOICE }
                    .sumOf { it.amountCents }
                val expense = entries
                    .filter { it.entryType == LedgerEntryType.EXPENSE }
                    .sumOf { it.amountCents }
                val net = revenue - expense

                LuxuryCard(highlighted = true) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = stringResource(R.string.reports_verified_currency, currency),
                            style = MaterialTheme.typography.titleMedium,
                            color = palette.gold
                        )
                        StatusPill(
                            label = "${entries.size}",
                            color = palette.cobalt,
                            containerColor = palette.cobaltContainer
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    ReportAmountRow(
                        label = stringResource(R.string.reports_revenue_label),
                        amount = formatCurrencyCents(revenue, currency),
                        color = palette.emerald
                    )
                    Spacer(Modifier.height(6.dp))
                    ReportAmountRow(
                        label = stringResource(R.string.reports_expense_label),
                        amount = formatCurrencyCents(expense, currency),
                        color = palette.crimson
                    )
                    HorizontalDivider(
                        modifier = Modifier.padding(vertical = 8.dp),
                        color = palette.border
                    )
                    ReportAmountRow(
                        label = stringResource(R.string.reports_net_label),
                        amount = formatCurrencyCents(net, currency),
                        color = if (net >= 0) palette.emerald else palette.crimson
                    )
                }
            }
        }

        if (state.scopedRecords.isNotEmpty()) {
            item {
                SectionHeader(title = stringResource(R.string.reports_recent_entries))
            }
            items(state.scopedRecords.take(20), key = { it.id }) { rec ->
                val bizName = state.businesses.firstOrNull { it.id == rec.businessId }?.name ?: ""
                LuxuryCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(rec.title, style = MaterialTheme.typography.titleMedium, color = palette.textPrimary)
                            Text(
                                text = listOfNotNull(
                                    bizName.takeIf { it.isNotBlank() },
                                    rec.entryType.name,
                                    formatTimestamp(rec.recordedAt)
                                ).joinToString(" • "),
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.textSecondary
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = formatCurrencyCents(rec.amountCents, rec.currency),
                            style = MaterialTheme.typography.titleMedium,
                            color = if (rec.entryType == LedgerEntryType.EXPENSE) palette.crimson else palette.emerald
                        )
                    }
                }
            }
        }

        item {
            SectionHeader(title = stringResource(R.string.home_section_activity))
            Spacer(Modifier.height(8.dp))
            if (state.scopedAuditEvents.isEmpty()) {
                EmptyStateCard(
                    icon = Icons.Outlined.History,
                    message = stringResource(R.string.home_empty_activity)
                )
            } else {
                LuxuryCard {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        state.scopedAuditEvents.take(6).forEach { ev ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.Top
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(ev.action, style = MaterialTheme.typography.labelLarge, color = palette.textPrimary)
                                    Text(ev.details, style = MaterialTheme.typography.bodySmall, color = palette.textSecondary)
                                }
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = formatTimestamp(ev.timestamp),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = palette.gold
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showLogEntry && state.businesses.isNotEmpty()) {
        val targetBiz = state.selectedBusiness ?: state.businesses.first()
        AddFinancialRecordDialog(
            currency = targetBiz.currency,
            onDismiss = { showLogEntry = false },
            onConfirm = { type, title, amount ->
                onLogFinancialRecord(targetBiz.id, type, title, amount, targetBiz.currency)
                showLogEntry = false
            }
        )
    }

    if (showCreateBusiness) {
        CreateBusinessDialog(
            onDismiss = { showCreateBusiness = false },
            onConfirm = { name, industry, currency, desc ->
                onCreateBusiness(name, industry, currency, desc)
                showCreateBusiness = false
            }
        )
    }
}

@Composable
private fun ReportAmountRow(
    label: String,
    amount: String,
    color: androidx.compose.ui.graphics.Color
) {
    val palette = MaterialTheme.bizChefs
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = palette.textSecondary)
        Text(amount, style = MaterialTheme.typography.titleMedium, color = color)
    }
}
