package com.solitarians.leaderboard;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import me.clip.placeholderapi.PlaceholderAPI;
import org.bukkit.Bukkit;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;

public final class SolitariansLeaderboardAPI extends JavaPlugin {
    private HttpServer server;
    private final AtomicReference<String> cachedJson = new AtomicReference<>("{\"status\":\"starting\"}");
    private String accessKey = "";

    @Override public void onEnable() {
        saveDefaultConfig();
        if (Bukkit.getPluginManager().getPlugin("PlaceholderAPI") == null) {
            getLogger().severe("PlaceholderAPI is required. Install/enable it, then restart.");
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        accessKey = getConfig().getString("access-key", "");
        long refresh = Math.max(10L, getConfig().getLong("refresh-seconds", 30L));
        refreshSnapshot();
        Bukkit.getScheduler().runTaskTimer(this, this::refreshSnapshot, refresh * 20L, refresh * 20L);
        startHttpServer();
    }

    private void refreshSnapshot() {
        List<Map<String, Object>> shards = new ArrayList<>();
        List<Map<String, Object>> kills = new ArrayList<>();
        for (int rank = 1; rank <= 10; rank++) {
            String sName = "%ajlb_lb_skript_shards.uuid??0_" + rank + "_alltime_name%";
            String sValue = "%ajlb_lb_skript_shards.uuid??0_" + rank + "_alltime_value%";
            String kName = "%ajlb_lb_statistic_player_kills_" + rank + "_weekly_name%";
            String kValue = "%ajlb_lb_statistic_player_kills_" + rank + "_weekly_value%";
            addEntry(shards, rank, resolve(sName), resolve(sValue));
            addEntry(kills, rank, resolve(kName), resolve(kValue));
        }
        String json = "{\"server\":\"SOLITARIANS\",\"updated\":\"" + Instant.now()
                + "\",\"shards\":{\"period\":\"alltime\",\"players\":" + entriesJson(shards)
                + "},\"kills\":{\"period\":\"weekly\",\"players\":" + entriesJson(kills)
                + "},\"elo\":{\"status\":\"coming_soon\"}}";
        cachedJson.set(json);
    }

    private String resolve(String placeholder) {
        try {
            // AJLB leaderboard placeholders are global and do not require a specific online player.
            return PlaceholderAPI.setPlaceholders(null, placeholder);
        } catch (Throwable ex) {
            getLogger().warning("Could not resolve " + placeholder + ": " + ex.getMessage());
            return "";
        }
    }

    private void addEntry(List<Map<String, Object>> list, int rank, String name, String value) {
        name = clean(name);
        value = clean(value);
        if (name.isBlank() || name.startsWith("%") || name.equalsIgnoreCase("unknown")) return;
        long numeric = parseNumber(value);
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("rank", rank); item.put("name", name); item.put("value", numeric);
        list.add(item);
    }

    private String clean(String s) {
        if (s == null) return "";
        return s.replaceAll("[\\r\\n\\t]", " ").trim();
    }

    private long parseNumber(String s) {
        try {
            String normalized = s.replace(",", "").replaceAll("[^0-9.\\-]", "");
            if (normalized.isBlank()) return 0L;
            return (long) Double.parseDouble(normalized);
        } catch (Exception ignored) { return 0L; }
    }

    private String entriesJson(List<Map<String, Object>> entries) {
        StringBuilder out = new StringBuilder("[");
        for (int i = 0; i < entries.size(); i++) {
            if (i > 0) out.append(',');
            Map<String, Object> e = entries.get(i);
            out.append("{\"rank\":").append(e.get("rank"))
               .append(",\"name\":\"").append(escape((String)e.get("name")))
               .append("\",\"value\":").append(e.get("value")).append('}');
        }
        return out.append(']').toString();
    }

    private String escape(String s) {
        return s.replace("\\", "\\\\").replace("\"", "\\\"")
                .replace("\b", "\\b").replace("\f", "\\f")
                .replace("\n", "\\n").replace("\r", "\\r").replace("\t", "\\t");
    }

    private void startHttpServer() {
        try {
            String host = getConfig().getString("host", "0.0.0.0");
            int port = getConfig().getInt("port", 25599);
            server = HttpServer.create(new InetSocketAddress(host, port), 0);
            server.createContext("/leaderboard", this::handleRequest);
            server.setExecutor(Executors.newFixedThreadPool(2, r -> {
                Thread t = new Thread(r, "SolitariansLeaderboard-HTTP");
                t.setDaemon(true); return t;
            }));
            server.start();
            getLogger().info("Read-only API listening on " + host + ":" + port + "/leaderboard");
        } catch (IOException ex) {
            getLogger().severe("Could not start API on port " + getConfig().getInt("port", 25599)
                    + ": " + ex.getMessage());
            getLogger().severe("Check that port 25599 is assigned to this server and not used by another service.");
        }
    }

    private void handleRequest(HttpExchange exchange) throws IOException {
        if (!"GET".equalsIgnoreCase(exchange.getRequestMethod())) {
            exchange.getResponseHeaders().set("Allow", "GET");
            send(exchange, 405, "{\"error\":\"GET only\"}");
            return;
        }
        if (!accessKey.isBlank()) {
            String query = exchange.getRequestURI().getRawQuery();
            if (query == null || !query.contains("key=" + accessKey)) {
                send(exchange, 403, "{\"error\":\"forbidden\"}");
                return;
            }
        }
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        exchange.getResponseHeaders().set("Access-Control-Allow-Origin", "*");
        send(exchange, 200, cachedJson.get());
    }

    private void send(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Cache-Control", "no-store");
        exchange.sendResponseHeaders(status, bytes.length);
        try (var stream = exchange.getResponseBody()) { stream.write(bytes); }
    }

    @Override public void onDisable() {
        if (server != null) server.stop(0);
    }
}
