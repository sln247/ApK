package com.rocketisp.customer.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.rocketisp.customer.R
import com.rocketisp.customer.ui.theme.AppLanguage
import com.rocketisp.customer.ui.theme.CardBorderBlue
import com.rocketisp.customer.ui.theme.CyanAccent
import com.rocketisp.customer.ui.theme.DeepNavy
import com.rocketisp.customer.ui.theme.ElectricBlue
import com.rocketisp.customer.ui.theme.InkPrimary
import com.rocketisp.customer.ui.theme.InkSecondary
import com.rocketisp.customer.ui.theme.LocalAppLanguage
import com.rocketisp.customer.ui.theme.LocalSetAppLanguage
import com.rocketisp.customer.ui.theme.PureWhite
import com.rocketisp.customer.ui.theme.RoyalBlue
import com.rocketisp.customer.ui.theme.SoftBlueTint

@Composable
fun RocketCareBrandMark(
    size: Dp = 44.dp,
    cornerRadius: Dp = 14.dp,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(cornerRadius),
        color = DeepNavy,
        shadowElevation = 4.dp,
        border = BorderStroke(1.5.dp, CyanAccent.copy(alpha = 0.45f)),
        modifier = modifier.size(size)
    ) {
        Image(
            painter = painterResource(id = R.drawable.img_rocket_logo),
            contentDescription = stringResource(R.string.cd_brand_logo),
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .fillMaxSize()
                .clip(RoundedCornerShape(cornerRadius))
        )
    }
}

@Composable
fun LanguageToggleChip(
    onDarkSurface: Boolean = true,
    modifier: Modifier = Modifier
) {
    val currentLanguage = LocalAppLanguage.current
    val setLanguage = LocalSetAppLanguage.current

    Surface(
        color = if (onDarkSurface) PureWhite.copy(alpha = 0.14f) else SoftBlueTint,
        shape = CircleShape,
        border = BorderStroke(
            1.dp,
            if (onDarkSurface) PureWhite.copy(alpha = 0.28f) else CardBorderBlue
        ),
        modifier = modifier
            .height(38.dp)
            .clip(CircleShape)
            .clickable {
                val next = if (currentLanguage == AppLanguage.ENGLISH) {
                    AppLanguage.BENGALI
                } else {
                    AppLanguage.ENGLISH
                }
                setLanguage(next)
            }
            .testTag("language_toggle_button")
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 3.dp)
        ) {
            AppLanguage.entries.forEach { lang ->
                val selected = lang == currentLanguage
                val pillBg by animateColorAsState(
                    targetValue = when {
                        selected && onDarkSurface -> PureWhite
                        selected && !onDarkSurface -> RoyalBlue
                        else -> Color.Transparent
                    },
                    label = "langPillBg"
                )
                val pillFg = when {
                    selected && onDarkSurface -> DeepNavy
                    selected && !onDarkSurface -> PureWhite
                    onDarkSurface -> PureWhite.copy(alpha = 0.85f)
                    else -> InkSecondary
                }
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(pillBg)
                        .padding(horizontal = 9.dp, vertical = 4.dp)
                ) {
                    Text(
                        text = lang.shortLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = pillFg,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        }
    }
}

@Composable
fun RocketGradientButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    contentPadding: PaddingValues = PaddingValues(horizontal = 20.dp, vertical = 0.dp),
    content: @Composable RowScope.() -> Unit
) {
    val brush = if (enabled) {
        Brush.horizontalGradient(listOf(RoyalBlue, ElectricBlue))
    } else {
        Brush.horizontalGradient(listOf(RoyalBlue.copy(alpha = 0.45f), ElectricBlue.copy(alpha = 0.45f)))
    }
    Button(
        onClick = onClick,
        enabled = enabled,
        colors = ButtonDefaults.buttonColors(
            containerColor = Color.Transparent,
            contentColor = PureWhite,
            disabledContainerColor = Color.Transparent,
            disabledContentColor = PureWhite.copy(alpha = 0.7f)
        ),
        contentPadding = PaddingValues(0.dp),
        shape = RoundedCornerShape(16.dp),
        modifier = modifier
            .height(52.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(brush)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
            modifier = Modifier.padding(contentPadding),
            content = content
        )
    }
}

