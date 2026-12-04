package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.domain.model.*
import com.example.ui.components.*
import com.example.ui.theme.*
import com.example.ui.viewmodel.DashboardUiState
import com.example.ui.viewmodel.MainViewModel

@Composable
fun BusinessesScreen(
    state: DashboardUiState,
    viewModel: MainViewModel,
    onOpenAgentsHub: () -> Unit
) {
    var activeBusinessId by remember { mutableStateOf<String?>(null) }
    var showCreateBusiness by remember { mutableStateOf(false) }

    val selectedBusiness = activeBusinessId?.let { id -> state.businesses.firstOrNull { it.id == id } }

    if (selectedBusiness != null) {
        BackHandler { activeBusinessId = null }
        BusinessDetailWorkspace(
            business = selectedBusiness,
            state = state,
            viewModel = viewModel,
            onBack = { activeBusinessId = null }
        )
    } else {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.biz_title),
                            style = MaterialTheme.typography.headlineSmall,
                            color = SoftIvory
                        )
                        Spacer(Modifier.height(4.dp))
                        StatusPill(
                            label = stringResource(R.string.biz_isolation_badge),
                            color = EmeraldSuccess,
                            containerColor = EmeraldContainer
                        )
                    }
                    Button(
                        onClick = { showCreateBusiness = true },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = ChampagneGold,
                            contentColor = ObsidianBlack
                        ),
                        modifier = Modifier
                            .testTag("biz_create_btn")
                            .minimumInteractiveComponentSize()
                    ) {
                        Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.biz_add))
                    }
                }
            }

            if (state.businesses.isEmpty()) {
                item {
                    EmptyStateCard(
                        icon = Icons.Outlined.BusinessCenter,
                        message = stringResource(R.string.home_empty_businesses),
                        ctaLabel = stringResource(R.string.biz_add),
                        onCtaClick = { showCreateBusiness = true }
                    )
                }
            } else {
                items(state.businesses, key = { it.id }) { biz ->
                    val agentCount = state.agents.count { it.businessId == biz.id }
                    val openTaskCount = state.tasks.count { it.businessId == biz.id && it.status != TaskStatus.COMPLETED }
                    LuxuryCard(
                        highlighted = state.session.selectedBusinessId == biz.id,
                        onClick = { activeBusinessId = biz.id }
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = biz.name,
                                    style = MaterialTheme.typography.titleLarge,
                                    color = SoftIvory
                                )
                                Text(
                                    text = "${biz.industry} • ${biz.currency}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = ChampagneGold
                                )
                            }
                            StatusPill(
                                label = "ISOLATED",
                                color = EmeraldSuccess,
                                containerColor = EmeraldContainer
                            )
                        }
                        if (biz.description.isNotBlank()) {
                            Spacer(Modifier.height(8.dp))
                            Text(
                                text = biz.description,
                                style = MaterialTheme.typography.bodyMedium,
                                color = SilverText,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Spacer(Modifier.height(10.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                            Text("AI Employees: $agentCount", style = MaterialTheme.typography.labelMedium, color = SilverText)
                            Text("Open Tasks: $openTaskCount", style = MaterialTheme.typography.labelMedium, color = SilverText)
                        }
                    }
                }
            }

            item {
                Spacer(Modifier.height(4.dp))
                OutlinedButton(
                    onClick = onOpenAgentsHub,
                    modifier = Modifier
                        .fillMaxWidth()
                        .minimumInteractiveComponentSize()
                ) {
                    Icon(Icons.Outlined.SmartToy, contentDescription = null, tint = ChampagneGold)
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.more_agents_hub), color = ChampagneGold)
                }
            }
        }
    }

    if (showCreateBusiness) {
        CreateBusinessDialog(
            onDismiss = { showCreateBusiness = false },
            onConfirm = { name, industry, currency, desc ->
                viewModel.createBusiness(name, industry, currency, desc)
                showCreateBusiness = false
            }
        )
    }
}

