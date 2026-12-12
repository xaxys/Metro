package com.github.xaxys.metro.psd;

import com.github.xaxys.metro.model.MetroLine;
import com.github.xaxys.metro.model.MetroPlatform;
import com.github.xaxys.metro.model.MetroStation;

/**
 * Optional callback providing a concise fare summary string for {@code [Metro:gate]} signs without
 * coupling the PSD subsystem directly to {@code com.github.xaxys.metro.fare}.
 */
@FunctionalInterface
public interface FareSummaryProvider {

    /** Default provider indicating no fare text should be appended to gate signs. */
    FareSummaryProvider NONE = new FareSummaryProvider() {
        @Override
        public String formatForSign(
                MetroLine line,
                MetroStation origin,
                MetroPlatform platform,
                MetroStation destination) {
            return "";
        }
    };

    /** Returns a concise fare summary string for sign display, or {@code ""} when free/disabled. */
    String formatForSign(
            MetroLine line,
            MetroStation origin,
            MetroPlatform platform,
            MetroStation destination);
}
