package com.surilexa.stockmarket.client;

import com.surilexa.stockmarket.network.Payloads;
import com.surilexa.stockmarket.platform.Services;
import com.surilexa.stockmarket.trade.Money;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * The player's own filters (their {@link SavedLists}). The first page lists them: click one to show
 * its stocks in the Market tab. "Edit" opens one to rename it, search for stocks to add, and take
 * stocks out.
 */
final class FiltersWindow extends FloatingWindow {
    private static final int WIDTH = 220;
    private static final int HEIGHT = 178;
    private static final int ROW_H = 13;
    private static final int BUTTON_H = 14;
    /** How long to wait after the last key before searching. */
    private static final long TYPING_MS = 350;
    /** The server answers at most one search per half second. */
    private static final long SEARCH_MS = 600;
    /** Ask again when no answer came for this long. */
    private static final long RETRY_MS = 3_000;

    /** A clickable area drawn this frame. */
    private record Hit(int x1, int y1, int x2, int y2, Runnable action) {}

    private final MarketView view;
    private final Runnable onShow;
    private final EditBox nameBox;
    private final EditBox search;
    private final List<Hit> hits = new ArrayList<>();
    private int scroll;

    /** The filter being edited, or null on the page that lists them all. */
    private String editing;
    /** The filter whose X was clicked once; a second click deletes it. */
    private String deleting;
    /** Why the name in the box can't be used, or null. */
    private String nameProblem;

    private long typedAt;
    private String sent = "";
    private long sentAt;
    /** Searches from this window that weren't answered yet, so their answers don't end up in the Market tab. */
    private final Set<String> asked = new HashSet<>();
    private List<Payloads.SearchMatch> found;

    /** @param onShow called after a click on a filter changed what the Market tab shows */
    FiltersWindow(Font font, MarketView view, Runnable onShow, int x, int y) {
        super(x, y, WIDTH, HEIGHT, 190, 110, true);
        this.view = view;
        this.onShow = onShow;
        nameBox = new ThemedEditBox(font, x, y, 100, BUTTON_H, Component.literal("Filter name"));
        nameBox.setMaxLength(SavedLists.MAX_NAME);
        search = new ThemedEditBox(font, x, y, 100, BUTTON_H, Component.literal("Search for a stock to add"));
        search.setMaxLength(100);
    }

    @Override
    protected String title() {
        return editing == null ? "My filters" : "Edit " + editing;
    }

    /** Opens a filter's page. */
    void edit(String name, boolean rename) {
        editing = name;
        deleting = null;
        scroll = 0;
        nameBox.setResponder(s -> {});
        nameBox.setValue(name);
        nameBox.setResponder(this::rename);
        nameProblem = null;
        clearSearch();
        nameBox.setFocused(rename);
        if (rename) {
            // All of "New filter" is selected, so typing replaces it.
            nameBox.moveCursorToEnd(false);
            nameBox.setHighlightPos(0);
        }
        search.setFocused(!rename);
    }

    private void showAll() {
        editing = null;
        scroll = 0;
        stopTyping();
    }

    private void clearSearch() {
        search.setResponder(s -> {});
        search.setValue("");
        search.setResponder(s -> {
            typedAt = System.currentTimeMillis();
            scroll = 0;
        });
        sent = "";
        found = null;
    }

    private void rename(String typed) {
        if (editing == null || typed.trim().equals(editing)) {
            nameProblem = null;
            return;
        }
        nameProblem = SavedLists.rename(editing, typed);
        if (nameProblem != null) return;
        view.listRenamed(editing, typed.trim());
        editing = typed.trim();
    }

    // ------------------------------------------------------------------------------- keyboard

    boolean typing() {
        return editing != null && (nameBox.isFocused() || search.isFocused());
    }

    void stopTyping() {
        nameBox.setFocused(false);
        search.setFocused(false);
    }

    boolean keyPressed(KeyEvent event) {
        if (event.isConfirmation()) {
            if (nameBox.isFocused()) {
                nameBox.setFocused(false);
                search.setFocused(true);
            } else if (found != null && !found.isEmpty() && search.getValue().trim().equals(sent)) {
                // Enter adds the best match, ready for the next one.
                String symbol = found.get(0).symbol();
                if (!SavedLists.has(editing, symbol)) toggle(symbol);
                clearSearch();
            }
            return true;
        }
        (nameBox.isFocused() ? nameBox : search).keyPressed(event);
        return true; // nothing else on the screen should react while typing here
    }

