package com.playertwo.controlegithub

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private const val DARK_LUMINANCE_LIMIT = 0.5f
private const val BADGE_BACKGROUND_ALPHA = 0.14f
private val summaryDateFormat = DateTimeFormatter.ofPattern("dd/MM/yyyy 'às' HH:mm")

@Suppress("MagicNumber")
private val LightNoChecksColor = Color(0xFF7A4B00)

@Suppress("MagicNumber")
private val DarkNoChecksColor = Color(0xFFF0C060)

@Composable
internal fun PullDashboardStatus.color(): Color {
    val scheme = MaterialTheme.colorScheme
    val isDark = scheme.background.luminance() < DARK_LUMINANCE_LIMIT
    return when (this) {
        PullDashboardStatus.READY -> LocalDiffColors.current.additionGutterForeground
        PullDashboardStatus.FAILING -> LocalDiffColors.current.deletionGutterForeground
        PullDashboardStatus.PENDING -> scheme.primary
        PullDashboardStatus.NO_CHECKS -> if (isDark) DarkNoChecksColor else LightNoChecksColor
        PullDashboardStatus.BLOCKED -> scheme.onSurfaceVariant
    }
}

@Composable
internal fun PullDashboardBadge(
    text: String,
    color: Color,
) {
    Text(
        text,
        color = color,
        fontSize = 12.sp,
        fontWeight = FontWeight.SemiBold,
        modifier =
            Modifier
                .background(color.copy(alpha = BADGE_BACKGROUND_ALPHA), RoundedCornerShape(12.dp))
                .padding(horizontal = 10.dp, vertical = 4.dp),
    )
}

private fun openPullsLabel(count: Int): String =
    when (count) {
        0 -> "Nenhum PR aberto"
        1 -> "1 PR aberto"
        else -> "$count PRs abertos"
    }

@Composable
internal fun PullDashboardSummary(
    overview: PullDashboardOverview,
    fetchedAt: Instant?,
    filter: PullDashboardFilter,
    onFilter: (PullDashboardFilter) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        AccessibleSectionHeading(openPullsLabel(overview.total), fontSize = 24.sp)
        fetchedAt?.let {
            val formatted = summaryDateFormat.withZone(ZoneId.systemDefault()).format(it)
            Text("Atualizado em $formatted", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
        }
        if (overview.total > 0) {
            pullDashboardTiles.chunked(2).forEach { row ->
                Row(
                    Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    row.forEach { (category, detail) ->
                        PullDashboardTile(
                            category = category,
                            detail = detail,
                            count = category.count(overview),
                            isSelected = filter.category == category,
                            modifier = Modifier.weight(1f).fillMaxHeight(),
                        ) { onFilter(PullDashboardFilter(category = category, sort = filter.sort)) }
                    }
                }
            }
            Text(
                "Rascunhos também contam na situação de CI. Toque num cartão para filtrar a lista.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 12.sp,
                lineHeight = 17.sp,
            )
        }
    }
}

private val pullDashboardTiles =
    listOf(
        PullDashboardCategory.READY to "verdes e sem conflito",
        PullDashboardCategory.FAILING to "precisam de correção",
        PullDashboardCategory.NO_CHECKS to "nenhuma CI rodou",
        PullDashboardCategory.DRAFTS to "ainda em elaboração",
    )

@Suppress("LongParameterList")
@Composable
private fun PullDashboardTile(
    category: PullDashboardCategory,
    detail: String,
    count: Int,
    isSelected: Boolean,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    val tileShape = RoundedCornerShape(20.dp)
    val outline = followed(if (isSelected) 1f else 0f)
    Surface(
        shape = tileShape,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(2.dp, MaterialTheme.colorScheme.primary.copy(alpha = outline)).takeIf { outline > 0f },
        modifier =
            modifier
                .clip(tileShape)
                .clickable(role = Role.Button, onClickLabel = "Filtrar a lista", onClick = onClick)
                .testTag("pull_dashboard_tile_${category.name.lowercase()}")
                .semantics(mergeDescendants = true) { selected = isSelected },
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                "$count",
                color = (category.status ?: PullDashboardStatus.BLOCKED).color(),
                fontSize = 30.sp,
                fontWeight = FontWeight.Bold,
            )
            Text(category.label, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
            Text(detail, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp, lineHeight = 16.sp)
        }
    }
}