@Composable
private fun BusinessDetailWorkspace(
    business: Business,
    state: DashboardUiState,
    viewModel: MainViewModel,
    onBack: () -> Unit
) {
    var selectedTab by remember { mutableIntStateOf(0) }
    var showAddTask by remember { mutableStateOf(false) }
    var showAddMember by remember { mutableStateOf(false) }
    var showAddRecord by remember { mutableStateOf(false) }

    val members by viewModel.observeMembersForBusiness(business.id)
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val bizAgents = state.agents.filter { it.businessId == business.id }
    val bizTasks = state.tasks.filter { it.businessId == business.id }
    val bizRecords = state.financialRecords.filter { it.businessId == business.id }
    val bizAudits = state.auditEvents.filter { it.businessId == business.id }

    val tabs = listOf(
        stringResource(R.string.biz_tab_overview),
        stringResource(R.string.biz_tab_agents),
        stringResource(R.string.biz_tab_tasks),
        stringResource(R.string.biz_tab_finance),
        stringResource(R.string.biz_tab_team),
        stringResource(R.string.biz_tab_activity)
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack, modifier = Modifier.minimumInteractiveComponentSize()) {
                Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back", tint = ChampagneGold)
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(business.name, style = MaterialTheme.typography.titleLarge, color = SoftIvory)
                Text("${business.industry} • ${business.currency}", style = MaterialTheme.typography.bodySmall, color = ChampagneGold)
            }
            StatusPill(
                label = "DATA ISOLATED",
                color = EmeraldSuccess,
                containerColor = EmeraldContainer
            )
        }

        ScrollableTabRow(
            selectedTabIndex = selectedTab,
            containerColor = CharcoalDeep,
            contentColor = ChampagneGold,
            edgePadding = 12.dp
        ) {
            tabs.forEachIndexed { idx, label ->
                Tab(
                    selected = selectedTab == idx,
                    onClick = { selectedTab = idx },
                    text = { Text(label) }
                )
            }
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            when (selectedTab) {
                0 -> {
                    item {
                        LuxuryCard(highlighted = true) {
                            Text("Operational Mandate", style = MaterialTheme.typography.titleSmall, color = ChampagneGold)
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = business.description.ifBlank { "No mandate written yet." },
                                style = MaterialTheme.typography.bodyMedium,
                                color = SoftIvory
                            )
                            Spacer(Modifier.height(10.dp))
                            Text(
                                text = "Boundary Policy: Agents and staff inside '${business.name}' cannot access records from other companies. Financial & audit history are protected against cascading deletion.",
                                style = MaterialTheme.typography.bodySmall,
                                color = SilverText
                            )
                            Spacer(Modifier.height(12.dp))
                            OutlinedButton(
                                onClick = {
                                    viewModel.deactivateBusiness(business.id)
                                    onBack()
                                },
                                modifier = Modifier.minimumInteractiveComponentSize()
                            ) {
                                Text("Deactivate Workspace", color = CrimsonError)
                            }
                        }
                    }
                }
                1 -> {
                    if (bizAgents.isEmpty()) {
                        item {
                            EmptyStateCard(
                                icon = Icons.Outlined.SmartToy,
                                message = stringResource(R.string.agent_empty)
                            )
                        }
                    } else {
                        items(bizAgents, key = { it.id }) { agent ->
                            LuxuryCard {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(agent.name, style = MaterialTheme.typography.titleMedium, color = SoftIvory)
                                        Text(agent.role.labelEn, style = MaterialTheme.typography.bodySmall, color = ChampagneGold)
                                    }
                                    Switch(
                                        checked = agent.status == AgentStatus.ACTIVE,
                                        onCheckedChange = { viewModel.toggleAgentStatus(agent.id) }
                                    )
                                }
                            }
                        }
                    }
                }
                2 -> {
                    item {
                        Button(
                            onClick = { showAddTask = true },
                            colors = ButtonDefaults.buttonColors(containerColor = ChampagneGold, contentColor = ObsidianBlack),
                            modifier = Modifier.minimumInteractiveComponentSize()
                        ) {
                            Text(stringResource(R.string.action_new_task))
                        }
                    }
                    if (bizTasks.isEmpty()) {
                        item { EmptyStateCard(icon = Icons.Outlined.TaskAlt, message = stringResource(R.string.home_empty_tasks)) }
                    } else {
                        items(bizTasks, key = { it.id }) { task ->
                            LuxuryCard(onClick = { viewModel.cycleTaskStatus(task) }) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(task.title, style = MaterialTheme.typography.titleMedium, color = SoftIvory)
                                        Text(task.notes.ifBlank { task.priority.name }, style = MaterialTheme.typography.bodySmall, color = MutedSlate)
                                    }
                                    StatusPill(label = task.status.name, color = ChampagneGold, containerColor = GoldContainerDark)
                                }
                            }
                        }
                    }
                }
                3 -> {
                    item {
                        Button(
                            onClick = { showAddRecord = true },
                            colors = ButtonDefaults.buttonColors(containerColor = ChampagneGold, contentColor = ObsidianBlack),
                            modifier = Modifier.minimumInteractiveComponentSize()
                        ) {
                            Text(stringResource(R.string.biz_add_record))
                        }
                    }
                    if (bizRecords.isEmpty()) {
                        item { EmptyStateCard(icon = Icons.Outlined.AccountBalance, message = stringResource(R.string.biz_empty_ledger)) }
                    } else {
                        items(bizRecords, key = { it.id }) { rec ->
                            LuxuryCard {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(rec.title, style = MaterialTheme.typography.titleMedium, color = SoftIvory)
                                        Text("${rec.entryType.name} • ${rec.verifiedSource}", style = MaterialTheme.typography.bodySmall, color = MutedSlate)
                                    }
                                    Text(
                                        text = formatCurrencyCents(rec.amountCents, rec.currency),
                                        style = MaterialTheme.typography.titleMedium,
                                        color = if (rec.entryType == LedgerEntryType.EXPENSE) CrimsonError else EmeraldSuccess
                                    )
                                }
                            }
                        }
                    }
                }
                4 -> {
                    item {
                        Button(
                            onClick = { showAddMember = true },
                            colors = ButtonDefaults.buttonColors(containerColor = ChampagneGold, contentColor = ObsidianBlack),
                            modifier = Modifier.minimumInteractiveComponentSize()
                        ) {
                            Text(stringResource(R.string.biz_add_member))
                        }
                    }
                    if (members.isEmpty()) {
                        item { EmptyStateCard(icon = Icons.Outlined.Group, message = stringResource(R.string.biz_empty_team)) }
                    } else {
                        items(members, key = { it.id }) { mem ->
                            LuxuryCard {
                                Text(mem.fullName, style = MaterialTheme.typography.titleMedium, color = SoftIvory)
                                Text("${mem.role.titleEn} • ${mem.email.ifBlank { "Local Profile" }}", style = MaterialTheme.typography.bodySmall, color = ChampagneGold)
                            }
                        }
                    }
                }
                else -> {
                    if (bizAudits.isEmpty()) {
                        item { EmptyStateCard(icon = Icons.Outlined.History, message = stringResource(R.string.home_empty_activity)) }
                    } else {
                        items(bizAudits, key = { it.id }) { ev ->
                            LuxuryCard {
                                Text(ev.action, style = MaterialTheme.typography.labelLarge, color = ChampagneGold)
                                Text(ev.details, style = MaterialTheme.typography.bodySmall, color = SoftIvory)
                                Text(formatTimestamp(ev.timestamp), style = MaterialTheme.typography.labelSmall, color = MutedSlate)
                            }
                        }
                    }
                }
            }
        }
    }

    if (showAddTask) {
        CreateTaskDialog(
            businesses = listOf(business),
            initialBusinessId = business.id,
            onDismiss = { showAddTask = false },
            onConfirm = { _, title, notes, priority ->
                viewModel.createTask(business.id, null, title, notes, priority)
                showAddTask = false
            }
        )
    }

    if (showAddMember) {
        AddMemberDialog(
            onDismiss = { showAddMember = false },
            onConfirm = { name, email, role, canApprove ->
                viewModel.addBusinessMember(business.id, name, email, role, canApprove)
                showAddMember = false
            }
        )
    }

    if (showAddRecord) {
        AddFinancialRecordDialog(
            currency = business.currency,
            onDismiss = { showAddRecord = false },
            onConfirm = { type, title, amount ->
                viewModel.logFinancialRecord(business.id, type, title, amount, business.currency)
                showAddRecord = false
            }
        )
    }
}

