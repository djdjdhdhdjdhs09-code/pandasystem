package rw.pandasys;

import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.util.Vector;

import java.util.ArrayDeque;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The server's own measure of how far a player has really fallen. A cheat can fake the fall distance the
 * client reports, but it cannot fake where the player really was: the highest point since the last real ground.
 * It also remembers where the player was looking in the last half second (to spot an auto-aim snap).
 */
final class Fall implements Listener {
    private record Snap(long t, Vector dir) {
    }

    private final Map<UUID, Double> peak = new ConcurrentHashMap<>();
    private final Map<UUID, ArrayDeque<Snap>> looks = new ConcurrentHashMap<>();   // where the player looked in the last ~half second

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
        looks.remove(e.getPlayer().getUniqueId());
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
        Location from = e.getFrom();
        if (from.getYaw() != to.getYaw() || from.getPitch() != to.getPitch()) {
            long now = System.currentTimeMillis();
            ArrayDeque<Snap> q = looks.computeIfAbsent(id, k -> new ArrayDeque<>());
            q.addLast(new Snap(now, to.getDirection()));
            while (q.size() > 10 || (!q.isEmpty() && now - q.peekFirst().t() > 500)) q.pollFirst();
        }
        if (from.getY() == y && peak.containsKey(id)) return;      // only up/down moves matter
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

    /** the biggest turn (in degrees) of the player's view during the last windowMs milliseconds */
    double flick(Player p, long windowMs) {
        ArrayDeque<Snap> q = looks.get(p.getUniqueId());
        if (q == null || q.isEmpty()) return 0;
        long now = System.currentTimeMillis();
        Vector cur = p.getEyeLocation().getDirection();
        double best = 0;
        for (Snap s : q) {
            if (now - s.t() > windowMs) continue;
            best = Math.max(best, Math.toDegrees(cur.angle(s.dir())));
        }
        return best;
    }
                                    }
