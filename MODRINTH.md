# Stock Market

Trade real US stocks at live prices, with virtual money, right inside Minecraft.

Buy and sell Apple, Nvidia, Tesla and thousands of other US stocks and funds at their real market prices. Track your portfolio, climb the leaderboard, and compete with your friends in season pods. It's all play money, so you can learn how the market works without risking a cent.

## Features

- **Live prices** for any US ticker, with 265 popular stocks and funds sorted into 14 sectors
- **A Phone** for quick trades anywhere, and a **Computer** block with its own desktop, apps and movable windows
- **Real trading tools:** buy by shares or by dollar amount, limit orders, stop-losses, trailing stops and selling short
- **Dividends and splits** paid out just like the real thing
- **Price alerts** and **recurring buys** that keep working while you're offline
- **Season pods:** private competitions where everyone starts with the same cash, with rewards for the winners. Admins can run repeating seasons for the whole server
- **Leaderboard**, net worth charts, key stats and market news
- **Emerald bank** to turn your profits into emeralds and back
- **Fabric and NeoForge**, single player and multiplayer
- Built for big servers too, with request limits and daily account backups

## Virtual money only

This mod is a game. No real money goes in or out, ever. It only **reads** market prices and has no code that can place a real order. There's no store, no purchases and no way to cash out.

**This mod is not financial advice.** Prices can be delayed, and results in the game say nothing about how real investments will do.

## Setting up prices (required)

The mod needs a **free API key** from a market data service to show prices. Only the server owner needs one. Players never do.

1. Make a free account at [Finnhub](https://finnhub.io/register) and copy your API key.
2. Optional: also get free **paper trading** keys from [Alpaca](https://alpaca.markets) for faster price updates and full chart history.
3. In game, as an op (or in your own single-player world), open a Computer and go to **Settings > Server setup**.
4. Paste the key and press **Save**. The mod checks the key, saves it and turns prices on right away. No restart needed.

You can also run `/stock admin setkey finnhub <your key>`, or put the key in `config/stockmarket-server.json` and run `/stock admin reload`.

## About your API keys

- **Your keys stay on your server.** They are saved in the server's config file and are never sent to players or shown again in game.
- **Keep them private.** Don't post your key in chat, screenshots or shared config files. If a key leaks, make a new one on the provider's website.
- **Use Alpaca paper keys, not live brokerage keys.** The mod can't place trades either way, but paper keys keep your real account out of it.
- **Offline-mode servers don't encrypt traffic.** On those servers, set keys through the server console or the config file instead of the in-game page.
- **You're responsible for following each provider's terms of use.** The free plans have request limits, and this mod is built to stay under them.
- This mod is not made by, or connected with, Finnhub or Alpaca.

## Installing

Install the mod on the **server** and on **every player's client**, and keep the versions the same.

| | Fabric | NeoForge |
|---|---|---|
| Minecraft | 26.3 | 26.3 |
| Loader | Fabric Loader 0.20.1+ and Fabric API | NeoForge 26.3.0.119+ |
| Java | 25 | 25 |
