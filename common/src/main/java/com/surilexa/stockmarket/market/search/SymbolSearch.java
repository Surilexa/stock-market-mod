package com.surilexa.stockmarket.market.search;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Finds stocks by ticker, company name or a close misspelling, and splits a query like
 * "nvidia apple google" into one search per company. Pure Java so it can be unit tested.
 */
public final class SymbolSearch {
    /** Best score per tier. Higher tiers always beat lower ones, except for the small popularity bonus. */
    static final int EXACT_SYMBOL = 1000;
    static final int ALIAS = 980;
    static final int EXACT_NAME = 950;
    static final int NAME_WORDS_PREFIX = 850;
    static final int NAME_PREFIX = 800;
    static final int NAME_WORD = 700;
    static final int SYMBOL_PREFIX = 650;
    static final int WORD_PREFIX = 600;
    static final int FUZZY = 500;
    static final int MIN_SCORE = 380;
    /** A span of several words only counts as one company when it matches at least this well. */
    static final int STRONG = 800;
    static final int MAX_TERMS = 6;
    static final int MAX_WORDS_PER_TERM = 4;

    private static final Set<String> NAME_ENDINGS = new HashSet<>(Arrays.asList(
            "inc", "incorporated", "corp", "corporation", "co", "company", "companies", "ltd", "limited", "plc", "sa", "nv",
            "ag", "se", "spa", "llc", "lp", "holdings", "holding", "group", "class", "cl", "a", "b", "c", "adr", "ads",
            "sponsored", "new", "the", "com", "trust", "etf", "shares", "common", "stock", "ordinary"));

    public record Match(SymbolInfo info, int score) {
        /** True when the user almost certainly meant this stock (typed its ticker, name or a known nickname). */
        public boolean exact() {
            return score >= EXACT_NAME;
        }
    }

    public record Group(String term, List<Match> matches) {}

    /** A prepared list of stocks. Build once and reuse for many searches. */
    public static final class Index {
        private final List<Entry> entries;

        public Index(List<SymbolInfo> infos) {
            Map<String, Entry> bySymbol = new LinkedHashMap<>();
            for (SymbolInfo info : infos) {
                if (info.symbol() == null || info.symbol().isBlank()) continue;
                bySymbol.putIfAbsent(info.symbol().toUpperCase(Locale.ROOT), new Entry(info));
            }
            this.entries = List.copyOf(bySymbol.values());
        }

        public int size() {
            return entries.size();
        }
    }

    private static final class Entry {
        final SymbolInfo info;
        final String symbolLower;
        final String clean;
        final String cleanJoined;
        final String[] words;
        final String firstWord;
        final List<String> aliases;

        Entry(SymbolInfo info) {
            this.info = info;
            this.symbolLower = info.symbol().toLowerCase(Locale.ROOT);
            this.clean = cleanName(info.name());
            this.cleanJoined = clean.replace(" ", "");
            this.words = clean.isEmpty() ? new String[0] : clean.split(" ");
            this.firstWord = words.length > 0 ? words[0] : "";
            List<String> a = new ArrayList<>();
            for (String alias : info.aliases()) a.add(normalize(alias));
            this.aliases = a;
        }
    }

    private SymbolSearch() {}

    // ------------------------------------------------------------------------------ normalizing

    /** Lowercase, an ampersand becomes "and", other punctuation becomes spaces, spaces collapsed. */
    public static String normalize(String s) {
        if (s == null) return "";
        String lower = s.toLowerCase(Locale.ROOT).replace("&", " and ").replace("'", "");
        StringBuilder out = new StringBuilder(lower.length());
        boolean space = true;
        for (int i = 0; i < lower.length(); i++) {
            char c = lower.charAt(i);
            if (Character.isLetterOrDigit(c)) {
                out.append(c);
                space = false;
            } else if (!space) {
                out.append(' ');
                space = true;
            }
        }
        return out.toString().trim();
    }

    /** "NVIDIA CORP" becomes "nvidia", "Alphabet Inc-Cl A" becomes "alphabet", "The Walt Disney Co" becomes "walt disney". */
    public static String cleanName(String name) {
        List<String> words = new ArrayList<>(Arrays.asList(normalize(name).split(" ")));
        words.removeIf(String::isEmpty);
        while (words.size() > 1 && NAME_ENDINGS.contains(words.get(words.size() - 1))) words.remove(words.size() - 1);
        if (words.size() > 1 && words.get(0).equals("the")) words.remove(0);
        return String.join(" ", words);
    }

    // -------------------------------------------------------------------------------- searching

    /** Splits the query into companies and returns the best matches for each, in the order typed. */
    public static List<Group> search(Index index, String query, int perTerm) {
        List<String> terms = splitTerms(index, query);
        List<Group> groups = new ArrayList<>();
        for (String term : terms) {
            groups.add(new Group(term, best(index, term, perTerm)));
        }
        return groups;
    }

