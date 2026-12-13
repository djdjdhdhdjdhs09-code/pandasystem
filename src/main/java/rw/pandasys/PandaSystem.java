package rw.pandasys;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public final class PandaSystem extends JavaPlugin implements CommandExecutor, TabCompleter {
    static final MiniMessage MM = MiniMessage.miniMessage();
    private final Map<UUID, Integer> vl = new ConcurrentHashMap<>();
    private final Set<UUID> alertsOff = ConcurrentHashMap.newKeySet();
    /** players on a refused client: they can join, but every hit they make is cancelled */
    final Set<UUID> blocked = ConcurrentHashMap.newKeySet();
    private final Map<UUID, Long> lastAlert = new ConcurrentHashMap<>();

    @Override
    public void onEnable() {
        saveDefaultConfig();
        Fall fall = new Fall();
        Bukkit.getPluginManager().registerEvents(fall, this);
        Bukkit.getPluginManager().registerEvents(new Combat(this, fall), this);
        Bukkit.getPluginManager().registerEvents(new Swing(this), this);
        Bukkit.getPluginManager().registerEvents(new Clients(this), this);
        var cmd = getCommand("psys");
        if (cmd != null) {
            cmd.setExecutor(this);
            cmd.setTabCompleter(this);
        }
        long period = Math.max(5, getConfig().getLong("punish.decay-seconds", 60)) * 20L;
        Bukkit.getScheduler().runTaskTimer(this, () -> {
            for (UUID id : vl.keySet()) {
                vl.computeIfPresent(id, (k, v) -> v <= 1 ? null : v - 1);
            }
        }, period, period);
    }

    Component msg(String key) {
        return MM.deserialize(getConfig().getString("messages." + key, key));
    }

    /** a player failed a check: add VL, optionally tell staff (rate limited), optionally kick. Main thread only. */
    void flag(Player p, String check, String detail, int add) {
        int now = vl.merge(p.getUniqueId(), add, Integer::sum);
        long t = System.currentTimeMillis();
        if (getConfig().getBoolean("alerts.enabled", false)) {
            Long last = lastAlert.get(p.getUniqueId());
            if (last == null || t - last >= getConfig().getLong("alerts.min-seconds-between", 5) * 1000L) {
                lastAlert.put(p.getUniqueId(), t);
                Component line = MM.deserialize(getConfig().getString("alerts.prefix", "") + getConfig().getString("alerts.format", ""),
                        Placeholder.unparsed("player", p.getName()),
                        Placeholder.unparsed("check", check),
                        Placeholder.unparsed("detail", detail),
                        Placeholder.unparsed("vl", String.valueOf(now)),
                        Placeholder.unparsed("ping", String.valueOf(p.getPing())));
                for (Player s : Bukkit.getOnlinePlayers()) {
                    if (s.hasPermission("pandasystem.alerts") && !alertsOff.contains(s.getUniqueId())) s.sendMessage(line);
                }
            }
        }
        if (getConfig().getBoolean("punish.log-to-console", false)) {
            getLogger().info(p.getName() + " failed " + check + " (" + detail + ") VL " + now + " ping " + p.getPing());
        }
        int limit = getConfig().getInt("punish.kick-at", 0);
        if (limit > 0 && now >= limit) {
            vl.remove(p.getUniqueId());
            p.kick(MM.deserialize(getConfig().getString("punish.kick-message", "Unfair client mod detected.")));
        }
    }

    int vlOf(Player p) {
        return vl.getOrDefault(p.getUniqueId(), 0);
    }

    void forget(UUID id) {
        vl.remove(id);
        blocked.remove(id);
        lastAlert.remove(id);
    }

    @Override
    public boolean onCommand(CommandSender s, Command c, String l, String[] a) {
        if (!s.hasPermission("pandasystem.admin")) {
            s.sendMessage(msg("no-permission"));
            return true;
        }
        String sub = a.length == 0 ? "" : a[0].toLowerCase();
        switch (sub) {
            case "reload" -> {
                reloadConfig();
                s.sendMessage(msg("reloaded"));
            }
            case "alerts" -> {
                if (!(s instanceof Player p)) return true;
                if (alertsOff.remove(p.getUniqueId())) s.sendMessage(msg("alerts-on"));
                else {
                    alertsOff.add(p.getUniqueId());
                    s.sendMessage(msg("alerts-off"));
                }
            }
            case "info" -> {
                Player t = a.length > 1 ? Bukkit.getPlayerExact(a[1]) : null;
                if (t == null) {
                    s.sendMessage(Component.text("/psys info <player> (must be online)"));
                    return true;
                }
                s.sendMessage(Component.text(t.getName() + ": client=" + t.getClientBrandName()
                        + " ping=" + t.getPing() + "ms VL=" + vlOf(t) + " blocked=" + blocked.contains(t.getUniqueId())));
            }
            default -> s.sendMessage(Component.text("/psys reload | alerts | info <player>"));
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender s, Command c, String l, String[] a) {
        List<String> out = new ArrayList<>();
        if (a.length == 1) {
            for (String o : List.of("reload", "alerts", "info")) if (o.startsWith(a[0].toLowerCase())) out.add(o);
        } else if (a.length == 2 && a[0].equalsIgnoreCase("info")) {
            for (Player p : Bukkit.getOnlinePlayers()) if (p.getName().toLowerCase().startsWith(a[1].toLowerCase())) out.add(p.getName());
        }
        return out;
    }
                                             }
