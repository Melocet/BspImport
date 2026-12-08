package com.melocet.bspimport.history;

import org.bukkit.Location;
import org.bukkit.Sound;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.Powerable;
import org.bukkit.block.data.type.Door;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.plugin.Plugin;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Makes the imported maps' buttons and teleports work: a button opens (or closes again) the doors
 * the map wires it to, and walking into a teleport's box sends you where the map does.
 */
public final class WorldLinks implements Listener {

    private record Linked(String world, List<int[]> doors) {}

    private final Plugin plugin;
    /** World name, then block key, then the doors that button opens. */
    private final Map<String, Map<Long, Linked>> buttons = new HashMap<>();
    private final Map<String, List<ImportRecord.Teleport>> teleports = new HashMap<>();
    /** Last teleport per player (ms): a short pause, so one step can't fire two teleports. */
    private final Map<UUID, Long> lastTeleport = new HashMap<>();
    /**
     * Teleports a player landed inside: they don't fire until the player has stepped out of them,
     * so a destination inside another teleport can't send them on and on (or back and forth).
     */
    private final Map<UUID, java.util.Set<ImportRecord.Teleport>> landedIn = new HashMap<>();

    public WorldLinks(Plugin plugin) {
        this.plugin = plugin;
    }

    public void rebuild(List<ImportRecord> records) {
        buttons.clear();
        teleports.clear();
        landedIn.clear();
        for (ImportRecord r : records) {
            Map<Long, Linked> inWorld = buttons.computeIfAbsent(r.world, k -> new HashMap<>());
            for (ImportRecord.Button b : r.buttons) inWorld.put(key(b.x(), b.y(), b.z()), new Linked(r.world, b.doors()));
            if (!r.teleports.isEmpty()) teleports.computeIfAbsent(r.world, k -> new ArrayList<>()).addAll(r.teleports);
        }
    }

    public int buttonCount() {
        int n = 0;
        for (Map<Long, Linked> m : buttons.values()) n += m.size();
        return n;
    }

    public int teleportCount() {
        int n = 0;
        for (List<ImportRecord.Teleport> l : teleports.values()) n += l.size();
        return n;
    }

    private static long key(int x, int y, int z) {
        return ((long) x & 0x3FFFFFF) << 38 | ((long) z & 0x3FFFFFF) << 12 | ((long) y & 0xFFF);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPress(PlayerInteractEvent e) {
        if (e.getAction() != Action.RIGHT_CLICK_BLOCK || e.getHand() != EquipmentSlot.HAND || e.getClickedBlock() == null) return;
        Block b = e.getClickedBlock();
        if (!Tag.BUTTONS.isTagged(b.getType())) return;
        Map<Long, Linked> inWorld = buttons.get(b.getWorld().getName());
        Linked link = inWorld == null ? null : inWorld.get(key(b.getX(), b.getY(), b.getZ()));
        if (link == null) return;
        // a pressed button doesn't press again
        if (b.getBlockData() instanceof Powerable p && p.isPowered()) return;
        World w = b.getWorld();
        plugin.getServer().getScheduler().runTask(plugin, () -> toggle(w, link.doors()));
    }

    /** Opens the doors when the first one is shut, else shuts them all. */
    private static void toggle(World w, List<int[]> doors) {
        Boolean open = null;
        Location sound = null;
        for (int[] d : doors) {
            Block lower = w.getBlockAt(d[0], d[1], d[2]);
            if (!(lower.getBlockData() instanceof Door door)) continue;
            if (open == null) {
                open = !door.isOpen();
                sound = lower.getLocation().add(0.5, 1, 0.5);
            }
            setOpen(lower, open);
            setOpen(lower.getRelative(BlockFace.UP), open);
        }
        if (sound != null) w.playSound(sound, open ? Sound.BLOCK_IRON_DOOR_OPEN : Sound.BLOCK_IRON_DOOR_CLOSE, 1f, 1f);
    }

    private static void setOpen(Block b, boolean open) {
        if (b.getBlockData() instanceof Door door && door.isOpen() != open) {
            door.setOpen(open);
            b.setBlockData(door, false);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onMove(PlayerMoveEvent e) {
        Location to = e.getTo();
        Location from = e.getFrom();
        // turning the head moves nothing
        if (to.getX() == from.getX() && to.getY() == from.getY() && to.getZ() == from.getZ()) return;
        List<ImportRecord.Teleport> list = teleports.get(to.getWorld().getName());
        if (list == null) return;
        Player p = e.getPlayer();
        java.util.Set<ImportRecord.Teleport> landed = landedIn.get(p.getUniqueId());
        if (landed != null) {
            landed.removeIf(t -> !t.touches(to.getX(), to.getY(), to.getZ()));
            if (landed.isEmpty()) landedIn.remove(p.getUniqueId());
        }
        for (ImportRecord.Teleport t : list) {
            if (!t.touches(to.getX(), to.getY(), to.getZ())) continue;
            if (landed != null && landed.contains(t)) continue;
            long now = System.currentTimeMillis();
            Long last = lastTeleport.get(p.getUniqueId());
            if (last != null && now - last < 1000) return;
            lastTeleport.put(p.getUniqueId(), now);
            Location dest = new Location(to.getWorld(), t.tx(), t.ty(), t.tz(), t.yaw(), to.getPitch());
            java.util.Set<ImportRecord.Teleport> arrival = new java.util.HashSet<>();
            for (ImportRecord.Teleport other : list) if (other.touches(t.tx(), t.ty(), t.tz())) arrival.add(other);
            if (arrival.isEmpty()) landedIn.remove(p.getUniqueId());
            else landedIn.put(p.getUniqueId(), arrival);
            plugin.getServer().getScheduler().runTask(plugin, () -> {
                if (p.isOnline()) p.teleport(dest, PlayerTeleportEvent.TeleportCause.PLUGIN);
            });
            return;
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        lastTeleport.remove(e.getPlayer().getUniqueId());
        landedIn.remove(e.getPlayer().getUniqueId());
    }
}