@Composable
internal fun PullDashboardAttention(
    overview: PullDashboardOverview,
    filter: PullDashboardFilter,
    onFilter: (PullDashboardFilter) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        AccessibleSectionHeading("Precisa da sua atenção")
        overview.ciBottleneck?.let { repository ->
            val failing = repository.count(PullDashboardStatus.FAILING)
            PullDashboardAttentionCard(
                badge = "GARGALO DE CI",
                color = PullDashboardStatus.FAILING.color(),
                title = "${repository.fullName.substringAfter('/')}: $failing de ${repository.total} falhando",
                body = "É o repositório com mais PRs com checks falhando.",
            ) { onFilter(PullDashboardFilter(PullDashboardCategory.FAILING, repository.fullName, sort = filter.sort)) }
        }
        if (overview.unvalidated.isNotEmpty()) {
            val unvalidated = overview.unvalidated.sumOf(PullDashboardRepository::total)
            PullDashboardAttentionCard(
                badge = "SEM VALIDAÇÃO",
                color = PullDashboardStatus.NO_CHECKS.color(),
                title = overview.unvalidated.joinToString(", ") { it.fullName.substringAfter('/') },
                body = "Nenhum dos $unvalidated PRs rodou CI. Sem falha, aqui, não significa validado.",
            ) {
                val onlyRepository = overview.unvalidated.singleOrNull()?.fullName
                onFilter(PullDashboardFilter(PullDashboardCategory.NO_CHECKS, onlyRepository, sort = filter.sort))
            }
        }
    }
}

@Composable
private fun PullDashboardAttentionCard(
    badge: String,
    color: Color,
    title: String,
    body: String,
    onClick: () -> Unit,
) {
    AccessibleClickableCard(
        onClick = onClick,
        shape = RoundedCornerShape(24.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        PullDashboardBadge(badge, color)
        Text(title, fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
        Text(body, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 14.sp)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PullDashboardRepositories(
    overview: PullDashboardOverview,
    filter: PullDashboardFilter,
    onFilter: (PullDashboardFilter) -> Unit,
    growth: () -> Float = { 1f },
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        AccessibleSectionHeading("Por repositório")
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column {
                overview.repositories.forEachIndexed { index, repository ->
                    if (index > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    PullDashboardRepositoryRow(repository, growth) {
                        onFilter(PullDashboardFilter(repository = repository.fullName, sort = filter.sort))
                    }
                }
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            PullDashboardStatus.entries.filter { overview.count(it) > 0 }.forEach { status ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Box(Modifier.size(10.dp).background(status.color(), RoundedCornerShape(3.dp)))
                    Text(status.label, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
                }
            }
        }
    }
}

@Composable
private fun PullDashboardRepositoryRow(
    repository: PullDashboardRepository,
    growth: () -> Float,
    onClick: () -> Unit,
) {
    val present = PullDashboardStatus.entries.filter { repository.count(it) > 0 }
    Column(
        Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClickLabel = "Filtrar a lista", onClick = onClick)
            .testTag("pull_dashboard_repository_${repository.fullName}")
            .padding(horizontal = 18.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                repository.fullName.substringAfter('/'),
                fontWeight = FontWeight.SemiBold,
                fontSize = 15.sp,
                modifier = Modifier.weight(1f),
            )
            Text(
                "${repository.total} ${if (repository.total == 1) "aberto" else "abertos"}",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 13.sp,
            )
        }
        Row(
            Modifier
                .fillMaxWidth()
                .height(8.dp)
                .clip(RoundedCornerShape(4.dp))
                .graphicsLayer {
                    scaleX = growth()
                    transformOrigin = TransformOrigin(0f, 0f)
                }.clearAndSetSemantics { testTag = "pull_dashboard_bar_${repository.fullName}" },
        ) {
            present.forEach { status ->
                Box(Modifier.weight(repository.count(status).toFloat()).fillMaxHeight().background(status.color()))
            }
        }
        Text(
            present.joinToString(" · ") { "${it.label} ${repository.count(it)}" },
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 12.sp,
        )
    }
}
