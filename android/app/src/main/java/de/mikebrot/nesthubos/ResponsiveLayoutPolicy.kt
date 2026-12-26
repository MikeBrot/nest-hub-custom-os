package de.mikebrot.nesthubos

/**
 * Defines explicit responsive breakpoints and layout sizing metrics for Portrait and Landscape
 * orientations across smartphones, tablets, and the Google Nest Hub (2nd Gen, 1024x600).
 */
enum class ResponsiveBreakpoint {
    COMPACT_PORTRAIT,    // Portrait, widthDp < 600
    MEDIUM_PORTRAIT,     // Portrait, widthDp >= 600
    COMPACT_LANDSCAPE,   // Landscape, widthDp < 840
    NEST_HUB_LANDSCAPE,  // Landscape, widthDp >= 840 (Nest Hub 1024x600 & Landscape Tablets)
}

data class ResponsiveProfile(
    val breakpoint: ResponsiveBreakpoint,
    val orientation: String, // "portrait" | "landscape"
    val widthDp: Int,
    val heightDp: Int,
    val effectiveColumns: Int,
    val useSplitPane: Boolean,
    val cardPaddingDp: Int,
    val gridGapDp: Int,
    val clockTextSp: Int,
    val metricTextSp: Int,
    val labelTextSp: Int,
) {
    fun clampColSpan(requestedSpan: Int): Int =
        requestedSpan.coerceIn(1, effectiveColumns.coerceAtLeast(1))

    fun summaryLabel(): String {
        val orientLabel = if (orientation == "landscape") "Querformat" else "Hochformat"
        return "$orientLabel · ${breakpoint.name} (${widthDp}×${heightDp}dp) · $effectiveColumns Spalten"
    }
}

object ResponsiveLayoutPolicy {

    const val BREAKPOINT_PORTRAIT_MEDIUM_DP = 600
    const val BREAKPOINT_LANDSCAPE_NEST_HUB_DP = 840

    fun resolveProfile(
        widthDp: Int,
        heightDp: Int,
        config: DashboardLayoutConfig,
    ): ResponsiveProfile {
        val physicalLandscape = widthDp >= heightDp
        val effectiveOrientation = when (config.orientationMode.lowercase()) {
            "portrait" -> "portrait"
            "landscape" -> "landscape"
            else -> if (physicalLandscape) "landscape" else "portrait"
        }

        val breakpoint = when (effectiveOrientation) {
            "landscape" -> if (widthDp >= BREAKPOINT_LANDSCAPE_NEST_HUB_DP) {
                ResponsiveBreakpoint.NEST_HUB_LANDSCAPE
            } else {
                ResponsiveBreakpoint.COMPACT_LANDSCAPE
            }
            else -> if (widthDp >= BREAKPOINT_PORTRAIT_MEDIUM_DP) {
                ResponsiveBreakpoint.MEDIUM_PORTRAIT
            } else {
                ResponsiveBreakpoint.COMPACT_PORTRAIT
            }
        }

        val rawCols = if (effectiveOrientation == "landscape") {
            config.landscapeColumns.coerceIn(2, 4)
        } else {
            config.portraitColumns.coerceIn(1, 3)
        }

        // Guard against unreadable cramped columns on narrow portrait phones
        val effectiveColumns = when (breakpoint) {
            ResponsiveBreakpoint.COMPACT_PORTRAIT -> if (widthDp < 380) 1 else rawCols.coerceIn(1, 2)
            ResponsiveBreakpoint.MEDIUM_PORTRAIT -> rawCols.coerceIn(1, 3)
            ResponsiveBreakpoint.COMPACT_LANDSCAPE -> rawCols.coerceIn(2, 3)
            ResponsiveBreakpoint.NEST_HUB_LANDSCAPE -> rawCols.coerceIn(2, 4)
        }

        val baseMetrics = when (breakpoint) {
            ResponsiveBreakpoint.COMPACT_PORTRAIT -> Metrics(pad = 12, gap = 10, clock = 34, metric = 20, label = 11)
            ResponsiveBreakpoint.MEDIUM_PORTRAIT -> Metrics(pad = 16, gap = 14, clock = 40, metric = 24, label = 12)
            ResponsiveBreakpoint.COMPACT_LANDSCAPE -> Metrics(pad = 10, gap = 10, clock = 32, metric = 19, label = 11)
            ResponsiveBreakpoint.NEST_HUB_LANDSCAPE -> Metrics(pad = 16, gap = 14, clock = 44, metric = 24, label = 12)
        }

        val adjusted = when (config.densityMode.lowercase()) {
            "compact" -> baseMetrics.copy(
                pad = (baseMetrics.pad - 3).coerceAtLeast(8),
                gap = (baseMetrics.gap - 3).coerceAtLeast(6),
                clock = (baseMetrics.clock - 4).coerceAtLeast(26),
                metric = (baseMetrics.metric - 2).coerceAtLeast(16),
            )
            "comfortable" -> baseMetrics.copy(
                pad = baseMetrics.pad + 4,
                gap = baseMetrics.gap + 4,
                clock = baseMetrics.clock + 4,
                metric = baseMetrics.metric + 2,
            )
            else -> baseMetrics
        }

        val useSplitPane = effectiveOrientation == "landscape" && widthDp >= 600

        return ResponsiveProfile(
            breakpoint = breakpoint,
            orientation = effectiveOrientation,
            widthDp = widthDp,
            heightDp = heightDp,
            effectiveColumns = effectiveColumns,
            useSplitPane = useSplitPane,
            cardPaddingDp = adjusted.pad,
            gridGapDp = adjusted.gap,
            clockTextSp = adjusted.clock,
            metricTextSp = adjusted.metric,
            labelTextSp = adjusted.label,
        )
    }

    private data class Metrics(
        val pad: Int,
        val gap: Int,
        val clock: Int,
        val metric: Int,
        val label: Int,
    )
}
