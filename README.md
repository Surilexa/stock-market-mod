# Stock Market

A Minecraft mod for **Fabric and NeoForge** (Minecraft 26.3) that lets players trade real US stocks with virtual money at live market prices.

- Live prices from **Finnhub** (with its live trade stream), with **Alpaca** as a fallback
- Only the server talks to the market data APIs, using the server owner's free API key. Players never need a key
- Virtual US dollar accounts, with an **emerald bank** to turn profits into emeralds and back
- A **Phone** for quick trades anywhere, and a **Computer** block with its own desktop: a **Stock Market** app with a full split-screen trading desk, a **Leaderboard** with the richest players and the biggest winners and losers, a **Competitions** app for season pods, and **Settings** for the theme (Windows XP, Dark or Light) and window size
- **265 popular stocks and funds** to browse in 14 sectors (Tech, Chips, Games, Media, Shopping, Food, Finance, Crypto, Health, Energy, Industry, Cars, Travel, Funds), and any other US ticker by search
- Buy by dollar amount (`$250` buys part of a share) or by shares
- **Limit orders**: buy at or below your price, or sell at or above it, until the market closes or for up to 72 hours. One placed while the market is closed starts at the next open (Monday morning on a weekend). They fill even while you're offline
- **Stop-loss orders**: protect shares you own. A stop sells them if the price falls to your stop, and a **trailing stop** follows the price up and sells if it falls a set percent from its high. Stops last until you cancel them and work while you're offline
- **Dividends and stock splits**: stocks you hold pay their real dividends as virtual cash, and a split adjusts your shares, orders and alerts by itself
- **Price alerts** ("tell me when NVDA hits $200" or "moves 5% in a day") and **recurring buys** ("$100 of SPY every Monday"). Both work while you're offline
- **Season pods**: private competitions with your friends. Everyone starts with the same cash in a separate season account, and the highest net worth at the end wins. The creator picks the exact start and end, the starting cash (up to $1,000,000), the trading rules, and rewards like items or cash. A season can come back by itself, and server admins can run seasons for the whole server
- **Selling short**: sell borrowed shares and buy them back later, hoping the price falls. A limit, a warning and an automatic buyback keep a bad short from taking more than the account has
- A **net worth chart** over a week, a month or since you started, and **key stats** for every stock: market cap, P/E, volume and the 52-week range
- A **News** tab with the day's top gainers and losers, the latest market headlines, and a search for any stock's headlines
- A smart search that finds a stock by ticker or company name, even when it's misspelled
- **★ Favorites and your own filters**: star a stock, or make filters like "Chips" and pick the stocks in each, to show just those in one click
- Computer windows you can **move, resize and pin**, so the market, the leaderboard, your competitions and charts can be on the screen together
- `/stock` commands for everything the screens can do
- Accounts and trades are saved per world

## Virtual money only

This mod is a game. No real money goes in or out, ever:

- It only **reads** prices. All network requests go through one place that allows only GET requests to Finnhub's quote, market-status, symbol-list, company-metrics and news endpoints and Alpaca's snapshot, price-history, news, top-movers, corporate-actions (dividends and splits), asset-list and clock endpoints. Order, position and account endpoints are refused, and a unit test checks this.
- Use free Alpaca **paper** keys. Even with live brokerage keys, the mod has no code that can place an order.
- Every trade only changes numbers saved in the world's `accounts.json` (`pods.json` for season accounts). There's no store, no real-money purchase, and no way to cash out. Emeralds are the only in-game item that converts to dollars.
- Limit orders, stops, recurring buys and short sales are virtual too: they are kept in the same files and fill against the same live prices as any other trade. Nothing is ever sent to a broker.

It's also safe to run on a big server:

