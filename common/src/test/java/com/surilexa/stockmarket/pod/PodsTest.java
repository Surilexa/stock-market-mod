package com.surilexa.stockmarket.pod;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import com.surilexa.stockmarket.account.Account;
import com.surilexa.stockmarket.config.StockConfig;
import com.surilexa.stockmarket.market.MarketHours;
import com.surilexa.stockmarket.market.Quote;
import com.surilexa.stockmarket.trade.Ledger;
import com.surilexa.stockmarket.trade.TradeAmount;
import com.surilexa.stockmarket.trade.TradingRules;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PodsTest {
    private static final long HOUR = 3_600_000L;
    private static final long DAY = 24 * HOUR;
    /** A whole minute, since settings are kept to the minute. */
    private static final long NOW = 1_797_600_000_000L;
    private static final UUID ANA = new UUID(0, 1);
    private static final UUID BEN = new UUID(0, 2);
    private static final UUID CAM = new UUID(0, 3);
    private static final UUID DEE = new UUID(0, 4);
    private final StockConfig config = new StockConfig();
    private final Pods pods = new Pods();

    private static BigDecimal d(String s) {
        return new BigDecimal(s);
    }

    private static void same(String expected, BigDecimal actual) {
        assertEquals(0, d(expected).compareTo(actual), "expected " + expected + " but was " + actual);
    }

    private static PodSettings settings(String name) {
        return PodSettings.usual(name, NOW + DAY, NOW + 31 * DAY);
    }

    private Pod make(String name) {
        Pods.Created c = pods.create(ANA, "Ana", settings(name), NOW, config);
        assertNull(c.problem());
        return c.pod();
    }

    /** Ana's pod with Ben and Cam in it, started. */
    private Pod started() {
        Pod pod = make("Winter Cup");
        for (UUID id : List.of(BEN, CAM)) {
            assertNull(pods.invite(pod, ANA, id, id.equals(BEN) ? "Ben" : "Cam", NOW));
            assertNull(pods.accept(pod, id, id.equals(BEN) ? "Ben" : "Cam", NOW));
        }
        assertNull(pods.startNow(pod, ANA, NOW));
        return pod;
    }

    private static Map<String, Quote> price(String symbol, double price) {
        return Map.of(symbol, new Quote(symbol, price, price, price, price, price, NOW, NOW, "test"));
    }

    private static JsonElement item(String id) {
        return JsonParser.parseString("{\"id\":\"" + id + "\",\"count\":3}");
    }

    @Test
    void settingsAreChecked() {
        assertNull(settings("Winter Cup").problem(NOW));
        assertNotNull(settings(" ").problem(NOW));
        assertNotNull(settings("main").problem(NOW));
        assertNotNull(settings("#12").problem(NOW));
        assertNotNull(settings("A name that is far too long to fit").problem(NOW));
        assertNotNull(PodSettings.usual("A", NOW, NOW + DAY).problem(NOW), "starts now");
        assertNotNull(PodSettings.usual("A", NOW + DAY, NOW + DAY + HOUR - 1).problem(NOW), "too short");
        assertNull(PodSettings.usual("A", NOW + DAY, NOW + DAY + HOUR).problem(NOW));
        assertNotNull(PodSettings.usual("A", NOW + DAY, NOW + 400 * DAY).problem(NOW), "too long");
        assertNotNull(PodSettings.usual("A", NOW + 400 * DAY, NOW + 401 * DAY).problem(NOW), "too far ahead");
        PodSettings s = settings("A");
        for (String cash : List.of("99.99", "1000000.01")) {
            assertNotNull(new PodSettings("A", s.startsAt(), s.endsAt(), d(cash), s.hours(), 100, true, false).problem(NOW));
        }
        assertNull(new PodSettings("A", s.startsAt(), s.endsAt(), d("1000000"), s.hours(), 0, true, true).problem(NOW));
        assertNotNull(new PodSettings("A", s.startsAt(), s.endsAt(), d("500"), s.hours(), 201, true, true).problem(NOW));
        same("50000", s.cash());
        PodSettings tidy = new PodSettings("  The   Cup ", NOW + 61_234, NOW + DAY + 59_999, d("500.005"), null, 50, false, true).tidy();
        assertEquals("The Cup", tidy.name());
        assertEquals(NOW + 60_000, tidy.startsAt());
        assertEquals(NOW + DAY, tidy.endsAt());
        same("500.01", tidy.cash());
        assertEquals(new TradingRules(TradingRules.Hours.REGULAR, 50, false, true), tidy.rules());
    }

    @Test
    void namesAndCountsAreLimited() {
        make("Winter Cup");
        assertNotNull(pods.create(BEN, "Ben", settings("winter cup"), NOW, config).problem(), "taken");
        make("Two");
        make("Three");
        assertNotNull(pods.create(ANA, "Ana", settings("Four"), NOW, config).problem(), "three at most");
        assertNull(pods.create(BEN, "Ben", settings("Four"), NOW, config).problem());
        config.allowPods = false;
        assertNotNull(pods.create(CAM, "Cam", settings("Five"), NOW, config).problem());
    }

    @Test
    void onlyInvitedPlayersJoin() {
        Pod pod = make("Winter Cup");
        assertTrue(pod.has(ANA));
        assertNotNull(pods.accept(pod, BEN, "Ben", NOW), "not invited");
        assertNotNull(pods.invite(pod, BEN, CAM, "Cam", NOW), "only the creator invites");
        assertNotNull(pods.invite(pod, ANA, ANA, "Ana", NOW), "already in it");
        assertNull(pods.invite(pod, ANA, BEN, "Ben", NOW));
        assertNotNull(pods.invite(pod, ANA, BEN, "Ben", NOW), "already invited");
        assertEquals(List.of(pod), pods.of(BEN));
        assertTrue(pods.of(CAM).isEmpty());
        assertNull(pods.accept(pod, BEN, "Ben", NOW));
        assertTrue(pod.has(BEN) && pod.invited.isEmpty());
        assertNull(pods.invite(pod, ANA, CAM, "Cam", NOW));
        assertNull(pods.decline(pod, CAM, NOW));
        assertNotNull(pods.accept(pod, CAM, "Cam", NOW));
        assertNotNull(pods.remove(pod, BEN, ANA, NOW));
        assertNull(pods.remove(pod, ANA, BEN, NOW));
        assertFalse(pod.has(BEN));
    }

    @Test
    void theCreatorCancelsInsteadOfLeaving() {
        Pod pod = make("Winter Cup");
        assertNotNull(pods.leave(pod, ANA));
        assertNotNull(pods.cancelProblem(pod, BEN, false));
        assertNull(pods.cancelProblem(pod, BEN, true));
        assertNull(pods.cancelProblem(pod, ANA, false));
        pods.cancel(pod, NOW);
        assertTrue(pods.all().isEmpty());
    }

    @Test
    void settingsLockWhenTheSeasonStarts() {
        Pod pod = make("Winter Cup");
        assertNotNull(pods.edit(pod, BEN, settings("Mine"), NOW));
        assertNull(pods.edit(pod, ANA, settings("Winter Cup"), NOW), "its own name isn't taken");
        assertNull(pods.edit(pod, ANA, settings("Summer Cup"), NOW));
        assertEquals("Summer Cup", pod.name());
        assertNull(pods.invite(pod, ANA, CAM, "Cam", NOW));
        assertNotNull(pods.startNow(pod, BEN, NOW));
        assertNull(pods.startNow(pod, ANA, NOW + HOUR));
        assertEquals(NOW + HOUR, pod.settings.startsAt());
        assertNotNull(pods.edit(pod, ANA, settings("Other"), NOW));
        assertNotNull(pods.remove(pod, ANA, ANA, NOW));
        assertNotNull(pods.cancelProblem(pod, ANA, false));
        assertNull(pods.cancelProblem(pod, ANA, true));
    }

    @Test
    void everyoneStartsEqualAndTradesApart() {
        Pod pod = started();
        assertEquals(Pod.State.RUNNING, pod.state);
        same("50000", pod.account(BEN).cash);
        assertNull(pod.account(DEE));
        assertNull(pods.active(BEN), "the main account until they switch");
        assertNull(pods.use(BEN, pod));
        assertSame(pod, pods.active(BEN));
        assertNotNull(pods.use(DEE, pod));
        assertTrue(Ledger.fillBuy(pod.account(BEN), "AAPL", TradeAmount.parse("100"), d("100"), config).success());
        same("40000.00", pod.account(BEN).cash);
        same("50000", pod.account(ANA).cash);
        assertNull(pods.use(BEN, null));
        assertNull(pods.active(BEN));
    }

    @Test
    void standingsByNetWorthThenJoinOrder() {
        Pod pod = started();
        Ledger.fillBuy(pod.account(BEN), "AAPL", TradeAmount.parse("100"), d("100"), config);
        List<Pod.Standing> up = pod.standings(price("AAPL", 110));
        assertEquals(List.of("Ben", "Ana", "Cam"), up.stream().map(Pod.Standing::name).toList());
        assertEquals(List.of(1, 2, 3), up.stream().map(Pod.Standing::place).toList());
        same("51000.00", up.get(0).netWorth());
        same("2.00", up.get(0).percent());
        assertEquals(List.of("Ana", "Cam", "Ben"), pod.standings(price("AAPL", 90)).stream().map(Pod.Standing::name).toList());
        assertNull(pods.use(BEN, pod));
        assertNull(pods.leave(pod, BEN));
        assertNull(pods.active(BEN));
        assertNull(pod.account(BEN));
        List<Pod.Standing> left = pod.standings(price("AAPL", 110));
        assertEquals("Ben", left.get(2).name());
        assertTrue(left.get(2).left());
        assertEquals(2, pod.playing());
    }

    @Test
    void winnersGetTheRewards() {
        Pod pod = started();
        pod.prizes.get(0).cash = d("500");
        pod.prizes.get(0).items.add(item("minecraft:diamond"));
        pod.prizes.get(2).items.add(item("minecraft:emerald"));
        Ledger.fillBuy(pod.account(CAM), "AAPL", TradeAmount.parse("100"), d("100"), config);
        assertNull(pods.use(CAM, pod));
        assertTrue(pod.over(pod.settings.endsAt()) && !pod.over(pod.settings.endsAt() - 1));
        List<Pods.Payout> paid = pods.finish(pod, price("AAPL", 120), NOW + 31 * DAY);
        assertEquals(Pod.State.ENDED, pod.state);
        assertEquals(2, paid.size());
        assertEquals(CAM, paid.get(0).player());
        same("500", paid.get(0).cash());
        assertEquals(BEN, paid.get(1).player());
        assertFalse(paid.get(1).returned());
        assertNull(pods.active(CAM), "back to the main account");
        assertEquals("1st place in Winter Cup", pods.parcels(CAM).get(0).note());
        assertEquals(item("minecraft:diamond"), pods.nextParcel(CAM).item());
        assertNull(pods.nextParcel(CAM));
        same("52000.00", pod.standings(Map.of()).get(0).netWorth());
        assertNull(pod.members.get(CAM).account);
        assertNotNull(pods.leave(pod, CAM));
        assertFalse(pods.prune(NOW + 100 * DAY));
        assertTrue(pods.prune(NOW + 122 * DAY));
    }

    @Test
    void rewardsNobodyWonGoBack() {
        Pod pod = make("Alone");
        assertNull(pods.startNow(pod, ANA, NOW));
        pod.prizes.get(0).cash = d("100");
        pod.prizes.get(1).cash = d("50");
        pod.prizes.get(1).items.add(item("minecraft:diamond"));
        List<Pods.Payout> paid = pods.finish(pod, Map.of(), NOW + DAY);
        assertEquals(List.of(false, true), paid.stream().map(Pods.Payout::returned).toList());
        assertEquals(ANA, paid.get(1).player());
        assertEquals("back from Alone", pods.parcels(ANA).get(0).note());
    }

    @Test
    void cancellingReturnsEverything() {
        Pod pod = started();
        pod.prizes.get(1).items.add(item("minecraft:diamond"));
        pod.prizes.get(2).cash = d("5");
        assertNull(pods.use(BEN, pod));
        List<Pods.Payout> back = pods.cancel(pod, NOW);
        assertTrue(back.stream().allMatch(p -> p.returned() && p.player().equals(ANA)));
        assertEquals(2, back.size());
        assertEquals(1, pods.parcels(ANA).size());
        assertNull(pods.active(BEN));
        assertTrue(pods.of(BEN).isEmpty());
    }

    @Test
    void rewardsCanGrowButNotShrinkDuringTheSeason() {
        Pod pod = make("Winter Cup");
        assertNull(pods.prizeProblem(pod, ANA, 0, true));
        assertNotNull(pods.prizeProblem(pod, BEN, 0, false));
        assertNotNull(pods.prizeProblem(pod, ANA, 3, false));
        assertNull(pods.startNow(pod, ANA, NOW));
        assertNull(pods.prizeProblem(pod, ANA, 0, false));
        assertNotNull(pods.prizeProblem(pod, ANA, 0, true));
        pods.finish(pod, Map.of(), NOW);
        assertNotNull(pods.prizeProblem(pod, ANA, 0, false));
    }

    @Test
    void findsPodsByNumberAndName() {
        Pod one = make("Winter Cup");
        assertSame(one, pods.find(ANA, ""));
        Pod two = make("Summer Cup");
        assertNull(pods.find(ANA, ""), "which one?");
        assertSame(two, pods.find(ANA, "#" + two.id));
        assertSame(one, pods.find(ANA, one.id));
        assertSame(one, pods.find(ANA, "winter cup"));
        assertSame(two, pods.find(ANA, "Sum"));
        assertNull(pods.find(BEN, "Winter Cup"), "not theirs");
    }

    @Test
    void savesAndLoads() {
        Pod pod = started();
        pod.prizes.get(0).items.add(item("minecraft:diamond"));
        Ledger.fillBuy(pod.account(BEN), "AAPL", TradeAmount.parse("10"), d("100"), config);
        assertNull(pods.use(BEN, pod));
        Gson gson = new Gson();
        Pods loaded = gson.fromJson(gson.toJson(pods), Pods.class);
        loaded.sanitize();
        Pod same = loaded.get(pod.id);
        assertEquals(pod.settings, same.settings);
        assertEquals(List.of(ANA, BEN, CAM), List.copyOf(same.members.keySet()));
        Account ben = same.account(BEN);
        same("10", ben.positions.get("AAPL").shares);
        assertSame(same, loaded.active(BEN));
        assertEquals(item("minecraft:diamond"), same.prizes.get(0).items.get(0));
        assertNotNull(loaded.create(DEE, "Dee", settings("winter cup"), NOW, config).problem());
        assertEquals("2", loaded.create(DEE, "Dee", settings("New"), NOW, config).pod().id, "numbers aren't used twice");
    }

    @Test
    void damagedSavesLoad() {
        Gson gson = new Gson();
        Pods empty = gson.fromJson("{}", Pods.class);
        empty.sanitize();
        assertTrue(empty.all().isEmpty());
        Pods bad = gson.fromJson("{\"pods\":{\"1\":null,\"2\":{\"id\":\"2\"},\"7\":{\"id\":\"7\",\"owner\":\"" + ANA + "\",\"state\":\"RUNNING\","
                + "\"settings\":{\"name\":\"A\",\"startsAt\":1,\"endsAt\":2,\"cash\":100,\"hours\":\"REGULAR\",\"shortPercent\":0},"
                + "\"members\":{\"" + ANA + "\":{}},\"prizes\":[null]}},\"active\":{\"" + BEN + "\":\"9\"}}", Pods.class);
        bad.sanitize();
        assertEquals(1, bad.all().size());
        same("100", bad.get("7").account(ANA).cash);
        assertEquals(3, bad.get("7").prizes.size());
        assertNull(bad.active(BEN));
        assertEquals("8", bad.create(BEN, "Ben", settings("New"), NOW, config).pod().id);
    }

    @Test
    void aNewNameShowsEverywhere() {
        Pod pod = make("Winter Cup");
        assertNull(pods.invite(pod, ANA, BEN, "Ben", NOW));
        assertTrue(pods.rename(ANA, "Anna"));
        assertEquals("Anna", pod.ownerName);
        assertEquals("Anna", pod.members.get(ANA).name);
        assertNull(pods.startNow(pod, ANA, NOW));
        assertTrue(pods.rename(ANA, "Annie"));
        assertEquals("Annie", pod.account(ANA).name);
        assertEquals("Annie", pod.standings(Map.of()).get(0).name());
        assertFalse(pods.rename(ANA, "Annie"), "nothing changed");
        assertFalse(pods.rename(DEE, "Dee"), "not in a pod");
    }

    @Test
    void itemsWaitInOrderUntilTheyArePickedUp() {
        assertNull(pods.nextParcel(BEN));
        pods.mail(BEN, new Pods.Parcel(item("minecraft:diamond"), "1st place in Winter Cup"));
        pods.mail(BEN, new Pods.Parcel(item("minecraft:emerald"), "back from Summer Cup"));
        assertEquals(2, pods.parcels(BEN).size());
        assertEquals("1st place in Winter Cup", pods.nextParcel(BEN).note());
        assertEquals(item("minecraft:emerald"), pods.nextParcel(BEN).item());
        assertNull(pods.nextParcel(BEN));
        assertTrue(pods.parcels(BEN).isEmpty());
    }

    @Test
    void placesInWords() {
        assertEquals(List.of("1st", "2nd", "3rd", "4th", "11th", "12th", "13th", "21st", "22nd", "103rd", "111th"),
                java.util.stream.Stream.of(1, 2, 3, 4, 11, 12, 13, 21, 22, 103, 111).map(Pods::place).toList());
    }

    // ---------------------------------------------------------------- seasons that repeat, and the server's own

    /** Mon, Dec 21, 2026 at 9:30 AM New York time. */
    private static final long MONDAY = MarketHours.openOn("2026-12-21");

    private Pod repeating(Repeat often, long end) {
        Pods.Created c = pods.create(ANA, "Ana", PodSettings.usual("Cup", MONDAY, end).repeating(often), MONDAY - DAY, config);
        assertNull(c.problem());
        return c.pod();
    }

    @Test
    void aSeasonComesBackWithItsPlayers() {
        Pod pod = repeating(Repeat.WEEK, MarketHours.closeOn("2026-12-23"));
        for (UUID id : List.of(BEN, CAM)) {
            assertNull(pods.invite(pod, ANA, id, "P", NOW));
            assertNull(pods.accept(pod, id, "P", NOW));
        }
        pod.prizes.get(0).cash = d("500");
        assertNull(pods.startNow(pod, ANA, MONDAY - 5 * HOUR), "starting early doesn't move later seasons");
        assertNull(pods.leave(pod, CAM));
        assertEquals(MarketHours.openOn("2026-12-28"), pod.next.startsAt());
        assertEquals(MarketHours.closeOn("2026-12-30"), pod.next.endsAt());
        pods.finish(pod, Map.of(), pod.settings.endsAt());
        Pod two = pods.followUp(pod, pod.settings.endsAt(), config);
        assertEquals(Pod.State.OPEN, two.state);
        assertEquals("Cup (season 2)", two.title());
        assertEquals(List.of(ANA, BEN), List.copyOf(two.members.keySet()), "Cam gave up");
        assertFalse(two.hasPrizes(), "the creator's rewards were given away");
        assertNull(pods.startNow(two, ANA, two.settings.startsAt()));
        same("50000", two.account(BEN).cash);
        assertEquals(MarketHours.openOn("2027-01-04"), two.next.startsAt());
    }

    @Test
    void repeatingStopsWhenItShould() {
        Pod pod = repeating(Repeat.WEEK, MarketHours.closeOn("2026-12-23"));
        assertNull(pods.startNow(pod, ANA, MONDAY));
        assertNotNull(pods.repeat(pod, BEN, Repeat.OFF, MONDAY), "only the creator");
        assertNotNull(pods.repeat(pod, ANA, Repeat.DAY, MONDAY), "three days don't fit in one");
        assertNull(pods.repeat(pod, ANA, Repeat.OFF, MONDAY));
        assertNull(pod.next);
        pods.finish(pod, Map.of(), pod.settings.endsAt());
        assertNull(pods.followUp(pod, pod.settings.endsAt(), config));

        Pod left = repeating(Repeat.WEEK, MarketHours.closeOn("2026-12-23"));
        assertNull(pods.startNow(left, ANA, MONDAY));
        assertNull(pods.leave(left, ANA));
        pods.finish(left, Map.of(), left.settings.endsAt());
        assertNull(pods.followUp(left, left.settings.endsAt(), config), "its creator gave up");
    }

    @Test
    void theNextSeasonCanBeChangedWhileOneIsOn() {
        Pod pod = repeating(Repeat.WEEK, MarketHours.closeOn("2026-12-23"));
        assertNull(pods.startNow(pod, ANA, MONDAY));
        assertNotNull(pods.edit(pod, ANA, pod.next.during(pod.settings.endsAt() - HOUR, pod.next.endsAt()), MONDAY), "runs into this one");
        long start = MarketHours.openOn("2026-12-29");
        PodSettings s = pod.next.during(start, MarketHours.closeOn("2026-12-29"));
        assertNull(pods.edit(pod, ANA, s, MONDAY));
        assertEquals(MONDAY, pod.settings.startsAt(), "the season that's on stays as it is");
        pods.finish(pod, Map.of(), pod.settings.endsAt());
        Pod two = pods.followUp(pod, pod.settings.endsAt(), config);
        assertEquals(s, two.settings);
        assertNull(pods.startNow(two, ANA, start));
        assertEquals(MarketHours.openOn("2027-01-05"), two.next.startsAt(), "later ones follow the new times");
    }

    @Test
    void seasonsMissedWhileTheServerWasOffAreSkipped() {
        Pod pod = repeating(Repeat.WEEK, MarketHours.closeOn("2026-12-23"));
        assertTrue(pods.moveOn(pod, MarketHours.openOn("2027-01-06")));
        assertEquals(MarketHours.openOn("2027-01-11"), pod.settings.startsAt());
        assertNull(pods.startNow(pod, ANA, pod.settings.startsAt()));
        long late = MarketHours.openOn("2027-02-03");
        pods.finish(pod, Map.of(), late);
        assertEquals(MarketHours.openOn("2027-02-08"), pods.followUp(pod, late, config).settings.startsAt());
        assertFalse(pods.moveOn(make("Once"), NOW + 60 * DAY));
    }

    @Test
    void onlyTheLastSeasonsAreKept() {
        Pod pod = repeating(Repeat.DAY, MarketHours.closeOn("2026-12-21"));
        for (int i = 0; i < 15; i++) {
            assertNull(pods.startNow(pod, ANA, pod.settings.startsAt()));
            long end = pod.settings.endsAt();
            pods.finish(pod, Map.of(), end);
            pod = pods.followUp(pod, end, config);
        }
        assertEquals(16, pod.season);
        assertEquals(Pods.KEEP_ENDED_SEASONS + 1, pods.all().size());
    }

    @Test
    void everyoneCanJoinAServerSeasonButNobodyHasTo() {
        long before = MONDAY - DAY;
        Pod pod = pods.createForServer(PodSettings.usual("Big One", MONDAY, MarketHours.closeOn("2026-12-23")).repeating(Repeat.WEEK), before).pod();
        assertTrue(pod.members.isEmpty());
        assertTrue(pods.of(BEN).isEmpty(), "not announced yet");
        assertEquals(List.of(pod), pods.of(BEN, true));
        assertNotNull(pods.accept(pod, BEN, "Ben", before));
        assertNotNull(pods.announce(pod, BEN, before));
        assertNull(pods.announce(pod, Pod.SERVER, before));
        assertEquals(List.of(pod), pods.of(BEN));
        assertTrue(pod.isInvited(BEN, before) && pod.members.isEmpty());
        assertNull(pods.accept(pod, BEN, "Ben", before));
        assertNull(pods.decline(pod, CAM, NOW));
        assertFalse(pod.isInvited(CAM, before));
        assertTrue(pod.canJoin(CAM, before), "they can change their mind");
        pod.prizes.get(0).cash = d("500");
        pod.prizes.get(0).items.add(item("minecraft:diamond"));
        pod.prizes.get(2).cash = d("50");

        assertNull(pods.startNow(pod, Pod.SERVER, MONDAY));
        assertNull(pods.accept(pod, DEE, "Dee", MONDAY + HOUR), "joining late is fine");
        same("50000", pod.account(DEE).cash);
        assertNull(pods.leave(pod, DEE));
        assertNotNull(pods.accept(pod, DEE, "Dee", MONDAY + HOUR), "but not twice");
        long end = pod.settings.endsAt();
        assertNotNull(pods.accept(pod, CAM, "Cam", end), "over");
        List<Pods.Payout> paid = pods.finish(pod, Map.of(), end);
        assertEquals(1, paid.size(), "nobody came 3rd, and nobody gets that back");
        assertEquals(BEN, paid.get(0).player());
        Pod two = pods.followUp(pod, end, config);
        assertTrue(two.members.isEmpty() && two.isInvited(BEN, end) && two.isInvited(CAM, end), "everyone is asked again");
        same("500", two.prizes.get(0).cash);
        assertEquals(1, two.prizes.get(0).items.size());
        assertNull(pods.prizeProblem(two, Pod.SERVER, 0, true));
        assertTrue(pods.cancel(two, NOW).isEmpty());
    }

    @Test
    void aParcelIsTakenOnlyOnce() {
        Pods.Parcel one = new Pods.Parcel(item("minecraft:diamond"), "a");
        Pods.Parcel twin = new Pods.Parcel(item("minecraft:diamond"), "a");
        pods.mail(BEN, one);
        pods.mail(BEN, twin);
        assertTrue(pods.take(BEN, twin));
        assertFalse(pods.take(BEN, twin));
        assertSame(one, pods.parcels(BEN).get(0));
        Pods.Parcel rest = new Pods.Parcel(item("minecraft:emerald"), "a");
        assertTrue(pods.replace(BEN, one, rest));
        assertFalse(pods.take(BEN, one));
        assertTrue(pods.take(BEN, rest));
        assertTrue(pods.parcels(BEN).isEmpty());
    }

    @Test
    void repeatsAreSaved() {
        Pod pod = repeating(Repeat.MONTH, MarketHours.closeOn("2027-01-15"));
        assertNull(pods.startNow(pod, ANA, MONDAY));
        Gson gson = new Gson();
        Pods loaded = gson.fromJson(gson.toJson(pods), Pods.class);
        loaded.sanitize();
        assertEquals(pod.next, loaded.get(pod.id).next);
        assertEquals(Repeat.MONTH, loaded.get(pod.id).settings.repeat());
        // A pod saved before seasons could repeat.
        Pods old = gson.fromJson("{\"pods\":{\"7\":{\"id\":\"7\",\"owner\":\"" + ANA + "\",\"state\":\"OPEN\",\"settings\":{\"name\":\"A\","
                + "\"startsAt\":1,\"endsAt\":2,\"cash\":100,\"hours\":\"REGULAR\",\"shortPercent\":0}}}}", Pods.class);
        old.sanitize();
        assertEquals(Repeat.OFF, old.get("7").settings.repeat());
        assertTrue(old.get("7").settings.inviteNew());
        assertEquals("A", old.get("7").title());
    }

    @Test
    void invitedPlayersCanJoinWhileTheSeasonIsOn() {
        Pod pod = make("Winter Cup");
        assertNull(pods.invite(pod, ANA, BEN, "Ben", NOW));
        assertNull(pods.startNow(pod, ANA, NOW + HOUR));
        long now = NOW + 2 * HOUR;
        assertTrue(pod.isInvited(BEN, now), "an invitation from before the start still counts");
        assertNull(pods.accept(pod, BEN, "Ben", now));
        same("50000", pod.account(BEN).cash);
        assertNotNull(pods.remove(pod, ANA, BEN, NOW), "nobody can be thrown out of a season that's on");
        assertNotNull(pods.accept(pod, CAM, "Cam", now), "not invited");
        assertNull(pods.invite(pod, ANA, CAM, "Cam", now));
        assertNull(pods.remove(pod, ANA, CAM, NOW), "but an invitation can be taken back");
        assertFalse(pod.canJoin(CAM, now));
        assertNull(pods.leave(pod, BEN));
        assertNotNull(pods.accept(pod, BEN, "Ben", now), "giving up is for good");

        long end = pod.settings.endsAt();
        assertNull(pods.invite(pod, ANA, DEE, "Dee", end - HOUR));
        assertNotNull(pods.accept(pod, DEE, "Dee", end), "over");
        assertNotNull(pods.invite(pod, ANA, CAM, "Cam", end));
        pods.finish(pod, Map.of(), end);
        assertTrue(pod.invited.isEmpty() && pod.invitedAt.isEmpty());
        assertTrue(pods.of(DEE).isEmpty());
    }

    private Pod serverSeason(boolean inviteNew) {
        Pod pod = pods.createForServer(settings("Big One").repeating(Repeat.WHEN_OVER).invitingNew(inviteNew), NOW).pod();
        assertNull(pods.announce(pod, Pod.SERVER, NOW + HOUR));
        return pod;
    }

    @Test
    void nobodyIsAskedTwiceInOneDay() {
        Pod pod = serverSeason(true);
        long now = NOW + HOUR;
        assertTrue(pods.ask(pod, BEN, now));
        assertFalse(pods.ask(pod, BEN, now + HOUR), "the admin pressed Invite all again");
        assertFalse(pods.greet(pod, BEN, NOW - DAY, now + 2 * DAY), "joining the server again doesn't ask again");
        assertTrue(pods.ask(pod, BEN, now + DAY), "a reminder the next day is fine");
        assertTrue(pod.isInvited(BEN, now), "it still shows in the app");
        assertNull(pods.accept(pod, BEN, "Ben", now));
        assertFalse(pods.ask(pod, BEN, now + 3 * DAY));
        assertNull(pods.decline(pod, CAM, NOW));
        assertFalse(pods.ask(pod, CAM, now));
    }

    @Test
    void newPlayersAreInvitedWhenTheSeasonWantsThat() {
        Pod on = serverSeason(true);
        long later = NOW + 5 * DAY;
        assertNull(pods.startNow(on, Pod.SERVER, NOW + 2 * DAY));
        assertTrue(pods.greet(on, BEN, later, later), "also while it's on");
        assertNull(pods.accept(on, BEN, "Ben", later));
        pods.cancel(on, NOW);

        Pod off = serverSeason(false);
        assertTrue(pods.greet(off, CAM, NOW - DAY, later), "they played here before, so Invite all was for them too");
        assertFalse(pods.greet(off, DEE, later, later));
        assertFalse(off.isInvited(DEE, later));
        assertTrue(off.canJoin(DEE, later), "they can still join by themself");
        assertNotNull(pods.inviteNew(off, BEN, true, later));
        assertNull(pods.startNow(off, Pod.SERVER, later));
        assertNull(pods.inviteNew(off, Pod.SERVER, true, later), "it can change while the season is on");
        assertTrue(off.settings.inviteNew() && off.next.inviteNew());
        assertTrue(pods.greet(off, BEN, later + HOUR, later + HOUR));
        assertNotNull(pods.inviteNew(make("Ours"), ANA, true, NOW));
    }

    @Test
    void anInvitationLastsOneDay() {
        Pod pod = make("Cup");
        assertNull(pods.invite(pod, ANA, BEN, "Ben", NOW));
        assertNull(pods.invite(pod, ANA, CAM, "Cam", NOW + HOUR));
        assertTrue(pods.expireInvites(NOW + DAY - 1).isEmpty());
        assertTrue(pod.isInvited(BEN, NOW + DAY - 1));
        assertFalse(pod.isInvited(BEN, NOW + DAY));
        assertNotNull(pods.accept(pod, BEN, "Ben", NOW + DAY), "too late");
        assertEquals(List.of(new Pods.Expired(pod, BEN, "Ben")), pods.expireInvites(NOW + DAY));
        assertEquals(List.of(CAM), List.copyOf(pod.invited.keySet()));
        assertNull(pods.invite(pod, ANA, BEN, "Ben", NOW + DAY), "they can be invited again");
        assertNull(pods.accept(pod, BEN, "Ben", NOW + DAY + HOUR));
        assertNull(pods.accept(pod, CAM, "Cam", NOW + DAY));
        assertTrue(pod.invited.isEmpty() && pod.invitedAt.isEmpty());
    }

    @Test
    void invitingTheSamePlayerAgainAndAgainHasToWait() {
        long minute = 60_000;
        Pod pod = make("Cup");
        assertNull(pods.invite(pod, ANA, BEN, "Ben", NOW));
        assertNull(pods.remove(pod, ANA, BEN, NOW));
        assertTrue(pods.invite(pod, ANA, BEN, "Ben", NOW + 1).contains("again in 1 minute"));
        assertNull(pods.invite(pod, ANA, CAM, "Cam", NOW + 1), "other players can be invited");
        assertNull(pods.invite(pod, ANA, BEN, "Ben", NOW + minute));

        assertNull(pods.remove(pod, ANA, BEN, NOW + minute));
        assertTrue(pods.invite(pod, ANA, BEN, "Ben", NOW + 2 * minute).contains("again in 9 minutes"));
        Pod other = make("Other Cup");
        assertNotNull(pods.invite(other, ANA, BEN, "Ben", NOW + 2 * minute), "another pod doesn't get around it");
        assertNull(pods.invite(other, ANA, BEN, "Ben", NOW + 11 * minute));

        pods.cancel(other, NOW + 11 * minute);
        assertTrue(pods.invite(pod, ANA, BEN, "Ben", NOW + 12 * minute).contains("again in 59 minutes"), "cancelling the pod counts too");
        assertNull(pods.invite(pod, ANA, BEN, "Ben", NOW + 71 * minute));
        assertNull(pods.decline(pod, BEN, NOW + 71 * minute));
        assertNotNull(pods.invite(pod, ANA, BEN, "Ben", NOW + 72 * minute), "so does turning it down");

        long later = NOW + 71 * minute + DAY;
        assertNull(pods.invite(pod, ANA, BEN, "Ben", later));
        assertNull(pods.remove(pod, ANA, BEN, later));
        assertNull(pods.invite(pod, ANA, BEN, "Ben", later + minute), "a day later it starts over");
    }

    @Test
    void theDescriptionIsTidyAndOldPodsHaveNone() {
        PodSettings s = settings("Cup").describedAs("  Winner  picks\tthe next\r\n\n\n\nbase!\u00a7c  ").tidy();
        assertEquals("Winner picks the next\n\nbase!c", s.description());
        assertNull(s.problem(NOW));
        assertNotNull(settings("Cup").describedAs("a".repeat(PodSettings.MAX_DESCRIPTION + 1)).problem(NOW));
        assertEquals("", new com.google.gson.Gson().fromJson("{\"name\":\"Old\"}", PodSettings.class).description());
        assertEquals(s.description(), s.during(NOW + DAY, NOW + 9 * DAY).repeating(Repeat.WEEK).invitingNew(false).description(), "the next season keeps it");
        PodDraft d = PodDraft.of("7", s, false);
        assertEquals(s, d.settings());
        d.description = "New";
        assertEquals("New", d.settings().description());
    }
}
