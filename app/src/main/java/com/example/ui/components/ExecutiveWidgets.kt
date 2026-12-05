package com.example.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.outlined.ShowChart
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.domain.model.AppLanguage
import com.example.domain.model.FinancialRecord
import com.example.domain.model.LedgerEntryType
import com.example.domain.model.SupportedCurrency
import com.example.domain.model.ThemeMode
import com.example.ui.theme.BrandGold
import com.example.ui.theme.BrandGoldBright
import com.example.ui.theme.BrandGoldDeep
import com.example.ui.theme.bizChefs
import java.math.BigDecimal
import java.math.RoundingMode
import java.util.Calendar
import java.util.Locale

enum class PerformancePeriod {
    THIS_WEEK,
    THIS_MONTH,
    ALL_TIME
}

@Composable
fun BizChefsChefHatLogo(
    modifier: Modifier = Modifier,
    size: Dp = 42.dp,
    tint: Color = MaterialTheme.bizChefs.gold
) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val strokeWidth = w * 0.065f

        val hatOutline = Path().apply {
            moveTo(w * 0.27f, h * 0.63f)
            lineTo(w * 0.27f, h * 0.56f)
            cubicTo(
                w * 0.10f, h * 0.52f,
                w * 0.11f, h * 0.25f,
                w * 0.31f, h * 0.27f
            )
            cubicTo(
                w * 0.36f, h * 0.11f,
                w * 0.64f, h * 0.11f,
                w * 0.69f, h * 0.27f
            )
            cubicTo(
                w * 0.89f, h * 0.25f,
                w * 0.90f, h * 0.52f,
                w * 0.73f, h * 0.56f
            )
            lineTo(w * 0.73f, h * 0.63f)
            close()
        }
        drawPath(
            path = hatOutline,
            color = tint,
            style = Stroke(width = strokeWidth, cap = StrokeCap.Round, join = StrokeJoin.Round)
        )

        // Subtle inner crown accent + horizontal band lines
        drawLine(
            color = tint.copy(alpha = 0.78f),
            start = Offset(w * 0.38f, h * 0.41f),
            end = Offset(w * 0.38f, h * 0.54f),
            strokeWidth = strokeWidth * 0.75f,
            cap = StrokeCap.Round
        )
        drawLine(
            color = tint.copy(alpha = 0.78f),
            start = Offset(w * 0.50f, h * 0.38f),
            end = Offset(w * 0.50f, h * 0.54f),
            strokeWidth = strokeWidth * 0.75f,
            cap = StrokeCap.Round
        )
        drawLine(
            color = tint.copy(alpha = 0.78f),
            start = Offset(w * 0.62f, h * 0.41f),
            end = Offset(w * 0.62f, h * 0.54f),
            strokeWidth = strokeWidth * 0.75f,
            cap = StrokeCap.Round
        )

        val bandRect = Path().apply {
            moveTo(w * 0.27f, h * 0.72f)
            lineTo(w * 0.73f, h * 0.72f)
            lineTo(w * 0.73f, h * 0.84f)
            quadraticTo(w * 0.50f, h * 0.88f, w * 0.27f, h * 0.84f)
            close()
        }
        drawPath(
            path = bandRect,
            color = tint,
            style = Stroke(width = strokeWidth, cap = StrokeCap.Round, join = StrokeJoin.Round)
        )
    }
}