@Composable
fun RocketSurfaceCard(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 20.dp,
    borderColor: Color = CardBorderBlue,
    containerColor: Color = PureWhite,
    onClick: (() -> Unit)? = null,
    content: @Composable () -> Unit
) {
    val shape = RoundedCornerShape(cornerRadius)
    val baseModifier = modifier
        .fillMaxWidth()
        .shadow(
            elevation = 6.dp,
            shape = shape,
            ambientColor = RoyalBlue.copy(alpha = 0.08f),
            spotColor = DeepNavy.copy(alpha = 0.10f)
        )
        .clip(shape)
        .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)

    Surface(
        color = containerColor,
        shape = shape,
        border = BorderStroke(1.dp, borderColor),
        modifier = baseModifier,
        content = content
    )
}

@Composable
fun StatusPillBadge(
    label: String,
    accentColor: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        color = accentColor.copy(alpha = 0.14f),
        shape = CircleShape,
        border = BorderStroke(1.dp, accentColor.copy(alpha = 0.35f)),
        modifier = modifier
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(accentColor)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = accentColor,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
fun UsageRingGauge(
    progress: Float,
    centerValue: String,
    centerSubtitle: String,
    modifier: Modifier = Modifier,
    size: Dp = 128.dp
) {
    val animatedProgress by animateFloatAsState(
        targetValue = progress.coerceIn(0f, 1f),
        animationSpec = tween(durationMillis = 700),
        label = "ringProgress"
    )
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier.size(size)
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val strokePx = 12.dp.toPx()
            val inset = strokePx / 2f
            val arcSize = Size(this.size.width - strokePx, this.size.height - strokePx)
            drawArc(
                color = SoftBlueTint,
                startAngle = -90f,
                sweepAngle = 360f,
                useCenter = false,
                topLeft = Offset(inset, inset),
                size = arcSize,
                style = Stroke(width = strokePx, cap = StrokeCap.Round)
            )
            if (animatedProgress > 0.005f) {
                drawArc(
                    brush = Brush.sweepGradient(
                        colors = listOf(RoyalBlue, CyanAccent, ElectricBlue, RoyalBlue)
                    ),
                    startAngle = -90f,
                    sweepAngle = 360f * animatedProgress,
                    useCenter = false,
                    topLeft = Offset(inset, inset),
                    size = arcSize,
                    style = Stroke(width = strokePx, cap = StrokeCap.Round)
                )
            }
        }
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.padding(horizontal = 10.dp)
        ) {
            Text(
                text = centerValue,
                style = MaterialTheme.typography.titleMedium,
                color = InkPrimary,
                fontWeight = FontWeight.Bold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = centerSubtitle,
                style = MaterialTheme.typography.labelSmall,
                color = InkSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
fun ThroughputBarChart(
    values: List<Float>,
    labels: List<String>,
    emptyMessage: String = "ISP Traffic Unavailable",
    modifier: Modifier = Modifier
) {
    if (values.isEmpty()) {
        Surface(
            color = SoftBlueTint.copy(alpha = 0.55f),
            shape = RoundedCornerShape(14.dp),
            border = BorderStroke(1.dp, CardBorderBlue),
            modifier = modifier
                .fillMaxWidth()
                .height(88.dp)
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 14.dp)
            ) {
                Text(
                    text = emptyMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = InkSecondary,
                    fontWeight = FontWeight.Medium
                )
            }
        }
        return
    }
    val maxVal = (values.maxOrNull() ?: 1f).coerceAtLeast(0.01f)
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.Bottom,
            modifier = Modifier
                .fillMaxWidth()
                .height(82.dp)
        ) {
            values.forEachIndexed { idx, v ->
                val ratio = (v / maxVal).coerceIn(0f, 1f)
                val barAnim by animateFloatAsState(
                    targetValue = ratio,
                    animationSpec = tween(durationMillis = 450),
                    label = "bar_$idx"
                )
                val barHeightDp = if (v > 0f) (62f * barAnim).coerceAtLeast(4f).dp else 2.dp
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Bottom,
                    modifier = Modifier.weight(1f)
                ) {
                    Box(
                        modifier = Modifier
                            .width(12.dp)
                            .height(barHeightDp)
                            .clip(RoundedCornerShape(topStart = 6.dp, topEnd = 6.dp))
                            .background(
                                Brush.verticalGradient(
                                    colors = listOf(CyanAccent, RoyalBlue)
                                )
                            )
                    )
                }
            }
        }
        if (labels.size == values.size) {
            Spacer(modifier = Modifier.height(6.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                labels.forEach { label ->
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelSmall,
                        color = InkSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }
}
