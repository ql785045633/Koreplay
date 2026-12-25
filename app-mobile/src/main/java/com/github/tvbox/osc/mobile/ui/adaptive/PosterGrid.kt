package com.github.tvbox.osc.mobile.ui.adaptive

import com.github.tvbox.osc.mobile.ui.tv.TvMode

// Content width excludes navigation, side panels and horizontal padding.
// TV: fewer, larger posters (max 6 across) for 10-foot viewing and D-pad travel.
internal fun standardPosterColumns(contentWidthDp: Int): Int = if (TvMode.enabled) {
    when {
        contentWidthDp >= 1100 -> 6
        contentWidthDp >= 850 -> 5
        contentWidthDp >= 600 -> 4
        else -> 3
    }
} else {
    when {
        contentWidthDp >= 1200 -> 8
        contentWidthDp >= 1000 -> 7
        contentWidthDp >= 800 -> 6
        contentWidthDp >= 600 -> 5
        contentWidthDp >= 480 -> 4
        else -> 3
    }
}
