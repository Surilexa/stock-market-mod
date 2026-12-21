package com.surilexa.stockmarket.client;

import com.surilexa.stockmarket.network.Payloads;
import com.surilexa.stockmarket.trade.Money;
import com.surilexa.stockmarket.trade.TradingRules;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Client side of limit orders and stops, shared by the Phone and the Computer: the ticket's order
 * type, how long a new order lasts, and the text shown for orders.
 */
public final class LimitTicket {
    public static final int UNTIL_CLOSE = 0;
    public static final int UNTIL_CANCELLED = -1;
    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("EEE MMM d, h:mm a", Locale.US)
            .withZone(ZoneId.systemDefault());
    private static final DateTimeFormatter ENDS = DateTimeFormatter.ofPattern("EEE h:mm a", Locale.US).withZone(ZoneId.systemDefault());

    public enum Kind { MARKET, LIMIT, STOP, TRAILING, ALERT, REPEAT }

    public static Kind kind = Kind.MARKET;
    private static int pickedHours = UNTIL_CLOSE;
    private static int pickedStopHours = UNTIL_CANCELLED;

    private LimitTicket() {}

    public static boolean allowed() {
        Payloads.Portfolio p = ClientMarketData.portfolio();
        return p == null || p.limitOrders();
    }

    public static boolean stopsAllowed() {
        Payloads.Portfolio p = ClientMarketData.portfolio();
        return p == null || p.stopOrders();
    }

    public static Kind current(boolean phone) {
        return switch (kind) {
            case LIMIT -> allowed() ? Kind.LIMIT : Kind.MARKET;
            case STOP -> stopsAllowed() ? Kind.STOP : Kind.MARKET;
            case TRAILING -> stopsAllowed() ? (phone ? Kind.STOP : Kind.TRAILING) : Kind.MARKET;
            case ALERT -> !phone && alertsAllowed() ? Kind.ALERT : Kind.MARKET;
            case REPEAT -> !phone && recurringAllowed() ? Kind.REPEAT : Kind.MARKET;
            default -> Kind.MARKET;
        };
    }

    public static boolean alertsAllowed() {
        Payloads.Portfolio p = ClientMarketData.portfolio();
        return p == null || p.priceAlerts();
    }

    public static boolean recurringAllowed() {
        Payloads.Portfolio p = ClientMarketData.portfolio();
        return p == null || p.recurringBuys();
    }

    public static List<Payloads.AlertEntry> alerts() {
        Payloads.Portfolio p = ClientMarketData.portfolio();
        return p == null ? List.of() : p.alerts();
    }

    public static List<Payloads.RecurringEntry> recurring() {
        Payloads.Portfolio p = ClientMarketData.portfolio();
        return p == null ? List.of() : p.recurring();
    }

    private static final List<String> SCHEDULES = List.of("daily", "mon", "tue", "wed", "thu", "fri", "month-1", "month-15");
    private static String pickedSchedule = "mon";

    public static String schedule() {
        return pickedSchedule;
    }

    public static int scheduleIndex() {
        return SCHEDULES.indexOf(pickedSchedule);
    }

    public static void pickSchedule(int index) {
        if (index >= 0 && index < SCHEDULES.size()) pickedSchedule = SCHEDULES.get(index);
    }

    public static String scheduleLabel(String schedule) {
        if (schedule.startsWith("month-")) return "Monthly (day " + schedule.substring(6) + ")";
        return com.surilexa.stockmarket.trade.StopOrders.capitalized(com.surilexa.stockmarket.trade.RecurringBuys.describeSchedule(schedule));
    }

    public static String shortSchedule(String schedule) {
        if (schedule.equals("daily")) return "Daily";
        if (schedule.startsWith("month-")) return "Day " + schedule.substring(6);
        return com.surilexa.stockmarket.trade.RecurringBuys.describeSchedule(schedule).substring("every ".length()) + "s";
    }

