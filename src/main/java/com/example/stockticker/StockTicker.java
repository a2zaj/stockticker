package com.example.stockticker;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.bukkit.ChatColor;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scoreboard.DisplaySlot;
import org.bukkit.scoreboard.Objective;
import org.bukkit.scoreboard.Scoreboard;
import org.bukkit.scoreboard.Team;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

public class StockTicker extends JavaPlugin {

    private final Map<String, Quote> latestQuotes = new ConcurrentHashMap<>();
    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .build();

    private Scoreboard sharedScoreboard;
    private Objective objective;
    private int taskId = -1;
    private SignManager signManager;

    @Override
    public void onEnable() {
        saveDefaultConfig(); // copies config.yml from resources on first run

        signManager = new SignManager(this);

        sharedScoreboard = getServer().getScoreboardManager().getNewScoreboard();
        setupScoreboard();
        startFetchLoop();

        getServer().getPluginManager().registerEvents(new JoinListener(sharedScoreboard), this);
        getServer().getPluginManager().registerEvents(new StockSignListener(signManager), this);

        getLogger().info("StockTicker enabled. Tracking " + getConfig().getStringList("tickers").size()
                + " scoreboard ticker(s) and " + signManager.size() + " sign(s).");
    }

    @Override
    public void onDisable() {
        if (taskId != -1) {
            getServer().getScheduler().cancelTask(taskId);
        }
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (command.getName().equalsIgnoreCase("stocks")) {
            if (args.length > 0 && args[0].equalsIgnoreCase("reload")) {
                reloadConfig();
                setupScoreboard();
                if (taskId != -1) {
                    getServer().getScheduler().cancelTask(taskId);
                }
                startFetchLoop();
                sender.sendMessage(ChatColor.GREEN + "StockTicker config reloaded.");
                return true;
            }
            sender.sendMessage(ChatColor.YELLOW + "Usage: /stocks reload");
            return true;
        }
        return false;
    }

    private void setupScoreboard() {
        // Remove any previous objective before re-registering (e.g. on /stocks reload).
        Objective old = sharedScoreboard.getObjective("stocks");
        if (old != null) {
            old.unregister();
        }

        String rawTitle = getConfig().getString("scoreboard-title", "&a&lStock Ticker");
        String title = ChatColor.translateAlternateColorCodes('&', rawTitle);

        objective = sharedScoreboard.registerNewObjective("stocks", "dummy", title);
        objective.setDisplaySlot(DisplaySlot.SIDEBAR);

        // Assign this scoreboard to every currently online player.
        for (Player p : getServer().getOnlinePlayers()) {
            p.setScoreboard(sharedScoreboard);
        }
    }

    private void startFetchLoop() {
        int refreshTicks = getConfig().getInt("refresh-seconds", 30) * 20;
        String apiKey = getConfig().getString("api-key", "");

        if (apiKey.isBlank() || apiKey.equals("YOUR_FINNHUB_API_KEY")) {
            getLogger().warning("No Finnhub API key set in config.yml — quotes will not update.");
        }

        // Run async so the HTTP calls never block the main server thread,
        // then hop back to the main thread to touch Bukkit API (scoreboard/signs).
        taskId = getServer().getScheduler().runTaskTimerAsynchronously(this, () -> {
            // Union of the scoreboard's configured tickers and whatever tickers are
            // currently displayed on in-world stock signs — fetched once per symbol,
            // however many places it's displayed.
            Set<String> allTickers = new LinkedHashSet<>(getConfig().getStringList("tickers"));
            allTickers.addAll(signManager.getTrackedTickers());

            for (String ticker : allTickers) {
                fetchQuote(ticker, apiKey);
            }
            // Back to main thread to safely touch Bukkit API.
            getServer().getScheduler().runTask(this, () -> {
                renderScoreboard();
                signManager.updateSigns(latestQuotes);
            });
        }, 0L, refreshTicks).getTaskId();
    }

    private void fetchQuote(String ticker, String apiKey) {
        try {
            String url = "https://finnhub.io/api/v1/quote?symbol=" + ticker + "&token=" + apiKey;
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(url))
                    .timeout(Duration.ofSeconds(10))
                    .GET()
                    .build();

            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());

            if (response.statusCode() != 200) {
                getLogger().warning("Finnhub returned HTTP " + response.statusCode() + " for " + ticker);
                return;
            }

            JsonObject json = JsonParser.parseString(response.body()).getAsJsonObject();
            // Finnhub /quote fields: c = current price, d = change, dp = percent change
            double current = json.get("c").getAsDouble();
            double change = json.get("d").isJsonNull() ? 0.0 : json.get("d").getAsDouble();
            double percent = json.get("dp").isJsonNull() ? 0.0 : json.get("dp").getAsDouble();

            latestQuotes.put(ticker, new Quote(current, change, percent));
        } catch (Exception e) {
            getLogger().warning("Failed to fetch quote for " + ticker + ": " + e.getMessage());
        }
    }

    private void renderScoreboard() {
        // Clear existing lines/teams before re-writing them.
        for (String entry : sharedScoreboard.getEntries()) {
            sharedScoreboard.resetScores(entry);
        }

        List<String> tickers = getConfig().getStringList("tickers");
        int score = tickers.size();

        // Use invisible-colour-coded "fake players" as sidebar lines, one per ticker.
        Map<String, String> lines = new LinkedHashMap<>();
        for (String ticker : tickers) {
            Quote q = latestQuotes.get(ticker);
            String line;
            if (q == null) {
                line = ChatColor.GRAY + ticker + ": ..." ;
            } else {
                ChatColor color = q.change() >= 0 ? ChatColor.GREEN : ChatColor.RED;
                String arrow = q.change() >= 0 ? "▲" : "▼";
                line = ChatColor.WHITE + ticker + ChatColor.GRAY + ": "
                        + color + String.format("$%.2f %s%.2f%%", q.price(), arrow, Math.abs(q.percentChange()));
            }
            lines.put(ticker, line);
        }

        for (String ticker : tickers) {
            String entryText = lines.get(ticker);
            // Bukkit scoreboard entries must be unique per line; use hidden color-code
            // suffixes per ticker index to guarantee uniqueness if two lines render the same text.
            registerLine(entryText, score);
            score--;
        }

        // Re-apply scoreboard to any players who joined after setup.
        for (Player p : getServer().getOnlinePlayers()) {
            if (p.getScoreboard() != sharedScoreboard) {
                p.setScoreboard(sharedScoreboard);
            }
        }
    }

    private void registerLine(String text, int score) {
        // Truncate to scoreboard line limits (Minecraft 1.13+ removed the old 40-char cap on
        // modern clients, but keep this conservative for compatibility).
        String safeText = text.length() > 64 ? text.substring(0, 64) : text;
        Team team = sharedScoreboard.getTeam("line" + score);
        if (team == null) {
            team = sharedScoreboard.registerNewTeam("line" + score);
        }
        String entry = ChatColor.values()[score % 15].toString() + ChatColor.RESET;
        team.addEntry(entry);
        team.setPrefix(safeText);
        objective.getScore(entry).setScore(score);
    }
}
