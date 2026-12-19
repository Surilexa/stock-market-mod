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
 * Finds a stock by ticker, company name (with or without "Inc", "Corp"...), nickname, or a close
 * misspelling of any of those, even in names of several words. One query is one company. Pure Java
 * so it can be unit tested.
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
    /** Every typed word starts a word of the name ("bank amer" for Bank of America). */
    static final int ALL_WORDS = 580;
    static final int FUZZY = 500;
    static final int MIN_SCORE = 380;

    /** Words people add to a search that aren't part of the company's name ("nvidia stock"). */
    private static final Set<String> QUERY_NOISE = new HashSet<>(Arrays.asList(
            "stock", "stocks", "share", "shares", "price", "prices", "ticker", "symbol", "company", "inc", "corp",
            "corporation", "co", "ltd", "plc", "llc", "the"));
    /** Small words that don't need to match on their own when comparing word by word. */
    private static final Set<String> SMALL_WORDS = new HashSet<>(Arrays.asList("of", "and", "the", "a", "an", "de", "for"));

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

    /** Searches for one company. Returns a single group holding the best matches, best first. */
    public static List<Group> search(Index index, String query, int limit) {
        String term = normalize(query);
        List<Group> groups = new ArrayList<>();
        groups.add(new Group(term, best(index, term, limit)));
        return groups;
    }

    /** "nvidia stock" becomes "nvidia", "the home depot inc" becomes "home depot". */
    static String withoutNoise(String q) {
        List<String> words = new ArrayList<>(Arrays.asList(q.split(" ")));
        words.removeIf(w -> w.isEmpty() || QUERY_NOISE.contains(w));
        return words.isEmpty() ? q : String.join(" ", words);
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
        // Also try without words that aren't part of a name, like "stock" or "inc".
        String plain = withoutNoise(q);
        if (!plain.equals(q)) base = Math.max(base, baseScore(e, plain));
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
        // "jp morgan" for JPMorgan Chase, "coca cola" for Coca-Cola.
        if (!oneWord && joined.length() >= 5 && e.cleanJoined.startsWith(joined)) return NAME_PREFIX - 10;
        if (oneWord && q.length() >= 3) {
            for (String w : e.words) if (w.equals(q)) return NAME_WORD;
        }
        if (oneWord && q.length() >= 2 && q.length() <= 5 && e.symbolLower.startsWith(q)) return SYMBOL_PREFIX - 20 * (e.symbolLower.length() - q.length());
        if (oneWord && q.length() >= 3) {
            for (String w : e.words) if (w.startsWith(q)) return WORD_PREFIX;
        }
        // Several words: each one has to start a word of the name, or be a close misspelling of one.
        if (!oneWord) return wordByWord(e, q);
        // Typos in a single word.
        if (q.length() >= 4) {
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

    /**
     * Compares a query of several words with a name word by word, in any order. Each typed word must
     * start a different word of the name ("bank amer"), or be a close misspelling of one ("bank of
     * amercia"). Small words like "of" may be left out of either. Returns 0 when it isn't a match.
     */
    private static int wordByWord(Entry e, String q) {
        List<String> typed = new ArrayList<>(Arrays.asList(q.split(" ")));
        typed.removeIf(w -> w.isEmpty() || SMALL_WORDS.contains(w));
        if (typed.isEmpty() || e.words.length == 0) return 0;
        boolean[] used = new boolean[e.words.length];
        int edits = 0;
        for (String w : typed) {
            int found = -1;
            int foundEdits = Integer.MAX_VALUE;
            for (int i = 0; i < e.words.length; i++) {
                if (used[i]) continue;
                String nameWord = e.words[i];
                int d;
                if (nameWord.startsWith(w) && (w.length() >= 2 || nameWord.length() == 1)) {
                    d = 0;
                } else if (w.length() >= 4) {
                    int max = w.length() <= 5 ? 1 : 2;
                    d = distance(w, nameWord, max);
                    // A misspelled start of a longer word ("amer" for "american") counts too.
                    if (d > max && nameWord.length() > w.length()) d = distance(w, nameWord.substring(0, w.length()), max);
                    if (d > max) continue;
                } else {
                    continue;
                }
                if (d < foundEdits) {
                    found = i;
                    foundEdits = d;
                    if (d == 0) break;
                }
            }
            if (found < 0) return 0;
            used[found] = true;
            edits += foundEdits;
        }
        if (edits == 0) return ALL_WORDS;
        int s = FUZZY - 40 * edits;
        return s >= MIN_SCORE ? s : 0;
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
