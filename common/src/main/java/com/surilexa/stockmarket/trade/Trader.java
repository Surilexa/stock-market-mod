package com.surilexa.stockmarket.trade;

import com.surilexa.stockmarket.account.Account;
import com.surilexa.stockmarket.account.AccountStore;
import com.surilexa.stockmarket.account.Valuation;
import com.surilexa.stockmarket.config.StockConfig;
import com.surilexa.stockmarket.market.PriceService;
import com.surilexa.stockmarket.market.Quote;
import com.surilexa.stockmarket.pod.Pod;
import net.minecraft.server.level.ServerPlayer;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * An account that trades, and whose it is: a player's main account, or their season account in a
 * pod. Server thread only.
 *
 * @param pod the season's pod, or null for a main account
 */
public record Trader(UUID player, Account account, Pod pod) {
    /** The player's main account, made when they don't have one yet. */
    public static Trader main(ServerPlayer player) {
        return new Trader(player.getUUID(), AccountStore.get().getOrCreate(player.getUUID(), player.getPlainTextName()), null);
    }

    /** The account the player is using now: their main one, unless they switched to a season. */
    public static Trader of(ServerPlayer player) {
        UUID id = player.getUUID();
        Pod pod = AccountStore.get().pods().active(id);
        return pod == null ? main(player) : new Trader(id, pod.account(id), pod);
    }

    /** Every account that can trade: all main accounts, and those of the seasons that are on. */
    public static List<Trader> all(long now) {
        AccountStore store = AccountStore.get();
        List<Trader> out = new ArrayList<>();
        store.all().forEach((id, account) -> out.add(new Trader(id, account, null)));
        for (Pod pod : store.pods().all()) {
            if (pod.over(now)) continue;
            for (UUID id : pod.members.keySet()) {
                Account account = pod.account(id);
                if (account != null) out.add(new Trader(id, account, pod));
            }
        }
        return out;
    }

    /** "" for a main account, or the pod's number. Packets refer to accounts by this. */
    public String id() {
        return pod == null ? "" : pod.id;
    }

    public String name() {
        return pod == null ? "Main" : pod.name();
    }

    /** "[Winter Cup] " to put in front of messages about a season account; nothing for a main one. */
    public String label() {
        return pod == null ? "" : "[" + pod.name() + "] ";
    }

    public TradingRules rules() {
        return pod == null ? TradingRules.main(StockConfig.get()) : pod.settings.rules();
    }

    /** True once the season's end time has passed. */
    public boolean over(long now) {
        return pod != null && pod.over(now);
    }

    /** Call after changing the account, so it's saved and sent to the player again. */
    public void changed() {
        if (pod == null) AccountStore.get().markChanged(player);
        else AccountStore.get().markSeasonChanged(player);
    }

    public BigDecimal netWorth() {
        return netWorth(quotes());
    }

    public BigDecimal netWorth(Map<String, Quote> quotes) {
        return Valuation.of(account, quotes).netWorth();
    }

    /** The latest price of every stock, or none while the market isn't running. */
    public static Map<String, Quote> quotes() {
        return PriceService.getIfRunning().map(PriceService::snapshot).orElse(Map.of());
    }
}
