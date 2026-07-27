# StockTicker — Spigot Plugin

Displays live stock quotes (works for NASDAQ tickers like AAPL, MSFT, TSLA, NVDA, etc.)
on a scoreboard sidebar and on in-world signs, refreshed on a timer.

## Easiest way to get a built .jar: GitHub Actions (no local Java/Maven needed)

1. Create a new **public or private** GitHub repo.
2. Upload everything in this folder to it (including the `.github/` folder — it's
   hidden in Finder/Explorer by default, make sure it comes along).
3. Push to `main`. Go to the repo's **Actions** tab — a build will start automatically.
4. When it finishes (few minutes — it's compiling Spigot from source under the hood),
   open the completed run and download the `StockTicker-jar` artifact. Unzip it —
   that's `StockTicker.jar`.
5. Drop it into your server's `plugins/` folder.

No Java, Maven, or BuildTools install on your own machine required — GitHub's
servers do all of it.

## Alternative: build it locally


## 1. Get a free API key
Sign up at https://finnhub.io/register (free tier, ~60 requests/minute — plenty for
a handful of tickers refreshed every 20-30s). Paste the key into `config.yml`.

## 2. Build
Requires Java 25 and Maven.

> Note: Spigot 1.21.8 itself only requires Java 21 to run — targeting 25 here just
> means you need JDK 25 installed to compile the plugin, and your server's JVM
> must also be JDK 25+ at runtime (Spigot server jars generally run fine on newer
> JDKs than their stated minimum, but check your server's `java -version` before
> deploying).

```bash
cd stockticker
mvn clean package
```

This downloads the Spigot API dependency from the Spigot Maven repo (needs internet
access) and produces `target/StockTicker.jar`.

> If you don't already have the Spigot API artifact installed locally, you may need
> to run BuildTools first (https://www.spigotmc.org/wiki/buildtools/) to install
> `spigot-api-1.21.8-R0.1-SNAPSHOT` into your local Maven repo, OR just switch the
> pom.xml dependency to a public mirror if you use one.

## 3. Install
1. Drop `target/StockTicker.jar` into your server's `plugins/` folder.
2. Start the server once to generate `plugins/StockTicker/config.yml`.
3. Edit that config.yml: set your API key and the tickers you want.
4. Run `/stocks reload` in-game (or restart) to apply.

## Live stock signs
You can now place physical signs in the world that show a live price and update
automatically:

1. Place a sign.
2. Line 1: `[stock]`
3. Line 2: a ticker symbol, e.g. `AAPL`
4. Leave lines 3-4 blank — the plugin fills those in and keeps them refreshed.

The plugin will confirm creation in chat and the sign will show `...` until the
next refresh cycle, then something like:

```
[stock]
AAPL
$213.44
+1.32%
```

Notes:
- Signs are tracked in `plugins/StockTicker/signs.yml` and survive restarts.
- Breaking a stock sign automatically stops tracking it.
- Signs only update while their chunk is loaded — the plugin won't force-load
  chunks just to refresh a sign nobody's near.
- Ticker symbols used on signs are automatically added to the same fetch cycle
  as the scoreboard tickers (no duplicate API calls for the same symbol).
- By default anyone can place a stock sign (`stockticker.sign` permission,
  default `true`). Restrict it with a permissions plugin if you only want
  certain players/ranks creating them.

## Config options (`config.yml`)
- `api-key` — your Finnhub API key
- `refresh-seconds` — how often to poll (keep ≥20 for a handful of tickers)
- `tickers` — list of ticker symbols to track
- `scoreboard-title` — sidebar title, supports `&`-color codes

## Notes / things you might want to extend
- Currently shows a scoreboard sidebar to all players. If you'd rather show it in
  the action bar, boss bar, or only to specific players, that logic all lives in
  `renderScoreboard()` — swap it out for `player.sendActionBar(...)` etc.
- Finnhub's free tier gives real-time-ish quotes for US exchanges (NASDAQ/NYSE).
  Some other providers delay data by 15+ minutes on free tiers — check before
  swapping providers if "live" matters to you.
- If you add many tickers, raise `refresh-seconds` proportionally to stay under
  the 60 calls/minute free-tier cap (each ticker = 1 API call per refresh cycle).
- The scoreboard "fake entries" trick (colored `ChatColor` codes as unique
  scoreboard entries) is a longstanding Bukkit pattern for building sidebar lines
  that aren't tied to real player names.
