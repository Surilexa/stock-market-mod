package com.surilexa.stockmarket.client;

import com.surilexa.stockmarket.market.MarketHours;
import com.surilexa.stockmarket.network.PodPayloads;
import com.surilexa.stockmarket.network.PodPayloads.Action;
import com.surilexa.stockmarket.network.PodPayloads.PodAction;
import com.surilexa.stockmarket.network.PodPayloads.PodEntry;
import com.surilexa.stockmarket.platform.Services;
import com.surilexa.stockmarket.pod.Pod;
import com.surilexa.stockmarket.pod.PodDraft;
import com.surilexa.stockmarket.pod.PodSettings;
import com.surilexa.stockmarket.pod.Pods;
import com.surilexa.stockmarket.pod.Repeat;
import com.surilexa.stockmarket.trade.DayTrades;
import com.surilexa.stockmarket.trade.Money;
import com.surilexa.stockmarket.trade.TradingRules;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.components.toasts.SystemToast;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.item.ItemStack;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * The Computer's Competitions app. A pod is a group of players who trade one season against each
 * other: everyone starts with the same cash in a season account of their own, and the highest net
 * worth at the end wins. The player's pods are on the left. The right side shows the one that's
 * picked (players or standings, rules, rewards), or the form to make or change one.
 */
public class CompetitionsScreen extends ComputerScreen {
    private static final int W = 420;
    private static final int H = 252;
    private static final int LIST_W = 136;
    /** A pod in the list: its name and a line about it. */
    private static final int POD_H = 24;
    private static final int ROW_H = 12;
    private static final int TAB_H = 13;
    private static final int BUTTON_H = 16;
    /** A line of the form. */
    private static final int FORM_H = 17;
    private static final int FORM_LABEL_W = 82;
    private static final int PRIZE_H = 28;
    private static final int PARCELS_H = 34;
    /** How long a button that needs a second click waits for it. */
    private static final long CONFIRM_MS = 4_000;
    /** How long the form waits for the server's answer before it can be sent again. */
    private static final long ANSWER_MS = 5_000;

    private static final DateTimeFormatter LONG_DATE = DateTimeFormatter.ofPattern("EEE, MMM d, yyyy 'at' h:mm a", Locale.US);
    private static final DateTimeFormatter SHORT_DATE = DateTimeFormatter.ofPattern("MMM d", Locale.US);

    private static final String DESCRIPTION_TIP = "What the competition is about. Players read it at the top of the Rules tab.";
    private static final String START_TIP = "When trading starts. You can also start it earlier. Players you invite can still join after that, with the same cash as everyone.";
    private static final String SERVER_START_TIP = "When trading starts. Players can still join after that, until the season ends.";
    private static final String END_TIP = "When trading stops and the winners are decided, at the latest prices.";
    private static final String INVITE_TIP = "Search for a player and click their name to invite them. Anyone who has played on this server can be invited, even "
            + "while they're offline. They have 1 day to answer, in this app or in chat";
    private static final String REPEAT_TIP = "Whether a new season starts by itself, with the same rules and length. Seasons move off weekends while the market "
            + "is closed then.";
    private static final String CASH_TIP = "What every season account starts with. It's separate from everyone's main account.";
    private static final String HOURS_TIP = "When season accounts can trade. Limit orders, stops and recurring buys follow it too.";
    private static final String SHORT_TIP = "How much stock an account can sell short, in percent of its net worth. At 100%, an account worth $50,000 can be short "
            + "$50,000. 0 turns shorts off.";
    private static final String FEES_TIP = "Shares sold short are borrowed, and that costs a fee every night. Most stocks cost little. Hard-to-borrow ones, "
            + "usually small companies, can cost a lot. The rates are simulated.";
    private static final String DAY_TRADES_TIP = "The classic pattern day trader rule: while an account is under " + Money.usd(DayTrades.MIN_WORTH)
            + ", it can get into a stock and out of it on the same day only " + DayTrades.MAX + " times in " + DayTrades.BUSINESS_DAYS + " business days.";

    private static final String INVITE_NEW_TIP = "Whether someone who plays on this server for the first time gets an invitation right away, before the season "
            + "starts or while it's on. Without it they can still join here.";

    private static final SystemToast.SystemToastId INVITE_TOAST = new SystemToast.SystemToastId();

    private enum Tab { PLAYERS, RULES, REWARDS }

    /** A clickable area drawn this frame. */
    private record Hit(int x1, int y1, int x2, int y2, Runnable click) {
        boolean contains(double mx, double my) {
            return mx >= x1 && mx < x2 && my >= y1 && my < y2;
        }
    }

    // Kept while the game runs, so the app opens where the player left it.
    private static String pickedId = "";
    private static Tab tab = Tab.PLAYERS;
    /** What's in the form, or null. It stays when the player looks at something else first. */
    private static PodDraft draft;
    private static boolean editing;

    private final List<Hit> hits = new ArrayList<>();
    private int listScroll;
    private int scroll;
    private int maxScroll;
    /** The place whose reward the buttons on the Rewards tab change: 0 for 1st. */
    private int prizePlace;

    private Button newButton;
    private Button serverButton;
    private Button claimButton;
    /** Three under the right side, then two above them for admins, on the Players tab of a server season. */
    private final Button[] buttons = new Button[5];
    /** What {@link #buttons} do, as their labels say. */
    private final Runnable[] actions = new Runnable[5];
    private Button inviteButton;
    private EditBox prizeBox;
    private Button prizeCashButton;
    private Button prizeItemsButton;
    private Button prizeBackButton;
    private EditBox nameBox;
    private EditBox cashBox;
    private EditBox shortBox;
    private Button descriptionButton;
    private Button startsButton;
    private Button endsButton;
    private Button lengthButton;
    private Button repeatButton;
    private Button hoursButton;
    private Button feesButton;
    private Button dayTradesButton;
    private Button inviteNewButton;

    /** The button that was clicked once and needs a second click, and until when. */
    private String confirming = "";
    private long confirmUntil;
    /** The settings that were sent to the server, until its answer shows up in the list. */
    private PodSettings sent;
    private long sentAt;
    /** The pods there were before a new one was sent. */
    private Set<String> before = Set.of();

    public CompetitionsScreen(BlockPos computerPos) {
        super(Component.translatable("screen.stockmarket.competitions"), computerPos);
    }

    /** Forgets the form and the picked pod, for when the player leaves the server. */
    static void forget() {
        pickedId = "";
        draft = null;
        editing = false;
    }

    // -------------------------------------------------------------------------------- layout

    private int top() {
        return frameY + ComputerDesktop.TITLE_H + 6;
    }

    /** The row of buttons under both sides. Two lines for messages are below it. */
    private int buttonsY() {
        return frameY + frameH - 40;
    }

    private int listX() {
        return frameX + 8;
    }

    private int paneX() {
        return listX() + LIST_W + 10;
    }

    private int paneW() {
        return frameX + frameW - 8 - paneX();
    }

    private int tabsY() {
        return top() + 24;
    }

    private int contentY() {
        return tabsY() + TAB_H + 5;
    }

    private int formY(int row) {
        return top() + 14 + row * FORM_H;
    }

    @Override
    protected ComputerDesktop.App app() {
        return ComputerDesktop.App.COMPETITIONS;
    }