    boolean charTyped(CharacterEvent event) {
        return (nameBox.isFocused() ? nameBox : search).charTyped(event);
    }

    // --------------------------------------------------------------------------------- search

    /** Takes the answer to one of this window's searches. False when it belongs to someone else. */
    boolean onResults(Payloads.SearchResults results) {
        if (!asked.remove(results.query())) return false;
        if (results.query().equals(sent)) found = SearchWindow.matches(results);
        return true;
    }

    private void sendSearch() {
        String query = search.getValue().trim();
        if (query.isEmpty()) {
            sent = "";
            found = null;
            return;
        }
        long now = System.currentTimeMillis();
        boolean fresh = !query.equals(sent) && now - typedAt >= TYPING_MS && now - sentAt >= SEARCH_MS;
        boolean retry = query.equals(sent) && found == null && now - sentAt >= RETRY_MS;
        if (!fresh && !retry) return;
        if (fresh) found = null;
        sent = query;
        sentAt = now;
        asked.add(query);
        Services.NETWORK.sendToServer(new Payloads.SearchRequest(query));
    }

    /** Adds a stock to the filter being edited, or takes it out. */
    private void toggle(String symbol) {
        ClientMarketData.onFeedback(SavedLists.toggle(editing, symbol));
        if (SavedLists.has(editing, symbol) && ClientMarketData.quote(symbol) == null) {
            Services.NETWORK.sendToServer(new Payloads.LookupRequest(symbol)); // for its price
        }
    }

    // --------------------------------------------------------------------------------- drawing

    @Override
    protected void drawContent(GuiGraphicsExtractor g, Font font, int cx, int cy, int cw, int ch, int mouseX, int mouseY) {
        hits.clear();
        if (editing != null && SavedLists.get(editing) == null) showAll();
        if (editing == null) drawFilters(g, font, cx, cy, cw, ch, mouseX, mouseY);
        else drawEdit(g, font, cx, cy, cw, ch, mouseX, mouseY);
    }

    private void drawFilters(GuiGraphicsExtractor g, Font font, int cx, int cy, int cw, int ch, int mouseX, int mouseY) {
        List<SavedLists.StockList> lists = SavedLists.all();
        g.text(font, font.plainSubstrByWidth(lists.isEmpty() ? "A filter shows just the stocks you pick." : "Click a filter to show its stocks.", cw), cx, cy, Theme.DIM, false);
        int y = cy + 12;
        int bottom = cy + ch - BUTTON_H - 4;
        int rows = Math.max(1, (bottom - y) / ROW_H);
        scroll = Math.max(0, Math.min(scroll, lists.size() - rows));
        int editW = font.width("Edit") + 6;
        for (int i = 0; i < rows && i + scroll < lists.size(); i++) {
            SavedLists.StockList l = lists.get(i + scroll);
            int ry = y + i * ROW_H;
            boolean sure = l.name().equals(deleting);
            int xw = sure ? font.width("Delete?") + 4 : 12;
            int editX = cx + cw - xw - editW;
            boolean overRow = mouseY >= ry && mouseY < ry + ROW_H;
            boolean overX = overRow && mouseX >= cx + cw - xw && mouseX < cx + cw;
            boolean overEdit = overRow && mouseX >= editX && mouseX < editX + editW;
            boolean hover = overRow && mouseX >= cx && mouseX < editX;
            if (view.showing(MarketView.Scope.LIST, l.name())) g.fill(cx - 2, ry, cx + cw + 2, ry + ROW_H, Theme.MENU_CURRENT);
            else if (hover) g.fill(cx - 2, ry, editX, ry + ROW_H, Theme.MENU_HOVER);
            int nameW = (editX - cx) * 3 / 5;
            g.text(font, ellipsize(font, "\u2605 " + l.name(), nameW), cx + 2, ry + 3, Theme.GOLD, false);
            String stocks = l.symbols().isEmpty() ? "no stocks yet" : String.join(" ", l.symbols());
            g.text(font, ellipsize(font, stocks, editX - cx - nameW - 10), cx + nameW + 6, ry + 3, Theme.LABEL, false);
            g.text(font, "Edit", editX + 3, ry + 3, overEdit ? Theme.TEXT : Theme.ACCENT, false);
            g.text(font, sure ? "Delete?" : "\u2715", cx + cw - xw + 3, ry + 3, sure || overX ? Theme.RED : Theme.DIM, false);
            if (hover && !l.symbols().isEmpty()) {
                g.setTooltipForNextFrame(font.split(Component.literal(l.symbols().size() + (l.symbols().size() == 1 ? " stock: " : " stocks: ")
                        + String.join(", ", l.symbols())), 200), mouseX, mouseY);
            }
            if (overX) g.setTooltipForNextFrame(font, Component.literal(sure ? "Click again to delete this filter" : "Delete this filter"), mouseX, mouseY);
            hits.add(new Hit(cx - 2, ry, editX, ry + ROW_H, () -> {
                view.showList(l.name());
                onShow.run();
            }));
            hits.add(new Hit(editX, ry, editX + editW, ry + ROW_H, () -> edit(l.name(), false)));
            hits.add(new Hit(cx + cw - xw, ry, cx + cw + 2, ry + ROW_H, () -> {
                if (sure) {
                    SavedLists.remove(l.name());
                    view.listRemoved(l.name());
                } else {
                    deleting = l.name();
                }
            }));
        }
        thumb(g, cx + cw + 3, y, rows, lists.size());
        boolean full = SavedLists.full();
        button(g, font, cx, cy + ch - BUTTON_H, 80, "+ New filter", !full, mouseX, mouseY, () -> {
            String name = SavedLists.create();
            if (name != null) edit(name, true);
        });
        if (full) g.text(font, "You have " + SavedLists.MAX_LISTS + ", the most", cx + 86, cy + ch - BUTTON_H + 3, Theme.DIM, false);
    }

