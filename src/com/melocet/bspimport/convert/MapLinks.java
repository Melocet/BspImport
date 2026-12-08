package com.melocet.bspimport.convert;

import com.melocet.bspimport.bsp.MapData;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import java.util.regex.Pattern;

/**
 * What the map's buttons open and where its teleports go. A button fires its target; the target may
 * be a door, or a relay or multi_manager that fires more names (GoldSrc), or the button's outputs
 * name doors and relays directly (Source). Every door reached that way is opened by the button. The
 * doors themselves are found by {@link Voxelizer}; this places the buttons next to them on the walls.
 */
final class MapLinks {

    private static final Set<String> BUTTONS = Set.of("func_button", "func_rot_button");
    private static final Set<String> DOORS = Set.of("func_door", "func_door_rotating", "prop_door_rotating");
    /** multi_manager keys that aren't names to fire. */
    private static final Set<String> RESERVED = Set.of("targetname", "classname", "origin", "wait", "spawnflags", "angles", "model");
    /** Source inputs that open (or pass the press on to) what they're sent to. */
    private static final Set<String> FIRING_INPUTS = Set.of("open", "toggle", "close", "trigger", "press", "use", "unlock", "fireuser1");
    private static final Pattern SEPARATOR = Pattern.compile("[,\\x1b]");
    private static final int MAX_DEPTH = 6;

    private final MapData map;
    private final Map<String, List<Map<String, String>>> byName = new HashMap<>();

    MapLinks(MapData map) {
        this.map = map;
        for (Map<String, String> e : map.entities()) {
            String name = e.getOrDefault("targetname", "").trim().toLowerCase(Locale.ROOT);
            if (!name.isEmpty()) byName.computeIfAbsent(name, k -> new ArrayList<>()).add(e);
        }
    }

    // ---------------------------------------------------------------- buttons

    /**
     * Every button that opens at least one door that became a Minecraft door is built as a button on
     * the wall (or floor, or ceiling) next to where the map has it. Doors a button opens can then only
     * be opened with it, as in the game.
     */
    void placeButtons(VoxelGrid g, Predicate<Map<String, String>> keep) {
        Set<String> linked = new HashSet<>();
        for (Map<String, String> e : map.entities()) {
            String cls = e.getOrDefault("classname", "").toLowerCase(Locale.ROOT);
            if (!BUTTONS.contains(cls) || !keep.test(e)) continue;
            double[] box = brushBox(e);
            if (box == null) continue;
            List<String> doors = new ArrayList<>();
            for (String d : doorsFiredBy(e)) if (g.doorNames.containsKey(d)) doors.add(d);
            if (doors.isEmpty()) continue;
            double s = g.scale;
            double cx = ((box[0] + box[3]) / 2 - g.mapX) / s;
            double cy = ((box[2] + box[5]) / 2 - g.mapZ) / s;
            double cz = (g.mapY - (box[1] + box[4]) / 2) / s;
            int[] spot = wallSpot(g, cx, cy, cz);
            if (spot == null) continue;
            int i = g.index(spot[0], spot[1], spot[2]);
            g.kind[i] = VoxelGrid.BUTTON;
            g.shape[i] = (byte) -1;
            g.buttons.put(i, new VoxelGrid.Button(spot[3], doors));
            linked.addAll(doors);
        }
        int layer = g.nx * g.nz;
        for (String name : linked) {
            for (int lower : g.doorNames.get(name)) {
                g.doors.computeIfPresent(lower, (k, d) -> d.asLinked());
                g.doors.computeIfPresent(lower + layer, (k, d) -> d.asLinked());
            }
        }
    }

    /** neighbour offsets: north, east, south, west, below, above */
    private static final int[][] NEIGHBOURS = {{0, 0, -1}, {1, 0, 0}, {0, 0, 1}, {-1, 0, 0}, {0, -1, 0}, {0, 1, 0}};
    /** The way a button points when stuck on the neighbour at the same index. */
    private static final int[] FACING = {2, 3, 0, 1, 4, 5};