    @Override
    protected void init() {
        layoutWindow(W, H, W, H);
        tips.clear();
        int by = buttonsY();
        newButton = button("New pod", LIST_W, b -> newPod());
        newButton.setPosition(listX(), by);
        tip(newButton, "Start a season with friends: everyone gets the same cash, and the highest net worth at the end wins");
        serverButton = button("Server season", 80, b -> newServerSeason());
        serverButton.setPosition(listX() + LIST_W - 80, by);
        tip(serverButton, "For admins: set up a season that everyone on the server can join. It can come back by itself, with the same rewards");
        claimButton = button("Open", 40, b -> RewardsScreen.open());
        claimButton.setPosition(listX() + LIST_W - 40, top() + 12);
        tip(claimButton, "Open your rewards, to take the items out");

        int x = paneX();
        int w = paneW();
        int third = (w - 4) / 3;
        for (int i = 0; i < buttons.length; i++) {
            int n = i;
            buttons[i] = button("", third, b -> {
                if (actions[n] != null) actions[n].run();
            });
            buttons[i].setPosition(x + i % 3 * (third + 2), i < 3 ? by : by - BUTTON_H - 4);
        }

        // Inviting, on the Players tab.
        int iy = by - BUTTON_H - 4;
        inviteButton = button("Invite players", w, b -> openInvites());
        inviteButton.setPosition(x, iy);
        tip(inviteButton, INVITE_TIP);

        // Rewards. The line above says which place they're for.
        prizeBox = box(x, iy, 72, 14, "Dollars", "Cash for the reward");
        prizeCashButton = button("Add cash", 58, b -> addPrizeCash());
        prizeCashButton.setPosition(x + 74, iy);
        prizeItemsButton = button("Add items", 60, b -> pickPrizeItems());
        prizeItemsButton.setPosition(x + 134, iy);
        prizeBackButton = button("Take back", w - 196, b -> {
            if (picked() != null) send(new PodAction(Action.PRIZE_BACK, picked().id(), "", prizePlace));
        });
        prizeBackButton.setPosition(x + 196, iy);

        // The form.
        int fx = x + FORM_LABEL_W;
        int fw = w - FORM_LABEL_W;
        nameBox = box(fx, formY(0), fw, PodSettings.MAX_NAME, "Winter Cup", "The pod's name");
        descriptionButton = button("", fw, b -> writeDescription());
        descriptionButton.setPosition(fx, formY(1));
        startsButton = button("", fw, b -> pickTime(true));
        startsButton.setPosition(fx, formY(2));
        tip(startsButton, START_TIP);
        endsButton = button("", fw, b -> pickTime(false));
        endsButton.setPosition(fx, formY(3));
        tip(endsButton, END_TIP);
        lengthButton = button("", 68, b -> toggleMenu(lengthButton, this::lengthMenu));
        lengthButton.setPosition(fx, formY(4));
        tip(lengthButton, "Set the end from the start: a day, a week, a month and so on");
        repeatButton = button("", fw - 72, b -> toggleMenu(repeatButton, this::repeatMenu));
        repeatButton.setPosition(fx + 72, formY(4));
        tip(repeatButton, REPEAT_TIP);
        cashBox = box(fx, formY(5), 76, 14, "50000", "Starting cash");
        tip(cashBox, CASH_TIP);
        hoursButton = button("", fw, b -> toggleMenu(hoursButton, this::hoursMenu));
        hoursButton.setPosition(fx, formY(6));
        shortBox = box(fx, formY(7), 34, 4, "100", "Short limit in percent of net worth");
        tip(shortBox, SHORT_TIP);
        int half = (w - 4) / 2;
        feesButton = button("", half, b -> {
            if (draft != null) draft.borrowFees = !draft.borrowFees;
        });
        feesButton.setPosition(x, formY(8));
        tip(feesButton, FEES_TIP);
        dayTradesButton = button("", w - half - 4, b -> {
            if (draft != null) draft.dayTradeLimit = !draft.dayTradeLimit;
        });
        dayTradesButton.setPosition(x + half + 4, formY(8));
        tip(dayTradesButton, DAY_TRADES_TIP);
        inviteNewButton = button("", w, b -> {
            if (draft != null) draft.inviteNew = !draft.inviteNew;
        });
        inviteNewButton.setPosition(x, formY(9));
        tip(inviteNewButton, INVITE_NEW_TIP);
        fillForm();
        nameBox.setResponder(s -> {
            if (draft != null) draft.name = s;
        });
        cashBox.setResponder(s -> {
            if (draft != null) draft.cash = s;
        });
        shortBox.setResponder(s -> {
            if (draft != null) draft.shorts = s;
        });
        updateWidgets();
    }

    private Button button(String label, int w, Button.OnPress press) {
        return addRenderableWidget(ThemedButton.create(Component.literal(label), press).bounds(0, 0, w, BUTTON_H).build());
    }

    private EditBox box(int x, int y, int w, int max, String hint, String narration) {
        EditBox box = new ThemedEditBox(font, x, y, w, BUTTON_H, Component.literal(narration));
        box.setMaxLength(max);
        box.setHint(Component.literal(hint));
        return addRenderableWidget(box);
    }

    private final Map<AbstractWidget, String> tips = new HashMap<>();

    /** Sets a widget's tooltip, and only builds it again when the text changed. */
    private void tip(AbstractWidget widget, String text) {
        if (text.equals(tips.put(widget, text))) return;
        widget.setTooltip(text.isEmpty() ? null : Tooltip.create(Component.literal(text)));
    }

    // ---------------------------------------------------------------------------------- the pods

    /** The player's pods: open invitations first, then seasons that are on, ones being set up, and finished ones. */
    private static List<PodEntry> pods() {
        if (ClientMarketData.pods() == null) return List.of();
        List<PodEntry> out = new ArrayList<>(ClientMarketData.pods().pods());
        out.sort(Comparator.comparingInt(p -> p.invited() ? 0 : p.running() && p.joined() ? 1 : p.open() ? 2 : p.running() ? 3 : 4));
        return out;
    }

    /** The pod on the right side, or null while there's none or the form is open. */
    private static PodEntry picked() {
        if (editing && draft != null) return null;
        List<PodEntry> all = pods();
        for (PodEntry p : all) if (p.id().equals(pickedId)) return p;
        return all.isEmpty() ? null : all.get(0);
    }

    private static void send(PodAction action) {
        Services.NETWORK.sendToServer(action);
    }

    private void show(String id) {
        if (!id.equals(pickedId)) scroll = 0;
        pickedId = id;
        editing = false;
        confirming = "";
        setFocused(null);
    }

    private static boolean over(PodEntry p) {
        return p.running() && System.currentTimeMillis() >= p.settings().endsAt();
    }

    /** "Season 2" for a season that repeats, otherwise "". */
    private static String season(PodEntry p) {
        return p.season() > 1 || p.settings().repeat().on() ? "season " + p.season() : "";
    }

    /** "starts in 2d 3h", "ends in 5h 10m", "ended Jan 22". */
    private static String timing(PodEntry p) {
        if (p.open()) return "starts in " + LimitTicket.timeLeft(p.settings().startsAt());
        if (over(p)) return "working out the results";
        if (p.running()) return "ends in " + LimitTicket.timeLeft(p.settings().endsAt());
        return "ended " + format(SHORT_DATE, p.endedAt());
    }

    private static String format(DateTimeFormatter f, long epochMs) {
        return f.withZone(ZoneId.systemDefault()).format(Instant.ofEpochMilli(epochMs));
    }

    private static String plural(long n, String word) {
        return n + " " + word + (n == 1 ? "" : "s");
    }

    // ---------------------------------------------------------------------------------- the form

    private void newPod() {
        if (draft == null || !draft.isNew() || draft.server) {
            draft = PodDraft.fresh(minecraft.player == null ? "My" : minecraft.player.getPlainTextName(), System.currentTimeMillis());
        }
        openForm();
    }

    private void newServerSeason() {
        if (draft == null || !draft.isNew() || !draft.server) draft = PodDraft.freshForServer(System.currentTimeMillis());
        openForm();
    }

    private void openForm() {
        editing = true;
        confirming = "";
        fillForm();
        setFocused(nameBox);
    }

    private void fillForm() {
        if (draft == null) return;
        // Copied first: filling one box tells the draft about it.
        String name = draft.name;
        String cash = draft.cash;
        String shorts = draft.shorts;
        nameBox.setValue(name);
        cashBox.setValue(cash);
        shortBox.setValue(shorts);
    }

    private void closeForm() {
        draft = null;
        editing = false;
        sent = null;
        setFocused(null);
        windows.all().forEach(FloatingWindow::close);
    }

    private void writeDescription() {
        if (draft == null) return;
        windows.all().forEach(FloatingWindow::close);
        setFocused(null);
        windows.open(new DescriptionWindow(font, draft, frameX + 12, frameY + ComputerDesktop.TITLE_H + 10));
    }

    private void pickTime(boolean start) {
        PodDraft d = draft;
        if (d == null) return;
        windows.all().forEach(FloatingWindow::close);
        windows.open(new DateTimeWindow(start ? "Season starts" : "Season ends", () -> start ? d.startsAt : d.endsAt, ms -> {
            if (start) {
                // Moving the start moves the end with it, so the season keeps its length.
                d.endsAt += ms - d.startsAt;
                d.startsAt = ms;
            } else {
                d.endsAt = ms;
            }
        }, frameX + 12, frameY + ComputerDesktop.TITLE_H + 10));
    }

    private boolean waiting() {
        return sent != null && System.currentTimeMillis() - sentAt < ANSWER_MS;
    }

    private void submit() {
        if (draft == null || waiting() || draft.problem(System.currentTimeMillis()) != null) return;
        sent = draft.settings();
        sentAt = System.currentTimeMillis();
        before = new HashSet<>();
        for (PodEntry p : pods()) before.add(p.id());
        Services.NETWORK.sendToServer(new PodPayloads.PodEdit(draft.podId, sent, draft.server, List.copyOf(draft.invites)));
    }

