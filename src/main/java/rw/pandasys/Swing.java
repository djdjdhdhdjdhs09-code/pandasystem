package rw.pandasys;

import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.player.PlayerAnimationEvent;
import org.bukkit.event.player.PlayerQuitEvent;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * A real click makes the client send an attack AND an arm swing. A mod that attacks by itself may send only the attack.
 * A player whose hits keep coming without an arm swing gets all their hits cancelled for a while.
 * The server cannot see a physical key, only these packets, so this is a heuristic.
 */
final class Swing implements Listener {
    private final PandaSystem pl;
    private final Map<UUID, Long> lastSwing = new ConcurrentHashMap<>();
    private final Map<UUID, Long> lastAttack = new ConcurrentHashMap<>();
    private final Map<UUID, Integer> misses = new ConcurrentHashMap<>();
    private final Map<UUID, Long> windowStart = new ConcurrentHashMap<>();
    private final Map<UUID, Long> mutedUntil = new ConcurrentHashMap<>();

    Swing(PandaSystem pl) {
        this.pl = pl;
    }

    @EventHandler
    public void onSwing(PlayerAnimationEvent e) {
        lastSwing.put(e.getPlayer().getUniqueId(), System.currentTimeMillis());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        UUID id = e.getPlayer().getUniqueId();
        lastSwing.remove(id);
        lastAttack.remove(id);
        misses.remove(id);
        windowStart.remove(id);
        mutedUntil.remove(id);
    }

    /** while muted, the player's hits do nothing */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onHitMute(EntityDamageByEntityEvent e) {
        if (e.getCause() != EntityDamageEvent.DamageCause.ENTITY_ATTACK) return;
        if (!(e.getDamager() instanceof Player p)) return;
        Long until = mutedUntil.get(p.getUniqueId());
        if (until == null) return;
        if (System.currentTimeMillis() < until) e.setCancelled(true);
        else mutedUntil.remove(p.getUniqueId());
    }

    /** counts attacks that came without an arm swing */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onHitCount(EntityDamageByEntityEvent e) {
        if (e.getCause() != EntityDamageEvent.DamageCause.ENTITY_ATTACK) return;
        if (!(e.getDamager() instanceof Player p)) return;
        var cfg = pl.getConfig();
        if (!cfg.getBoolean("swing.enabled", true)) return;
        if (p.hasPermission("pandasystem.bypass")) return;
        UUID id = p.getUniqueId();
        long now = System.currentTimeMillis();
        Long prev = lastAttack.put(id, now);
        if (prev == null) return;
        Long sw = lastSwing.get(id);
        long tol = cfg.getLong("swing.tolerance-ms", 150);
        if (sw != null && sw >= prev - tol) return;          // the previous hit had its arm swing: normal
        Long ws = windowStart.get(id);
        if (ws == null || now - ws > cfg.getLong("swing.window-seconds", 20) * 1000L) {
            windowStart.put(id, now);
            misses.put(id, 0);
        }
        int n = misses.merge(id, 1, Integer::sum);
        if (n >= cfg.getInt("swing.misses-to-mute", 3)) {
            misses.remove(id);
            windowStart.remove(id);
            mutedUntil.put(id, now + cfg.getLong("swing.mute-seconds", 30) * 1000L);
            pl.flag(p, "NoSwing", n + " hits without an arm swing", 3);
        }
    }
          }