    /**
     * The open block nearest to the button's middle that has something solid to stick to, and the
     * way the button points out of it: {x, y, z, facing}. Walls win over floors and ceilings.
     */
    private static int[] wallSpot(VoxelGrid g, double cx, double cy, double cz) {
        int bx = (int) Math.floor(cx), by = (int) Math.floor(cy), bz = (int) Math.floor(cz);
        int[] best = null;
        double bestScore = Double.MAX_VALUE;
        for (int dy = -1; dy <= 1; dy++) {
            for (int dz = -1; dz <= 1; dz++) {
                for (int dx = -1; dx <= 1; dx++) {
                    int x = bx + dx, y = by + dy, z = bz + dz;
                    if (!g.inside(x, y, z)) continue;
                    byte k = g.kind[g.index(x, y, z)];
                    if (k != VoxelGrid.AIR && k != VoxelGrid.LIGHT) continue;
                    double ddx = x + 0.5 - cx, ddy = y + 0.5 - cy, ddz = z + 0.5 - cz;
                    double dist = Math.sqrt(ddx * ddx + ddy * ddy + ddz * ddz);
                    for (int n = 0; n < NEIGHBOURS.length; n++) {
                        int[] o = NEIGHBOURS[n];
                        if (g.at(x + o[0], y + o[1], z + o[2]) != VoxelGrid.SOLID) continue;
                        double score = dist + (n >= 4 ? 0.4 : 0);
                        if (score < bestScore) {
                            bestScore = score;
                            best = new int[]{x, y, z, FACING[n]};
                        }
                    }
                }
            }
        }
        return best;
    }

    /** The lower-case names of the doors that firing this entity opens. */
    Set<String> doorsFiredBy(Map<String, String> e) {
        Set<String> out = new LinkedHashSet<>();
        Set<String> seen = new HashSet<>();
        for (String t : targetsOf(e)) fire(t, out, seen, 0);
        return out;
    }

    private void fire(String name, Set<String> doors, Set<String> seen, int depth) {
        if (depth > MAX_DEPTH || !seen.add(name)) return;
        List<Map<String, String>> hits = new ArrayList<>();
        if (name.endsWith("*")) {
            String prefix = name.substring(0, name.length() - 1);
            for (Map.Entry<String, List<Map<String, String>>> en : byName.entrySet()) {
                if (en.getKey().startsWith(prefix)) hits.addAll(en.getValue());
            }
        } else {
            hits.addAll(byName.getOrDefault(name, List.of()));
        }
        for (Map<String, String> hit : hits) {
            String cls = hit.getOrDefault("classname", "").toLowerCase(Locale.ROOT);
            String hitName = hit.getOrDefault("targetname", "").trim().toLowerCase(Locale.ROOT);
            if (DOORS.contains(cls)) doors.add(hitName);
            else if (!BUTTONS.contains(cls)) for (String t : targetsOf(hit)) fire(t, doors, seen, depth + 1);
        }
    }

    /** The names this entity fires: its target, a multi_manager's keys, its Source outputs. */
    private static List<String> targetsOf(Map<String, String> e) {
        List<String> out = new ArrayList<>();
        String target = e.get("target");
        if (target != null && !target.isBlank()) out.add(target.trim().toLowerCase(Locale.ROOT));
        boolean manager = "multi_manager".equalsIgnoreCase(e.get("classname"));
        for (Map.Entry<String, String> kv : e.entrySet()) {
            String key = kv.getKey().toLowerCase(Locale.ROOT);
            if (manager && !RESERVED.contains(key) && !key.startsWith("_")) {
                // the editor writes repeated names as name#1, name#2
                int hash = key.indexOf('#');
                out.add(hash > 0 ? key.substring(0, hash) : key);
                continue;
            }
            if (!key.startsWith("on")) continue;
            String[] parts = SEPARATOR.split(kv.getValue(), -1);
            if (parts.length < 2) continue;
            String to = parts[0].trim().toLowerCase(Locale.ROOT);
            String input = parts[1].trim().toLowerCase(Locale.ROOT);
            if (!to.isEmpty() && !to.startsWith("!") && FIRING_INPUTS.contains(input)) out.add(to);
        }
        return out;
    }

