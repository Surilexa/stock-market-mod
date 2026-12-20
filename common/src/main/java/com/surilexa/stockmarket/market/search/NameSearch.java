package com.surilexa.stockmarket.market.search;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * Finds players by name: the start of it, any part of it, or a close misspelling. Capital letters and
 * underscores don't matter. Pure Java so it can be unit tested.
 */
public final class NameSearch {
    private record Match(String name, int score) {}

    private NameSearch() {}

    /** The names that fit, best first. Names that fit equally well keep their order, and an empty search keeps all of them. */
    public static List<String> find(List<String> names, String typed) {
        String q = simple(typed);
        if (q.isEmpty()) return List.copyOf(names);
        List<Match> matches = new ArrayList<>();
        for (String name : names) {
            int score = score(name, q);
            if (score > 0) matches.add(new Match(name, score));
        }
        matches.sort(Comparator.comparingInt(Match::score).reversed());
        return matches.stream().map(Match::name).toList();
    }

    private static int score(String name, String q) {
        String n = simple(name);
        if (n.equals(q)) return 1000;
        if (n.startsWith(q)) return 900;
        // A later word of it: "steve" for Big_Steve.
        if (q.length() >= 2) for (String word : name.toLowerCase(Locale.ROOT).split("_")) if (word.startsWith(q)) return 800;
        if (n.contains(q)) return 700;
        if (q.length() < 3) return 0;
        int max = q.length() <= 4 ? 1 : q.length() <= 8 ? 2 : 3;
        int edits = SymbolSearch.distance(q, n, max);
        // Also a misspelled start, while the player is still typing.
        if (n.length() > q.length()) edits = Math.min(edits, SymbolSearch.distance(q, n.substring(0, q.length()), max));
        return edits <= max ? 500 - 100 * edits : 0;
    }

    private static String simple(String s) {
        return s.toLowerCase(Locale.ROOT).replaceAll("[_\\s]", "");
    }
}