@Composable
fun HomeTopBar(
    ownerName: String,
    unreadNotificationCount: Int,
    currentThemeMode: ThemeMode,
    currentLanguage: AppLanguage,
    onOpenNotifications: () -> Unit,
    onSelectThemeMode: (ThemeMode) -> Unit,
    onSelectLanguage: (AppLanguage) -> Unit,
    onOpenSettings: () -> Unit,
    onLockSession: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = MaterialTheme.bizChefs
    var accountMenuExpanded by remember { mutableStateOf(false) }

    val initials = remember(ownerName) {
        val clean = ownerName.trim()
        if (clean.isEmpty()) "BC"
        else clean.split(" ")
            .filter { it.isNotBlank() }
            .take(2)
            .joinToString("") { it.first().uppercaseChar().toString() }
            .ifBlank { "BC" }
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.weight(1f)
        ) {
            BizChefsChefHatLogo(size = 40.dp)
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = buildAnnotatedString {
                        withStyle(SpanStyle(color = palette.textPrimary, fontWeight = FontWeight.Bold)) {
                            append(stringResource(R.string.brand_name))
                            append(" ")
                        }
                        withStyle(SpanStyle(color = palette.gold, fontWeight = FontWeight.Bold)) {
                            append("One")
                        }
                    },
                    style = MaterialTheme.typography.headlineSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = stringResource(R.string.brand_tagline_short),
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                IconButton(
                    onClick = onOpenNotifications,
                    modifier = Modifier
                        .testTag("home_notifications_btn")
                        .minimumInteractiveComponentSize()
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Notifications,
                        contentDescription = stringResource(R.string.home_section_notifications),
                        tint = palette.textPrimary,
                        modifier = Modifier.size(24.dp)
                    )
                }
                if (unreadNotificationCount > 0) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(top = 6.dp, end = 6.dp)
                            .defaultMinSize(minWidth = 18.dp, minHeight = 18.dp)
                            .clip(CircleShape)
                            .background(palette.crimson)
                            .padding(horizontal = 4.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = if (unreadNotificationCount > 99) "99+" else unreadNotificationCount.toString(),
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                            color = Color.White,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            Box {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .clip(RoundedCornerShape(24.dp))
                        .clickable { accountMenuExpanded = true }
                        .minimumInteractiveComponentSize()
                        .padding(horizontal = 4.dp, vertical = 4.dp)
                        .testTag("home_profile_menu_btn")
                ) {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(palette.goldContainer)
                            .border(1.5.dp, palette.gold, CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = initials,
                            style = MaterialTheme.typography.labelLarge,
                            color = palette.gold,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Icon(
                        imageVector = Icons.Outlined.KeyboardArrowDown,
                        contentDescription = stringResource(R.string.more_profile),
                        tint = palette.textSecondary,
                        modifier = Modifier.size(18.dp)
                    )
                }

                DropdownMenu(
                    expanded = accountMenuExpanded,
                    onDismissRequest = { accountMenuExpanded = false },
                    containerColor = palette.card
                ) {
                    DropdownMenuItem(
                        text = {
                            val nextTheme = when (currentThemeMode) {
                                ThemeMode.SYSTEM -> ThemeMode.LIGHT
                                ThemeMode.LIGHT -> ThemeMode.DARK
                                ThemeMode.DARK -> ThemeMode.SYSTEM
                            }
                            Text(
                                text = "${stringResource(R.string.settings_theme_label)}: ${
                                    when (nextTheme) {
                                        ThemeMode.LIGHT -> stringResource(R.string.theme_light)
                                        ThemeMode.DARK -> stringResource(R.string.theme_dark)
                                        ThemeMode.SYSTEM -> stringResource(R.string.theme_system)
                                    }
                                }",
                                color = palette.textPrimary
                            )
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = if (palette.isDark) Icons.Outlined.LightMode else Icons.Outlined.DarkMode,
                                contentDescription = null,
                                tint = palette.gold
                            )
                        },
                        onClick = {
                            val nextTheme = when (currentThemeMode) {
                                ThemeMode.SYSTEM -> ThemeMode.LIGHT
                                ThemeMode.LIGHT -> ThemeMode.DARK
                                ThemeMode.DARK -> ThemeMode.SYSTEM
                            }
                            onSelectThemeMode(nextTheme)
                            accountMenuExpanded = false
                        }
                    )
                    DropdownMenuItem(
                        text = {
                            val nextLang = if (currentLanguage == AppLanguage.ENGLISH) AppLanguage.ARABIC else AppLanguage.ENGLISH
                            Text(nextLang.displayLabel, color = palette.textPrimary)
                        },
                        leadingIcon = {
                            Icon(Icons.Outlined.Translate, contentDescription = null, tint = palette.gold)
                        },
                        onClick = {
                            val nextLang = if (currentLanguage == AppLanguage.ENGLISH) AppLanguage.ARABIC else AppLanguage.ENGLISH
                            onSelectLanguage(nextLang)
                            accountMenuExpanded = false
                        }
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.nav_settings), color = palette.textPrimary) },
                        leadingIcon = {
                            Icon(Icons.Outlined.Settings, contentDescription = null, tint = palette.textSecondary)
                        },
                        onClick = {
                            accountMenuExpanded = false
                            onOpenSettings()
                        }
                    )
                    HorizontalDivider(color = palette.border)
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.auth_sign_out), color = palette.crimson) },
                        leadingIcon = {
                            Icon(Icons.Outlined.Lock, contentDescription = null, tint = palette.crimson)
                        },
                        onClick = {
                            accountMenuExpanded = false
                            onLockSession()
                        }
                    )
                }
            }
        }
    }
}

