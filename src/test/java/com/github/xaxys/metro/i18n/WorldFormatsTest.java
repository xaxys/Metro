package com.github.xaxys.metro.i18n;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.util.Locale;

import org.bukkit.ChatColor;
import org.junit.jupiter.api.Test;

import com.github.xaxys.metro.model.PlatformBound;

class WorldFormatsTest {

    @Test
    void formatsAllPersistedSignCartAndFareTemplatesInFixedEnglish() {
        assertEquals(color("&a[&3&lMetro&a]"), WorldFormats.signTitle());
        assertEquals(color("[&4Wrong Metro Format&r]"), WorldFormats.signError());

        assertEquals("", WorldFormats.boundSymbol(PlatformBound.BOTH));
        assertEquals("+", WorldFormats.boundSymbol(PlatformBound.FORWARD));
        assertEquals("-", WorldFormats.boundSymbol(PlatformBound.BACKWARD));
        assertEquals("", WorldFormats.boundSymbol(null));

        assertEquals("P1", WorldFormats.platformBadge("P1", PlatformBound.BOTH));
        assertEquals("P1+", WorldFormats.platformBadge("P1", PlatformBound.FORWARD));
        assertEquals("P2-", WorldFormats.platformBadge("P2", PlatformBound.BACKWARD));

        assertEquals(color("Red &7[2+]"), WorldFormats.platformLineHeader("Red", 2, PlatformBound.FORWARD));
        assertEquals(color("Red &7[0]"), WorldFormats.platformLineHeader("Red", 0, PlatformBound.BOTH));
        assertEquals(color("&8> &5East Park &8<"), WorldFormats.platformDestination("East Park"));
        assertEquals(color("&7[Arrival Only]"), WorldFormats.platformArrivalOnly());
        assertEquals("Central Street", WorldFormats.platformStation("Central Street"));

        assertEquals(color("&a[&3&lMetro&a]"), WorldFormats.routerTitle());
        assertEquals("Red", WorldFormats.routerLine("Red"));
        assertEquals(color("&l0-2E"), WorldFormats.routerRule("0-2E"));
        assertEquals("", WorldFormats.routerRuleEmpty());
        assertEquals("[*]SW", WorldFormats.routerMatchAll("SW"));

        assertEquals(color("&a[&3&lMetro&a]"), WorldFormats.gateTitle());
        assertEquals(color("Red &7[P1+]"), WorldFormats.gateLineHeader("Red", "P1+"));
        assertEquals(color("&8> &5Beta &8<"), WorldFormats.gateDestination("Beta"));
        assertEquals(color("&8> &5Beta &6(2 Emerald)&8<"), WorldFormats.gateDestinationFare("Beta", "2 Emerald"));
        assertEquals(color("&7[Arrival Only]"), WorldFormats.gateArrivalOnly());
        assertEquals("Alpha", WorldFormats.gateStation("Alpha"));

        assertEquals(color("&a[&3&lMetro&a]"), WorldFormats.signalTitle());
        assertEquals("Red", WorldFormats.signalLine("Red"));
        assertEquals(color("Alpha &7[P1+]"), WorldFormats.signalStation("Alpha", "P1+"));
        assertEquals(color("&a[ON]"), WorldFormats.signalState(true));
        assertEquals(color("&7[OFF]"), WorldFormats.signalState(false));
        assertEquals(color("&a[ON]"), WorldFormats.signalStateOn());
        assertEquals(color("&7[OFF]"), WorldFormats.signalStateOff());

        assertEquals("Alpha -> Gamma", WorldFormats.cartCustomName("Alpha", "Gamma"));
        assertEquals("8 Gold Nugget", WorldFormats.fareSummaryItem(8, "Gold Nugget"));
    }

    @Test
    void neverTranslatesColorCodesInsideUserSuppliedNamesAndUsesLocaleRoot() {
        Locale previous = Locale.getDefault();
        try {
            Locale.setDefault(Locale.CHINA);
            String dest = WorldFormats.platformDestination("&4EvilDest");
            assertEquals(color("&8> &5") + "&4EvilDest" + color(" &8<"), dest);
            assertFalse(dest.contains(color("&4")));

            String cartName = WorldFormats.cartCustomName("&cA", "&bB");
            assertEquals("&cA -> &bB", cartName);

            assertEquals("1234 Emerald", WorldFormats.fareSummaryItem(1234, "Emerald"));
            assertEquals("", WorldFormats.platformStation(null));
        } finally {
            Locale.setDefault(previous);
        }
    }

    private static String color(String raw) {
        return ChatColor.translateAlternateColorCodes('&', raw);
    }
}
