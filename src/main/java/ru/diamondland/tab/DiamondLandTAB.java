package ru.diamondland.tab;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Statistic;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scoreboard.DisplaySlot;
import org.bukkit.scoreboard.Objective;
import org.bukkit.scoreboard.Scoreboard;
import org.bukkit.scoreboard.Team;

import java.io.File;
import java.io.IOException;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.*;

public final class DiamondLandTAB extends JavaPlugin {
    private static final MiniMessage MM = MiniMessage.miniMessage();
    private final Map<UUID, String> prefixes = new HashMap<>();
    private final Map<UUID, Scoreboard> boards = new HashMap<>();
    private File prefixFile;
    private YamlConfiguration prefixData;
    private int animationFrame = 0;
    private int taskId = -1;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        loadPrefixes();
        long period = Math.max(10L, getConfig().getLong("settings.update-ticks", 20L));
        taskId = Bukkit.getScheduler().scheduleSyncRepeatingTask(this, this::tick, 0L, period);
        getLogger().info("DiamondLandTAB enabled.");
    }

    @Override
    public void onDisable() {
        if (taskId != -1) Bukkit.getScheduler().cancelTask(taskId);
        savePrefixes();
        for (Player player : Bukkit.getOnlinePlayers()) {
            player.setScoreboard(Bukkit.getScoreboardManager().getMainScoreboard());
            player.playerListName(Component.text(player.getName()));
        }
    }

    private void tick() {
        animationFrame++;
        for (Player player : Bukkit.getOnlinePlayers()) {
            updateHeaderFooter(player);
            updateTabName(player);
            updateSidebar(player);
        }
    }

    private void updateHeaderFooter(Player player) {
        List<String> frames = getConfig().getStringList("header.animation");
        String title = frames.isEmpty() ? "<gold><bold>DIAMOND LAND</bold></gold>" : frames.get(animationFrame % frames.size());
        String subtitle = getConfig().getString("header.subtitle", "");
        String footer = getConfig().getString("header.footer", "");
        player.sendPlayerListHeaderAndFooter(
                MM.deserialize(title + "\n" + subtitle),
                MM.deserialize("\n" + footer)
        );
    }

    private void updateTabName(Player player) {
        if (!getConfig().getBoolean("settings.show-player-prefix-in-tab", true)) return;
        String prefix = prefixes.get(player.getUniqueId());
        Component name = prefix == null || prefix.isBlank()
                ? Component.text(player.getName())
                : MM.deserialize(prefix + " <white>" + player.getName());
        player.playerListName(name);
    }

    private void updateSidebar(Player player) {
        Scoreboard board = boards.computeIfAbsent(player.getUniqueId(), ignored ->
                Bukkit.getScoreboardManager().getNewScoreboard());

        List<String> titleFrames = getConfig().getStringList("scoreboard.title-animation");
        String title = titleFrames.isEmpty() ? "<gold><bold>DIAMOND LAND</bold></gold>"
                : titleFrames.get(animationFrame % titleFrames.size());

        Objective objective = board.getObjective("dltab");
        if (objective == null) {
            objective = board.registerNewObjective("dltab", "dummy", MM.deserialize(title));
            objective.setDisplaySlot(DisplaySlot.SIDEBAR);
        } else {
            objective.displayName(MM.deserialize(title));
        }

        List<String> lines = getConfig().getStringList("scoreboard.lines");
        int score = lines.size();
        for (int i = 0; i < lines.size(); i++) {
            String entry = ChatColor.values()[i].toString() + ChatColor.RESET;
            String teamName = "dl" + i;
            Team team = board.getTeam(teamName);
            if (team == null) team = board.registerNewTeam(teamName);
            if (!team.hasEntry(entry)) team.addEntry(entry);

            String rendered = replacePlaceholders(player, lines.get(i));
            Component component = MM.deserialize(rendered);
            String legacy = legacy(component);
            team.prefix(Component.empty());
            // Team prefixes use legacy text because scoreboard entries are individual invisible keys.
            team.prefix(legacyComponent(rendered));
            objective.getScore(entry).setScore(score--);
        }

        // Remove stale lines after config edits.
        for (String entry : new HashSet<>(board.getEntries())) {
            boolean known = false;
            for (int i = 0; i < lines.size(); i++) {
                if (entry.equals(ChatColor.values()[i].toString() + ChatColor.RESET)) {
                    known = true;
                    break;
                }
            }
            if (!known) board.resetScores(entry);
        }
        player.setScoreboard(board);
    }

    private String replacePlaceholders(Player player, String input) {
        LocalDateTime now = LocalDateTime.now(zone());
        String prefix = prefixes.getOrDefault(player.getUniqueId(), "—");
        String clan = "—";
        if (Bukkit.getPluginManager().isPluginEnabled("PlaceholderAPI")) {
            try {
                clan = me.clip.placeholderapi.PlaceholderAPI.setPlaceholders(player,
                        getConfig().getString("settings.clan-placeholder", "%clan_name%"));
                if (clan == null || clan.isBlank() || clan.equalsIgnoreCase(getConfig().getString("settings.clan-placeholder", "%clan_name%"))) clan = "—";
            } catch (Throwable ignored) { clan = "—"; }
        }
        String theme = seasonalTheme(now.getMonthValue());
        return input
                .replace("%player%", player.getName())
                .replace("%prefix%", prefix)
                .replace("%clan%", clan)
                .replace("%kills%", String.valueOf(player.getStatistic(Statistic.PLAYER_KILLS)))
                .replace("%deaths%", String.valueOf(player.getStatistic(Statistic.DEATHS)))
                .replace("%online%", String.valueOf(Bukkit.getOnlinePlayers().size()))
                .replace("%max_online%", String.valueOf(Bukkit.getMaxPlayers()))
                .replace("%time%", now.format(DateTimeFormatter.ofPattern("HH:mm")))
                .replace("%date%", now.format(DateTimeFormatter.ofPattern("dd.MM.yyyy")))
                .replace("<season>", theme);
    }

    private String seasonalTheme(int month) {
        if (!getConfig().getBoolean("settings.seasonal-themes", true)) return "winter";
        return switch (month) {
            case 3, 4, 5 -> "spring";
            case 6, 7, 8 -> "summer";
            case 9, 10, 11 -> "autumn";
            default -> "winter";
        };
    }

    private ZoneId zone() {
        try { return ZoneId.of(getConfig().getString("settings.timezone", "Europe/Amsterdam")); }
        catch (Exception ignored) { return ZoneId.systemDefault(); }
    }

    private Component legacyComponent(String miniMessage) {
        String legacy = ChatColor.translateAlternateColorCodes('&', miniMessage);
        // MiniMessage tags are converted to legacy formatting for scoreboard team text.
        return MM.deserialize(miniMessage);
    }

    private String legacy(Component component) {
        return net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer.legacySection().serialize(component);
    }

    private void loadPrefixes() {
        if (!getDataFolder().exists()) getDataFolder().mkdirs();
        prefixFile = new File(getDataFolder(), "prefixes.yml");
        prefixData = YamlConfiguration.loadConfiguration(prefixFile);
        prefixes.clear();
        for (String key : prefixData.getKeys(false)) {
            try { prefixes.put(UUID.fromString(key), prefixData.getString(key, "")); }
            catch (IllegalArgumentException ignored) { }
        }
    }

    private void savePrefixes() {
        if (prefixData == null) return;
        for (Map.Entry<UUID, String> entry : prefixes.entrySet()) {
            prefixData.set(entry.getKey().toString(), entry.getValue());
        }
        try { prefixData.save(prefixFile); }
        catch (IOException exception) { getLogger().severe("Could not save prefixes.yml: " + exception.getMessage()); }
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!command.getName().equalsIgnoreCase("dltab")) return false;
        if (args.length == 1 && args[0].equalsIgnoreCase("reload")) {
            if (!sender.hasPermission("diamondlandtab.admin")) { sender.sendMessage("§cНет прав."); return true; }
            reloadConfig();
            sender.sendMessage("§aКонфигурация DiamondLandTAB перезагружена.");
            return true;
        }
        if (args.length >= 3 && args[0].equalsIgnoreCase("prefix")) {
            if (!sender.hasPermission("diamondlandtab.admin")) { sender.sendMessage("§cНет прав."); return true; }
            Player target = Bukkit.getPlayerExact(args[2]);
            if (args[1].equalsIgnoreCase("set")) {
                if (args.length < 4) { sender.sendMessage("§cИспользование: /dltab prefix set <игрок> <префикс>"); return true; }
                if (target == null) { sender.sendMessage("§cИгрок должен быть онлайн."); return true; }
                String value = String.join(" ", Arrays.copyOfRange(args, 3, args.length));
                prefixes.put(target.getUniqueId(), value);
                savePrefixes();
                sender.sendMessage("§aПрефикс для " + target.getName() + " установлен: §r" + value);
                updateTabName(target);
                return true;
            }
            if (args[1].equalsIgnoreCase("remove")) {
                if (target == null) { sender.sendMessage("§cИгрок должен быть онлайн."); return true; }
                prefixes.remove(target.getUniqueId());
                savePrefixes();
                updateTabName(target);
                sender.sendMessage("§aПрефикс игрока " + target.getName() + " удалён.");
                return true;
            }
        }
        sender.sendMessage("§eDiamondLandTAB §7| §fКоманды:");
        sender.sendMessage("§f/dltab reload");
        sender.sendMessage("§f/dltab prefix set <игрок> <префикс>");
        sender.sendMessage("§f/dltab prefix remove <игрок>");
        return true;
    }
}