@Composable
fun CreateBusinessDialog(
    onDismiss: () -> Unit,
    onConfirm: (String, String, String, String) -> Unit
) {
    var name by remember { mutableStateOf("") }
    var industry by remember { mutableStateOf("") }
    var currency by remember { mutableStateOf(SupportedCurrency.USD) }
    var currencyMenuExpanded by remember { mutableStateOf(false) }
    var desc by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.biz_add)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text(stringResource(R.string.biz_name_hint)) }, singleLine = true)
                OutlinedTextField(value = industry, onValueChange = { industry = it }, label = { Text(stringResource(R.string.biz_industry_hint)) }, singleLine = true)
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(stringResource(R.string.biz_currency_hint), style = MaterialTheme.typography.labelMedium)
                    Box {
                        OutlinedButton(
                            onClick = { currencyMenuExpanded = true },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("${currency.code} (${currency.symbol})")
                        }
                        DropdownMenu(
                            expanded = currencyMenuExpanded,
                            onDismissRequest = { currencyMenuExpanded = false }
                        ) {
                            SupportedCurrency.entries.forEach { option ->
                                DropdownMenuItem(
                                    text = { Text("${option.code} (${option.symbol})") },
                                    onClick = {
                                        currency = option
                                        currencyMenuExpanded = false
                                    }
                                )
                            }
                        }
                    }
                }
                OutlinedTextField(value = desc, onValueChange = { desc = it }, label = { Text(stringResource(R.string.biz_desc_hint)) })
            }
        },
        confirmButton = {
            Button(onClick = { if (name.isNotBlank()) onConfirm(name, industry, currency.code, desc) }) {
                Text(stringResource(R.string.common_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) }
        }
    )
}