    /** Closes the form once the pod shows up with what was sent. If the server refused, it says why and the form stays. */
    private void checkSent() {
        if (sent == null || draft == null) return;
        for (PodEntry p : pods()) {
            if (sent.equals(draft.later ? p.next() : p.settings())
                    && (draft.isNew() ? p.yours() && p.server() == draft.server && !before.contains(p.id()) : p.id().equals(draft.podId))) {
                tab = draft.later ? Tab.RULES : Tab.PLAYERS;
                expectInvites(p.id(), draft.invites);
                closeForm();
                show(p.id());
                return;
            }
        }
        if (ClientMarketData.feedbackAt() >= sentAt && !ClientMarketData.feedbackSuccess()) sent = null;
    }

    private DropdownMenu lengthMenu() {
        List<DropdownMenu.Option> options = new ArrayList<>();
        long start = draft.startsAt;
        for (PodDraft.Length l : PodDraft.Length.values()) options.add(new DropdownMenu.Option(l.label, "until " + format(SHORT_DATE, l.end(start)), ""));
        return new DropdownMenu(lengthButton, options, -1, i -> {
            if (draft != null) draft.endsAt = PodDraft.Length.values()[i].end(draft.startsAt);
        }, font, width, height);
    }

    private static List<DropdownMenu.Option> repeatOptions() {
        List<DropdownMenu.Option> options = new ArrayList<>();
        for (Repeat r : Repeat.values()) {
            options.add(new DropdownMenu.Option(r.label, "", switch (r) {
                case OFF -> "Just this one season.";
                case WHEN_OVER -> "The next season starts at the first chance after one ends.";
                default -> "Counted from start to start, so a season can't be longer than that.";
            }));
        }
        return options;
    }

    private DropdownMenu repeatMenu() {
        return new DropdownMenu(repeatButton, repeatOptions(), draft.repeat.ordinal(), i -> {
            if (draft != null) draft.repeat = Repeat.byId(i);
        }, font, width, height);
    }

    private DropdownMenu hoursMenu() {
        List<DropdownMenu.Option> options = new ArrayList<>();
        for (TradingRules.Hours h : TradingRules.Hours.values()) options.add(new DropdownMenu.Option(hoursLabel(h), "", hoursTip(h)));
        return new DropdownMenu(hoursButton, options, draft.hours.ordinal(), i -> {
            if (draft != null) draft.hours = TradingRules.Hours.byId(i);
        }, font, width, height);
    }

    private static String hoursLabel(TradingRules.Hours h) {
        return switch (h) {
            case REGULAR -> "Regular hours";
            case EXTENDED -> "Extended hours";
            case ANYTIME -> "Any time";
        };
    }

    private static String hoursTip(TradingRules.Hours h) {
        return switch (h) {
            case REGULAR -> "While the market is open: 9:30 AM to 4:00 PM New York time on weekdays.";
            case EXTENDED -> "Also before the open, from 4:00 AM New York time, and after the close, until 8:00 PM. Free price feeds cover little of "
                    + "that, so prices may hardly move then.";
            case ANYTIME -> "Day and night. While the market is closed, trades use the last price.";
        };
    }

    // ------------------------------------------------------------------------- invites and rewards

    /** The pod the open invite window is for: its number, or "" for the new one in the form. */
    private String inviteFor;
    private InviteWindow inviteWindow;

    private void openInvites() {
        boolean form = editing && draft != null;
        PodEntry pod = picked();
        if (!form && pod == null) return;
        windows.all().forEach(FloatingWindow::close);
        setFocused(null);
        inviteFor = form ? draft.podId : pod.id();
        inviteWindow = new InviteWindow(font, this::inviteStatus, this::clickPlayer, frameX + 12, frameY + ComputerDesktop.TITLE_H + 14);
        windows.open(inviteWindow);
    }

    /** The invite window, if it's still about what's on the right side. */
    private InviteWindow inviteWindowFor(boolean form, PodEntry pod) {
        boolean same = form ? !draft.server && !draft.later && draft.podId.equals(inviteFor) : pod != null && inviteButton.visible && pod.id().equals(inviteFor);
        return same ? inviteWindow : null;
    }

    /** What the invite window says behind a name, or "" for a player who can be invited. */
    private String inviteStatus(String name) {
        if (inviteFor.isEmpty()) return draft != null && draft.invites.contains(name) ? "picked" : "";
        PodEntry pod = AccountMenu.pod(inviteFor);
        if (pod == null) return "";
        if (pod.members().stream().anyMatch(m -> m.name().equalsIgnoreCase(name))) return "in the pod";
        return isWaiting(pod, name) ? "invited" : "";
    }

    private static boolean isWaiting(PodEntry pod, String name) {
        return pod.waiting().stream().anyMatch(w -> w.name().equalsIgnoreCase(name));
    }

    /** Invites the player. For a pod that isn't made yet they're picked, and a second click takes that back. */
    private void clickPlayer(String name) {
        if (inviteFor.isEmpty()) {
            if (draft == null || draft.invites.remove(name)) return;
            if (draft.invites.size() >= Pod.MAX_MEMBERS - 1) {
                toasted.clear();
                toast("Invite players", "A pod can have at most " + Pod.MAX_MEMBERS + " players");
                return;
            }
            draft.invites.add(name);
            toast("Picked ", List.of(name), "They're invited when you create the pod");
        } else if (inviteStatus(name).isEmpty()) {
            expectInvites(inviteFor, List.of(name));
            send(new PodAction(Action.INVITE, inviteFor, name, 0));
        }
    }

    /** Invitations that were sent, until the server says they're there: names by pod, and since when. */
    private static final Map<String, Set<String>> inviting = new HashMap<>();
    private static long invitingSince;

    private static void expectInvites(String podId, Collection<String> names) {
        if (names.isEmpty()) return;
        inviting.computeIfAbsent(podId, id -> new LinkedHashSet<>()).addAll(names);
        invitingSince = System.currentTimeMillis();
    }

    /** Shows a notification for every invitation that arrived. If one was refused, the server's answer says why. */
    private void checkInvites() {
        if (inviting.isEmpty()) return;
        inviting.forEach((id, names) -> {
            PodEntry pod = AccountMenu.pod(id);
            if (pod == null) return;
            List<String> done = names.stream().filter(n -> isWaiting(pod, n)).toList();
            if (done.isEmpty()) return;
            done.forEach(names::remove);
            toast("Invited ", done, "They have 1 day to join " + pod.settings().name());
        });
        inviting.values().removeIf(Set::isEmpty);
        if (System.currentTimeMillis() - invitingSince > ANSWER_MS) inviting.clear();
    }

    /** How long a notification stays, about: names that follow within this time go into the same one. */
    private static final long TOAST_MS = 5_000;
    private static final Set<String> toasted = new LinkedHashSet<>();
    private static String toastedWhat = "";
    private static long toastedAt;

    /** A notification about players: "Invited Ben", and "Invited 12 players" after more of them, instead of a pile of notifications. */
    private void toast(String what, List<String> names, String text) {
        long now = System.currentTimeMillis();
        String kind = what + text;
        if (!kind.equals(toastedWhat) || now - toastedAt > TOAST_MS) toasted.clear();
        toastedWhat = kind;
        toastedAt = now;
        toasted.addAll(names);
        toast(what + (toasted.size() <= 2 ? String.join(" and ", toasted) : toasted.size() + " players"), text);
    }

    /** A notification in the top right corner. It takes the place of the last one. */
    private void toast(String title, String text) {
        SystemToast.addOrUpdate(minecraft.gui.toastManager(), INVITE_TOAST, Component.literal(title), Component.literal(text));
    }

    private void addPrizeCash() {
        PodEntry pod = picked();
        if (pod == null || prizeBox.getValue().isBlank()) return;
        send(new PodAction(Action.PRIZE_CASH, pod.id(), prizeBox.getValue().strip(), prizePlace));
        prizeBox.setValue("");
    }

    private void pickPrizeItems() {
        PodEntry pod = picked();
        if (pod == null) return;
        windows.all().forEach(FloatingWindow::close);
        windows.open(new ItemPickerWindow(pod.id(), prizePlace, frameX + 12, frameY + ComputerDesktop.TITLE_H + 14));
    }

    private static boolean hasPrize(PodEntry pod, int place) {
        return place < pod.prizes().size() && !pod.prizes().get(place).isEmpty();
    }

    // --------------------------------------------------------------------------------- widgets