@Composable
fun WelcomeHeroBanner(
    ownerName: String,
    onOpenAssistant: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = MaterialTheme.bizChefs
    val shape = MaterialTheme.shapes.large
    val greeting = if (ownerName.isNotBlank()) {
        stringResource(R.string.home_welcome_named, ownerName.trim().split(" ").first())
    } else {
        stringResource(R.string.home_welcome_chef)
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .then(
                if (!palette.isDark) {
                    Modifier.shadow(
                        elevation = 4.dp,
                        shape = shape,
                        ambientColor = Color.Black.copy(alpha = 0.06f),
                        spotColor = Color.Black.copy(alpha = 0.08f)
                    )
                } else Modifier
            )
            .clip(shape)
            .background(palette.card)
            .border(1.dp, palette.border, shape)
            .clickable(onClick = onOpenAssistant)
            .testTag("home_open_assistant_btn")
    ) {
        Image(
            painter = painterResource(id = R.drawable.img_bizchefs_hero_1796335504808),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            alpha = if (palette.isDark) 0.55f else 0.34f,
            modifier = Modifier.matchParentSize()
        )
        Box(
            modifier = Modifier
                .matchParentSize()
                .background(
                    Brush.horizontalGradient(
                        colors = if (palette.isDark) {
                            listOf(
                                palette.card.copy(alpha = 0.94f),
                                palette.card.copy(alpha = 0.72f),
                                palette.card.copy(alpha = 0.35f)
                            )
                        } else {
                            listOf(
                                palette.card.copy(alpha = 0.96f),
                                palette.card.copy(alpha = 0.85f),
                                palette.goldContainer.copy(alpha = 0.45f)
                            )
                        }
                    )
                )
        )

        // Signature curved lower gold ribbon matching the reference banner
        Canvas(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(22.dp)
        ) {
            val w = size.width
            val h = size.height
            val goldRibbon = Path().apply {
                moveTo(0f, h * 0.92f)
                cubicTo(
                    w * 0.42f, h * 1.0f,
                    w * 0.74f, h * 0.72f,
                    w, h * 0.05f
                )
                lineTo(w, h)
                lineTo(0f, h)
                close()
            }
            drawPath(
                path = goldRibbon,
                brush = Brush.horizontalGradient(
                    colors = listOf(
                        BrandGold.copy(alpha = 0.08f),
                        BrandGold.copy(alpha = 0.55f),
                        BrandGoldBright
                    )
                )
            )
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 20.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = greeting,
                    style = MaterialTheme.typography.headlineMedium,
                    color = palette.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = stringResource(R.string.home_welcome_overview_subtitle),
                    style = MaterialTheme.typography.bodyMedium,
                    color = palette.textSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.width(12.dp))
            Surface(
                shape = RoundedCornerShape(50),
                color = palette.goldContainer,
                border = androidx.compose.foundation.BorderStroke(1.dp, palette.goldHairline)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.AutoAwesome,
                        contentDescription = null,
                        tint = palette.gold,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = stringResource(R.string.nav_assistant),
                        style = MaterialTheme.typography.labelLarge,
                        color = palette.gold
                    )
                }
            }
        }
    }
}

