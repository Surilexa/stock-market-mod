# Stock Market

A Minecraft mod for **Fabric and NeoForge** (Minecraft 26.3) that lets players trade real US stocks with virtual money at live market prices.

- Live prices from **Finnhub** (with its live trade stream), with **Alpaca** as a fallback
- Only the server talks to the market data APIs, using the server owner's free API key. Players never need a key
- Virtual US dollar accounts, with an **emerald bank** to turn profits into emeralds and back
- A **Phone** for quick trades anywhere, and a **Computer** block with a full split-screen trading desk
- `/stock` commands for everything the screens can do
- Accounts and trades are saved per world

## Virtual money only

This mod is a game. No real money goes in or out, ever:

- It only **reads** prices. All network requests go through one place that allows only GET requests to Finnhub's quote and market-status endpoints and Alpaca's snapshot and clock endpoints. Order, position and account endpoints are refused, and a unit test checks this.
- Use free Alpaca **paper** keys. Even with live brokerage keys, the mod has no code that can place an order.
- Every trade only changes numbers saved in the world's `accounts.json`. There's no store, no real-money purchase, and no way to cash out. Emeralds are the only in-game item that converts to dollars.

## Installing

| | Fabric | NeoForge |
|---|---|---|
| Minecraft | 26.3 | 26.3 |
| Loader | Fabric Loader 0.20.1+ and Fabric API | NeoForge 26.3.0.119+ |
| Java | 25 | 25 |

Put the jar for your loader in the `mods` folder of the **server** and of every **player's client**. The mod adds an item and a block, so players need it installed to join.

## Server setup

1. Get a free API key from [Finnhub](https://finnhub.io/register). Optionally also get free paper-trading keys from [Alpaca](https://alpaca.markets) as a backup source.
2. Start the server once. It creates `config/stockmarket-server.json`.
3. Put your key(s) in that file and run `/stock admin reload` (or restart).

```json
{
  "primaryProvider": "finnhub",
  "finnhubApiKey": "your-finnhub-key",
  "finnhubWebsocket": true,
  "alpacaApiKeyId": "",
  "alpacaApiSecretKey": "",
  "alpacaFeed": "iex",
  "tickers": ["AAPL", "MSFT", "NVDA", "AMZN", "GOOGL", "META", "TSLA", "NFLX", "AMD", "DIS", "SPY", "QQQ"],
  "allowUnlistedSymbols": true,
  "pollIntervalSeconds": 60,
  "clientSyncIntervalSeconds": 5,
  "startingBalance": 10000,
  "allowFractionalShares": true,
  "commissionPerTrade": 0,
  "allowTradingWhenMarketClosed": false,
  "maxQuoteAgeSeconds": 300,
  "emeraldExchange": {
    "enabled": true,
    "dollarsPerEmerald": 100,
    "allowDeposit": true,
    "allowWithdraw": true
  }
}
```

| Option | What it does |
|---|---|
| `primaryProvider` | `finnhub` or `alpaca`. The other one is used as a fallback if it has keys. |
| `finnhubWebsocket` | Streams live trades instead of only polling. Free tier: 1 connection, 50 symbols. |
| `tickers` | Symbols the server tracks (max 50). |
| `allowUnlistedSymbols` | Lets players look up and trade any symbol. It's added to the tracked list while there is room. |
| `pollIntervalSeconds` | How often each symbol is refreshed over REST. Finnhub requests are spaced to stay under the free 60/minute limit. |
| `allowTradingWhenMarketClosed` | When `false`, players can see the last price but can't trade until the US market opens, which stops players from trading on news after the close. |
| `maxQuoteAgeSeconds` | Refuses trades while the market is open if the price is older than this. |
| `emeraldExchange.dollarsPerEmerald` | Exchange rate for the emerald bank. Lower it if emeralds become too easy to get. |

Your API keys stay on the server. They are never sent to players.

## Phone and Computer

**Phone**: craft from a glass pane, redstone and three iron ingots. Right-click it, or press **K** with a phone anywhere in your inventory. It shows a simple list of stocks (All or My stocks); click one to buy or sell.

```
 . G .     G = glass pane
 I R I     I = iron ingot
 . I .     R = redstone
```

**Computer**: place it and right-click it. It has three tabs, with a trade ticket on the right that stays open while you browse:

- **Portfolio**: cash, net worth and profit, and a table of your holdings.
- **Market**: search any ticker, filter by All, Up, Down or Mine, with a small chart per stock.
- **Bank**: swap emeralds and dollars, and see your recent activity.

```
 G G G     G = glass pane
 I E I     E = block of emerald
 I R I     I = iron ingot, R = redstone
```

The ticket shows today's price chart (sampled every 5 minutes while the market is open), your position, and Buy, Sell and Sell all buttons. The screen closes if you walk more than 8 blocks away. Ops can open either screen with `/stock open [computer|phone]`.

## Commands

| Command | |
|---|---|
| `/stock quote <symbol>` | Current price and day change |
| `/stock list` (or `/stocks`) | All tracked stocks |
| `/stock buy <symbol> <amount>` | Amount is shares (`10`, `2.5`), dollars (`$500`) or `all` |
| `/stock sell <symbol> <amount>` | Same amounts as buy |
| `/stock portfolio [player]` | Holdings, value, and profit or loss |
| `/stock balance` | Cash and net worth |
| `/stock top` | Leaderboard by net worth |
| `/stock market` | Market status and data source |
| `/stock deposit <emeralds\|all>` | Emeralds into dollars |
| `/stock withdraw <emeralds\|all>` | Dollars into emeralds |
| `/stock open [computer\|phone]` | Open a trading screen (ops) |
| `/stock admin reload` | Reload the config (ops) |
| `/stock admin give\|take <player> <dollars>` | Adjust a balance (ops) |
| `/stock admin reset <player>` | Reset an account to the starting balance (ops) |
| `/stock admin watch add\|remove <symbol>` | Change the tracked list (ops) |

## How it works

- `PriceService` runs on background threads on the server. It polls the REST API, listens to the Finnhub websocket, and keeps the latest quote per symbol. If no provider answers, it shows the last known price, which is also saved to `prices.json` so it survives restarts.
- Trades run on the server thread against the cached price, so every fill is atomic. The server checks everything again, whatever the client sends.
- Prices and each player's portfolio are sent to clients with the mod through custom network packets, every few seconds while prices change.
- Data is stored in `<world>/data/stockmarket/`: `accounts.json` (including each player's last 50 actions), `prices.json`, `prices-today.json` (today's chart samples) and an append-only `trades.csv`.

## Building

Requires JDK 25.

```sh
./gradlew build        # jars in fabric/build/libs and neoforge/build/libs
./gradlew :common:test # unit tests for the trade math
./gradlew :fabric:runClient      # or :neoforge:runClient
./gradlew :fabric:runServer      # or :neoforge:runServer
```

The project uses the [MultiLoader Template](https://github.com/jaredlll08/MultiLoader-Template) layout:

- `common/`: all game logic, written against vanilla Minecraft (market data, accounts, trading, commands, packets, screen)
- `fabric/` and `neoforge/`: small entry points that connect loader events, networking and key bindings to the common code

## Market data

Prices come from [Finnhub](https://finnhub.io) and [Alpaca](https://alpaca.markets). Free data can be delayed or come from a single exchange (Alpaca's free `iex` feed). This mod is a game and uses virtual money only. Check each provider's terms before running it on a public server.