    private void action(int i, String label, String tip, boolean active, Runnable run) {
        buttons[i].visible = true;
        buttons[i].active = active;
        buttons[i].setMessage(Component.literal(label));
        tip(buttons[i], tip);
        actions[i] = run;
    }

    /** A button for something that can't be undone: the first click asks, the second one does it. */
    private void risky(int i, Action action, PodEntry pod, String label, String sure, String tip) {
        String key = action + pod.id();
        boolean asked = key.equals(confirming) && System.currentTimeMillis() < confirmUntil;
        action(i, asked ? sure : label, tip, true, () -> {
            confirming = asked ? "" : key;
            confirmUntil = System.currentTimeMillis() + CONFIRM_MS;
            if (asked) send(PodAction.of(action, pod.id()));
        });
    }

    private void updateWidgets() {
        PodPayloads.PodsData data = ClientMarketData.livePods();
        checkSent();
        checkInvites();
        boolean form = editing && draft != null;
        PodEntry pod = picked();
        boolean admin = data != null && data.admin();
        newButton.visible = data != null && data.enabled();
        newButton.setWidth(admin ? LIST_W - 82 : LIST_W);
        serverButton.visible = admin;
        claimButton.visible = data != null && !data.parcels().isEmpty();

        for (AbstractWidget w : List.of(nameBox, descriptionButton, cashBox, shortBox, startsButton, endsButton, lengthButton, repeatButton, hoursButton, feesButton, dayTradesButton)) {
            w.visible = form;
        }
        inviteNewButton.visible = form && draft.server;
        boolean inviting = pod != null && pod.yours() && !pod.server() && !pod.ended() && !over(pod) && tab == Tab.PLAYERS;
        inviteButton.visible = inviting;
        boolean rewarding = pod != null && pod.yours() && !pod.ended() && tab == Tab.REWARDS;
        prizeBox.visible = prizeCashButton.visible = prizeItemsButton.visible = prizeBackButton.visible = rewarding;
        for (EditBox b : List.of(nameBox, cashBox, shortBox, prizeBox)) if (!b.visible && b.isFocused()) setFocused(null);
        if (rewarding) {
            String place = Pods.place(prizePlace + 1) + " place";
            prizeCashButton.active = !prizeBox.getValue().isBlank();
            tip(prizeCashButton, pod.server() ? "Add this much to the reward for " + place + ". The server pays it, not you"
                    : "Move this much from your main account into the reward for " + place);
            prizeItemsButton.active = pod.prizes().get(prizePlace).items().size() < Pod.MAX_ITEMS;
            tip(prizeItemsButton, prizeItemsButton.active ? pod.server() ? "Pick items from your inventory to copy for " + place + ". You keep yours"
                    : "Pick items from your inventory for " + place
                    : "The reward for " + place + " already has " + Pod.MAX_ITEMS + " stacks");
            prizeBackButton.active = (pod.open() || pod.server()) && hasPrize(pod, prizePlace);
            prizeBackButton.setMessage(Component.literal(pod.server() ? "Clear" : "Take back"));
            tip(prizeBackButton, pod.server() ? "Remove the whole reward for " + place : pod.open() ? "Take the whole reward for " + place + " back"
                    : "The season has started, so rewards can't be taken back. You can still add more");
        }

        for (int i = 0; i < buttons.length; i++) {
            buttons[i].visible = false;
            actions[i] = null;
        }
        if (form) {
            String about = draft.description.strip().replace('\n', ' ');
            descriptionButton.setMessage(Component.literal(about.isEmpty() ? "Write one..." : ellipsize(about, descriptionButton.getWidth() - 10)));
            tip(descriptionButton, DESCRIPTION_TIP + (about.isEmpty() ? "" : "\n\n" + draft.description.strip()));
            startsButton.setMessage(Component.literal(format(LONG_DATE, draft.startsAt)));
            endsButton.setMessage(Component.literal(format(LONG_DATE, draft.endsAt)));
            tip(startsButton, draft.server ? SERVER_START_TIP : START_TIP);
            lengthButton.setMessage(Component.literal(length(draft.endsAt - draft.startsAt) + " \u25BE"));
            repeatButton.setMessage(Component.literal((draft.repeat.on() ? draft.repeat.label : "Repeats: off") + " \u25BE"));
            hoursButton.setMessage(Component.literal(hoursLabel(draft.hours) + " \u25BE"));
            tip(hoursButton, HOURS_TIP + " " + hoursTip(draft.hours));
            feesButton.setMessage(Component.literal("Borrow fees: " + (draft.borrowFees ? "on" : "off")));
            dayTradesButton.setMessage(Component.literal("Day trade rule: " + (draft.dayTradeLimit ? "on" : "off")));
            inviteNewButton.setMessage(Component.literal("Invite new players: " + (draft.inviteNew ? "on" : "off")));
            action(0, waiting() ? "Sending..." : !draft.isNew() ? "Save" : draft.server ? "Create" : "Create pod",
                    draft.isNew() && draft.server ? "Set the season up. Nobody sees it until you invite everyone, so you can add rewards first"
                    : draft.isNew() ? "Make the pod. You can invite players and add rewards next, and change all of this until it starts"
                    : draft.later ? "Change the next season. The one that's on now stays as it is" : "Everyone in the pod is told about the change",
                    !waiting() && draft.problem(System.currentTimeMillis()) == null, this::submit);
            if (!draft.server && !draft.later) {
                int picks = draft.invites.size();
                action(2, picks == 0 ? "Invite players" : "Inviting " + picks, (draft.isNew() ? "Pick who gets an invitation as soon as you create the pod. "
                        : "") + INVITE_TIP, true, this::openInvites);
            }
            action(1, "Cancel", draft.isNew() ? "Throw this away" : "Keep the settings as they were", true, this::closeForm);
        } else if (pod != null) {
            podActions(pod);
        }
        // The item window is about one pod's reward, and the date window about the form.
        for (FloatingWindow w : windows.all()) {
            if (w instanceof ItemPickerWindow p && (!rewarding || !p.podId.equals(pod.id()) || p.place != prizePlace)) w.close();
            if (w instanceof DateTimeWindow && !form) w.close();
            if (w instanceof DescriptionWindow d && !(form && d.isFor(draft))) w.close();
            if (w instanceof InviteWindow && w != inviteWindowFor(form, pod)) w.close();
        }
    }

    private void podActions(PodEntry pod) {
        String name = pod.settings().name();
        boolean manage = pod.server() && pod.yours();
        if (manage && tab == Tab.PLAYERS && !pod.ended() && !over(pod)) {
            action(3, "Invite all", "Ask everyone to join. Players who are online get one message now, others when they come back. Nobody is added by themself. "
                    + "Players who answered, or were asked in the last day, don't get another one", true, () -> send(PodAction.of(Action.ANNOUNCE, pod.id())));
            if (pod.running()) {
                risky(4, Action.CANCEL, pod, "Cancel season", "Sure? Cancel it", "Call it off for everyone. Nobody wins, and it doesn't come back");
            } else if (pod.joined()) {
                action(4, "Leave", "Don't play in it yourself", true, () -> send(PodAction.of(Action.LEAVE, pod.id())));
            } else {
                action(4, "Join", "Play in it yourself", pod.joinable(), () -> send(PodAction.of(Action.ACCEPT, pod.id())));
            }
        }
        if (pod.joinable() && !(manage && pod.open())) {
            action(0, "Join", "Join " + name + ". It doesn't touch your main account" + (pod.running() ? ". You start with the same cash as everyone did" : ""),
                    true, () -> send(PodAction.of(Action.ACCEPT, pod.id())));
            if (pod.invited()) {
                action(1, "Decline", pod.server() ? "You won't be asked again, but you can still join later" : "Turn the invitation down", true,
                        () -> send(PodAction.of(Action.DECLINE, pod.id())));
            }
        } else if (pod.open() && pod.yours()) {
            risky(0, Action.START, pod, "Start now", "Sure? Start it", pod.server() ? "Start the season right away. Players can still join, but the settings "
                    + "can't change" : "Start the season right away. Players you invite can still join, but the settings can't change");
            action(1, "Edit", "Change the name, times and rules", true, () -> {
                draft = PodDraft.of(pod.id(), pod.settings(), pod.server());
                openForm();
            });
            risky(2, Action.CANCEL, pod, pod.server() ? "Cancel it" : "Cancel pod", "Sure? Cancel it",
                    "Call it off" + (pod.settings().repeat().on() ? " for good, so it doesn't come back" : "") + (pod.server() ? "" : ". You get the rewards back"));
        } else if (pod.open() && pod.joined()) {
            risky(0, Action.LEAVE, pod, "Leave", "Sure? Leave", pod.server() ? "Leave the season. You can join again until it ends"
                    : "Leave the pod. You can only come back if you're invited again");
        } else if (pod.running() && pod.joined() && !over(pod)) {
            boolean inUse = pod.id().equals(ClientMarketData.accountId());
            if (inUse) {
                action(0, "Trade", "Open the Stock Market with your " + name + " account", true,
                        () -> minecraft.gui.setScreen(StockScreen.at(computerPos, null)));
                action(1, "Use main", "Go back to your main account. Your season account stays as it is", true, () -> AccountMenu.use(""));
            } else {
                action(0, "Use account", "Trade with your " + name + " account from now on. You can switch back any time", true,
                        () -> AccountMenu.use(pod.id()));
            }
            risky(2, Action.LEAVE, pod, "Give up", "Sure? Give up", "Leave the season for good. Your season account closes, and you can't win a reward"
                    + (pod.yours() && !pod.server() && pod.settings().repeat().on() ? ". Without you it doesn't come back either" : ""));
        }
    }

