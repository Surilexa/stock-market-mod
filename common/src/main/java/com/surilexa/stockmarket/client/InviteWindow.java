package com.surilexa.stockmarket.client;

import com.surilexa.stockmarket.market.search.NameSearch;
import com.surilexa.stockmarket.network.PodPayloads;
import com.surilexa.stockmarket.platform.Services;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.PlayerFaceExtractor;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * Players to invite to a pod: type part of a name to search, and click a name to invite them. Players
 * who are online come first, then everyone else who has played on the server.
 */
final class InviteWindow extends FloatingWindow {
    private static final int WIDTH = 200;
    private static final int HEIGHT = 178;
    private static final int ROW_H = 13;

    private final Function<String, String> status;
    private final Consumer<String> click;
    private final EditBox search;
    private int scroll;
    private int listX;
    private int listY;
    private int listW;
    private int visible = 1;
    /** The names in the list now, best match first. */
    private List<String> shown = List.of();

    /**
     * @param status what to say behind a name, like "Invited", or "" for a player who can be invited
     * @param click  called with the name that was clicked
     */
    InviteWindow(Font font, Function<String, String> status, Consumer<String> click, int x, int y) {
        super(x, y, WIDTH, HEIGHT, WIDTH, 80, true);
        this.status = status;
        this.click = click;
        search = new ThemedEditBox(font, x, y, WIDTH - 12, 16, Component.literal("Search for a player"));
        search.setMaxLength(32);
        search.setResponder(s -> scroll = 0);
        search.setFocused(true);
        Services.NETWORK.sendToServer(PodPayloads.PodAction.of(PodPayloads.Action.PLAYERS, ""));
    }

    @Override
    protected String title() {
        return "Invite players";
    }

    /** True while typing goes into the search box. */
    boolean typing() {
        return search.isFocused();
    }

    void stopTyping() {
        search.setFocused(false);
    }

    boolean keyPressed(KeyEvent event) {
        if (event.isConfirmation()) {
            // Enter invites the best match.
            if (!search.getValue().isBlank() && !shown.isEmpty()) click.accept(shown.get(0));
            return true;
        }
        search.keyPressed(event);
        return true; // nothing else on the screen should react while typing here
    }

    boolean charTyped(CharacterEvent event) {
        return search.charTyped(event);
    }

    @Override
    protected void drawContent(GuiGraphicsExtractor g, Font font, int cx, int cy, int cw, int ch, int mouseX, int mouseY) {
        search.setX(cx);
        search.setY(cy);
        search.setWidth(cw);
        search.extractRenderState(g, mouseX, mouseY, 0);
        // The box hides its own hint while it has the keyboard, which is most of the time here.
        if (search.getValue().isEmpty()) g.text(font, "Search for a player", cx + 8, cy + 4, Theme.DIM, false);

        Minecraft mc = Minecraft.getInstance();
        String me = mc.player == null ? "" : mc.player.getPlainTextName();
        Map<String, PlayerInfo> online = new HashMap<>();
        List<String> names = new ArrayList<>();
        if (mc.getConnection() != null) {
            for (PlayerInfo p : mc.getConnection().getListedOnlinePlayers()) {
                if (!p.getProfile().name().equalsIgnoreCase(me) && online.put(key(p.getProfile().name()), p) == null) names.add(p.getProfile().name());
            }
        }
        names.sort(String.CASE_INSENSITIVE_ORDER);
        List<String> known = ClientMarketData.knownPlayers();
        for (String name : known) if (!name.equalsIgnoreCase(me) && !online.containsKey(key(name))) names.add(name);
        shown = NameSearch.find(names, search.getValue());

        g.text(font, shown.isEmpty() ? "" : "Click a name to invite them for 1 day", cx, cy + 20, Theme.DIM, false);
        listX = cx;
        listY = cy + 31;
        listW = cw;
        visible = Math.max(1, (cy + ch - listY) / ROW_H);
        scroll = Math.max(0, Math.min(scroll, shown.size() - visible));
        if (shown.isEmpty()) {
            String none = names.isEmpty() ? "Nobody else has played on this server yet." : "No player has a name like that. They have to have played on this server before.";
            g.textWithWordWrap(font, Component.literal(none), cx, cy + 22, cw, Theme.DIM, false);
            return;
        }
        for (int i = 0; i < visible && i + scroll < shown.size(); i++) {
            String name = shown.get(i + scroll);
            int ry = listY + i * ROW_H;
            String said = status.apply(name);
            boolean hover = mouseX >= cx && mouseX < cx + cw && mouseY >= ry && mouseY < ry + ROW_H;
            if (hover) g.fill(cx - 2, ry, cx + cw + 2, ry + ROW_H, Theme.MENU_HOVER);
            PlayerInfo info = online.get(key(name));
            if (info != null) PlayerFaceExtractor.extractRenderState(g, info.getSkin(), cx + 1, ry + 2, 9);
            else g.fill(cx + 1, ry + 2, cx + 10, ry + 11, Theme.BUTTON_OFF);
            String note = !said.isEmpty() ? said : info != null ? "online" : "offline";
            g.text(font, font.plainSubstrByWidth(name, cw - 22 - font.width(note)), cx + 14, ry + 3, said.isEmpty() ? Theme.TEXT : Theme.LABEL, false);
            g.text(font, note, cx + cw - font.width(note) - 2, ry + 3, !said.isEmpty() || info != null ? Theme.GREEN : Theme.DIM, false);
        }
        if (shown.size() > visible) {
            int trackH = visible * ROW_H;
            int thumbH = Math.max(8, trackH * visible / shown.size());
            int thumbY = listY + (trackH - thumbH) * scroll / Math.max(1, shown.size() - visible);
            g.fill(cx + cw + 3, thumbY, cx + cw + 5, thumbY + thumbH, Theme.POPUP_BORDER);
        }
    }

    private static String key(String name) {
        return name.toLowerCase(Locale.ROOT);
    }

    @Override
    protected boolean contentClicked(double mouseX, double mouseY) {
        search.setFocused(true);
        if (mouseX < listX || mouseX >= listX + listW || mouseY < listY) return false;
        int index = scroll + (int) ((mouseY - listY) / ROW_H);
        if (index < 0 || index >= shown.size() || index - scroll >= visible) return false;
        click.accept(shown.get(index));
        return true;
    }

    @Override
    protected void contentScrolled(double amount) {
        scroll -= (int) Math.signum(amount);
    }
}