    public static List<DropdownMenu.Option> scheduleOptions() {
        List<DropdownMenu.Option> out = new ArrayList<>();
        for (String s : SCHEDULES) {
            out.add(new DropdownMenu.Option(scheduleLabel(s), "", s.startsWith("month-")
                    ? "Buys on this day each month, or the next day the market is open."
                    : "Buys a few minutes after the market opens."));
        }
        return out;
    }

    public static String nextDate(long epochMs) {
        return DateTimeFormatter.ofPattern("MMM d", Locale.US).withZone(ZoneId.systemDefault()).format(Instant.ofEpochMilli(epochMs));
    }

    public static double alertAway(Payloads.AlertEntry a, Payloads.QuoteEntry q) {
        if (q == null || q.price() <= 0 || a.price().isEmpty()) return Double.NaN;
        return (Double.parseDouble(a.price()) - q.price()) / q.price() * 100.0;
    }

    public static boolean active() {
        return current(false) == Kind.LIMIT;
    }

    public static boolean isStop(Kind k) {
        return k == Kind.STOP || k == Kind.TRAILING;
    }

    public static List<Kind> kinds(boolean phone) {
        List<Kind> out = new ArrayList<>(List.of(Kind.MARKET));
        if (allowed()) out.add(Kind.LIMIT);
        if (stopsAllowed()) {
            out.add(Kind.STOP);
            if (!phone) out.add(Kind.TRAILING);
        }
        if (!phone && alertsAllowed()) out.add(Kind.ALERT);
        if (!phone && recurringAllowed()) out.add(Kind.REPEAT);
        return out;
    }

    public static String kindLabel(Kind k) {
        return switch (k) {
            case MARKET -> "Market";
            case LIMIT -> "Limit";
            case STOP -> "Stop";
            case TRAILING -> "Trail";
            case ALERT -> "Alert";
            case REPEAT -> "Repeat";
        };
    }

    public static int maxHours() {
        Payloads.Portfolio p = ClientMarketData.portfolio();
        return p == null || p.maxOrderHours() <= 0 ? 72 : p.maxOrderHours();
    }

    public static List<Integer> durations() {
        int max = maxHours();
        List<Integer> out = new ArrayList<>();
        out.add(UNTIL_CLOSE);
        for (int h = 8; h <= Math.min(max, 72); h += 8) out.add(h);
        for (int h = 96; h <= Math.min(max, 168); h += 24) out.add(h);
        for (int h = 336; h <= max; h += 168) out.add(h);
        if (out.get(out.size() - 1) != max) out.add(max);
        return out;
    }

    public static int hours() {
        List<Integer> d = durations();
        if (d.contains(pickedHours)) return pickedHours;
        int best = UNTIL_CLOSE;
        for (int h : d) if (h <= pickedHours) best = h;
        return best;
    }

    public static String durationLabel() {
        return durationLabel(hours());
    }

    public static String durationLabel(int h) {
        return h == UNTIL_CLOSE ? "Until close" : h + (h == 1 ? " hour" : " hours");
    }

    public static String shortDurationLabel() {
        int h = hours();
        return h == UNTIL_CLOSE ? "To close" : durationLabel(h);
    }

    public static String durationTip() {
        int h = hours();
        String what = h == UNTIL_CLOSE
                ? "The order lasts until the market closes at 4 PM New York time (the next trading day if it's closed now)."
                : "The order lasts " + h + " hours unless it fills first.";
        return what + startNote() + " Click to pick another length. Orders fill while you're offline, too.";
    }

    public static int maxStopDays() {
        Payloads.Portfolio p = ClientMarketData.portfolio();
        return p == null ? 0 : p.maxStopDays();
    }

    public static int maxTrailPercent() {
        Payloads.Portfolio p = ClientMarketData.portfolio();
        return p == null || p.maxTrailPercent() <= 0 ? 50 : p.maxTrailPercent();
    }

    public static List<Integer> stopDurations() {
        List<Integer> out = new ArrayList<>();
        out.add(UNTIL_CANCELLED);
        out.addAll(durations());
        return out;
    }

