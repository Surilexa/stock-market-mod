package com.surilexa.stockmarket.client;

import com.surilexa.stockmarket.network.Payloads;
import com.surilexa.stockmarket.trade.Money;
import com.surilexa.stockmarket.trade.Shorts;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** The tooltip over a stock's key numbers: all of them in full, with what each one means. */
final class KeyStatsTip {
    private KeyStatsTip() {}

    static List<Component> lines(Payloads.KeyStats k) {
        List<Component> out = new ArrayList<>();
        add(out, "Market cap", k.marketCap() > 0 ? "$" + Money.compact(k.marketCap()) : "-", "what the whole company is worth");
        add(out, "P/E", k.pe() > 0 ? String.format(Locale.US, "%.1f", k.pe()) : "-", "price per dollar of yearly profit");
        add(out, "52-week high", k.yearHigh() > 0 ? Money.usd(k.yearHigh()) : "-", "");
        add(out, "52-week low", k.yearLow() > 0 ? Money.usd(k.yearLow()) : "-", "");
        add(out, "Volume", Money.compact(k.volume()), "shares traded today, 15 minutes behind");
        add(out, "Average volume", Money.compact(k.averageVolume()), "on a usual day");
        add(out, "Dividend yield", k.dividendYield() > 0 ? String.format(Locale.US, "%.2f%%", k.dividendYield()) : "-", "paid each year");
        if (ClientMarketData.rules().borrowFees() && ClientMarketData.rules().allowsShorts()) {
            add(out, "Borrow fee", Shorts.rateText(k.borrowRate()), "a year to sell it short" + (k.hardToBorrow() ? ", hard to borrow" : ""));
        }
        if (!k.note().isEmpty()) out.add(Component.literal(k.note()).withColor(0xFFD866));
        return out;
    }

    private static void add(List<Component> out, String label, String value, String about) {
        out.add(Component.literal(label + " ").withColor(0xA0A8B0)
                .append(Component.literal(value).withColor(0xFFFFFF))
                .append(Component.literal(about.isEmpty() ? "" : "  " + about).withColor(0x707880)));
    }
}