    // ---------------------------------------------------------------- teleports

    /**
     * Every trigger_teleport with somewhere to go: its box, and where it lands you. The destination's
     * origin is where the feet go, in both engines.
     */
    void findTeleports(VoxelGrid g, Predicate<Map<String, String>> keep) {
        boolean source = map.engine().toLowerCase(Locale.ROOT).startsWith("source");
        double s = g.scale;
        for (Map<String, String> e : map.entities()) {
            if (!"trigger_teleport".equalsIgnoreCase(e.get("classname")) || !keep.test(e)) continue;
            int flags = parseInt(e.get("spawnflags"));
            // GoldSrc flag 2: no players. Source flag 1: players.
            if (source ? (flags & 1) == 0 : (flags & 2) != 0) continue;
            double[] box = brushBox(e);
            String target = e.getOrDefault("target", "").trim().toLowerCase(Locale.ROOT);
            if (box == null || target.isEmpty()) continue;
            Map<String, String> dest = null;
            for (Map<String, String> c : byName.getOrDefault(target, List.of())) {
                if (c.containsKey("origin")) {
                    dest = c;
                    if ("info_teleport_destination".equalsIgnoreCase(c.get("classname"))) break;
                }
            }
            if (dest == null) continue;
            double[] p = vector(dest.get("origin"));
            double[] angles = vector(dest.get("angles"));
            double tx = (p[0] - g.mapX) / s, ty = (p[2] - g.mapZ) / s, tz = (g.mapY - p[1]) / s;
            int gx = (int) Math.floor(tx), gy = (int) Math.floor(ty), gz = (int) Math.floor(tz);
            if (!g.inside(gx, 0, gz)) continue;
            int stand = Voxelizer.standable(g, gx, gy, gz);
            // Teleports are often a thin pane on a wall, and the block that wall becomes swallows
            // it: the box grows to the whole blocks it touches, so walking up to the wall reaches it.
            g.teleports.add(new VoxelGrid.Teleport(
                    Math.floor((box[0] - g.mapX) / s), Math.floor((box[2] - g.mapZ) / s), Math.floor((g.mapY - box[4]) / s),
                    Math.ceil((box[3] - g.mapX) / s), Math.ceil((box[5] - g.mapZ) / s), Math.ceil((g.mapY - box[1]) / s),
                    gx + 0.5, stand, gz + 0.5, (float) (-angles[1] - 90)));
        }
    }

    // ---------------------------------------------------------------- helpers

    /** A brush entity's box in map space (min x, y, z, max x, y, z), or null. */
    private double[] brushBox(Map<String, String> e) {
        String model = e.getOrDefault("model", "");
        if (!model.startsWith("*")) return null;
        int index = parseInt(model.substring(1));
        if (index <= 0 || index >= map.modelCount()) return null;
        double[] mb = map.modelBounds(index);
        double[] o = vector(e.get("origin"));
        return new double[]{mb[0] + o[0], mb[1] + o[1], mb[2] + o[2], mb[3] + o[0], mb[4] + o[1], mb[5] + o[2]};
    }

    private static int parseInt(String s) {
        try {
            return s == null ? 0 : Integer.parseInt(s.trim());
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static double[] vector(String s) {
        double[] out = new double[3];
        if (s == null) return out;
        String[] parts = s.trim().split("\\s+");
        for (int i = 0; i < 3 && i < parts.length; i++) {
            try {
                out[i] = Double.parseDouble(parts[i]);
            } catch (NumberFormatException ignored) {
                out[i] = 0;
            }
        }
        return out;
    }
}