    public static int stopHours() {
        List<Integer> d = stopDurations();
        if (d.contains(pickedStopHours)) return pickedStopHours;
        int best = UNTIL_CANCELLED;
        for (int h : d) if (h <= pickedStopHours) best = h;
        return best;
    }

    public static String stopDurationLabel(int h) {
        if (h != UNTIL_CANCELLED) return durationLabel(h);
        int days = maxStopDays();
        return days > 0 ? days + (days == 1 ? " day" : " days") : "Until cancelled";
    }

    public static String shortStopDurationLabel() {
        int h = stopHours();
        if (h == UNTIL_CANCELLED) return maxStopDays() > 0 ? stopDurationLabel(h) : "No end";
        return h == UNTIL_CLOSE ? "To close" : durationLabel(h);
    }

    public static String stopDurationTip() {
        int h = stopHours();
        int days = maxStopDays();
        String what = h != UNTIL_CANCELLED ? (h == UNTIL_CLOSE
                ? "The stop lasts until the market closes at 4 PM New York time."
                : "The stop lasts " + h + " hours unless it sells first.")
                : days > 0 ? "The stop lasts " + stopDurationLabel(h) + " (this server's longest) unless it sells first."
                : "The stop lasts until you cancel it, so your shares stay protected.";
        return what + " Click to pick another length. Stops work while you're offline, too.";
    }

    public static List<DropdownMenu.Option> stopDurationOptions() {
        List<DropdownMenu.Option> out = new ArrayList<>();
        for (int h : stopDurations()) {
            if (h == UNTIL_CANCELLED) {
                int days = maxStopDays();
                out.add(days > 0
                        ? new DropdownMenu.Option(stopDurationLabel(h), "longest", "Lasts " + stopDurationLabel(h) + ", this server's longest, unless it sells first.")
                        : new DropdownMenu.Option(stopDurationLabel(h), "no end", "Lasts until you cancel it, even while you're offline. Recommended."));
                continue;
            }
            long ends = endTime(h);
            String tip = h == UNTIL_CLOSE ? "Lasts until the market closes at 4 PM New York time" : "Lasts " + h + " hours unless it sells first";
            out.add(new DropdownMenu.Option(durationLabel(h), ENDS.format(Instant.ofEpochMilli(ends)),
                    tip + ". Ends " + WHEN.format(Instant.ofEpochMilli(ends)) + "." + startNote()));
        }
        return out;
    }

    public static int stopDurationIndex() {
        return stopDurations().indexOf(stopHours());
    }

    public static void pickStopDuration(int index) {
        List<Integer> d = stopDurations();
        if (index >= 0 && index < d.size()) pickedStopHours = d.get(index);
    }

    public static String startingStop(Payloads.QuoteEntry q) {
        if (q == null || q.price() <= 0) return "";
        BigDecimal p = BigDecimal.valueOf(q.price()).multiply(new BigDecimal("0.95"));
        return p.setScale(p.compareTo(BigDecimal.ONE) >= 0 ? 2 : 4, RoundingMode.HALF_UP).toPlainString();
    }

    public static String startingTrail() {
        return "10";
    }

    public static String startingValue(Kind k, Payloads.QuoteEntry q) {
        return switch (k) {
            case LIMIT -> startingLimit(q);
            case STOP -> startingStop(q);
            case TRAILING -> startingTrail();
            default -> "";
        };
    }

    public static String stopText(String typed) {
        return limitText(typed.replace("%", ""));
    }

    public static String stopProblem(Kind k, String typed, Payloads.QuoteEntry q) {
        String text = stopText(typed);
        if (text.isEmpty()) return k == Kind.TRAILING ? "Enter a trail, like 10 for 10%" : "Enter a stop price";
        BigDecimal value = new BigDecimal(text);
        if (k == Kind.TRAILING) {
            int max = maxTrailPercent();
            if (value.compareTo(BigDecimal.ONE) < 0 || value.compareTo(BigDecimal.valueOf(max)) > 0) return "Trail must be 1% to " + max + "%";
            return null;
        }
        if (q != null && q.price() > 0 && value.compareTo(BigDecimal.valueOf(q.price())) >= 0) {
            return "Stop must be under " + Money.usd(q.price());
        }
        return null;
    }

