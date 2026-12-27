package de.hugosmp.board;

import net.kyori.adventure.text.minimessage.MiniMessage;
import net.milkbowl.vault.economy.Economy;
import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.OfflinePlayer;
import org.bukkit.Statistic;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.RegisteredServiceProvider;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scoreboard.Criteria;
import org.bukkit.scoreboard.DisplaySlot;
import org.bukkit.scoreboard.Objective;
import org.bukkit.scoreboard.Scoreboard;

import java.io.File;
import java.io.IOException;
import java.text.DecimalFormat;
import java.util.*;

public class HugoBoard extends JavaPlugin implements CommandExecutor, TabCompleter, Listener {
    private Economy econ;
    private final MiniMessage mm = MiniMessage.miniMessage();
    private final Map<UUID, Double> bounties = new HashMap<>();
    private final Set<UUID> boardDisabled = new HashSet<>();
    private final NamespacedKey shadowItemKey = new NamespacedKey("shadowitems", "shadow_item_id");
    private File dataFile;

    @Override
    public void onEnable() {
        if (!setupEconomy()) {
            getLogger().severe("Vault or an Economy plugin is missing!");
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        loadData();
        getCommand("board").setExecutor(this);
        getCommand("board").setTabCompleter(this);
        getCommand("bounty").setExecutor(this);
        getCommand("bounty").setTabCompleter(this);
        getServer().getPluginManager().registerEvents(this, this);

        Bukkit.getScheduler().runTaskTimer(this, () -> {
            for (Player p : Bukkit.getOnlinePlayers()) {
                updateBoard(p);
            }
        }, 20L, 20L);
    }

    @Override
    public void onDisable() {
        saveData();
    }

    private boolean setupEconomy() {
        if (getServer().getPluginManager().getPlugin("Vault") == null) return false;
        RegisteredServiceProvider<Economy> rsp = getServer().getServicesManager().getRegistration(Economy.class);
        if (rsp == null) return false;
        econ = rsp.getProvider();
        return econ != null;
    }

    public String formatMoney(double amount) {
        if (amount >= 1_000_000_000_000.0) return new DecimalFormat("#.##").format(amount / 1_000_000_000_000.0) + "T $";
        if (amount >= 1_000_000_000.0) return new DecimalFormat("#.##").format(amount / 1_000_000_000.0) + "B $";
        if (amount >= 1_000_000.0) return new DecimalFormat("#.##").format(amount / 1_000_000.0) + "M $";
        if (amount >= 1_000.0) return new DecimalFormat("#.##").format(amount / 1_000.0) + "K $";
        return new DecimalFormat("#.##").format(amount) + " $";
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command cmd, String alias, String[] args) {
        if (cmd.getName().equalsIgnoreCase("board")) {
            if (args.length == 1) {
                return List.of("on", "off").stream()
                        .filter(s -> s.startsWith(args[0].toLowerCase()))
                        .toList();
            }
            return Collections.emptyList();
        }

        if (cmd.getName().equalsIgnoreCase("bounty")) {
            if (args.length == 1) {
                return List.of("set", "check", "top").stream()
                        .filter(s -> s.startsWith(args[0].toLowerCase()))
                        .toList();
            }
            if (args.length == 2 && (args[0].equalsIgnoreCase("set") || args[0].equalsIgnoreCase("check"))) {
                return Bukkit.getOnlinePlayers().stream()
                        .map(Player::getName)
                        .filter(name -> name.toLowerCase().startsWith(args[1].toLowerCase()))
                        .toList();
            }
            if (args.length == 3 && args[0].equalsIgnoreCase("set")) {
                return List.of("1000", "2500", "5000", "10000", "25000").stream()
                        .filter(val -> val.startsWith(args[2]))
                        .toList();
            }
        }
        return Collections.emptyList();
    }

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] rawArgs) {
        if (!(sender instanceof Player p)) return true;
        List<String> args = Arrays.asList(rawArgs);

        if (cmd.getName().equalsIgnoreCase("board")) {
            if (args.isEmpty()) {
                p.sendMessage(mm.deserialize("<red>Usage: /board <on|off>"));
                return true;
            }
            if (args.get(0).equalsIgnoreCase("off")) {
                boardDisabled.add(p.getUniqueId());
                Scoreboard sb = p.getScoreboard();
                Objective obj = sb.getObjective("hugoboard");
                if (obj != null) obj.unregister();
                saveData();
                p.sendMessage(mm.deserialize("<light_purple>Scoreboard has been <red>disabled<light_purple>."));
            } else if (args.get(0).equalsIgnoreCase("on")) {
                boardDisabled.remove(p.getUniqueId());
                saveData();
                updateBoard(p);
                p.sendMessage(mm.deserialize("<light_purple>Scoreboard has been <green>enabled<light_purple>."));
            } else {
                p.sendMessage(mm.deserialize("<red>Usage: /board <on|off>"));
            }
            return true;
        }
        if (cmd.getName().equalsIgnoreCase("bounty")) {
            if (args.isEmpty()) {
                p.sendMessage(mm.deserialize("<red>Usage: /bounty <set <Player> <Amount> | check <Player> | top>"));
                return true;
            }

            switch (args.get(0).toLowerCase()) {
                case "set" -> {
                    if (args.size() < 3) {
                        p.sendMessage(mm.deserialize("<red>Usage: /bounty set <Player> <Amount>"));
                        return true;
                    }
                    Player target = Bukkit.getPlayer(args.get(1));
                    if (target == null) {
                        p.sendMessage(mm.deserialize("<red>That player is not online!"));
                        return true;
                    }
                    if (target.equals(p)) {
                        p.sendMessage(mm.deserialize("<red>You cannot place a bounty on yourself!"));
                        return true;
                    }
                    double amount;
                    try {
                        amount = Double.parseDouble(args.get(2));
                    } catch (NumberFormatException ex) {
                        p.sendMessage(mm.deserialize("<red>Please enter a valid number!"));
                        return true;
                    }
                    if (amount < 1000) {
                        p.sendMessage(mm.deserialize("<red>Minimum bounty is 1,000 $!"));
                        return true;
                    }
                    if (!econ.has(p, amount)) {
                        p.sendMessage(mm.deserialize("<red>You don't have enough money (<light_purple>" + formatMoney(amount) + "<red>)!"));
                        return true;
                    }

                    econ.withdrawPlayer(p, amount);
                    double newBounty = bounties.getOrDefault(target.getUniqueId(), 0.0) + amount;
                    bounties.put(target.getUniqueId(), newBounty);
                    saveData();
                    updateBoard(target);

                    Bukkit.broadcast(mm.deserialize(
                        "<dark_purple><bold>[BOUNTY]</bold> <light_purple>" + p.getName() + " <white>placed a <light_purple>" + formatMoney(amount) +
                        " <white>bounty on <red>" + target.getName() + "<white>! <gray>(Total: <light_purple>" + formatMoney(newBounty) + "<gray>)"
                    ));
                }
                case "check" -> {
                    if (args.size() < 2) {
                        p.sendMessage(mm.deserialize("<red>Usage: /bounty check <Player>"));
                        return true;
                    }
                    OfflinePlayer target = Bukkit.getOfflinePlayer(args.get(1));
                    double b = bounties.getOrDefault(target.getUniqueId(), 0.0);
                    p.sendMessage(mm.deserialize("<dark_purple>[Bounty] <white>Bounty on <light_purple>" + args.get(1) + "<white>: <green>" + formatMoney(b)));
                }
                case "top" -> {
                    List<Map.Entry<UUID, Double>> sorted = new ArrayList<>(bounties.entrySet());
                    sorted.removeIf(e -> e.getValue() <= 0);
                    sorted.sort((a, b) -> Double.compare(b.getValue(), a.getValue()));

                    if (sorted.isEmpty()) {
                        p.sendMessage(mm.deserialize("<gray>There are currently no active bounties."));
                        return true;
                    }
                    p.sendMessage(mm.deserialize("<light_purple><bold>Top Bounties:</bold>"));
                    for (int i = 0; i < Math.min(10, sorted.size()); i++) {
                        Map.Entry<UUID, Double> entry = sorted.get(i);
                        String name = Bukkit.getOfflinePlayer(entry.getKey()).getName();
                        p.sendMessage(mm.deserialize("<gray>#" + (i + 1) + " <white>" + (name != null ? name : "Unknown") + " <gray>- <light_purple>" + formatMoney(entry.getValue())));
                    }
                }
                default -> p.sendMessage(mm.deserialize("<red>Usage: /bounty <set <Player> <Amount> | check <Player> | top>"));
            }
        }
        return true;
    }

    @EventHandler
    public void onPlayerDeath(PlayerDeathEvent e) {
        Player victim = e.getEntity();
        Player killer = victim.getKiller();

        if (killer != null && !killer.equals(victim)) {
            double bounty = bounties.getOrDefault(victim.getUniqueId(), 0.0);
            if (bounty > 0) {
                bounties.remove(victim.getUniqueId());
                econ.depositPlayer(killer, bounty);
                saveData();

                Bukkit.broadcast(mm.deserialize(
                    "<dark_purple><bold>[BOUNTY]</bold> <light_purple>" + killer.getName() + " <white>slain <red>" + victim.getName() +
                    " <white>and claimed <green>" + formatMoney(bounty) + "<white>!"
                ));
            }
        }
        updateBoard(victim);
        if (killer != null) updateBoard(killer);
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Bukkit.getScheduler().runTaskLater(this, () -> updateBoard(e.getPlayer()), 15L);
    }

    @SuppressWarnings("deprecation")
    public void updateBoard(Player p) {
        Scoreboard sb = p.getScoreboard();
        if (sb == null || sb.equals(Bukkit.getScoreboardManager().getMainScoreboard())) {
            sb = Bukkit.getScoreboardManager().getNewScoreboard();
            p.setScoreboard(sb);
        }

        if (boardDisabled.contains(p.getUniqueId())) {
            Objective old = sb.getObjective("hugoboard");
            if (old != null) old.unregister();
            return;
        }

        Objective obj = sb.getObjective("hugoboard");
        if (obj == null) {
            obj = sb.registerNewObjective("hugoboard", Criteria.DUMMY, mm.deserialize("<gradient:#9d4edd:#e0aaff><bold>SHADOW SMP</bold></gradient>"));
            obj.setDisplaySlot(DisplaySlot.SIDEBAR);
        }

        for (String entry : new HashSet<>(sb.getEntries())) {
            if (entry.startsWith("§")) {
                sb.resetScores(entry);
            }
        }

        double money = econ.getBalance(p);
        int shards = countMysticShards(p);
        int orbs = getShadowOrbs(p);
        int kills = p.getStatistic(Statistic.PLAYER_KILLS);
        int deaths = p.getStatistic(Statistic.DEATHS);
        double bounty = bounties.getOrDefault(p.getUniqueId(), 0.0);

        setLine(obj, "§1", 14);
        setLine(obj, "§5▪ §7Money: §d" + formatMoney(money), 13);
        setLine(obj, "§5▪ §7Shards: §d" + shards, 12);
        setLine(obj, "§5▪ §7Orbs: §d" + orbs, 11);
        setLine(obj, "§2", 10);
        setLine(obj, "§5▪ §7Kills: §c" + kills, 9);
        setLine(obj, "§5▪ §7Deaths: §d" + deaths, 8);
        setLine(obj, "§3", 7);
        setLine(obj, "§5▪ §7Bounty: §d" + formatMoney(bounty), 6);
        setLine(obj, "§4", 5);
        setLine(obj, "§7/board off", 4);
    }

    private int countMysticShards(Player p) {
        int count = 0;
        for (ItemStack item : p.getInventory().getContents()) {
            if (item == null || !item.hasItemMeta()) continue;
            String id = item.getItemMeta().getPersistentDataContainer().get(shadowItemKey, PersistentDataType.STRING);
            if ("MYSTIC_SHARD".equals(id)) {
                count += item.getAmount();
            }
        }
        return count;
    }

    private int getShadowOrbs(Player p) {
        File file = new File("plugins/ShadowItems/playerdata.yml");
        if (!file.exists()) return 0;
        YamlConfiguration cfg = YamlConfiguration.loadConfiguration(file);
        return cfg.getInt("orbs." + p.getUniqueId(), 0);
    }

    private void setLine(Objective obj, String text, int score) {
        obj.getScore(text).setScore(score);
    }

    private void saveData() {
        if (!getDataFolder().exists()) getDataFolder().mkdirs();
        dataFile = new File(getDataFolder(), "data.yml");
        YamlConfiguration cfg = new YamlConfiguration();

        for (Map.Entry<UUID, Double> entry : bounties.entrySet()) {
            if (entry.getValue() > 0) {
                cfg.set("bounties." + entry.getKey().toString(), entry.getValue());
            }
        }
        List<String> disabledList = new ArrayList<>();
        for (UUID id : boardDisabled) disabledList.add(id.toString());
        cfg.set("disabled", disabledList);

        try { cfg.save(dataFile); } catch (IOException ex) { ex.printStackTrace(); }
    }

    private void loadData() {
        dataFile = new File(getDataFolder(), "data.yml");
        if (!dataFile.exists()) return;
        YamlConfiguration cfg = YamlConfiguration.loadConfiguration(dataFile);

        ConfigurationSection sec = cfg.getConfigurationSection("bounties");
        if (sec != null) {
            for (String key : sec.getKeys(false)) {
                bounties.put(UUID.fromString(key), sec.getDouble(key));
            }
        }
        for (String id : cfg.getStringList("disabled")) {
            boardDisabled.add(UUID.fromString(id));
        }
    }
}
