package rw.pandasys;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerRegisterChannelEvent;

import java.util.List;
import java.util.Locale;

/** Refuses known cheat clients by the brand they send and the plugin channels they register. */
final class Clients implements Listener {
    private final PandaSystem pl;

    Clients(PandaSystem pl) {
        this.pl = pl;
    }

    private boolean skip(Player p) {
        if (p.hasPermission("pandasystem.bypass")) return true;
        String pre = pl.getConfig().getString("clients.ignore-prefix", ".");
        return pre != null && !pre.isEmpty() && p.getName().startsWith(pre);
    }

    /** action "block" (default): the player stays but cannot hit anything. "kick": removed from the server. */
    private void refuse(Player p) {
        if (pl.getConfig().getString("clients.action", "block").equalsIgnoreCase("kick")) {
            p.kick(PandaSystem.MM.deserialize(pl.getConfig().getString("clients.kick-message", "Client not allowed.")));
        } else {
            pl.blocked.add(p.getUniqueId());
        }
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        if (!pl.getConfig().getBoolean("clients.enabled", true)) return;
        Player p = e.getPlayer();
        long delay = Math.max(10, pl.getConfig().getLong("clients.check-delay-ticks", 60));
        Bukkit.getScheduler().runTaskLater(pl, () -> checkBrand(p), delay);
    }

    private void checkBrand(Player p) {
        if (!p.isOnline() || skip(p)) return;
        String mode = pl.getConfig().getString("clients.mode", "blacklist").toLowerCase(Locale.ROOT);
        if (mode.equals("off")) return;
        String brand = p.getClientBrandName();
        if (brand == null) return;           // unknown: do not punish
        String b = brand.toLowerCase(Locale.ROOT);
        List<String> list = pl.getConfig().getStringList("clients.list");
        boolean match = false;
        for (String s : list) {
            if (!s.isEmpty() && b.contains(s.toLowerCase(Locale.ROOT))) {
                match = true;
                break;
            }
        }
        boolean refuse = mode.equals("whitelist") ? !match : match;
        if (refuse) {
            pl.getLogger().warning(p.getName() + " refused: client brand \"" + brand + "\"");
            refuse(p);
        }
    }

    @EventHandler
    public void onChannel(PlayerRegisterChannelEvent e) {
        if (!pl.getConfig().getBoolean("clients.enabled", true)) return;
        Player p = e.getPlayer();
        if (skip(p)) return;
        String ch = e.getChannel().toLowerCase(Locale.ROOT);
        for (String s : pl.getConfig().getStringList("clients.channels")) {
            if (!s.isEmpty() && ch.contains(s.toLowerCase(Locale.ROOT))) {
                pl.getLogger().warning(p.getName() + " refused: channel " + e.getChannel());
                Bukkit.getScheduler().runTask(pl, () -> refuse(p));
                return;
            }
        }
    }
    }