    public static String stopEstimate(Kind k, String typed, Payloads.QuoteEntry q) {
        String text = stopText(typed);
        if (text.isEmpty() || q == null || q.price() <= 0 || stopProblem(k, typed, q) != null) return "";
        BigDecimal price = BigDecimal.valueOf(q.price());
        BigDecimal value = new BigDecimal(text);
        if (k == Kind.TRAILING) {
            BigDecimal stop = price.multiply(BigDecimal.valueOf(100).subtract(value)).divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP);
            return "Starts at " + Money.usd(stop) + " (-" + value.stripTrailingZeros().toPlainString() + "%)";
        }
        double below = price.subtract(value).doubleValue() / price.doubleValue() * 100;
        return "Sells at " + Money.usd(value) + String.format(Locale.US, " (-%.1f%%)", below);
    }

    public static List<Payloads.OrderEntry> stopsFor(String symbol) {
        List<Payloads.OrderEntry> out = new ArrayList<>();
        for (Payloads.OrderEntry o : orders()) if (o.isStop() && o.symbol().equals(symbol)) out.add(o);
        out.sort((a, b) -> stopPrice(b).compareTo(stopPrice(a)));
        return out;
    }

    public static boolean protectedStock(String symbol) {
        for (Payloads.OrderEntry o : orders()) if (o.isStop() && o.symbol().equals(symbol)) return true;
        return false;
    }

    public static boolean fullyProtected(String symbol) {
        return protectedStock(symbol) && freeShares(symbol).signum() <= 0;
    }

    public static BigDecimal stopPrice(Payloads.OrderEntry o) {
        try {
            return o.stop().isEmpty() ? BigDecimal.ZERO : new BigDecimal(o.stop());
        } catch (NumberFormatException e) {
            return BigDecimal.ZERO;
        }
    }

    public static String trail(Payloads.OrderEntry o) {
        try {
            return new BigDecimal(o.trail()).stripTrailingZeros().toPlainString() + "%";
        } catch (NumberFormatException e) {
            return "?%";
        }
    }

    public static String stopCell(Payloads.OrderEntry o) {
        return o.trailing() ? trail(o) + " trail" : Money.usd(stopPrice(o));
    }

    public static String stopLine(Payloads.OrderEntry o, Payloads.QuoteEntry q) {
        BigDecimal stop = stopPrice(o);
        if (o.trailing()) return "Trail " + trail(o) + ", stop " + Money.usd(stop);
        if (q == null || q.price() <= 0) return "Stop " + Money.usd(stop);
        if (reached(o, q)) return "Stop " + Money.usd(stop) + ", reached";
        double below = (q.price() - stop.doubleValue()) / q.price() * 100;
        return "Stop " + Money.usd(stop) + String.format(Locale.US, ", %.1f%% under", below);
    }

    public static String typeLabel(Payloads.OrderEntry o) {
        if (o.trailing()) return "Trail";
        if (o.isStop()) return "Stop";
        return o.buy() ? "Buy" : "Sell";
    }

    public static String noun(Payloads.OrderEntry o) {
        return o.trailing() ? "trailing stop" : o.isStop() ? "stop" : "order";
    }

    public static double away(Payloads.OrderEntry o, Payloads.QuoteEntry q) {
        if (q == null || q.price() <= 0) return Double.NaN;
        BigDecimal target = o.isStop() ? stopPrice(o) : new BigDecimal(o.limit());
        return (target.doubleValue() - q.price()) / q.price() * 100;
    }

    public static boolean reached(Payloads.OrderEntry o, Payloads.QuoteEntry q) {
        if (q == null || q.price() <= 0) return false;
        if (o.isStop()) return q.price() <= stopPrice(o).doubleValue();
        double limit = new BigDecimal(o.limit()).doubleValue();
        return o.buy() ? q.price() <= limit : q.price() >= limit;
    }

    public static BigDecimal heldShares(String symbol) {
        BigDecimal total = BigDecimal.ZERO;
        for (Payloads.OrderEntry o : orders()) if (!o.buy() && o.symbol().equals(symbol)) total = total.add(new BigDecimal(o.held()));
        return total;
    }

    public static BigDecimal freeShares(String symbol) {
        Payloads.Holding h = ClientMarketData.holding(symbol);
        if (h == null) return BigDecimal.ZERO;
        return new BigDecimal(h.shares()).subtract(heldShares(symbol)).max(BigDecimal.ZERO);
    }

    public static String stopBlocked(String symbol) {
        if (symbol == null || ClientMarketData.holding(symbol) == null) return "You don't own any " + symbol;
        if (freeShares(symbol).signum() <= 0) {
            return "All your " + symbol + " shares are already held by your stops or limit sells. Cancel one to put a stop on them";
        }
        return null;
    }

    public static long startTime() {
        Payloads.MarketSnapshot snap = ClientMarketData.snapshot();
        return ClientMarketData.rules().orderStart(System.currentTimeMillis(), snap != null && snap.marketOpen(),
                snap != null && snap.extendedHours());
    }

    private static String opening() {
        return ClientMarketData.rules().hours() == TradingRules.Hours.REGULAR ? "the market opens" : "pre-market trading starts";
    }

    private static String startNote() {
        long start = startTime();
        return start > System.currentTimeMillis()
                ? " The market is closed, so the order starts when " + opening() + " (" + ENDS.format(Instant.ofEpochMilli(start)) + ") and its hours count from then."
                : "";
    }

    public static long endTime(int h) {
        long start = startTime();
        return h == UNTIL_CLOSE ? com.surilexa.stockmarket.market.MarketHours.nextClose(start) : start + h * 3_600_000L;
    }

    public static List<DropdownMenu.Option> durationOptions() {
        List<DropdownMenu.Option> out = new ArrayList<>();
        String note = startNote();
        for (int h : durations()) {
            long ends = endTime(h);
            String tip = h == UNTIL_CLOSE ? "Lasts until the market closes at 4 PM New York time"
                    : h % 24 == 0 ? "Lasts " + (h / 24) + (h == 24 ? " day" : " days") + " unless it fills first"
                    : "Lasts " + h + " hours unless it fills first";
            out.add(new DropdownMenu.Option(durationLabel(h), ENDS.format(Instant.ofEpochMilli(ends)),
                    tip + ". Ends " + WHEN.format(Instant.ofEpochMilli(ends)) + "." + note));
        }
        return out;
    }

    public static int durationIndex() {
        return durations().indexOf(hours());
    }

    public static void pickDuration(int index) {
        List<Integer> d = durations();
        if (index >= 0 && index < d.size()) pickedHours = d.get(index);
    }

    public static List<DropdownMenu.Option> kindOptions(boolean phone) {
        List<DropdownMenu.Option> out = new ArrayList<>();
        for (Kind k : kinds(phone)) out.add(new DropdownMenu.Option(kindName(k), kindNote(k), kindTip(k)));
        return out;
    }

    private static String kindName(Kind k) {
        return switch (k) {
            case MARKET -> "Market";
            case LIMIT -> "Limit";
            case STOP -> "Stop-loss";
            case TRAILING -> "Trailing stop";
            case ALERT -> "Price alert";
            case REPEAT -> "Recurring buy";
        };
    }

    private static String kindNote(Kind k) {
        return switch (k) {
            case MARKET -> "trade now";
            case LIMIT -> "your price";
            case STOP -> "if it falls";
            case TRAILING -> "follows it up";
            case ALERT -> "just tells you";
            case REPEAT -> "on a schedule";
        };
    }

    private static String kindAbout(Kind k) {
        return switch (k) {
            case MARKET -> "Buy or sell right now.";
            case LIMIT -> "Wait for a price you pick.";
            case STOP -> "Sell if the price falls too far.";
            case TRAILING -> "A stop-loss that moves up with the price.";
            case ALERT -> "Get a message. Nothing is traded.";
            case REPEAT -> "Buy the same amount again and again.";
        };
    }

    private static String kindTip(Kind k) {
        String facts = switch (k) {
            case MARKET -> fact("Price", "the current one") + fact("When", "right away");
            case LIMIT -> fact("Buys", "at your price or lower") + fact("Sells", "at your price or higher") + fact("Lasts", "up to " + maxHours() + " hours")
                    + fact("Offline", "still works");
            case STOP -> fact("When", "the stock falls to your stop price") + fact("Price", "the market price then") + fact("Lasts", "until you cancel it")
                    + fact("Offline", "still works");
            case TRAILING -> fact("When", "the stock falls a set percent from its highest price") + fact("Price", "the market price then")
                    + fact("Moves", "up with the stock, never down") + fact("Offline", "still works");
            case ALERT -> fact("When", "the stock reaches your price, or moves a percent in one day");
            case REPEAT -> fact("Amount", "the same dollars every time") + fact("When", "every weekday, week or month") + fact("Offline", "still works");
        };
        return "\u00a76" + kindName(k) + "\u00a7r\n" + kindAbout(k) + "\n" + facts;
    }

    private static String fact(String label, String text) {
        return "\n\u00a77" + label + ":\u00a7r " + text;
    }

    public static String kindsTip(boolean phone) {
        StringBuilder out = new StringBuilder("Click to pick the order type");
        for (Kind k : kinds(phone)) out.append("\n\n\u00a76").append(kindName(k)).append("\u00a7r\n").append(kindAbout(k));
        return out.toString();
    }

    public static int kindIndex(boolean phone) {
        return Math.max(0, kinds(phone).indexOf(current(phone)));
    }

    public static void pickKind(boolean phone, int index) {
        List<Kind> k = kinds(phone);
        if (index >= 0 && index < k.size()) kind = k.get(index);
    }

    public static String limitText(String typed) {
        BigDecimal price = Money.parse(typed);
        return price != null && price.signum() > 0 ? price.toPlainString() : "";
    }

    public static String startingLimit(Payloads.QuoteEntry q) {
        if (q == null || q.price() <= 0) return "";
        BigDecimal p = BigDecimal.valueOf(q.price());
        return p.setScale(p.compareTo(BigDecimal.ONE) >= 0 ? 2 : 4, RoundingMode.HALF_UP).toPlainString();
    }

    public static String estimate(String typedAmount, boolean dollars, String typedLimit) {
        String limitText = limitText(typedLimit);
        String raw = MarketView.amount(typedAmount, dollars);
        BigDecimal amount = Money.parse(raw);
        if (limitText.isEmpty() || amount == null) return "";
        BigDecimal limit = new BigDecimal(limitText);
        return raw.startsWith("$") ? "= " + Money.shares(amount.divide(limit, 4, RoundingMode.DOWN)) + " sh at " + Money.usd(limit) + "/sh"
                : "= " + Money.usd(amount.multiply(limit).setScale(2, RoundingMode.CEILING)) + " at " + Money.usd(limit) + "/sh";
    }

    public static void cancel(int id) {
        com.surilexa.stockmarket.platform.Services.NETWORK.sendToServer(new Payloads.CancelOrderRequest(ClientMarketData.accountId(), id));
    }

    public static List<Payloads.OrderEntry> orders() {
        Payloads.Portfolio p = ClientMarketData.portfolio();
        return p == null ? List.of() : p.orders();
    }

    public static List<Payloads.OrderEntry> ordersFor(String symbol) {
        List<Payloads.OrderEntry> out = new ArrayList<>();
        for (Payloads.OrderEntry o : orders()) if (o.symbol().equals(symbol)) out.add(o);
        return out;
    }

    public static BigDecimal heldCash() {
        BigDecimal total = BigDecimal.ZERO;
        for (Payloads.OrderEntry o : orders()) if (o.buy()) total = total.add(new BigDecimal(o.held()));
        return total;
    }

    public static String amount(Payloads.OrderEntry o) {
        return o.amount().startsWith("$") ? Money.usd(new BigDecimal(o.amount().substring(1)))
                : Money.shares(new BigDecimal(o.amount())) + " sh";
    }

    public static String limit(Payloads.OrderEntry o) {
        if (o.isStop()) return Money.usd(stopPrice(o));
        return (o.buy() ? "\u2264 " : "\u2265 ") + Money.usd(new BigDecimal(o.limit()));
    }

    public static String describe(Payloads.OrderEntry o) {
        String what = o.amount().startsWith("$") ? Money.usd(new BigDecimal(o.amount().substring(1))) + " of " + o.symbol()
                : Money.shares(new BigDecimal(o.amount())) + " " + o.symbol();
        if (o.trailing()) return "Sell " + what + " if it falls " + trail(o) + " from its high";
        if (o.isStop()) return "Sell " + what + " if it falls to " + Money.usd(stopPrice(o));
        return (o.buy() ? "Buy " : "Sell ") + what + " at " + Money.usd(new BigDecimal(o.limit())) + (o.buy() ? " or less" : " or more");
    }

    public static List<String> details(Payloads.OrderEntry o, Payloads.QuoteEntry q) {
        List<String> lines = new ArrayList<>();
        String noun = noun(o);
        lines.add(Character.toUpperCase(noun.charAt(0)) + noun.substring(1) + " #" + o.id() + ": " + describe(o));
        if (o.trailing()) {
            String high = o.high().isEmpty() ? "" : ", its high " + Money.usd(new BigDecimal(o.high()));
            lines.add("Stop now " + Money.usd(stopPrice(o)) + high);
        }
        if (q != null) {
            double away = away(o, q);
            String where = Double.isNaN(away) ? "" : String.format(Locale.US, ", and has to %s %.1f%% to reach %s",
                    away < 0 ? "fall" : "rise", Math.abs(away), o.isStop() ? "the stop" : "your limit");
            lines.add(o.symbol() + " is at " + Money.usd(q.price()) + " now" + (reached(o, q) ? "" : where));
        }
        lines.add("Placed " + WHEN.format(Instant.ofEpochMilli(o.placedAt())));
        if (o.waiting(System.currentTimeMillis())) {
            lines.add("Starts " + WHEN.format(Instant.ofEpochMilli(o.startsAt())) + ", when " + opening());
        }
        lines.add(o.noEnd() ? "Lasts until you cancel it"
                : "Ends " + WHEN.format(Instant.ofEpochMilli(o.expiresAt())) + " (in " + timeLeft(o.expiresAt()) + ")");
        lines.add(o.buy() ? "Holding " + Money.usd(new BigDecimal(o.held())) + " of your cash"
                : "Holding " + Money.shares(new BigDecimal(o.held())) + " of your shares");
        if (o.isStop()) lines.add("Sells at the market price once reached, which can be under the stop if the price drops fast");
        return lines;
    }

    public static String shortTimeLeft(long epochMs) {
        if (epochMs == Long.MAX_VALUE) return "No end";
        long mins = Math.max(0, (epochMs - System.currentTimeMillis()) / 60_000);
        if (mins >= 24 * 60) return (mins / 1440) + "d";
        if (mins >= 60) return (mins / 60) + "h";
        return Math.max(1, mins) + "m";
    }

    public static BigDecimal freeCash() {
        return ClientMarketData.cash().subtract(heldCash()).max(BigDecimal.ZERO);
    }

    public static String timeLeft(long epochMs) {
        if (epochMs == Long.MAX_VALUE) return "No end";
        long mins = Math.max(0, (epochMs - System.currentTimeMillis()) / 60_000);
        if (mins >= 24 * 60) return (mins / 1440) + "d " + (mins % 1440) / 60 + "h";
        if (mins >= 60) return (mins / 60) + "h " + (mins % 60) + "m";
        return Math.max(1, mins) + "m";
    }
}