    private void drawEdit(GuiGraphicsExtractor g, Font font, int cx, int cy, int cw, int ch, int mouseX, int mouseY) {
        sendSearch();
        List<String> symbols = SavedLists.get(editing).symbols();
        boolean favorites = editing.equals(SavedLists.FAVORITES);
        int x = button(g, font, cx, cy, 48, "\u2039 Back", true, mouseX, mouseY, this::showAll) + 4;
        int showW = 40;
        int nameW = cx + cw - showW - 4 - x;
        if (favorites) {
            g.text(font, "\u2605 " + editing, x + 2, cy + 3, Theme.GOLD, false); // the star buttons use this one, so it keeps its name
        } else {
            place(g, nameBox, x, cy, nameW, mouseX, mouseY);
            hits.add(new Hit(x, cy, x + nameW, cy + BUTTON_H, () -> focus(nameBox)));
            if (nameProblem != null && mouseX >= x && mouseX < x + nameW && mouseY >= cy && mouseY < cy + BUTTON_H) {
                g.setTooltipForNextFrame(font, Component.literal(nameProblem), mouseX, mouseY);
            }
        }
        button(g, font, cx + cw - showW, cy, showW, "Show", true, mouseX, mouseY, () -> {
            view.showList(editing);
            onShow.run();
        });
        int sy = cy + BUTTON_H + 4;
        place(g, search, cx, sy, cw, mouseX, mouseY);
        hits.add(new Hit(cx, sy, cx + cw, sy + BUTTON_H, () -> focus(search)));
        // The box hides its own hint while it has the keyboard, which is most of the time here.
        if (search.getValue().isEmpty()) g.text(font, "Search for a stock to add", cx + 8, sy + 3, Theme.DIM, false);

        boolean searching = !search.getValue().isBlank();
        int y = sy + BUTTON_H + 4;
        String head = nameProblem != null ? nameProblem : searching ? found == null ? "Searching..." : found.isEmpty() ? "No stocks match that."
                : "Click a stock to add it, or to take it out." : symbols.isEmpty() ? "No stocks yet. Search for one above."
                : symbols.size() + (symbols.size() == 1 ? " stock in this filter" : " stocks in this filter");
        g.text(font, font.plainSubstrByWidth(head, cw), cx, y, nameProblem != null ? Theme.RED : Theme.DIM, false);
        y += 11;
        int total = searching ? found == null ? 0 : found.size() : symbols.size();
        int rows = Math.max(1, (cy + ch - y) / ROW_H);
        scroll = Math.max(0, Math.min(scroll, total - rows));
        for (int i = 0; i < rows && i + scroll < total; i++) {
            int ry = y + i * ROW_H;
            Payloads.SearchMatch match = searching ? found.get(i + scroll) : null;
            String symbol = searching ? match.symbol() : symbols.get(i + scroll);
            Payloads.QuoteEntry q = ClientMarketData.quote(symbol);
            boolean in = symbols.contains(symbol);
            boolean overRow = mouseX >= cx && mouseX < cx + cw && mouseY >= ry && mouseY < ry + ROW_H;
            boolean overX = !searching && overRow && mouseX >= cx + cw - 12;
            if (overRow) g.fill(cx - 2, ry, cx + cw + 2, ry + ROW_H, Theme.MENU_HOVER);
            g.text(font, symbol, cx + 2, ry + 3, Theme.ACCENT, false);
            String price = q != null ? Money.usd(q.price()) : match != null && match.price() > 0 ? Money.usd(match.price()) : "";
            String name = match != null ? match.name() : q != null ? q.name() : "";
            g.text(font, ellipsize(font, name, cw - 66 - font.width(price)), cx + 46, ry + 3, Theme.TEXT, false);
            g.text(font, price, cx + cw - 16 - font.width(price), ry + 3, Theme.LABEL, false);
            if (searching) g.text(font, in ? "\u2714" : "+", cx + cw - 10, ry + 3, in ? Theme.GREEN : overRow ? Theme.TEXT : Theme.DIM, false);
            else g.text(font, "\u2715", cx + cw - 10, ry + 3, overX ? Theme.RED : Theme.DIM, false);
            if (overX) g.setTooltipForNextFrame(font, Component.literal("Take " + symbol + " out of this filter"), mouseX, mouseY);
            hits.add(new Hit(searching ? cx - 2 : cx + cw - 12, ry, cx + cw + 2, ry + ROW_H, () -> toggle(symbol)));
        }
        thumb(g, cx + cw + 3, y, rows, total);
    }