@Composable
fun CreateTaskDialog(
    businesses: List<Business>,
    initialBusinessId: String?,
    onDismiss: () -> Unit,
    onConfirm: (String?, String, String, TaskPriority) -> Unit
) {
    var title by remember { mutableStateOf("") }
    var notes by remember { mutableStateOf("") }
    var selectedBizId by remember { mutableStateOf(initialBusinessId) }
    var priority by remember { mutableStateOf(TaskPriority.MEDIUM) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.action_new_task)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("Task Title") }, singleLine = true)
                OutlinedTextField(value = notes, onValueChange = { notes = it }, label = { Text("Operational Notes") })
                if (businesses.isNotEmpty()) {
                    Text("Scope", style = MaterialTheme.typography.labelMedium, color = ChampagneGold)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        item {
                            FilterChip(
                                selected = selectedBizId == null,
                                onClick = { selectedBizId = null },
                                label = { Text("Personal") }
                            )
                        }
                        items(businesses, key = { it.id }) { biz ->
                            FilterChip(
                                selected = selectedBizId == biz.id,
                                onClick = { selectedBizId = biz.id },
                                label = { Text(biz.name) }
                            )
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    TaskPriority.entries.forEach { p ->
                        FilterChip(
                            selected = priority == p,
                            onClick = { priority = p },
                            label = { Text(p.name) }
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = { if (title.isNotBlank()) onConfirm(selectedBizId, title, notes, priority) }) {
                Text(stringResource(R.string.common_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) }
        }
    )
}

@Composable
private fun AddMemberDialog(
    onDismiss: () -> Unit,
    onConfirm: (String, String, UserRole, Boolean) -> Unit
) {
    var name by remember { mutableStateOf("") }
    var email by remember { mutableStateOf("") }
    var role by remember { mutableStateOf(UserRole.OPERATOR) }
    var canApprove by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.biz_add_member)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Full Name") }, singleLine = true)
                OutlinedTextField(value = email, onValueChange = { email = it }, label = { Text("Email") }, singleLine = true)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(listOf(UserRole.MANAGER, UserRole.OPERATOR, UserRole.VIEWER)) { r ->
                        FilterChip(selected = role == r, onClick = { role = r }, label = { Text(r.titleEn) })
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = canApprove, onCheckedChange = { canApprove = it })
                    Text("Can approve business actions", style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            Button(onClick = { if (name.isNotBlank()) onConfirm(name, email, role, canApprove) }) {
                Text(stringResource(R.string.common_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) }
        }
    )
}

@Composable
private fun AddFinancialRecordDialog(
    currency: String,
    onDismiss: () -> Unit,
    onConfirm: (LedgerEntryType, String, String) -> Unit
) {
    var entryType by remember { mutableStateOf(LedgerEntryType.REVENUE) }
    var title by remember { mutableStateOf("") }
    var amount by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.biz_add_record)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    LedgerEntryType.entries.forEach { t ->
                        FilterChip(selected = entryType == t, onClick = { entryType = t }, label = { Text(t.name) })
                    }
                }
                OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("Description") }, singleLine = true)
                OutlinedTextField(
                    value = amount,
                    onValueChange = { amount = it },
                    label = { Text("Amount ($currency)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true
                )
            }
        },
        confirmButton = {
            Button(onClick = { if (title.isNotBlank() && amount.isNotBlank()) onConfirm(entryType, title, amount) }) {
                Text(stringResource(R.string.common_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) }
        }
    )
}
