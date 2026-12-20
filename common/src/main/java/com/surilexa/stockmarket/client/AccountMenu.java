package com.surilexa.stockmarket.client;

import com.surilexa.stockmarket.network.Payloads;
import com.surilexa.stockmarket.network.PodPayloads;
import com.surilexa.stockmarket.platform.Services;
import com.surilexa.stockmarket.pod.Pods;
import com.surilexa.stockmarket.trade.Money;
import net.minecraft.client.gui.Font;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/**
 * The dropdown that switches between the player's main account and the seasons they're in, on the
 * Computer and the Phone. The server remembers the choice, and everything else on screen follows it.
 */
final class AccountMenu {
    private AccountMenu() {}

    private static List<Payloads.AccountEntry> accounts() {
        Payloads.Portfolio p = ClientMarketData.portfolio();
        return p == null ? List.of() : p.accounts();
    }

    /** True when there's another account to switch to. */
    static boolean hasChoice() {
        return accounts().size() > 1;
    }

    /** True while a season's account is in use. */
    static boolean inSeason() {
        Payloads.AccountEntry a = ClientMarketData.account();
        return a != null && !a.isMain();
    }

    /** "Main account", or the season's name. */
    static String label() {
        return inSeason() ? ClientMarketData.account().name() : "Main account";
    }

    /** What the account in use is about, for a tooltip. */
    static String tip() {
        if (!inSeason()) return "You're using your main account. Click to switch to a season you're in.";
        Payloads.AccountEntry a = ClientMarketData.account();
        PodPayloads.PodEntry pod = pod(a.id());
        PodPayloads.MemberEntry you = pod == null ? null : pod.you();
        return "You're using your " + a.name() + " account. " + (ClientMarketData.seasonOver() ? "The season is over; the results are on their way."
                : "The season ends in " + LimitTicket.timeLeft(a.endsAt()) + ".")
                + (you == null || you.left() ? "" : " You're " + Pods.place(you.place()) + " of " + pod.players() + ".") + " Click to switch accounts.";
    }

    /** The pod with this number, or null. */
    static PodPayloads.PodEntry pod(String id) {
        if (ClientMarketData.pods() != null) {
            for (PodPayloads.PodEntry p : ClientMarketData.pods().pods()) if (p.id().equals(id)) return p;
        }
        return null;
    }

    /** Uses another account from now on: "" for the main one. */
    static void use(String id) {
        if (!id.equals(ClientMarketData.accountId())) {
            Services.NETWORK.sendToServer(PodPayloads.PodAction.of(PodPayloads.Action.USE, id));
        }
    }

    /**
     * Every account, with the one in use marked.
     *
     * @param competitions opens the Competitions app, or null where there's none (on the Phone)
     */
    static DropdownMenu open(int x, int y, int w, int h, Runnable competitions, Font font, int screenW, int screenH) {
        List<Payloads.AccountEntry> accounts = accounts();
        List<DropdownMenu.Option> options = new ArrayList<>();
        int current = -1;
        for (Payloads.AccountEntry a : accounts) {
            if (a.id().equals(ClientMarketData.accountId())) current = options.size();
            options.add(a.isMain() ? new DropdownMenu.Option("Main account", "", "Your own money, and the only account emeralds go in and out of.")
                    : new DropdownMenu.Option(a.name(), LimitTicket.timeLeft(a.endsAt()) + " left", "A season that started with "
                    + Money.usd(new BigDecimal(a.startCash())) + " each. It has its own cash, stocks and orders."));
        }
        if (competitions != null) options.add(new DropdownMenu.Option("Competitions...", "", "See your pods, or start a new one"));
        return new DropdownMenu(x, y, w, h, options, current, i -> {
            if (i < accounts.size()) use(accounts.get(i).id());
            else competitions.run();
        }, font, screenW, screenH);
    }
}