- The server checks every request itself. Each player can only send so many trades, orders and lookups in a short time, and a modified client that floods the server just gets told to wait.
- Tickers the server has never seen are looked up a few at a time for everyone together, and one without a price isn't asked about again for 10 minutes. So made-up tickers can't use up the server's free Finnhub or Alpaca plan.
- Accounts are backed up every day for a week, and trade logs start a new file each month (see [How it works](#how-it-works)).

## Installing

| | Fabric | NeoForge |
|---|---|---|
| Minecraft | 26.3 | 26.3 |
| Loader | Fabric Loader 0.20.1+ and Fabric API | NeoForge 26.3.0.119+ |
| Java | 25 | 25 |

Put the jar for your loader in the `mods` folder of the **server** and of every **player's client**. The mod adds an item and a block, so players need it installed to join. Update the server and every client together: the network data changes between versions, and a client on a different version can be refused or disconnected.

## Server setup

1. Get a free API key from [Finnhub](https://finnhub.io/register). Also get free paper-trading keys from [Alpaca](https://alpaca.markets) if you can: with them the server refreshes every stock in batches, and charts get full price history (see [How prices stay fresh](#how-prices-stay-fresh)).
2. Start the server once. It creates `config/stockmarket-server.json`.
3. The easiest way: as an op (or the owner of a single-player world), open a Computer, go to **Settings > Server setup**, paste the key and press **Save**. The server checks the key with one price request, then saves it and starts the price feed right away. Ops who join a server with no key get a chat reminder pointing there.
4. Or run `/stock admin setkey finnhub <your key>` in game or in the server console. It saves the key to `config/stockmarket-server.json` and starts the price feed right away. For Alpaca use `/stock admin setkey alpaca <key id> <secret>`. You can also edit the file and run `/stock admin reload`.

Once the server has a key, every player on it sees live prices. Players never need their own key. Don't put your key in the mod's code or the jar: anyone who downloads the jar could read it and use up your API limit.

```json
{
  "primaryProvider": "finnhub",
  "finnhubApiKey": "your-finnhub-key",
  "finnhubWebsocket": true,
  "alpacaApiKeyId": "",
  "alpacaApiSecretKey": "",
  "alpacaFeed": "iex",
  "tickers": ["AAPL", "MSFT", "NVDA", "AMZN", "GOOGL", "META", "TSLA", "NFLX", "AMD", "DIS", "SPY", "QQQ"],
  "browseCatalog": true,
  "allowUnlistedSymbols": true,
  "pollIntervalSeconds": 60,
  "clientSyncIntervalSeconds": 5,
  "startingBalance": 10000,
  "allowFractionalShares": true,
  "commissionPerTrade": 0,
  "allowTradingWhenMarketClosed": false,
  "maxQuoteAgeSeconds": 300,
  "allowLimitOrders": true,
  "maxOpenOrders": 20,
  "maxOrderHours": 72,
  "allowStopOrders": true,
  "maxStopDays": 0,
  "maxTrailPercent": 50,
  "allowShortSelling": true,
  "maxShortPercent": 100,
  "shortBorrowFees": true,
  "allowPods": true,
  "maxPodsPerPlayer": 3,
  "dividendsAndSplits": true,
  "allowPriceAlerts": true,
  "maxPriceAlerts": 20,
  "allowRecurringBuys": true,
  "maxRecurringBuys": 10,
  "emeraldExchange": {
    "enabled": true,
    "dollarsPerEmerald": 50,
    "allowDeposit": true,
    "allowWithdraw": true
  }
}
```

| Option | What it does |
|---|---|
| `primaryProvider` | `finnhub` or `alpaca`. The other one is used as a fallback if it has keys. |
| `finnhubWebsocket` | Streams live trades instead of only polling. Free tier: 1 connection, 50 symbols. |
| `tickers` | Featured symbols, shown first on the board (max 100). |
| `browseCatalog` | Also tracks the built-in list of 265 popular stocks and funds, so players can browse them by sector. Set it to `false` to track only `tickers` and what players look up. |
| `allowUnlistedSymbols` | Lets players look up and trade any symbol. It's added to the tracked list while there is room (400 stocks in all). |
| `pollIntervalSeconds` | How often each symbol is refreshed over REST. With Alpaca keys, every tracked stock is refreshed this often, 50 per request. Finnhub requests are spaced to stay under the free 60/minute limit. |
| `allowTradingWhenMarketClosed` | When `false`, players can see the last price but can't trade until the US market opens, which stops players from trading on news after the close. |
| `maxQuoteAgeSeconds` | Refuses trades while the market is open if the price is older than this. Limit orders also wait for a price at least this fresh. |
| `allowLimitOrders` | Lets players place limit orders. Turning it off takes **Limit** out of the order menu; orders already open still fill or end. |
| `maxOpenOrders` | Most open limit orders and stops one player can have, counted together (1 to 100). |
| `maxOrderHours` | Longest a limit order can stay open, in hours (1 to 720). It's also the longest time a player can pick for a stop that doesn't last until cancelled. |
| `allowStopOrders` | Lets players set stop-losses and trailing stops. Turning it off takes them out of the order menu; stops already open still sell or end. |
| `maxStopDays` | Longest a stop can stay open, in days (0 to 365). `0` lets stops last until the player cancels them. |
| `maxTrailPercent` | Widest trailing stop, in percent under the high (1 to 90). The tightest is 1%. |
| `allowShortSelling` | Lets players sell short with their main account. Turning it off only stops new shorts; ones already open can still be covered. |
| `maxShortPercent` | Most a main account can be short when it sells short, in percent of its net worth (1 to 200). |
| `shortBorrowFees` | Charges main accounts a nightly fee for borrowed shares (see [Selling short](#selling-short)). |
| `allowPods`, `maxPodsPerPlayer` | Lets players make season pods, and how many each player can have open or running at once (1 to 20). Every pod has its own rules, so the three options above don't apply to season accounts. Turning it off only stops new pods, and the next season of pods that repeat. Server seasons, which admins set up, work either way. |
| `dividendsAndSplits` | Pays dividends and applies stock splits. Needs Alpaca keys; with only a Finnhub key nothing happens. Only ones that take effect after the world first ran this version count. |
| `allowPriceAlerts`, `maxPriceAlerts` | Lets players set price alerts, and how many each player can have (1 to 100). |
| `allowRecurringBuys`, `maxRecurringBuys` | Lets players set up recurring buys, and how many each player can have (1 to 50). Turning it off pauses the ones already set up. |
| `emeraldExchange.dollarsPerEmerald` | Exchange rate for the emerald bank: dollars per emerald (default 50). Lower it if emeralds become too easy to get. A config from an older version that still has the old default of 100 switches to 50 once, on the first start; any other rate you set is kept. |

Your API keys stay on the server. They are never sent to players.

## Phone and Computer

**Phone**: craft from a glass pane, redstone and three iron ingots. Right-click it, or press **K** with a phone anywhere in your inventory. It has:

- The button at the top shows what you're browsing (**All stocks**, a sector, or a filter like **★ Favorites**). Tap it to pick a sector or one of your [filters](#favorites-and-filters), which you make on a Computer.
- A search box (a company name or ticker; close misspellings work too) and filters: **All**, **▲** gaining, **▼** falling and **Mine**, plus **Orders** for your open limit orders and stops (tap ✕ to cancel one). Drag a list up or down to scroll it. A gold shield next to a stock you own means it has a stop-loss.
- **Mine** shows how many shares you own of each stock, your gain in dollars and percent, today's change for your whole portfolio, and your total gain at the bottom.
- Click a column header to sort, and click a stock to open its page: what you own, what you paid, what it's worth now, its open orders and stops, and Buy and Sell. Tap ☆ next to its name to add it to ★ Favorites. The **In $ / Shares** button switches between a dollar amount and a number of shares, and the **Market ▾** menu switches between trading now, placing a limit order and setting a **Stop-loss**. The Phone sets plain stops; trailing stops are on the Computer and in commands. For a stock you don't own, the second button is **Short**, and for one you're short the buttons are **Short** and **Cover** (see [Selling short](#selling-short)).
- The little present next to the list button opens your [rewards](#rewards). A red number shows how many stacks are waiting.
- While you're in a season, the line at the bottom switches between your main account and your season accounts.

```
 . G .     G = glass pane
 I R I     I = iron ingot
 . I .     R = redstone
```

All of the mod's items are in the **Stock Market** creative tab.

**Computer**: place it and right-click it. It opens a desktop with icons for **Stock Market**, **Leaderboard**, **Browse Stocks**, **Competitions**, **Rewards**, **News**, **Bank** and **Settings**, and a taskbar along the bottom with a **power button** that turns the Computer off, a button for each app, an **Apps** menu, a **⚙** gear for Settings, the market status and a clock. Click an icon or a taskbar button to switch apps; **_** or **✕** on a window goes back to the desktop. The icons stay on the desktop while windows are open, and you can click the ones no window covers.

**Moving windows**: drag a window by its title bar. One that fills the screen gets smaller first; the square next to **✕** switches between the two. A window dropped close to an edge goes all the way there. Drag its bottom right corner, or its right or bottom edge, to **resize** it. Lists and charts use the extra room, and each app keeps its size.

**Pinning windows**: opening an app replaces the one that was open. Click the **pin** in a window's title bar to keep it on the screen instead, beside the other ones. Click any window to use it, and it comes to the front. A pinned window always opens in its spot, and windows that were on the screen when you left the Computer are there again the next time. Drag a pinned window to pin it somewhere else, or click the pin again to let go. **Charts** have a pin too: a pinned stock or net worth chart stays on top of every app until you close it or let go. So does **Browse Stocks**: pinned, it stays open while you go through sectors and filters. Windows need a size smaller than **Full screen** for this, and a smaller **window size** in Settings leaves more room for them.

**Escape** closes what's in front, one at a time: an open menu, then a small window or chart, then a form, then the app's window and any pinned ones. The Computer itself closes when only the desktop is left. Pinned windows you close with Escape are back the next time you open the Computer; to take one away for good, click its **✕**.

The **Stock Market** app has five tabs, with a trade ticket on the right that stays open while you browse:

- **Portfolio**: net worth, cash, today's change and the total gain of your stocks (in dollars and percent), how many of your stocks are protected by a stop-loss, and a table of your holdings. The **Stop** column shows each stock's stop (`10% trail` for a trailing stop, `+` when there's more than one); click it to add or change one in the ticket. Hover a row for your average cost. Click **Net worth** for a chart of it over **1W**, **1M** or **All**; the same chart shows on the right until you pick a stock.
- **Market**: search by ticker or company name. Typos and full names are fine: `nvidia`, `NVIDIA Corporation` and `bank of amercia` all work. Click **Browse** to show all stocks, one sector (hover a sector to see what's in it) or one of your filters like **★ Favorites**, then narrow it down by All, ▲ gaining, ▼ falling or Mine. Each stock has a small chart, and the ☆ at the end of its row adds it to ★ Favorites (★ in gold means it's already there). The **★** button opens [your filters](#favorites-and-filters). A gold shield before a stock means you have a stop on it. Click **Stock**, **Price** or **Today** in the header to sort high to low, again for low to high, and a third time to turn sorting off. Drag the list (or its scrollbar) to scroll, or use the mouse wheel.
- **Orders**: your open limit orders and stops, with how far the price is from each one (**now** when it's already there) and when it ends. **All**, **Limits** and **Stops** filter the list, and **Alerts** and **Repeat** show your price alerts and recurring buys. Hover one for details, click it to open the stock in the ticket, or click ✕ to cancel it.
- **News**: the day's top gainers and losers on the left, and headlines on the right. Click a gainer or loser to read its headlines, or right-click it to open it on the Market tab. To read about any other stock, type its name or ticker in the search bar over the headlines: it's the same smart search as the Market tab, so typos and company names work, and when more than one stock matches, pick one from the list (it stays open so you can check a few). **Market news** goes back to headlines about the whole market. Hover a headline for its summary and click it to open the article in your browser (Minecraft asks first).
- **Bank**: swap emeralds and dollars, see your dividends so far, and see your recent activity (hover a row for all of its details).

```
 G G G     G = glass pane
 I E I     E = block of emerald
 I R I     I = iron ingot, R = redstone
```

The ticket shows the price, today's open, high, low and previous close, a chart with **1D, 1W, 1M and 1Y** tabs, your position and gain, and Buy, Sell and Sell all buttons (**Buy** and **Short** for a stock you don't own, and **Short**, **Cover** and **Cover all** for one you're short). The **In $ / Shares** button sets what you type: `250` in dollar mode buys $250 worth (a part of a share is fine), and in share mode buys 250 shares. The **Market ▾** menu picks **Market** (trade now), **Limit** (wait for your price), **Stop-loss**, **Trailing stop**, **Price alert** or **Recurring buy**. Hover one to see when it trades, at what price and how long it lasts (see [Limit orders](#limit-orders), [Stop-loss orders](#stop-loss-orders) and [Price alerts and recurring buys](#price-alerts-and-recurring-buys)). Click the numbers under the chart to switch between today's prices and **key stats**: market cap, P/E, volume and the 52-week low and high. Hover them for the full list. A dash means the server's data plan doesn't have that number: market cap and P/E come from Finnhub, and today's volume from Alpaca, about 15 minutes behind. Under your position, a shield line shows your stop on that stock with ✕ to cancel it, or **+ Add stop** when it has none. Click ☆ next to the symbol to add the stock to ★ Favorites. Click the chart to open it in a larger window that you can drag, resize, pin to the screen and close; hover it to read the price at any point.

Charts use Alpaca's free historical data when the server has Alpaca keys (1D uses 1-minute bars). The small charts in the Market list use Alpaca too: the latest session in 5-minute bars, so they match the big 1D chart, and at night and on weekends they keep showing the last session. With only a Finnhub key (Finnhub's free plan has no history), 1D and the small charts come from prices the server samples every minute, and 1W, 1M and 1Y fill in from one price per day recorded by the server. While the market is open, the last point of the 1D chart and of the small charts is the live price.

### Favorites and filters

Click ☆ next to a stock's name (on its row in the Market tab, in the ticket, or on the Phone's stock page) to add it to **★ Favorites**, and ★ to take it off.

The **★** button on the Market tab opens **My filters**, with all of your filters:

- Click a filter to show just its stocks in the list. The same filters are under **Browse**, and on the Phone.
- **+ New filter** makes one. Give it a name, then type a ticker or company name and click the stocks to add. It's the same smart search as the Market tab, and Enter adds the best match.
- **Edit** renames a filter and adds or removes its stocks. **✕** deletes it (click twice).
- Right-click a ☆ to put that stock in any of your filters, or in a new one.

You can have 20 filters besides ★ Favorites, with up to 50 stocks each. They're saved on your own computer in `config/stockmarket-client.json`, so they work on every server.

### Other apps

**Leaderboard**: three boards on tabs, each showing the top 10 with every player's net worth, profit and return:

- **Net worth**: everyone, richest first (cash plus stocks at the latest prices).
- **Winners**: the players who are up, biggest first.
- **Losers**: the players who are down, biggest loss first.

On Winners and Losers, the **Dollars / Percent** switch (or a click on the **Profit** or **Return** header) ranks by dollars made or lost, or by percent return. Profit is what trading made: gains locked in by selling, plus the gain on stocks still held. Return is that profit as a percent of what the player put in (starting cash plus emeralds deposited, minus emeralds taken out), so a small account that doubled beats a big one that grew a little. Players who are offline count too. Only main accounts count: season accounts have their own standings in Competitions. If you're not in the top 10, your own row shows below it. It updates every few seconds while it's open, and `/stock top` shows the net worth board in chat.

**Competitions**: your season pods, and the form to start one (see [Season pods](#season-pods)). Its icon shows how many invitations and rewards are waiting for you.

**Rewards**: an inventory with the items you won, to take out (see [Rewards](#rewards)).

**Settings** (the ⚙ gear on the taskbar, or the Settings icon): pick the Computer's **theme**, **Windows XP** (blue title bars and a green Apps button over a hillside), **Dark** (a night sky) or **Light**, and its **window size**: **Full screen** fills the screen above the taskbar, and smaller sizes (like `1260 × 756`) can be moved, resized and pinned, and work like a lower screen resolution, with text kept sharp. Your own Minecraft GUI scale comes back when you leave the Computer, and the Phone keeps its own look. Settings are saved on your computer in `config/stockmarket-computer.json`, so they apply on every world and server.

**News** needs the server's Finnhub key (or Alpaca keys). Top gainers and losers for the whole US market come from Alpaca; with only a Finnhub key, they're the biggest movers among the stocks the server tracks.

The screen closes if you walk more than 8 blocks away. Ops can open either screen with `/stock open [computer|phone]`.

## Limit orders

A limit order waits for your price instead of trading right away. Pick **Limit** in the ticket's **Market ▾** menu, enter an amount (dollars or shares), type your limit in the **$/share** box (the price per share you're willing to pay, or to accept for a sell), pick how long it lasts in the menu next to it, then press Buy, Sell or Sell all.

- A **buy** fills when the price is at or below your limit, and a **sell** when it's at or above it. It always fills at the market price at that moment, so at your limit or better.
- **How long**: **Until close** lasts until the market closes at 4 PM New York time. Or pick **8 to 72 hours** in 8-hour steps; the menu shows when each choice would end, in your own time. If `maxOrderHours` is above 72, longer choices follow in 24-hour and then weekly steps. An order that doesn't fill by then ends and gives back what it held.
- **Placed while the market is closed**, an order starts at the next open (9:30 AM New York time on the next trading day, so Monday morning on a weekend), and its hours count from then: a 24-hour order placed Friday night runs from Monday's open to Tuesday's. The order's details and the chat message say when it starts. This applies even when `allowTradingWhenMarketClosed` is on.
- **What it holds**: a buy sets aside the cash it could need, and a sell sets aside the shares, so the same money or shares can't be used twice. A dollar buy holds that amount; a share buy holds shares × limit. Cancel an order to free them.
- Orders are checked once a second while trading is allowed. Stocks with open orders get fresh prices first so they fill on time. When the market is closed (and `allowTradingWhenMarketClosed` is off), orders wait for it to open.
- Orders fill **while you're offline**. You get a chat message when one fills or ends, or a "While you were away" summary when you next join.

You can also use commands: `/stock limit buy AAPL $500 at 180` (until the close), `/stock limit sell NVDA 2 at 200 for 48h`, `/stock orders` and `/stock cancel <number|all>`.

## Stop-loss orders

A stop-loss protects shares you own: if the price falls to your stop, they sell. Pick **Stop-loss** in the ticket's order menu (or click **+ Add stop** under your position, or a stock's cell in the Portfolio's **Stop** column), enter a number of shares, type your stop price in the **Stop at** box, then press **Set stop**, or **Stop all** to protect all your free shares. The box starts 5% under the price, and the line under it shows where the stop is.

- A **trailing stop** follows the price up. Pick **Trailing stop** and type a percent instead of a price, like `10`. The stop starts 10% under the price, moves up when the stock reaches a new high, and never moves down, so it sells if the stock falls 10% from its highest price since you set it. Trailing stops are on the Computer and in commands; the Phone sets plain stops.
- **When it sells**: once the price is at or under the stop, the shares sell at the market price at that moment. If the price drops fast, or opens far lower than it closed (a gap, like after bad news overnight), that can be well under your stop. A stop limits a loss but can't promise a price.
- A stop must be under the price now. If the stock is already at or under it, sell instead.
- **How long**: a stop lasts **until you cancel it** (a server can set a limit with `maxStopDays`). You can also pick until the close or 8 to 72 hours, like a limit order.
- **Placed while the market is closed**, a stop starts watching at the next open, like a limit order.
- **What it holds**: a stop holds its shares, so they can't be sold twice. To sell them now, cancel the stop first. Shares in a limit sell can't take a stop as well. A stock counts as protected in the Portfolio when all its free shares have a stop.
- Stops are checked once a second while trading is allowed, and they sell **while you're offline**. You get a chat message when one sells, or a "While you were away" summary when you next join. Sales show as **Stop sell** in the Bank tab.

You can also use commands: `/stock stop AAPL all at 150` (until you cancel it), `/stock stop AAPL 5 at 150 for 72h`, `/stock trail NVDA all 10%`, `/stock orders` and `/stock cancel <number|all>`.

## Selling short

Selling short is a bet that a price falls: you sell shares you borrowed, and buy them back later to return them (that's called covering). If the price fell in between, you keep the difference. If it rose, you pay it.

With **Market** picked in the ticket's order menu, press **Short** on a stock you don't own, and **Cover** or **Cover all** to buy the shares back. The Phone has the same buttons, and in chat it's `/stock short TSLA 10` and `/stock cover TSLA all`.

- **The money from the sale is set aside** until you cover, so your cash doesn't go up when you open a short. Shorts show in the Portfolio in gold, with a minus.
- **The limit**: you can be short at most 100% of your net worth when you open a short. With a net worth of $10,000, that's $10,000 of stock. A server can change it with `maxShortPercent`, and a pod's creator picks it for the season.
- **The safeguard**: a price can rise without end, so a short can lose more than it was worth. You get a warning when your net worth falls under 40% of what you're short. Under 30%, the market buys shares back for you until you're at 50% again, selling stocks you own if your cash isn't enough. This also happens while you're offline, and your balance never goes under $0.
- **Borrow fees**: borrowed shares cost a small fee every night, taken from your cash: the value of the shares × the yearly rate ÷ 360. Easy-to-borrow stocks cost 0.3% a year. Hard-to-borrow ones cost 3% to 120%, the smaller the company the more. The rate shows in the ticket before you sell. No free data source has real borrow rates, so these are **simulated**. Which stocks are hard to borrow comes from Alpaca's stock list when the server has Alpaca keys, and from the company's size otherwise.
- **Dividends** work the other way around: whoever is short a stock on its ex-dividend date pays the dividend.
- You can't own a stock and be short it at the same time. Sell your shares first, or cover first. Limit orders, stops and recurring buys don't open or cover shorts.

## Season pods

A pod is a group of players who trade one season against each other. Everyone gets a **season account** with the same starting cash, apart from their main account, and the highest net worth at the end wins. Your main account is never touched, and season cash never goes into it.

Open **Competitions** on a Computer and click **New pod**. Anyone can make one. You pick:

| Setting | |
|---|---|
| **Name** | Up to 24 characters |
| **Description** | What the competition is about, in your own words, up to 300 characters. Players read it at the top of the **Rules** tab |
| **Starts** and **Ends** | An exact date and time, in your own time zone, up to a year ahead and up to a year long. The picker has buttons for the market's open and close and shows the time in New York. |
| **Lasts, repeats** | The first button sets the end for you: a day, a week, a month and so on. The second one makes the season [come back by itself](#seasons-that-repeat) |
| **Starting cash** | $100 to $1,000,000 (default $50,000) |
| **Trading** | **Regular hours**, **Extended hours** (also 4:00 to 9:30 AM and 4:00 to 8:00 PM New York time), or **Any time** |
| **Short limit** | How much an account can be short, from 0% (off) to 200% of its net worth (default 100%) |
| **Borrow fees** | The nightly fee for shares sold short, on or off |
| **Day trade rule** | The classic pattern day trader rule, on or off: while an account is under $25,000, it can get into a stock and out of it on the same day only 3 times in 5 business days. A stop or limit order that would break it waits for the next trading day |

- **Invite players** is a button in the form and on the pod's **Players** tab. It opens a list of everyone who has played on the server, with players who are online first. Type to search (part of a name or a typo is fine), and click a name to invite them. A notification tells you it worked. Players you pick before the pod is made are invited as soon as you create it. They can answer in the app or in chat, also if they were offline when you invited them. An invitation lasts 1 day. After that you get a message, and can invite them again. If you take an invitation back, or the player turns it down, you have to wait before you can invite them again: 1 minute the first time, then 10 minutes, then an hour. It starts over after a day. A pod can have up to 50 players. In a pod with more than 10, you see who joined in the app instead of getting a message for each of them.
- **Rewards** for 1st, 2nd and 3rd place are yours to give: cash from your main account, and up to 5 stacks of items from your inventory for each place. They leave your account and inventory right away and are kept safe for the winners. You can take them back until the season starts, and add more until it ends. A reward for a place nobody took comes back to you.
- You can change everything until the season starts. Once everyone is in, **Start now** starts it early.
- **Joining late** is fine: you can keep inviting players from the **Standings** tab until the season ends, and invitations you sent before the start still count. Someone who joins late starts with the same cash as everyone did.
- **During the season**, press **Use account** to trade with your season account. The Stock Market app and the Phone then show that account, and the button with its name switches back and forth. `/stock` commands use it too. Orders, stops, alerts and recurring buys work the same in both accounts, also while you're not using them. The emerald bank only works with your main account.
- **Standings** update every few seconds. **Give up** leaves the season for good.
- **At the end**, the latest prices decide the places, and everyone is told how they did, also players who were offline. Cash rewards go into the winner's main account. Items wait in your [rewards](#rewards). A finished pod stays in the list for 90 days (the last 10, for one that repeats).

In extended hours and at night, prices may hardly move: free price feeds cover little of that time.

### Rewards

Items you win, or get back from a cancelled pod, wait in your **Rewards** inventory. Open it with the **Rewards** icon on the Computer, the little present on the Phone, **Open** in Competitions, or `/stock pod rewards`. It works like a chest you can only take things out of: click or shift-click items, or press **Take all**. What you leave stays there for as long as you like. If there's more than fits on one page, the next items show up once the page is empty.

### Seasons that repeat

Set **Repeats** when you make a pod, or click it on the **Rules** tab later: back to back, or every day, week, 2 weeks, month or 3 months. When a season ends, the next one is set up with the same rules, length and time of day.

- Times are counted from start to start, so a season can't be longer than its repeat. A season planned for weekdays moves off weekends, and one that would run into the next ends before it. If the server was off for a whole season, it moves on to the next time.
- Everyone who didn't give up is in the next season too. They're told when it starts, and can leave before then.
- Rewards come from you, so add new ones for each season.
- While a season is on, click **Next season** on the Rules tab to change the one after it: its times, cash and rules.
- It stops when you turn Repeats off, cancel the pod, or give up.

### Server seasons

Server admins (ops) also see a **Server season** button in Competitions. It makes a season for everyone on the server, with the same settings as a pod. It repeats every month unless you pick something else.

- Only admins see it at first. Add rewards, then press **Invite all** on its **Players** tab. Everyone online gets one short message with Accept and Decline, and others are asked when they join the server. Nobody is added by themself. If you forget, it's announced when it starts.
- Nobody is asked over and over: each player gets that message once, and pressing **Invite all** again only reminds players who haven't answered, once a day at most. The invitation stays in Competitions. Admins don't get messages about who was invited or who joined.
- **Invite new players** is a setting in the form, and on the **Rules** tab also while the season is on. With it on (the default), someone who plays on the server for the first time is invited right away, whether or not the season has started. With it off, they can still join in Competitions.
- Players can also join while the season is on, with the same starting cash. Someone who gives up can't come back until the next one. Up to 1,000 players can join.
- The server gives the rewards: cash isn't taken from anyone, and items are copied from your inventory, so you keep yours. They stay for every season until you change them.
- When a season ends and it repeats, everyone is invited to the next one, and answers again.
- Any admin can change, start or cancel it, also one that another admin made.

## Price alerts and recurring buys

**Price alerts** send you a message and never trade. Pick **Price alert** in the ticket's order menu and type a price (`200`) or a move in one day (`5%`, up or down), then press **Set alert**. Each alert goes off once. If you're offline, the message waits until you next join.

**Recurring buys** spend the same dollar amount on a schedule: every weekday, one day a week, or one day a month. Pick **Recurring buy**, type the dollars, choose how often, and press **Start recurring buy**. It buys a few minutes after the market opens (the next open day when that day is a holiday or weekend), also while you're offline. If you don't have the whole amount in free cash that day, it's skipped and you get a message.

Both are on the Computer and in commands, and show on the **Orders** tab under **Alerts** and **Repeat**.

## Dividends and stock splits

With Alpaca keys, the server looks up dividends and splits for the stocks it tracks every 6 hours.

- **Dividends** are paid as cash when the market opens on the stock's ex-dividend date, for the shares you held before that morning. (Real brokers pay a few weeks later.) They count as profit and show in the Bank tab.
- **Splits** change your shares when the market opens on the day of the split. What you paid in total stays the same, and limits, stops, trailing stops and alerts move to the new price scale. If the server only allows whole shares, a leftover part of a share is paid in cash.

## How prices stay fresh

The server tracks the 265 built-in stocks plus your `tickers` and anything players look up.

**With Alpaca keys (free, recommended)**: Alpaca sends 50 stocks per request, so the server refreshes every tracked stock once a minute (`pollIntervalSeconds`), and the stocks players have on screen or have orders for every 5 seconds. That's about 20 requests a minute, and Alpaca's free plan allows 200. If the server also has a Finnhub key, Finnhub streams live trades and fills in any stock Alpaca doesn't have.

**With only a Finnhub key**: Finnhub's free plan allows 60 requests a minute and one stock per request, so the server spends one request at a time on the stock that needs it most:

- The stock open in a player's ticket refreshes every 5 seconds (instantly when it's on the live stream).
- Stocks someone has on screen right now, or has a limit order or stop for, refresh about every 15 seconds.
- Finnhub's free live stream covers 50 stocks (orders first, then what players are looking at, then the board's first rows), so those update instantly.
- Everything else refreshes in turn. A full round of about 265 stocks takes around 5 minutes while the market is open (longer when many players look at different stocks), and once every 30 minutes while it's closed. Right after a server starts, sectors fill in over the first few minutes.

Players get new prices every few seconds (`clientSyncIntervalSeconds`). The small charts in the stock list are resent every 2 minutes, with the live price as their last point. With Alpaca keys the server rebuilds them from 5-minute bars every 2 minutes (every 30 minutes while the market is closed), 100 stocks per request, which adds only a few requests a minute. Prices barely move while the market is closed, so refreshes slow down then.

## Commands

| Command | |
|---|---|
| `/stock quote <symbol>` | Current price and day change |
| `/stock search <name>` | Find a stock by company name or ticker, e.g. `/stock search bank of america` |
| `/stock list [sector]` (or `/stocks`) | Featured stocks, or one sector, e.g. `/stock list games` |
| `/stock buy <symbol> <amount>` | Amount is shares (`10`, `2.5`), dollars (`$500`) or `all` |
| `/stock sell <symbol> <amount>` | Same amounts as buy |
| `/stock short <symbol> <amount>` | Sell borrowed shares of a stock you don't own. `all` goes up to your limit |
| `/stock cover <symbol> <amount>` | Buy back shares you sold short, e.g. `/stock cover TSLA all` |
| `/stock limit buy\|sell <symbol> <amount> at <price> [for <hours>h]` | Place a limit order, e.g. `/stock limit buy AAPL $500 at 180 for 16h`. Without a time it lasts until the close |
| `/stock stop <symbol> <shares\|all> at <price> [for <hours>h]` | Set a stop-loss, e.g. `/stock stop AAPL all at 150`. Without a time it lasts until you cancel it |
| `/stock trail <symbol> <shares\|all> <percent> [for <hours>h]` | Set a trailing stop, e.g. `/stock trail NVDA all 10%` |
| `/stock stats <symbol>` | Market cap, P/E, volume and the 52-week range |
| `/stock alert <symbol> <price\|percent>` | Set a price alert, e.g. `/stock alert NVDA 200` or `/stock alert NVDA 5%`. `/stock alert` alone lists yours |
| `/stock recurring <symbol> <dollars> <schedule>` | Set up a recurring buy, e.g. `/stock recurring SPY 100 monday`, `daily` or `monthly 15`. `/stock recurring` alone lists yours |
| `/stock orders` | Your open limit orders and stops, with a [cancel] button |
| `/stock pod` | Your season pods, with buttons to answer invitations and switch accounts |
| `/stock pod create <days> <name>` | Make a pod with the usual rules that starts in 24 hours, e.g. `/stock pod create 30 Winter Cup`. Change its times, rules and rewards on a Computer |
| `/stock pod invite <player> [pod]` | Invite a player. A pod can be given by its number or its name |
| `/stock pod accept\|decline\|leave\|start\|cancel <pod>` | Answer an invitation, leave a pod, or start or cancel your own |
| `/stock pod use <pod\|main>` | Trade with a season account, or go back to your main one |
| `/stock pod standings [pod]` | Who is winning |
| `/stock pod rewards` | Open the inventory with items you won |
| `/stock pod claim` | Put items you won straight into your inventory |
| `/stock cancel <number\|all>` | Cancel a limit order, stop, alert or recurring buy by its number, or `all` limit orders and stops |
| `/stock portfolio [player]` | Holdings, value, and profit or loss |
| `/stock balance` | Cash and net worth |
| `/stock top` | Leaderboard by net worth |
| `/stock market` | Market status and data source |
| `/stock deposit <emeralds\|all>` | Emeralds into dollars |
| `/stock withdraw <emeralds\|all>` | Dollars into emeralds |
| `/stock open [computer\|phone]` | Open a trading screen (ops) |
| `/stock admin setkey finnhub <key>` | Save a Finnhub key and start prices (ops) |
| `/stock admin setkey alpaca <id> <secret>` | Save Alpaca keys (ops) |
| `/stock admin reload` | Reload the config (ops) |
| `/stock admin give\|take <player> <dollars>` | Adjust a balance (ops) |
| `/stock admin reset <player>` | Reset an account to the starting balance (ops) |
| `/stock admin watch add\|remove <symbol>` | Change the tracked list (ops) |
| `/stock admin pod list` | Every pod on the server (ops) |
| `/stock admin pod cancel <number>` | Cancel any pod and give its rewards back to its creator (ops) |

## How it works

- `PriceService` runs on background threads on the server. It polls the REST API, listens to the Finnhub websocket, and keeps the latest quote per symbol. If no provider answers, it shows the last known price, which is also saved to `prices.json` so it survives restarts.
- Trades run on the server thread against the cached price, so every fill is atomic. The server checks everything again, whatever the client sends.
- `OrderService` checks every open limit order and stop once a second: it fills limit orders whose price was reached, moves trailing stops up with new highs, sells stops whose price was reached, and ends the ones that ran out of time. It also charges borrow fees and buys back shorts an account can't carry any more. The built-in stock list and sectors are in `common/src/main/resources/com/surilexa/stockmarket/market/catalog.json`.
- `PodService` starts and ends seasons on time, also while nobody is online as long as the server runs, and pays out the rewards. A season that ended while the server was off is settled when it starts again. When a season that repeats ends, it sets up the next one. Each season account is an account like any other, with the pod's rules instead of the server's.
- Prices and each player's portfolio are sent to clients with the mod through custom network packets, every few seconds while prices change. The Leaderboard is worked out on the server from every account (at most once every 5 seconds), and for each board only the top 10 plus the asking player's own row are sent.
- Data is stored in `<world>/data/stockmarket/`: `accounts.json` (including each player's last 50 actions), `prices.json`, `prices-today.json` (today's chart samples), `prices-daily.json` (one price a day for longer charts), `symbols.json` (company names for search), `net-worth.json` (net worth charts), `corporate-actions.json` (dividends and splits), `borrow.json` (which stocks are hard to borrow), `pods.json` (season pods with their accounts and rewards), and the trade logs, a new pair each month: `trades-2026-12.csv` and `season-trades-2026-12.csv`. Each day, the first save keeps a copy of `accounts.json` and `pods.json` in `backups/` (like `accounts-2026-12-21.json`), and the last 7 days are kept. To undo a bad day, stop the server and copy one back. Every file is saved to a temporary file first and then swapped in, so a crash can't leave half of one.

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
