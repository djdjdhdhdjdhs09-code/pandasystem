package rw.pandasys;

import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The server's own measure of how far a player has really fallen. A cheat can fake the fall distance the
 * client reports, but it cannot fake where the player really was: the highest point since the last real ground.
 */
final class Fall implements Listener {
    private final Map<UUID, Double> peak = new ConcurrentHashMap<>();

    private static boolean grounded(Location l) {
        if (l.getWorld() == null) return false;
        return l.getWorld().getBlockAt(l.getBlockX(), (int) Math.floor(l.getY() - 0.1), l.getBlockZ()).getType().isSolid();
    }

    private static boolean resets(Player p) {
        return p.isInWater() || p.isInLava() || p.isInsideVehicle() || p.isClimbing() || p.isFlying();
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        peak.put(e.getPlayer().getUniqueId(), e.getPlayer().getLocation().getY());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        peak.remove(e.getPlayer().getUniqueId());
    }

    @EventHandler
    public void onTeleport(PlayerTeleportEvent e) {
        peak.put(e.getPlayer().getUniqueId(), e.getTo().getY());
    }

    @EventHandler(ignoreCancelled = true)
    public void onMove(PlayerMoveEvent e) {
        Location to = e.getTo();
        if (to == null) return;
        Player p = e.getPlayer();
        UUID id = p.getUniqueId();
        double y = to.getY();
        if (e.getFrom().getY() == y && peak.containsKey(id)) return;      // only up/down moves matter
        if (resets(p) || grounded(to)) peak.put(id, y);
        else peak.merge(id, y, Math::max);
    }

    /** blocks the player has really fallen from their highest point (0 when standing on something) */
    double fall(Player p) {
        Double pk = peak.get(p.getUniqueId());
        if (pk == null) return 0;
        Location l = p.getLocation();
        if (resets(p) || grounded(l)) return 0;
        return Math.max(0, pk - l.getY());
    }
            }
