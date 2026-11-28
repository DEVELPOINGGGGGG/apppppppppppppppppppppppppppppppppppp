package com.example

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.MarqueeSpacing
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isSpecified
import androidx.compose.ui.unit.sp

/**
 * Auto-marquee text that smoothly scrolls horizontally without clipping ascenders/descenders.
 * Supports swiping across the complete title from start to finish without restrictive clamping.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun AutoMarqueeText(
    text: String,
    modifier: Modifier = Modifier,
    style: TextStyle = MaterialTheme.typography.titleLarge,
    color: Color = Color.White,
    textAlign: TextAlign = TextAlign.Center
) {
    // Ensure generous line height so characters with descenders (g, j, p, q, y) and accents are never cut in half
    val safeStyle = if (!style.lineHeight.isSpecified || style.lineHeight.value < style.fontSize.value * 1.3f) {
        style.copy(lineHeight = (style.fontSize.value * 1.35f).sp)
    } else {
        style
    }

    val scrollState = rememberScrollState()

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp, horizontal = 2.dp)
            .horizontalScroll(scrollState, enabled = true)
    ) {
        Text(
            text = text,
            style = safeStyle,
            color = color,
            textAlign = textAlign,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier
                .wrapContentWidth(align = Alignment.CenterHorizontally, unbounded = true)
                .basicMarquee(
                    iterations = Int.MAX_VALUE,
                    initialDelayMillis = 1500,
                    velocity = 45.dp,
                    spacing = MarqueeSpacing(40.dp)
                )
        )
    }
}