    // -------------------------------------------------------------------------------- drawing

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int realMouseX, int realMouseY, float partial) {
        updateWidgets();
        if (menu != null && !menu.anchorShown()) menu = null;
        boolean covered = covered(realMouseX, realMouseY);
        int mouseX = covered ? -1000 : realMouseX;
        int mouseY = covered ? -1000 : realMouseY;
        hits.clear();
        drawWindow(g, mouseX, mouseY);
        g.fill(paneX() - 5, top(), paneX() - 4, buttonsY() + BUTTON_H, Theme.BORDER);
        drawList(g, mouseX, mouseY);
        PodEntry pod = picked();
        maxScroll = 0;
        if (editing && draft != null) drawForm(g, mouseX, mouseY);
        else if (pod != null) drawPod(g, pod, mouseX, mouseY);
        else drawWelcome(g);
        drawMessage(g);

        super.extractRenderState(g, mouseX, mouseY, partial);
        drawOnTop(g, realMouseX, realMouseY);
    }

    /** What the server answered, or what's wrong in the form. */
    private void drawMessage(GuiGraphicsExtractor g) {
        // Answers from the server show in the window that's in use.
        String text = isBehind() ? "" : ClientMarketData.feedback();
        int color = ClientMarketData.feedbackSuccess() ? Theme.GREEN : Theme.RED;
        // A server season's form has one more row, so what's wrong in it goes here.
        String problem = editing && draft != null && draft.server ? draft.problem(System.currentTimeMillis()) : null;
        if (problem != null) {
            text = problem;
            color = Theme.RED;
        }
        if (text.isEmpty()) return;
        int y = buttonsY() + BUTTON_H + 4;
        List<FormattedCharSequence> lines = font.split(Component.literal(text), frameW - 16);
        for (int i = 0; i < lines.size() && i < 2; i++) g.text(font, lines.get(i), frameX + 8, y + i * 10, color, Theme.SHADOW);
    }

    private void drawList(GuiGraphicsExtractor g, int mouseX, int mouseY) {
        int x = listX();
        int y = top();
        PodPayloads.PodsData data = ClientMarketData.pods();
        if (data != null && !data.parcels().isEmpty()) {
            // Items the player won, or that came back from a cancelled pod.
            g.fill(x, y, x + LIST_W, y + PARCELS_H - 4, Theme.PANEL);
            g.text(font, "Rewards for you", x + 3, y + 2, Theme.GOLD, Theme.SHADOW);
            for (int i = 0; i < data.parcels().size() && i < 5; i++) {
                PodPayloads.ParcelEntry p = data.parcels().get(i);
                item(g, p.item(), p.note(), x + 2 + i * 18, y + 12, mouseX, mouseY);
            }
            y += PARCELS_H;
        }
        g.text(font, "Your pods", x, y, Theme.LABEL, Theme.SHADOW);
        g.fill(x, y + 10, x + LIST_W, y + 11, Theme.BORDER);
        y += 13;
        if (data == null) {
            g.text(font, "Loading...", x + 2, y + 2, Theme.DIM, Theme.SHADOW);
            return;
        }
        List<PodEntry> all = pods();
        if (all.isEmpty()) {
            g.textWithWordWrap(font, Component.literal(data.enabled() ? "None yet." : "Pods are turned off on this server."), x + 2, y + 2, LIST_W - 4,
                    Theme.DIM, Theme.SHADOW);
            return;
        }
        PodEntry picked = picked();
        int rows = Math.max(1, (buttonsY() - 4 - y) / POD_H);
        listScroll = Math.max(0, Math.min(listScroll, all.size() - rows));
        for (int i = 0; i < rows && i + listScroll < all.size(); i++) {
            drawListRow(g, all.get(i + listScroll), all.get(i + listScroll) == picked, x, y + i * POD_H, mouseX, mouseY);
        }
        thumb(g, x + LIST_W + 1, y, rows * POD_H, rows, all.size(), listScroll);
    }

    private void drawListRow(GuiGraphicsExtractor g, PodEntry p, boolean on, int x, int y, int mouseX, int mouseY) {
        boolean hover = mouseX >= x && mouseX < x + LIST_W && mouseY >= y && mouseY < y + POD_H;
        if (on || hover) g.fill(x, y, x + LIST_W, y + POD_H - 1, on ? Theme.SELECTED : Theme.HOVER);
        g.fill(x, y + 2, x + 2, y + POD_H - 3, p.invited() ? Theme.GOLD : p.running() ? Theme.GREEN : p.open() ? Theme.ACCENT : Theme.DIM);
        PodPayloads.MemberEntry you = p.you();
        String place = p.open() || you == null || you.left() ? "" : Pods.place(you.place());
        right(g, place, x + LIST_W - 3, y + 3, you != null && you.place() == 1 ? Theme.GOLD : Theme.LABEL);
        g.text(font, ellipsize(p.settings().name(), LIST_W - 12 - font.width(place)), x + 6, y + 3, Theme.TEXT, Theme.SHADOW);
        String line = p.invited() ? p.server() ? "Everyone's invited" : p.owner() + " invited you" : p.server() && !p.announced() ? "Not announced yet"
                : p.running() && you != null && you.left() ? "You left" : p.ended() && !season(p).isEmpty() ? season(p) + ", " + timing(p) : timing(p);
        if (p.id().equals(ClientMarketData.accountId())) line = "In use, " + line;
        g.text(font, ellipsize(line.substring(0, 1).toUpperCase(Locale.ROOT) + line.substring(1), LIST_W - 9), x + 6, y + 13,
                p.invited() ? Theme.GOLD : Theme.LABEL, false);
        hits.add(new Hit(x, y, x + LIST_W, y + POD_H, () -> show(p.id())));
    }

    /** What the app is about, while there's nothing to show. */
    private void drawWelcome(GuiGraphicsExtractor g) {
        if (ClientMarketData.pods() == null) return;
        int x = paneX();
        int w = paneW();
        g.text(font, "Compete with your friends", x, top(), Theme.ACCENT, Theme.SHADOW);
        String text = "A pod is a group of players who trade one season against each other. Everyone starts with the same cash in a season account, "
                + "apart from their main one. Whoever has the highest net worth at the end wins.\n\nYou pick when it starts and ends, if it repeats, the starting cash, "
                + "the trading rules, and rewards like items or cash.";
        g.textWithWordWrap(font, Component.literal(text), x, top() + 16, w, Theme.LABEL, Theme.SHADOW);
    }

    private void drawPod(GuiGraphicsExtractor g, PodEntry pod, int mouseX, int mouseY) {
        int x = paneX();
        int w = paneW();
        int y = top();
        String state = pod.invited() ? "INVITED" : pod.open() ? "OPEN" : over(pod) ? "FINISHING" : pod.running() ? "RUNNING" : "ENDED";
        right(g, state, x + w, y, pod.invited() ? Theme.GOLD : pod.open() ? Theme.ACCENT : pod.running() ? Theme.GREEN : Theme.LABEL);
        g.text(font, ellipsize(pod.settings().name(), w - font.width(state) - 8), x, y, Theme.TEXT, Theme.SHADOW);
        g.text(font, ellipsize("by " + pod.owner() + (season(pod).isEmpty() ? "" : "  \u2022  " + season(pod)) + "  \u2022  " + timing(pod), w), x, y + 11, Theme.LABEL, false);
        if (inside(mouseX, mouseY, x, y + 10, w, 10)) {
            PodSettings s = pod.settings();
            tooltip(g, "Starts " + format(LONG_DATE, s.startsAt()) + "\nEnds " + format(LONG_DATE, pod.ended() ? pod.endedAt() : s.endsAt()), mouseX, mouseY);
        }
        drawTabs(g, pod, mouseX, mouseY);
        switch (tab) {
            case PLAYERS -> {
                if (pod.open()) drawPlayers(g, pod, mouseX, mouseY);
                else drawStandings(g, pod, mouseX, mouseY);
                if (ownInvite(pod)) {
                    g.text(font, "Your invitation runs out in " + LimitTicket.timeLeft(pod.inviteEnds()), x, buttonsY() - 12, Theme.GOLD, false);
                }
            }
            case RULES -> drawRules(g, pod, mouseX, mouseY);
            case REWARDS -> drawRewards(g, pod, mouseX, mouseY);
        }
    }

    private void drawTabs(GuiGraphicsExtractor g, PodEntry pod, int mouseX, int mouseY) {
        int x = paneX();
        int y = tabsY();
        for (Tab t : Tab.values()) {
            String label = switch (t) {
                case PLAYERS -> pod.open() ? "Players" : "Standings";
                case RULES -> "Rules";
                case REWARDS -> "Rewards";
            };
            int w = font.width(label) + 14;
            boolean hover = inside(mouseX, mouseY, x, y, w, TAB_H);
            g.fill(x, y, x + w, y + TAB_H, t == tab ? Theme.TAB_ON : hover ? Theme.TAB_HOVER : Theme.TAB_IDLE);
            g.text(font, label, x + 7, y + 3, t == tab ? Theme.TAB_ON_TEXT : Theme.LABEL, false);
            hits.add(new Hit(x, y, x + w, y + TAB_H, () -> {
                tab = t;
                scroll = 0;
                setFocused(null);
            }));
            x += w + 2;
        }
        String count = pod.waiting().isEmpty() ? plural(pod.players(), "player") : pod.players() + " in, " + pod.waiting().size() + " invited";
        if (tab == Tab.PLAYERS) right(g, count, paneX() + paneW(), y + 3, Theme.DIM);
    }

    /** Who's in before the season starts, then who hasn't answered yet. */
    private void drawPlayers(GuiGraphicsExtractor g, PodEntry pod, int mouseX, int mouseY) {
        int x = paneX();
        int w = paneW();
        int y = contentY();
        int bottom = listBottom();
        int total = pod.members().size() + pod.waiting().size();
        int rows = scrollRows(total, bottom - y);
        for (int i = 0; i < rows && i + scroll < total; i++) {
            int n = i + scroll;
            boolean in = n < pod.members().size();
            PodPayloads.MemberEntry m = in ? pod.members().get(n) : null;
            int ry = y + i * ROW_H;
            boolean hover = inside(mouseX, mouseY, x, ry, w, ROW_H);
            if (hover) g.fill(x, ry, x + w, ry + ROW_H, Theme.HOVER);
            g.fill(x + 2, ry + 4, x + 5, ry + 7, in ? Theme.GREEN : Theme.DIM);
            if (!in) {
                drawWaiting(g, pod, pod.waiting().get(n - pod.members().size()), x + 10, x, w, ry, hover, mouseX, mouseY);
                continue;
            }
            boolean owner = m.name().equals(pod.owner());
            g.text(font, m.name() + (m.you() ? " (you)" : ""), x + 10, ry + 2, m.you() ? Theme.ACCENT : Theme.TEXT, false);
            boolean removable = pod.yours() && !owner;
            right(g, owner ? "made the pod" : "in", x + w - (removable ? 14 : 2), ry + 2, Theme.DIM);
            if (removable) removeCross(g, pod, m.name(), "Remove " + m.name() + " from the pod", x + w, ry, hover, mouseX, mouseY);
        }
        thumb(g, x + w + 2, y, rows * ROW_H, rows, total, scroll);
        if (total == 0) {
            g.textWithWordWrap(font, Component.literal(pod.announced() ? "Nobody has joined yet." : "Players can't see this season yet. Add rewards first if you "
                    + "like, then press Invite all. Everyone picks for themself whether they join."), x, y + 2, w, Theme.DIM, false);
        } else if (total == 1 && pod.yours() && !pod.server()) {
            g.textWithWordWrap(font, Component.literal("Just you so far. Invite players, or start it alone to practice."), x, y + ROW_H + 6, w,
                    Theme.DIM, false);
        }
    }

    /** A row for someone who hasn't answered their invitation yet. Its highlight is already there. */
    private void drawWaiting(GuiGraphicsExtractor g, PodEntry pod, PodPayloads.WaitingEntry asked, int nameX, int x, int w, int ry, boolean hover,
                             int mouseX, int mouseY) {
        g.text(font, asked.name(), nameX, ry + 2, Theme.LABEL, false);
        right(g, "invited, " + LimitTicket.timeLeft(asked.until()) + " left", x + w - (pod.yours() ? 14 : 2), ry + 2, Theme.DIM);
        if (pod.yours()) removeCross(g, pod, asked.name(), "Take the invitation back", x + w, ry, hover, mouseX, mouseY);
    }

    /** The X at the end of a row that takes someone out of the pod. */
    private void removeCross(GuiGraphicsExtractor g, PodEntry pod, String name, String tip, int right, int ry, boolean hover, int mouseX, int mouseY) {
        boolean over = hover && mouseX >= right - 12;
        g.text(font, "\u2715", right - 9, ry + 2, over ? Theme.RED : Theme.DIM, false);
        if (over) tooltip(g, tip, mouseX, mouseY);
        hits.add(new Hit(right - 12, ry, right, ry + ROW_H, () -> send(new PodAction(Action.REMOVE, pod.id(), name, 0))));
    }

    /** True while the player has an invitation that runs out. A server season's doesn't. */
    private static boolean ownInvite(PodEntry pod) {
        return pod != null && pod.invited() && !pod.server();
    }

    /** Where the list on the Players tab ends: above the invite row when that's there. */
    private int listBottom() {
        return (inviteButton.visible || buttons[3].visible ? inviteButton.getY() : buttonsY() - (ownInvite(picked()) ? 12 : 0)) - 4;
    }

    private void drawStandings(GuiGraphicsExtractor g, PodEntry pod, int mouseX, int mouseY) {
        int x = paneX();
        int w = paneW();
        int y = contentY();
        int worthRight = x + w - 62;
        g.text(font, "#", x + 6, y, Theme.LABEL, Theme.SHADOW);
        g.text(font, "Player", x + 22, y, Theme.LABEL, Theme.SHADOW);
        right(g, "Net worth", worthRight, y, Theme.ACCENT);
        right(g, "Gain", x + w, y, Theme.LABEL);
        g.fill(x, y + 9, x + w, y + 10, Theme.BORDER);
        y += 13;
        // Then the players who were invited while the season was on and haven't answered.
        int total = pod.members().size() + pod.waiting().size();
        int rows = scrollRows(total, listBottom() - y);
        for (int i = 0; i < rows && i + scroll < total; i++) {
            int ry = y + i * ROW_H;
            boolean hover = inside(mouseX, mouseY, x, ry, w, ROW_H);
            if (i + scroll >= pod.members().size()) {
                if (hover) g.fill(x, ry, x + w, ry + ROW_H, Theme.HOVER);
                drawWaiting(g, pod, pod.waiting().get(i + scroll - pod.members().size()), x + 22, x, w, ry, hover, mouseX, mouseY);
                continue;
            }
            PodPayloads.MemberEntry m = pod.members().get(i + scroll);
            if (m.you()) g.fill(x, ry, x + w, ry + ROW_H, Theme.SELECTED);
            else if (hover) g.fill(x, ry, x + w, ry + ROW_H, Theme.HOVER);
            if (m.left()) g.text(font, "-", x + 7, ry + 2, Theme.DIM, false);
            else LeaderboardScreen.drawRank(g, font, m.place(), x, ry);
            String name = m.name() + (m.you() ? " (you)" : "");
            g.text(font, ellipsize(name, worthRight - 78 - (x + 22)), x + 22, ry + 2, m.left() ? Theme.DIM : m.you() ? Theme.ACCENT : Theme.TEXT, false);
            if (m.left()) {
                right(g, "gave up", x + w, ry + 2, Theme.DIM);
                continue;
            }
            BigDecimal percent = new BigDecimal(m.percent());
            right(g, Money.usd(new BigDecimal(m.netWorth())), worthRight, ry + 2, Theme.TEXT);
            right(g, Money.percent(percent.doubleValue()), x + w, ry + 2, percent.signum() > 0 ? Theme.GREEN : percent.signum() < 0 ? Theme.RED : Theme.LABEL);
        }
        if (total == 0) g.text(font, pod.ended() ? "Nobody joined this one" : "Nobody has joined yet", x + 2, y + 2, Theme.DIM, false);
        thumb(g, x + w + 2, y, rows * ROW_H, rows, total, scroll);
    }

    private void drawRules(GuiGraphicsExtractor g, PodEntry pod, int mouseX, int mouseY) {
        PodSettings s = pod.settings();
        int from = contentY();
        int bottom = listBottom();
        if (mouseY < from || mouseY >= bottom) mouseX = mouseY = -1000;
        int firstHit = hits.size();
        g.enableScissor(paneX(), from, paneX() + paneW(), bottom);
        int start = from - scroll * ROW_H;
        int y = start;
        if (!s.description().isEmpty()) {
            // What the creator wrote, in a box above the rules.
            List<FormattedCharSequence> lines = font.split(Component.literal(s.description()), paneW() - 12);
            int h = lines.size() * 10 + 6;
            g.fill(paneX(), y, paneX() + paneW(), y + h, Theme.PANEL);
            g.fill(paneX(), y, paneX() + 2, y + h, Theme.ACCENT);
            for (int i = 0; i < lines.size(); i++) g.text(font, lines.get(i), paneX() + 7, y + 4 + i * 10, Theme.TEXT, Theme.SHADOW);
            y += h + 3;
        }
        y = rule(g, y, pod.open() ? "Starts" : "Started", format(LONG_DATE, s.startsAt()), (pod.server() ? SERVER_START_TIP : START_TIP) + newYork(s.startsAt()), mouseX, mouseY);
        y = rule(g, y, pod.ended() ? "Ended" : "Ends", format(LONG_DATE, pod.ended() ? pod.endedAt() : s.endsAt()),
                END_TIP + newYork(pod.ended() ? pod.endedAt() : s.endsAt()), mouseX, mouseY);
        y = rule(g, y, "Starting cash", Money.usd(s.cash()) + " each", CASH_TIP, mouseX, mouseY);
        y = rule(g, y, "Trading", hoursLabel(s.hours()), hoursTip(s.hours()), mouseX, mouseY);
        y = rule(g, y, "Selling short", s.shortPercent() == 0 ? "Off" : "Up to " + s.shortPercent() + "% of net worth", SHORT_TIP, mouseX, mouseY);
        y = rule(g, y, "Borrow fees", s.shortPercent() == 0 ? "None" : s.borrowFees() ? "On, more for hard-to-borrow" : "Off", FEES_TIP, mouseX, mouseY);
        y = rule(g, y, "Day trade rule", s.dayTradeLimit() ? "On, under " + Money.usd(DayTrades.MIN_WORTH) : "Off", DAY_TRADES_TIP, mouseX, mouseY);
        boolean change = pod.yours() && !pod.ended() && !over(pod);
        if (change || s.repeat().on()) {
            int ry = y;
            y = rule(g, y, "Repeats", (s.repeat().on() ? s.repeat().label : "No") + (change ? " \u25BE" : ""),
                    REPEAT_TIP + (change ? " Click to change it." : ""), mouseX, mouseY);
            if (change) {
                int rx = paneX() + FORM_LABEL_W - 4;
                hits.add(new Hit(paneX(), ry, paneX() + paneW(), ry + 13, () -> menu = new DropdownMenu(rx, ry, 100, 13, repeatOptions(), s.repeat().ordinal(),
                        i -> send(new PodAction(Action.REPEAT, pod.id(), "", i)), font, width, height)));
            }
        }
        if (pod.server()) {
            int ry = y;
            boolean on = s.inviteNew();
            y = rule(g, y, "New players", on ? "Invited when they first join" : "Not invited, but can join", INVITE_NEW_TIP
                    + (change ? " Click to turn it " + (on ? "off." : "on.") : ""), mouseX, mouseY);
            if (change) hits.add(new Hit(paneX(), ry, paneX() + paneW(), ry + 13, () -> send(new PodAction(Action.INVITE_NEW, pod.id(), "", on ? 0 : 1))));
        }
        if (pod.next() != null) {
            int ry = y;
            y = rule(g, y, "Next season", format(LONG_DATE, pod.next().startsAt()), "The next season: " + format(LONG_DATE, pod.next().startsAt()) + " to "
                    + format(LONG_DATE, pod.next().endsAt()) + ". " + pod.next().describe() + "." + (change ? " Click to change it." : ""), mouseX, mouseY);
            if (change) {
                hits.add(new Hit(paneX(), ry, paneX() + paneW(), ry + 13, () -> {
                    draft = PodDraft.later(pod.id(), pod.next(), pod.server());
                    openForm();
                }));
            }
        }
        String note = "The highest net worth at the end wins." + (y > contentY() + 7 * 13 && s.description().isEmpty() ? "" : " Season cash is only for the season: it never goes into a "
                + "main account.");
        g.textWithWordWrap(font, Component.literal(note), paneX(), y + 6, paneW() - 6, Theme.DIM, false);
        y += 6 + font.split(Component.literal(note), paneW() - 6).size() * 9;
        g.disableScissor();

        int total = y - start;
        maxScroll = Math.max(0, (total - (bottom - from) + ROW_H - 1) / ROW_H);
        scroll = Math.min(scroll, maxScroll);
        if (maxScroll > 0) thumb(g, paneX() + paneW() + 2, from, bottom - from, bottom - from, total, Math.min(scroll * ROW_H, total - (bottom - from)));
        // Rows that are scrolled out of view can't be clicked.
        for (int i = firstHit; i < hits.size(); i++) {
            Hit h = hits.get(i);
            hits.set(i, new Hit(h.x1(), Math.max(from, h.y1()), h.x2(), Math.min(bottom, h.y2()), h.click()));
        }
    }

    private int rule(GuiGraphicsExtractor g, int y, String label, String value, String tip, int mouseX, int mouseY) {
        int x = paneX();
        int w = paneW();
        if (inside(mouseX, mouseY, x, y, w, 13)) {
            g.fill(x, y, x + w, y + 13, Theme.HOVER);
            tooltip(g, tip, mouseX, mouseY);
        }
        g.text(font, label, x + 2, y + 3, Theme.LABEL, Theme.SHADOW);
        g.text(font, ellipsize(value, w - FORM_LABEL_W), x + FORM_LABEL_W, y + 3, Theme.TEXT, Theme.SHADOW);
        return y + 13;
    }

    /** The time in New York, for players who live somewhere else. */
    private static String newYork(long epochMs) {
        Instant at = Instant.ofEpochMilli(epochMs);
        return ZoneId.systemDefault().getRules().getOffset(at).equals(MarketHours.NEW_YORK.getRules().getOffset(at)) ? ""
                : " That's " + MarketHours.describeNewYorkTime(epochMs) + ".";
    }

    private void drawRewards(GuiGraphicsExtractor g, PodEntry pod, int mouseX, int mouseY) {
        int x = paneX();
        int w = paneW();
        int y = contentY();
        boolean mine = prizeBox.visible;
        for (int i = 0; i < Pod.PLACES; i++) {
            int place = i;
            int ry = y + i * (PRIZE_H + 1);
            boolean hover = mine && inside(mouseX, mouseY, x, ry, w, PRIZE_H);
            g.fill(x, ry, x + w, ry + PRIZE_H, mine && i == prizePlace ? Theme.SELECTED : hover ? Theme.PANEL_HOT : Theme.PANEL);
            LeaderboardScreen.drawRank(g, font, i + 1, x + 2, ry + 3);
            PodPayloads.PrizeEntry prize = i < pod.prizes().size() ? pod.prizes().get(i) : null;
            boolean none = prize == null || prize.isEmpty();
            BigDecimal cash = none ? BigDecimal.ZERO : new BigDecimal(prize.cash());
            String what = none ? "No reward" : cash.signum() > 0 ? Money.usd(cash) : plural(prize.items().size(), "item stack");
            g.text(font, what, x + 24, ry + 5, none ? Theme.DIM : Theme.GREEN, Theme.SHADOW);
            String who = pod.open() ? Pods.place(i + 1) + " place" : holder(pod, i + 1);
            g.text(font, ellipsize(who, w - 24 - 5 * 18 - 8), x + 24, ry + 16, Theme.LABEL, false);
            if (!none) {
                for (int k = 0; k < prize.items().size(); k++) {
                    item(g, prize.items().get(k), "", x + w - 3 - (prize.items().size() - k) * 18, ry + 6, mouseX, mouseY);
                }
            }
            if (mine) {
                hits.add(new Hit(x, ry, x + w, ry + PRIZE_H, () -> prizePlace = place));
                if (hover && i != prizePlace) g.outline(x, ry, w, PRIZE_H, Theme.ACCENT);
            }
        }
        if (mine) {
            String line = "Add to " + Pods.place(prizePlace + 1) + " place (click a row to pick another):";
            g.text(font, ellipsize(line, w), x, prizeBox.getY() - 11, Theme.LABEL, false);
        } else if (pod.prizes().stream().allMatch(PodPayloads.PrizeEntry::isEmpty)) {
            g.textWithWordWrap(font, Component.literal(pod.ended() ? "This season was played for the glory." : pod.server() ? "There are no rewards yet."
                            : pod.owner() + " hasn't added rewards."),
                    x, y + Pod.PLACES * (PRIZE_H + 1) + 4, w, Theme.DIM, false);
        }
    }

    /** "Ana is 1st now", "Won by Ana". */
    private static String holder(PodEntry pod, int place) {
        for (PodPayloads.MemberEntry m : pod.members()) {
            if (m.place() == place) return pod.ended() ? Pods.place(place) + ": " + m.name() : m.name() + " is " + Pods.place(place) + " now";
        }
        return Pods.place(place) + " place";
    }

    private void drawForm(GuiGraphicsExtractor g, int mouseX, int mouseY) {
        int x = paneX();
        int w = paneW();
        g.text(font, ellipsize(draft.later ? "Change the next season" : !draft.isNew() ? "Change the settings" : draft.server ? "New server season" : "New pod", w), x, top(), Theme.ACCENT, Theme.SHADOW);
        formLabel(g, 0, "Name", "Up to " + PodSettings.MAX_NAME + " characters", mouseX, mouseY);
        formLabel(g, 1, "Description", DESCRIPTION_TIP, mouseX, mouseY);
        formLabel(g, 2, "Starts", draft.server ? SERVER_START_TIP : START_TIP, mouseX, mouseY);
        formLabel(g, 3, "Ends", END_TIP, mouseX, mouseY);
        formLabel(g, 4, "Lasts, repeats", REPEAT_TIP, mouseX, mouseY);
        formLabel(g, 5, "Starting cash", CASH_TIP, mouseX, mouseY);
        formLabel(g, 6, "Trading", HOURS_TIP, mouseX, mouseY);
        formLabel(g, 7, "Short limit", SHORT_TIP, mouseX, mouseY);
        int fx = x + FORM_LABEL_W;
        g.text(font, ellipsize(short$(PodSettings.MIN_CASH) + " to " + short$(PodSettings.MAX_CASH), w - FORM_LABEL_W - 82), fx + 82, formY(5) + 4, Theme.DIM, false);
        g.text(font, ellipsize("% of net worth, 0 is off", w - FORM_LABEL_W - 38), fx + 38, formY(7) + 4, Theme.DIM, false);
        String problem = draft.problem(System.currentTimeMillis());
        if (problem != null && !draft.server) {
            int py = formY(9) + 1;
            List<FormattedCharSequence> lines = font.split(Component.literal(problem), w);
            for (int i = 0; i < lines.size() && i < 2; i++) g.text(font, lines.get(i), x, py + i * 10, Theme.RED, Theme.SHADOW);
        }
    }

    /** "29 days", "7 hours". */
    private static String length(long ms) {
        if (ms <= 0) return "Length";
        return ms >= 48 * 3_600_000L ? plural(Math.round(ms / 86_400_000.0), "day") : plural(Math.round(ms / 3_600_000.0), "hour");
    }

    /** "$1,000,000", without cents. */
    private static String short$(BigDecimal dollars) {
        return Money.usd(dollars).replace(".00", "");
    }

    private void formLabel(GuiGraphicsExtractor g, int row, String label, String tip, int mouseX, int mouseY) {
        int x = paneX();
        int y = formY(row);
        g.text(font, label, x, y + 4, Theme.LABEL, Theme.SHADOW);
        if (inside(mouseX, mouseY, x, y, FORM_LABEL_W - 4, BUTTON_H)) tooltip(g, tip, mouseX, mouseY);
    }

    // -------------------------------------------------------------------------- drawing helpers

    /** How many rows fit, after keeping the scroll position in range. */
    private int scrollRows(int total, int room) {
        int rows = Math.max(1, room / ROW_H);
        maxScroll = Math.max(0, total - rows);
        scroll = Math.max(0, Math.min(scroll, maxScroll));
        return rows;
    }

    /** A thin bar that shows where a long list is scrolled to. */
    private static void thumb(GuiGraphicsExtractor g, int x, int y, int h, int rows, int total, int at) {
        if (total <= rows) return;
        int size = Math.max(8, h * rows / total);
        int ty = y + (h - size) * at / (total - rows);
        g.fill(x, y, x + 2, y + h, Theme.TRACK);
        g.fill(x, ty, x + 2, ty + size, Theme.THUMB);
    }

    private void item(GuiGraphicsExtractor g, ItemStack stack, String note, int x, int y, int mouseX, int mouseY) {
        boolean hover = inside(mouseX, mouseY, x, y, 17, 17);
        if (stack.isEmpty()) {
            // From a mod that isn't installed now. The server keeps it.
            g.text(font, "?", x + 5, y + 4, Theme.DIM, false);
            if (hover) tooltip(g, "This item can't be loaded right now. It's kept safe until it can", mouseX, mouseY);
            return;
        }
        g.item(stack, x, y);
        g.itemDecorations(font, stack, x, y);
        if (!hover) return;
        if (note.isEmpty()) g.setTooltipForNextFrame(font, stack, mouseX, mouseY);
        else tooltip(g, (stack.getCount() == 1 ? "" : stack.getCount() + " ") + stack.getHoverName().getString() + "\n" + note, mouseX, mouseY);
    }

    private static boolean inside(int mx, int my, int x, int y, int w, int h) {
        return mx >= x && mx < x + w && my >= y && my < y + h;
    }

    private void tooltip(GuiGraphicsExtractor g, String text, int mouseX, int mouseY) {
        g.setTooltipForNextFrame(font.split(Component.literal(text), 220), mouseX, mouseY);
    }

    private void right(GuiGraphicsExtractor g, String text, int rightX, int y, int color) {
        g.text(font, text, rightX - font.width(text), y, color, Theme.SHADOW);
    }

    private String ellipsize(String text, int w) {
        if (font.width(text) <= w) return text;
        return font.plainSubstrByWidth(text, Math.max(0, w - font.width("..."))).stripTrailing() + "...";
    }

    // ---------------------------------------------------------------------------------- input

    @Override
    protected void leaveWindows() {
        if (typingInvite() != null) typingInvite().stopTyping();
        if (typingDescription() != null) typingDescription().stopTyping();
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        double mx = event.x();
        double my = event.y();
        if (frameClicked(event, doubleClick)) return true;
        for (Hit hit : List.copyOf(hits)) {
            if (hit.contains(mx, my)) {
                hit.click().run();
                return true;
            }
        }
        return super.mouseClicked(event, doubleClick);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (frameScrolled(mouseX, mouseY, scrollX, scrollY)) return true;
        int by = (int) Math.signum(scrollY);
        if (mouseX < paneX() - 4) listScroll = Math.max(0, listScroll - by);
        else scroll = Math.max(0, Math.min(maxScroll, scroll - by));
        return true;
    }

    @Override
    public boolean charTyped(CharacterEvent event) {
        if (typingDescription() != null) return menu == null && typingDescription().charTyped(event);
        InviteWindow open = typingInvite();
        return open != null ? menu == null && open.charTyped(event) : super.charTyped(event);
    }

    /** The invite window while its search box has the keyboard, or null. */
    private InviteWindow typingInvite() {
        for (FloatingWindow w : windows.all()) if (w instanceof InviteWindow i && i.typing()) return i;
        return null;
    }

    private DescriptionWindow typingDescription() {
        for (FloatingWindow w : windows.all()) if (w instanceof DescriptionWindow d && d.typing()) return d;
        return null;
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (menuKey(event)) return true;
        if (!event.isEscape() && typingDescription() != null) return typingDescription().keyPressed(event);
        if (!event.isEscape() && typingInvite() != null) return typingInvite().keyPressed(event);
        if (event.isEscape()) {
            // Escape closes the window on top first, then the form, then this window, then the Computer.
            if (closeTopWindow()) return true;
            if (editing && draft != null) {
                editing = false;
                setFocused(null);
                return true;
            }
        }
        if (event.isConfirmation()) {
            if (prizeBox.isFocused() && prizeBox.visible) {
                addPrizeCash();
                return true;
            }
            if (editing && draft != null && (nameBox.isFocused() || cashBox.isFocused() || shortBox.isFocused())) {
                submit();
                return true;
            }
        }
        return super.keyPressed(event);
    }
}
