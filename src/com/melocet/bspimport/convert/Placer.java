package com.melocet.bspimport.convert;

import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.util.Transformation;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.bukkit.scheduler.BukkitRunnable;

import java.util.BitSet;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.IntConsumer;

/**
 * Sets the grid's blocks into a world, a batch per tick so the server keeps running. Remembers
 * which blocks it set and what was there before, so the import can be undone (see ImportStore).
 */
public final class Placer extends BukkitRunnable {

    private final VoxelGrid grid;
    private final BlockChooser chooser;
    /** Scoreboard tag on every display this import spawns, so they can be found again. */
    private final String tag;
    private final List<UUID> spawned = new ArrayList<>();
    private int displayCursor;
    private final World world;
    private final int ox, oy, oz;
    private final int perTick;
    private final IntConsumer progress;
    private final Runnable done;
    private final BitSet placedMask = new BitSet();
    /** Whatever stood in a block before the import, when it wasn't air. */
    private final Map<Integer, BlockData> previous = new HashMap<>();
    private int cursor;
    private int lastPercent;
    private int placed;

    public Placer(VoxelGrid grid, BlockChooser chooser, World world, int ox, int oy, int oz, int perTick, String tag,
                  IntConsumer progress, Runnable done) {
        this.grid = grid;
        this.chooser = chooser;
        this.tag = tag;
        this.world = world;
        this.ox = ox;
        this.oy = oy;
        this.oz = oz;
        this.perTick = perTick;
        this.progress = progress;
        this.done = done;
    }

    @Override
    public void run() {
        int total = grid.kind.length;
        int budget = perTick;
        while (cursor < total && budget > 0) {
            int i = cursor++;
            if (grid.kind[i] == VoxelGrid.AIR) continue;
            BlockData bd = chooser.at(i);
            if (bd == null) continue;
            int x = i % grid.nx;
            int z = (i / grid.nx) % grid.nz;
            int y = i / (grid.nx * grid.nz);
            Block block = world.getBlockAt(ox + x, oy + y, oz + z);
            if (!block.getType().isAir()) previous.put(i, block.getBlockData());
            block.setBlockData(bd, false);
            placedMask.set(i);
            placed++;
            budget--;
        }
        // Blocks first, then the small props' displays, a few hundred per tick.
        if (cursor >= total) {
            int limit = Math.max(50, perTick / 50);
            while (displayCursor < grid.displays.size() && limit-- > 0) spawn(grid.displays.get(displayCursor++));
        }
        long all = (long) total + grid.displays.size();
        int percent = (int) ((cursor + displayCursor) * 100 / all);
        if (percent / 10 != lastPercent / 10) progress.accept(percent);
        lastPercent = percent;
        if (cursor >= total && displayCursor >= grid.displays.size()) {
            cancel();
            done.run();
        }
    }

    private void spawn(VoxelGrid.Display d) {
        BlockData bd = chooser.display(d.texture());
        // A display is lit by the block its position is in. The corner of a prop often sits inside the
        // floor (props sink a little into it), which renders the whole part black; the middle of the
        // box, or the first open block above it, is lit like the room.
        double cx = ox + d.x() + d.sx() / 2, cy = oy + d.y() + d.sy() / 2, cz = oz + d.z() + d.sz() / 2;
        // Slabs and stairs count as taken too: the light inside them is 0 as well. The nearest open
        // block (upward first) is where the display stands; the box is shifted back into place.
        int bx = (int) Math.floor(cx), by = (int) Math.floor(cy), bz = (int) Math.floor(cz);
        double px = cx, py = cy, pz = cz;
        search:
        for (int r = 0; r <= 2; r++) {
            for (int dy = r; dy >= -r; dy--) {
                for (int dx = -r; dx <= r; dx++) {
                    for (int dz = -r; dz <= r; dz++) {
                        if (Math.max(Math.abs(dx), Math.max(Math.abs(dy), Math.abs(dz))) != r) continue;
                        Material in = world.getBlockAt(bx + dx, by + dy, bz + dz).getType();
                        if (!in.isAir() && in != Material.LIGHT) continue;
                        if (r > 0) {
                            px = bx + dx + 0.5;
                            py = by + dy + 0.5;
                            pz = bz + dz + 0.5;
                        }
                        break search;
                    }
                }
            }
        }
        org.bukkit.Location at = new org.bukkit.Location(world, px, py, pz);
        Vector3f offset = new Vector3f((float) (cx - px - d.sx() / 2), (float) (cy - py - d.sy() / 2), (float) (cz - pz - d.sz() / 2));
        BlockDisplay e = world.spawn(at, BlockDisplay.class, b -> {
            b.setBlock(bd);
            b.setTransformation(new Transformation(offset, new Quaternionf(),
                    new Vector3f((float) d.sx(), (float) d.sy(), (float) d.sz()), new Quaternionf()));
            b.setPersistent(true);
            b.addScoreboardTag("bspimport");
            b.addScoreboardTag(tag);
        });
        spawned.add(e.getUniqueId());
    }

    public int displays() {
        return spawned.size();
    }

    public String tag() {
        return tag;
    }

    /** Every block this import set, by grid index. */
    public BitSet placedMask() {
        return placedMask;
    }

    /** What stood in a block before, by grid index, as block data strings, when it wasn't air. */
    public Map<Integer, String> previousStates() {
        Map<Integer, String> out = new HashMap<>();
        for (Map.Entry<Integer, BlockData> e : previous.entrySet()) out.put(e.getKey(), e.getValue().getAsString());
        return out;
    }

    public List<UUID> spawned() {
        return spawned;
    }

    public VoxelGrid grid() {
        return grid;
    }

    public int ox() {
        return ox;
    }

    public int oy() {
        return oy;
    }

    public int oz() {
        return oz;
    }

    public int placed() {
        return placed;
    }

    public World world() {
        return world;
    }
}