@Composable
fun SummaryMetricCard(
    title: String,
    value: String,
    subLabel: String,
    icon: ImageVector,
    iconTint: Color,
    iconBackground: Color,
    subLabelColor: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    testTag: String? = null
) {
    val palette = MaterialTheme.bizChefs
    LuxuryCard(
        modifier = modifier
            .heightIn(min = 128.dp)
            .then(if (testTag != null) Modifier.testTag(testTag) else Modifier),
        onClick = onClick,
        contentPadding = PaddingValues(14.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(iconBackground),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = iconTint,
                    modifier = Modifier.size(20.dp)
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = value,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = palette.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        Spacer(Modifier.height(14.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = subLabel,
                style = MaterialTheme.typography.labelMedium,
                color = subLabelColor,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Box(
                modifier = Modifier
                    .size(24.dp)
                    .clip(CircleShape)
                    .background(palette.elevated)
                    .border(1.dp, palette.border, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                    contentDescription = null,
                    tint = palette.cobalt,
                    modifier = Modifier.size(16.dp)
                )
            }
        }
    }
}

private data class ChartPoint(
    val label: String,
    val amountMajor: Float
)

@Composable
fun BusinessPerformanceChartCard(
    records: List<FinancialRecord>,
    selectedPeriod: PerformancePeriod,
    onSelectPeriod: (PerformancePeriod) -> Unit,
    onLogEntryClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = MaterialTheme.bizChefs
    var periodMenuOpen by remember { mutableStateOf(false) }

    val periodLabel = when (selectedPeriod) {
        PerformancePeriod.THIS_WEEK -> stringResource(R.string.period_this_week)
        PerformancePeriod.THIS_MONTH -> stringResource(R.string.period_this_month)
        PerformancePeriod.ALL_TIME -> stringResource(R.string.period_all_time)
    }

    val dayLabels = listOf(
        stringResource(R.string.day_mon),
        stringResource(R.string.day_tue),
        stringResource(R.string.day_wed),
        stringResource(R.string.day_thu),
        stringResource(R.string.day_fri),
        stringResource(R.string.day_sat),
        stringResource(R.string.day_sun)
    )
    val chartPoints = remember(records, selectedPeriod, dayLabels) {
        buildPerformanceSeries(records, selectedPeriod, dayLabels)
    }
    val hasRevenueData = remember(chartPoints) { chartPoints.any { it.amountMajor > 0f } }
    val primaryCurrency = remember(records) { records.firstOrNull()?.currency ?: "USD" }

    LuxuryCard(modifier = modifier, contentPadding = PaddingValues(16.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.weight(1f)
            ) {
                Icon(
                    imageVector = Icons.Outlined.BarChart,
                    contentDescription = null,
                    tint = if (palette.isDark) palette.gold else palette.cobalt,
                    modifier = Modifier.size(20.dp)
                )
                Text(
                    text = stringResource(R.string.home_section_performance),
                    style = MaterialTheme.typography.titleMedium,
                    color = palette.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Box {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = palette.elevated,
                    border = androidx.compose.foundation.BorderStroke(1.dp, palette.border),
                    modifier = Modifier
                        .clickable { periodMenuOpen = true }
                        .minimumInteractiveComponentSize()
                        .testTag("chart_period_selector")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = periodLabel,
                            style = MaterialTheme.typography.labelMedium,
                            color = palette.textPrimary
                        )
                        Icon(
                            imageVector = Icons.Outlined.KeyboardArrowDown,
                            contentDescription = null,
                            tint = palette.textSecondary,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
                DropdownMenu(
                    expanded = periodMenuOpen,
                    onDismissRequest = { periodMenuOpen = false },
                    containerColor = palette.card
                ) {
                    PerformancePeriod.entries.forEach { period ->
                        val label = when (period) {
                            PerformancePeriod.THIS_WEEK -> stringResource(R.string.period_this_week)
                            PerformancePeriod.THIS_MONTH -> stringResource(R.string.period_this_month)
                            PerformancePeriod.ALL_TIME -> stringResource(R.string.period_all_time)
                        }
                        DropdownMenuItem(
                            text = { Text(label, color = palette.textPrimary) },
                            onClick = {
                                onSelectPeriod(period)
                                periodMenuOpen = false
                            }
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(14.dp))

        if (!hasRevenueData) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(146.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(palette.elevated.copy(alpha = 0.65f))
                    .border(1.dp, palette.border, RoundedCornerShape(12.dp))
                    .padding(16.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Outlined.ShowChart,
                        contentDescription = null,
                        tint = palette.gold,
                        modifier = Modifier.size(28.dp)
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = stringResource(R.string.home_chart_empty_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textSecondary,
                        textAlign = TextAlign.Center
                    )
                    Spacer(Modifier.height(6.dp))
                    TextButton(onClick = onLogEntryClick) {
                        Text(stringResource(R.string.biz_add_record), color = palette.gold)
                    }
                }
            }
        } else {
            val maxVal = (chartPoints.maxOfOrNull { it.amountMajor } ?: 1f).coerceAtLeast(1f)
            val tickStep = niceChartStep(maxVal)
            val topY = (tickStep * 3f).coerceAtLeast(maxVal)
            val gridColor = palette.border
            val goldStroke = palette.gold

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(136.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(
                    modifier = Modifier
                        .width(44.dp)
                        .fillMaxHeight()
                        .padding(bottom = 8.dp),
                    verticalArrangement = Arrangement.SpaceBetween,
                    horizontalAlignment = Alignment.End
                ) {
                    listOf(topY, tickStep * 2f, tickStep, 0f).forEach { tick ->
                        Text(
                            text = formatCompactAxisNumber(tick),
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.textMuted,
                            maxLines = 1
                        )
                    }
                }
                Spacer(Modifier.width(8.dp))
                Canvas(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .padding(vertical = 8.dp)
                ) {
                    val w = size.width
                    val h = size.height
                    val rows = 3
                    for (i in 0..rows) {
                        val y = h * (i.toFloat() / rows)
                        drawLine(
                            color = gridColor,
                            start = Offset(0f, y),
                            end = Offset(w, y),
                            strokeWidth = 1.dp.toPx()
                        )
                    }

                    val count = chartPoints.size
                    val stepX = if (count > 1) w / (count - 1).toFloat() else w
                    val coords = chartPoints.mapIndexed { idx, pt ->
                        val x = if (count > 1) idx * stepX else w / 2f
                        val ratio = (pt.amountMajor / topY).coerceIn(0f, 1f)
                        val y = h - (ratio * h)
                        Offset(x, y)
                    }

                    if (coords.size >= 2) {
                        val linePath = Path().apply {
                            moveTo(coords.first().x, coords.first().y)
                            for (i in 0 until coords.lastIndex) {
                                val p0 = coords[i]
                                val p1 = coords[i + 1]
                                val cx = (p0.x + p1.x) / 2f
                                cubicTo(cx, p0.y, cx, p1.y, p1.x, p1.y)
                            }
                        }
                        val fillPath = Path().apply {
                            addPath(linePath)
                            lineTo(coords.last().x, h)
                            lineTo(coords.first().x, h)
                            close()
                        }
                        drawPath(
                            path = fillPath,
                            brush = Brush.verticalGradient(
                                colors = listOf(
                                    goldStroke.copy(alpha = if (palette.isDark) 0.34f else 0.28f),
                                    goldStroke.copy(alpha = 0.02f)
                                ),
                                startY = 0f,
                                endY = h
                            )
                        )
                        drawPath(
                            path = linePath,
                            color = goldStroke,
                            style = Stroke(width = 2.8.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                        )
                    }

                    coords.forEach { pt ->
                        drawCircle(
                            color = goldStroke.copy(alpha = 0.28f),
                            radius = 6.5.dp.toPx(),
                            center = pt
                        )
                        drawCircle(
                            color = goldStroke,
                            radius = 3.8.dp.toPx(),
                            center = pt
                        )
                    }
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 52.dp),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                chartPoints.forEach { pt ->
                    Text(
                        text = pt.label,
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.textSecondary,
                        maxLines = 1
                    )
                }
            }

            Spacer(Modifier.height(6.dp))
            Text(
                text = stringResource(R.string.home_chart_verified_caption, primaryCurrency),
                style = MaterialTheme.typography.labelSmall,
                color = palette.textMuted
            )
        }
    }
}

@Composable
fun QuickActionTile(
    label: String,
    icon: ImageVector,
    iconTint: Color,
    iconBackground: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    testTag: String? = null
) {
    val palette = MaterialTheme.bizChefs
    val shape = RoundedCornerShape(16.dp)
    Surface(
        modifier = modifier
            .defaultMinSize(minHeight = 96.dp)
            .clip(shape)
            .border(1.dp, palette.border, shape)
            .clickable(onClick = onClick)
            .then(if (testTag != null) Modifier.testTag(testTag) else Modifier),
        color = palette.card,
        shape = shape
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .clip(CircleShape)
                    .background(iconBackground),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = iconTint,
                    modifier = Modifier.size(20.dp)
                )
            }
            Spacer(Modifier.height(8.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = palette.textPrimary,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

private fun buildPerformanceSeries(
    records: List<FinancialRecord>,
    period: PerformancePeriod,
    dayLabels: List<String>
): List<ChartPoint> {
    val revenueEntries = records.filter {
        it.entryType == LedgerEntryType.REVENUE || it.entryType == LedgerEntryType.INVOICE
    }
    if (revenueEntries.isEmpty()) return emptyList()

    val cutoffMs = when (period) {
        PerformancePeriod.THIS_WEEK -> System.currentTimeMillis() - 7L * 24L * 3_600_000L
        PerformancePeriod.THIS_MONTH -> System.currentTimeMillis() - 30L * 24L * 3_600_000L
        PerformancePeriod.ALL_TIME -> 0L
    }
    val scoped = revenueEntries.filter { it.recordedAt >= cutoffMs }
    if (scoped.isEmpty()) return emptyList()

    val dayOrder = listOf(
        Calendar.MONDAY to (dayLabels.getOrNull(0) ?: "Mon"),
        Calendar.TUESDAY to (dayLabels.getOrNull(1) ?: "Tue"),
        Calendar.WEDNESDAY to (dayLabels.getOrNull(2) ?: "Wed"),
        Calendar.THURSDAY to (dayLabels.getOrNull(3) ?: "Thu"),
        Calendar.FRIDAY to (dayLabels.getOrNull(4) ?: "Fri"),
        Calendar.SATURDAY to (dayLabels.getOrNull(5) ?: "Sat"),
        Calendar.SUNDAY to (dayLabels.getOrNull(6) ?: "Sun")
    )
    val sumsByDay = mutableMapOf<Int, BigDecimal>()
    val cal = Calendar.getInstance()
    scoped.forEach { rec ->
        cal.timeInMillis = rec.recordedAt
        val dow = cal.get(Calendar.DAY_OF_WEEK)
        val digits = SupportedCurrency.minorDigitsFor(rec.currency)
        val major = BigDecimal.valueOf(rec.amountCents, digits)
        sumsByDay[dow] = (sumsByDay[dow] ?: BigDecimal.ZERO).add(major)
    }
    return dayOrder.map { (dow, shortName) ->
        ChartPoint(
            label = shortName,
            amountMajor = (sumsByDay[dow] ?: BigDecimal.ZERO).setScale(2, RoundingMode.HALF_UP).toFloat()
        )
    }
}

private fun niceChartStep(maxVal: Float): Float {
    val raw = (maxVal / 3f).coerceAtLeast(1f)
    return when {
        raw <= 10f -> kotlin.math.ceil(raw / 5f) * 5f
        raw <= 100f -> kotlin.math.ceil(raw / 25f) * 25f
        raw <= 1_000f -> kotlin.math.ceil(raw / 250f) * 250f
        else -> kotlin.math.ceil(raw / 1_000f) * 1_000f
    }
}

private fun formatCompactAxisNumber(value: Float): String {
    val rounded = value.toInt()
    return when {
        rounded == 0 -> "0"
        rounded >= 1_000 -> {
            val k = value / 1_000f
            if (k % 1f == 0f) "${k.toInt()}k" else String.format(Locale.US, "%.1fk", k)
        }
        else -> rounded.toString()
    }
}
