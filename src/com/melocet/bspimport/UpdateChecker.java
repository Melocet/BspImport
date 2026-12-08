package com.melocet.bspimport;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.plugin.java.JavaPlugin;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

/**
 * Asks GitHub for the newest BspImport release (on start, then every 6 hours) and tells the console
 * and bspimport.use players when this server runs an older one. Nothing is sent; update-check: false
 * in config.yml turns it off.
 */
final class UpdateChecker implements Listener {

    private static final String API = "https://api.github.com/repos/Melocet/BspImport/releases/latest";
    private static final String PAGE = "https://github.com/Melocet/BspImport/releases/latest";
    private static final long EVERY_TICKS = 20L * 60 * 60 * 6;

    private final JavaPlugin plugin;
    private final String current;
    private volatile String newer;

    @SuppressWarnings("deprecation")
    UpdateChecker(JavaPlugin plugin) {
        this.plugin = plugin;
        this.current = plugin.getDescription().getVersion();
    }

    void start() {
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
        plugin.getServer().getScheduler().runTaskTimerAsynchronously(plugin, this::check, 20L * 10, EVERY_TICKS);
    }

    private void check() {
        try {
            HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
            HttpRequest request = HttpRequest.newBuilder(URI.create(API))
                    .timeout(Duration.ofSeconds(15))
                    .header("Accept", "application/vnd.github+json")
                    .header("User-Agent", "Melocet/BspImport/" + current + " (update check)")
                    .GET().build();
            HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) return;
            JsonObject release = JsonParser.parseString(response.body()).getAsJsonObject();
            if (release.has("draft") && release.get("draft").getAsBoolean()) return;
            if (release.has("prerelease") && release.get("prerelease").getAsBoolean()) return;
            String latest = release.get("tag_name").getAsString();
            if (compare(latest, current) <= 0) return;
            if (!latest.equals(newer)) {
                plugin.getLogger().warning("A new BspImport version is out: " + clean(latest) + " (this server runs " + current + "). " + PAGE);
            }
            newer = latest;
        } catch (Exception e) {
            // offline or GitHub down: try again next time, no noise
        }
    }

    /** Compares dotted version numbers, ignoring a leading "v" and anything after a dash. */
    static int compare(String a, String b) {
        String[] x = clean(a).split("\\.");
        String[] y = clean(b).split("\\.");
        for (int i = 0; i < Math.max(x.length, y.length); i++) {
            int d = Integer.compare(part(x, i), part(y, i));
            if (d != 0) return d;
        }
        return 0;
    }

    private static String clean(String v) {
        v = v.trim();
        if (v.startsWith("v") || v.startsWith("V")) v = v.substring(1);
        int dash = v.indexOf('-');
        return dash >= 0 ? v.substring(0, dash) : v;
    }

    private static int part(String[] parts, int i) {
        if (i >= parts.length) return 0;
        try {
            return Integer.parseInt(parts[i].replaceAll("[^0-9]", ""));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        String latest = newer;
        Player p = event.getPlayer();
        if (latest == null || !p.hasPermission("bspimport.use")) return;
        plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
            if (!p.isOnline()) return;
            p.sendMessage(Component.text("[BspImport] ", NamedTextColor.GOLD)
                    .append(Component.text("A new version is out: ", NamedTextColor.GRAY))
                    .append(Component.text(clean(latest), NamedTextColor.YELLOW))
                    .append(Component.text(" (you run " + current + ") ", NamedTextColor.GRAY))
                    .append(Component.text("Download", NamedTextColor.AQUA).clickEvent(ClickEvent.openUrl(PAGE))));
        }, 40L);
    }
}