    /**
     * Commas always separate companies. Without commas, words are joined into one company only when
     * the joined words match a name well ("bank of america"), so "nvidia apple google" becomes three.
     */
    static List<String> splitTerms(Index index, String query) {
        List<String> terms = new ArrayList<>();
        if (query == null) return terms;
        String[] parts = query.contains(",") || query.contains(";") ? query.split("[,;]") : new String[]{query};
        for (String part : parts) {
            String norm = normalize(part);
            if (norm.isEmpty()) continue;
            String[] words = norm.split(" ");
            if (parts.length > 1 && words.length <= MAX_WORDS_PER_TERM) {
                terms.add(norm);
            } else {
                int i = 0;
                while (i < words.length) {
                    int take = 1;
                    for (int n = Math.min(MAX_WORDS_PER_TERM, words.length - i); n > 1; n--) {
                        String span = String.join(" ", Arrays.copyOfRange(words, i, i + n));
                        if (topScore(index, span) >= STRONG) {
                            take = n;
                            break;
                        }
                    }
                    terms.add(String.join(" ", Arrays.copyOfRange(words, i, i + take)));
                    i += take;
                }
            }
            if (terms.size() >= MAX_TERMS) break;
        }
        return terms.size() > MAX_TERMS ? new ArrayList<>(terms.subList(0, MAX_TERMS)) : terms;
    }

    private static int topScore(Index index, String term) {
        int best = 0;
        for (Entry e : index.entries) best = Math.max(best, score(e, term));
        return best;
    }

    /** The best matches for one company, best first. Weak matches far behind the leader are dropped. */
    public static List<Match> best(Index index, String term, int limit) {
        String q = normalize(term);
        List<Match> matches = new ArrayList<>();
        if (q.isEmpty()) return matches;
        for (Entry e : index.entries) {
            int s = score(e, q);
            if (s >= MIN_SCORE) matches.add(new Match(e.info, s));
        }
        matches.sort(Comparator.comparingInt(Match::score).reversed()
                .thenComparing(m -> m.info().symbol().length())
                .thenComparing(m -> m.info().symbol()));
        if (!matches.isEmpty()) {
            // Keep close misspellings even behind an exact ticker ("aple" is a ticker, but Apple is likely meant).
            int cutoff = Math.min(matches.get(0).score() - 300, FUZZY - 70);
            matches.removeIf(m -> m.score() < cutoff);
        }
        return matches.size() > limit ? new ArrayList<>(matches.subList(0, limit)) : matches;
    }

    static int score(Entry e, String q) {
        int base = baseScore(e, q);
        if (base <= 0) return 0;
        int bonus = 0;
        if (e.info.popular()) bonus += 40;
        if (!e.info.symbol().contains(".") && !e.info.symbol().contains("-")) bonus += 5;
        return base + bonus;
    }

    private static int baseScore(Entry e, String q) {
        String joined = q.replace(" ", "");
        boolean oneWord = q.indexOf(' ') < 0;
        if (joined.equals(e.symbolLower) || joined.equals(e.symbolLower.replace(".", "")) || q.equals(e.symbolLower.replace('.', ' '))) {
            return EXACT_SYMBOL;
        }
        for (String alias : e.aliases) {
            if (alias.equals(q) || alias.replace(" ", "").equals(joined)) return ALIAS;
        }
        if (e.clean.isEmpty()) return 0;
        if (e.clean.equals(q) || e.cleanJoined.equals(joined)) return EXACT_NAME;
        if (e.clean.startsWith(q + " ")) return NAME_WORDS_PREFIX;
        if (q.length() >= 3 && e.clean.startsWith(q)) return NAME_PREFIX;
        if (oneWord && q.length() >= 3) {
            for (String w : e.words) if (w.equals(q)) return NAME_WORD;
        }
        if (oneWord && q.length() >= 2 && q.length() <= 5 && e.symbolLower.startsWith(q)) return SYMBOL_PREFIX - 20 * (e.symbolLower.length() - q.length());
        if (oneWord && q.length() >= 3) {
            for (String w : e.words) if (w.startsWith(q)) return WORD_PREFIX;
        }
        // Typos. Only single words, so a typo in one company can't swallow the next one.
        if (oneWord && q.length() >= 4) {
            int max = q.length() <= 5 ? 1 : q.length() <= 8 ? 2 : 3;
            int best = Integer.MAX_VALUE;
            best = Math.min(best, distance(q, e.firstWord, max));
            best = Math.min(best, distance(q, e.cleanJoined, max));
            for (String alias : e.aliases) best = Math.min(best, distance(q, alias.replace(" ", ""), max));
            if (best <= max) return FUZZY - 70 * best;
            for (int i = 1; i < e.words.length; i++) {
                int d = distance(q, e.words[i], max);
                if (d <= max && e.words[i].length() >= 4) return FUZZY - 50 - 70 * d;
            }
        }
        return 0;
    }

    /** Edit distance counting a swap of two neighbouring letters as one edit. Returns max+1 once it is over max. */
    static int distance(String a, String b, int max) {
        if (Math.abs(a.length() - b.length()) > max) return max + 1;
        int n = a.length();
        int m = b.length();
        int[] prev2 = new int[m + 1];
        int[] prev = new int[m + 1];
        int[] cur = new int[m + 1];
        for (int j = 0; j <= m; j++) prev[j] = j;
        for (int i = 1; i <= n; i++) {
            cur[0] = i;
            int rowMin = cur[0];
            for (int j = 1; j <= m; j++) {
                int cost = a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1;
                int v = Math.min(Math.min(prev[j] + 1, cur[j - 1] + 1), prev[j - 1] + cost);
                if (i > 1 && j > 1 && a.charAt(i - 1) == b.charAt(j - 2) && a.charAt(i - 2) == b.charAt(j - 1)) {
                    v = Math.min(v, prev2[j - 2] + 1);
                }
                cur[j] = v;
                rowMin = Math.min(rowMin, v);
            }
            if (rowMin > max) return max + 1;
            int[] t = prev2;
            prev2 = prev;
            prev = cur;
            cur = t;
        }
        return Math.min(prev[m], max + 1);
    }
}