    private static void place(GuiGraphicsExtractor g, EditBox box, int x, int y, int w, int mouseX, int mouseY) {
        box.setX(x);
        box.setY(y);
        box.setWidth(w);
        box.extractRenderState(g, mouseX, mouseY, 0);
    }

    private void focus(EditBox box) {
        nameBox.setFocused(box == nameBox);
        search.setFocused(box == search);
    }

    private static String ellipsize(Font font, String text, int w) {
        if (font.width(text) <= w) return text;
        return font.plainSubstrByWidth(text, Math.max(0, w - font.width("..."))).stripTrailing() + "...";
    }

    private int button(GuiGraphicsExtractor g, Font font, int x, int y, int w, String label, boolean on, int mouseX, int mouseY, Runnable click) {
        boolean hover = on && mouseX >= x && mouseX < x + w && mouseY >= y && mouseY < y + BUTTON_H;
        g.fill(x, y, x + w, y + BUTTON_H, hover ? Theme.ACCENT : Theme.BUTTON_LINE);
        g.fill(x + 1, y + 1, x + w - 1, y + BUTTON_H - 1, !on ? Theme.BUTTON_OFF : hover ? Theme.BUTTON_FACE_HOT : Theme.BUTTON_FACE);
        g.text(font, label, x + (w - font.width(label) + 1) / 2, y + 3, on ? Theme.TEXT : Theme.DIM, false);
        if (on) hits.add(new Hit(x, y, x + w, y + BUTTON_H, click));
        return x + w;
    }

    private void thumb(GuiGraphicsExtractor g, int x, int y, int rows, int total) {
        if (total <= rows) return;
        int trackH = rows * ROW_H;
        int thumbH = Math.max(8, trackH * rows / total);
        int thumbY = y + (trackH - thumbH) * scroll / (total - rows);
        g.fill(x, thumbY, x + 2, thumbY + thumbH, Theme.POPUP_BORDER);
    }

    // ----------------------------------------------------------------------------------- mouse

    @Override
    protected boolean contentClicked(double mouseX, double mouseY) {
        String was = deleting;
        boolean done = false;
        for (Hit hit : List.copyOf(hits)) {
            if (mouseX >= hit.x1() && mouseX < hit.x2() && mouseY >= hit.y1() && mouseY < hit.y2()) {
                hit.action().run();
                done = true;
                break;
            }
        }
        // Clicking anything else calls the delete off.
        if (was != null && was.equals(deleting)) deleting = null;
        return done;
    }

    @Override
    protected void contentScrolled(double amount) {
        scroll -= (int) Math.signum(amount);
    }
}
