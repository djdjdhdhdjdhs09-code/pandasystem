package rw.pandasys;

import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.WindCharge;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.ProjectileLaunchEvent;
import org.bukkit.event.player.PlayerItemHeldEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Hit checks: reach / extended hitbox, mace damage, damage hack, auto-mace. A failed hit simply does nothing. */
final class Combat implements Listener {
    private final PandaSystem pl;
    private final Fall fall;
    private final Map<UUID, Long> switchedAt = new ConcurrentHashMap<>();   // nanoTime when the player last picked a mace

    Combat(PandaSystem pl, Fall fall) {
        this.pl = pl;
        this.fall = fall;
    }

    @EventHandler
    public void onHeld(PlayerItemHeldEvent e) {
        ItemStack now = e.getPlayer().getInventory().getItem(e.getNewSlot());
        if (now != null && now.getType() == Material.MACE) switchedAt.put(e.getPlayer().getUniqueId(), System.nanoTime());
        else switchedAt.remove(e.getPlayer().getUniqueId());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        switchedAt.remove(e.getPlayer().getUniqueId());
        pl.forget(e.getPlayer().getUniqueId());
    }

    /** the auto-mace combo needs a wind charge to get high: nobody can throw one while carrying a mace */
    @EventHandler(ignoreCancelled = true)
    public void onWindCharge(ProjectileLaunchEvent e) {
        if (!(e.getEntity() instanceof WindCharge)) return;
        if (!(e.getEntity().getShooter() instanceof Player p)) return;
        var cfg = pl.getConfig();
        if (!cfg.getBoolean("windcharge.block-with-mace", true)) return;
        if (p.hasPermission("pandasystem.bypass")) return;
        if (!p.getInventory().contains(Material.MACE)) return;
        e.setCancelled(true);
        p.sendActionBar(PandaSystem.MM.deserialize(cfg.getString("messages.windcharge-blocked", "<red>You cannot use a wind charge while carrying a mace.")));
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onHit(EntityDamageByEntityEvent e) {
        if (e.getCause() != EntityDamageEvent.DamageCause.ENTITY_ATTACK) return;
        if (!(e.getDamager() instanceof Player p)) return;
        if (p.hasPermission("pandasystem.bypass")) return;
        GameMode gm = p.getGameMode();
        if (gm == GameMode.CREATIVE || gm == GameMode.SPECTATOR) return;
        Entity t = e.getEntity();
        if (t.equals(p)) return;
        var cfg = pl.getConfig();

        if (pl.blocked.contains(p.getUniqueId())) {      // refused client: its hits do nothing
            e.setCancelled(true);
            return;
        }

        ItemStack held = p.getInventory().getItemInMainHand();
        boolean mace = held.getType() == Material.MACE;
        if (mace && cfg.getBoolean("mace.disabled", false)) {     // the mace is banned on this server
            e.setCancelled(true);
            return;
        }

        if (mace && cfg.getBoolean("mace.enabled", true)) {
            Long at = switchedAt.get(p.getUniqueId());
            if (at != null) {
                long ms = (System.nanoTime() - at) / 1_000_000L;
                if (ms < cfg.getLong("mace.min-switch-ms", 120)) {
                    pl.flag(p, "AutoMace", "swap " + ms + "ms", 2);
                    if (cfg.getBoolean("mace.cancel-hit", true)) {
                        e.setCancelled(true);
                        return;
                    }
                }
            }
        }

        if (cfg.getBoolean("reach.enabled", true)) {
            Location eye = p.getEyeLocation();
            Vector from = eye.toVector();
            // a mace hit must be aimed: the crosshair has to be on the target's real hitbox (a much smaller margin than for other weapons)
            double margin = mace
                    ? cfg.getDouble("mace.aim-margin", 0.1) + Math.min(p.getPing(), 300) * cfg.getDouble("mace.aim-ping-margin", 0.0005)
                    : cfg.getDouble("reach.margin", 0.2) + Math.min(p.getPing(), 300) * cfg.getDouble("reach.ping-margin", 0.0008);
            BoundingBox box = t.getBoundingBox().expand(margin);
            if (!box.contains(from)) {
                RayTraceResult r = box.rayTrace(from, eye.getDirection(), 8.0);
                String bad = null;
                if (r == null) {
                    bad = "not on hitbox";
                } else {
                    double d = from.distance(r.getHitPosition());
                    if (d > cfg.getDouble("reach.max-distance", 3.30)) bad = String.format("reach %.2f", d);
                }
                if (bad != null) {
                    pl.flag(p, "Reach", bad, 1);
                    if (cfg.getBoolean("reach.cancel-hit", true)) {
                        e.setCancelled(true);
                        return;
                    }
                }
            }
        }

        if (mace && cfg.getBoolean("mace.aim-check", false) && fall.fall(p) >= 2.0) {
            // auto-aim: in the air the view snaps onto the target and hits at once. A human cannot turn that far and land that exactly.
            Location el = p.getEyeLocation();
            Vector toTarget = t.getBoundingBox().getCenter().subtract(el.toVector());
            if (toTarget.lengthSquared() > 0.0001) {
                double err = Math.toDegrees(el.getDirection().angle(toTarget));
                double turn = fall.flick(p, 250);
                if (turn >= cfg.getDouble("mace.flick-degrees", 45) && err <= cfg.getDouble("mace.max-error", 2.5)) {
                    pl.flag(p, "AutoAim", String.format("turn %.0f err %.1f", turn, err), 3);
                    e.setCancelled(true);
                    return;
                }
            }
        }

        if (mace) {
            // mace smash: the damage must match how far the player REALLY fell (measured by the server, not the client)
            if (cfg.getBoolean("mace.fall-check", true)) {
                double f = fall.fall(p) + cfg.getDouble("mace.fall-leeway", 1.5);
                double bonus = 4 * Math.min(f, 3) + 2 * Math.min(Math.max(f - 3, 0), 5) + Math.max(f - 8, 0);
                int dens = held.getEnchantmentLevel(Enchantment.DENSITY);
                double allowed = cfg.getDouble("mace.flat-allowance", 20) + bonus + 0.5 * dens * f;
                if (e.getDamage() > allowed) {
                    pl.flag(p, "MaceDamage", String.format("%.1f > %.1f", e.getDamage(), allowed), 2);
                    e.setDamage(allowed);
                }
            }
            double top = cfg.getDouble("mace.max-damage", 0);      // absolute limit for one mace hit (0 = off)
            if (top > 0 && e.getDamage() > top) e.setDamage(top);
        } else {
            // damage hack: one hit can never do more than this
            double cap = cfg.getDouble("damage.max-per-hit", 0);
            if (cap > 0 && e.getDamage() > cap) {
                pl.flag(p, "Damage", String.format("%.1f", e.getDamage()), 1);
                e.setDamage(cap);
            }
        }
    }
}
