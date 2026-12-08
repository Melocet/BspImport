package com.melocet.bspimport.history;

import org.bukkit.configuration.file.YamlConfiguration;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * One import as it stands in the world: where it went, the small prop displays it spawned, and the
 * buttons and teleports that keep working there. Kept in plugins/BspImport/history/ until it is
 * undone; the blocks to put back live next to it (see {@link ImportStore}).
 */
public final class ImportRecord {

    /** A button's block and the lower halves of the doors it opens, in world coordinates. */
    public record Button(int x, int y, int z, List<int[]> doors) {}

    /** A teleport's box and where it lands you, in world coordinates. */
    public record Teleport(double x0, double y0, double z0, double x1, double y1, double z1,
                           double tx, double ty, double tz, float yaw) {
        /**
         * Whether a player standing at x, y, z touches the box. Map teleports are often thin panes on
         * a wall, and the server only reports a move once a player has gone 1/16 of a block, so
         * the body counts as wide as the game's own player (32 units, half a block each side at the
         * default scale): walking up against the wall always reaches it.
         */
        public boolean touches(double x, double y, double z) {
            double r = 0.5;
            return x + r >= x0 && x - r <= x1 && z + r >= z0 && z - r <= z1 && y + 1.8 >= y0 && y <= y1;
        }
    }

    public final String id;
    public final String map;
    public final String world;
    public final long time;
    public final int ox, oy, oz;
    public final int nx, ny, nz;
    public final int placed;
    public final List<UUID> displays;
    public final List<Button> buttons;
    public final List<Teleport> teleports;

    public ImportRecord(String id, String map, String world, long time, int ox, int oy, int oz, int nx, int ny, int nz,
                        int placed, List<UUID> displays, List<Button> buttons, List<Teleport> teleports) {
        this.id = id;
        this.map = map;
        this.world = world;
        this.time = time;
        this.ox = ox;
        this.oy = oy;
        this.oz = oz;
        this.nx = nx;
        this.ny = ny;
        this.nz = nz;
        this.placed = placed;
        this.displays = displays;
        this.buttons = buttons;
        this.teleports = teleports;
    }

    YamlConfiguration toYaml() {
        YamlConfiguration y = new YamlConfiguration();
        y.set("id", id);
        y.set("map", map);
        y.set("world", world);
        y.set("time", time);
        y.set("origin", List.of(ox, oy, oz));
        y.set("size", List.of(nx, ny, nz));
        y.set("placed", placed);
        y.set("displays", displays.stream().map(UUID::toString).toList());
        List<String> b = new ArrayList<>();
        for (Button button : buttons) {
            StringBuilder s = new StringBuilder(button.x + ";" + button.y + ";" + button.z);
            for (int[] d : button.doors) s.append(" ").append(d[0]).append(";").append(d[1]).append(";").append(d[2]);
            b.add(s.toString());
        }
        y.set("buttons", b);
        y.set("teleports", teleports.stream().map(t -> String.format(Locale.ROOT, "%.2f;%.2f;%.2f;%.2f;%.2f;%.2f;%.2f;%.2f;%.2f;%.1f",
                t.x0, t.y0, t.z0, t.x1, t.y1, t.z1, t.tx, t.ty, t.tz, t.yaw)).toList());
        return y;
    }

    static ImportRecord fromYaml(YamlConfiguration y) {
        List<Integer> o = y.getIntegerList("origin");
        List<Integer> s = y.getIntegerList("size");
        if (o.size() != 3 || s.size() != 3 || y.getString("id") == null) return null;
        List<UUID> displays = new ArrayList<>();
        for (String u : y.getStringList("displays")) {
            try {
                displays.add(UUID.fromString(u));
            } catch (IllegalArgumentException ignored) {
                // skip a damaged entry
            }
        }
        List<Button> buttons = new ArrayList<>();
        for (String line : y.getStringList("buttons")) {
            String[] parts = line.trim().split("\\s+");
            int[] at = ints(parts[0]);
            if (at == null) continue;
            List<int[]> doors = new ArrayList<>();
            for (int i = 1; i < parts.length; i++) {
                int[] d = ints(parts[i]);
                if (d != null) doors.add(d);
            }
            buttons.add(new Button(at[0], at[1], at[2], doors));
        }
        List<Teleport> teleports = new ArrayList<>();
        for (String line : y.getStringList("teleports")) {
            String[] p = line.split(";");
            if (p.length != 10) continue;
            try {
                double[] v = new double[10];
                for (int i = 0; i < 10; i++) v[i] = Double.parseDouble(p[i]);
                teleports.add(new Teleport(v[0], v[1], v[2], v[3], v[4], v[5], v[6], v[7], v[8], (float) v[9]));
            } catch (NumberFormatException ignored) {
                // skip a damaged entry
            }
        }
        return new ImportRecord(y.getString("id"), y.getString("map", "?"), y.getString("world", ""), y.getLong("time"),
                o.get(0), o.get(1), o.get(2), s.get(0), s.get(1), s.get(2), y.getInt("placed"), displays, buttons, teleports);
    }

    private static int[] ints(String s) {
        String[] p = s.split(";");
        if (p.length != 3) return null;
        try {
            return new int[]{Integer.parseInt(p[0]), Integer.parseInt(p[1]), Integer.parseInt(p[2])};
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
