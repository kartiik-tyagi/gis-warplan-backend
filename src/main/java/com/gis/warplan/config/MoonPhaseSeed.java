package com.gis.warplan.config;

import com.gis.warplan.domain.MoonPhase;

/** The eight phases. The icon value is a file in the icon store. */
final class MoonPhaseSeed {

    private MoonPhaseSeed() {
    }

    static MoonPhase[] rows() {
        return new MoonPhase[] {
            row("NEW_MOON", "New moon", 1, "Shared/Symbols/moon-new.svg"),
            row("WAXING_CRESCENT", "Waxing crescent", 2, "Shared/Symbols/moon-waxing-crescent.svg"),
            row("FIRST_QUARTER", "First quarter", 3, "Shared/Symbols/moon-first-quarter.svg"),
            row("WAXING_GIBBOUS", "Waxing gibbous", 4, "Shared/Symbols/moon-waxing-gibbous.svg"),
            row("FULL_MOON", "Full moon", 5, "Shared/Symbols/moon-full.svg"),
            row("WANING_GIBBOUS", "Waning gibbous", 6, "Shared/Symbols/moon-waning-gibbous.svg"),
            row("LAST_QUARTER", "Last quarter", 7, "Shared/Symbols/moon-last-quarter.svg"),
            row("WANING_CRESCENT", "Waning crescent", 8, "Shared/Symbols/moon-waning-crescent.svg")
        };
    }

    private static MoonPhase row(String code, String label, int sortOrder, String icon) {
        MoonPhase phase = new MoonPhase();
        phase.setCode(code);
        phase.setLabel(label);
        phase.setSortOrder(sortOrder);
        phase.setIcon(icon);
        return phase;
    }
}
