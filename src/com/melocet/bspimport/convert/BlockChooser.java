package com.melocet.bspimport.convert;

import org.bukkit.Material;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.Bisected;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Directional;
import org.bukkit.block.data.FaceAttachable;
import org.bukkit.block.data.MultipleFacing;
import org.bukkit.block.data.type.Door;
import org.bukkit.block.data.type.Leaves;
import org.bukkit.block.data.type.Light;
import org.bukkit.block.data.type.Slab;
import org.bukkit.block.data.type.Stairs;
import org.bukkit.block.data.type.Wall;

import java.util.EnumMap;
import java.util.Map;

/**
 * Which Minecraft block each cell of the grid becomes: the texture's block, shaped into a slab,
 * stairs or a thin block where only part of the cell is filled, and doors, ladders, lights and
 * buttons. Touches no world, so the same choice builds a map and writes a schematic.
 */
public final class BlockChooser {

    private final VoxelGrid grid;
    private final BlockPalette.Style[] styles;
    /** Per texture, the styles of its pattern variants 1, 2, ...; entries may be null. */
    private final BlockPalette.Style[][] variants;
    private final BlockPalette.Style fill;
    private final Material sky;
    private final Material woodDoor;
    private final Material metalDoor;
    /** Doors the map opens with a button: they open with that button only. */
    private final Material linkedDoor;
    private final Material button;
    private final Map<Material, BlockData> data = new EnumMap<>(Material.class);

    public BlockChooser(VoxelGrid grid, BlockPalette.Style[] styles, BlockPalette.Style[][] variants, BlockPalette.Style fill, Material sky,
                        Material woodDoor, Material metalDoor, Material linkedDoor, Material button) {
        this.grid = grid;
        this.styles = styles;
        this.variants = variants;
        this.fill = fill;
        this.sky = sky;
        this.woodDoor = woodDoor;
        this.metalDoor = metalDoor;
        this.linkedDoor = linkedDoor;
        this.button = button;
    }

    /** The block for cell i (at x, y, z), or null for none. */
    public BlockData at(int i) {
        byte k = grid.kind[i];
        if (k == VoxelGrid.AIR) return null;
        int x = i % grid.nx;
        int z = (i / grid.nx) % grid.nz;
        int y = i / (grid.nx * grid.nz);
        return blockFor(k, i, x, y, z);
    }

    /** The block for a display entity built from texture t. */
    public BlockData display(int t) {
        BlockPalette.Style st = t >= 0 && t < styles.length ? styles[t] : null;
        if (st == null || st.full().isAir()) st = fill;
        return cached(st.full());
    }

    private BlockData blockFor(byte k, int i, int x, int y, int z) {
        return switch (k) {
            case VoxelGrid.SOLID -> {
                int t = grid.texture[i];
                BlockPalette.Style st = t >= 0 && t < styles.length ? styles[t] : null;
                int v = grid.variant[i];
                if (v > 0 && t >= 0 && t < variants.length && variants[t] != null && v <= variants[t].length) st = variants[t][v - 1];
                if (st == null || st.full().isAir()) st = fill;
                yield shaped(st, grid.shape[i] & 0xFF, x, y, z);
            }
            case VoxelGrid.WATER -> cached(Material.WATER);
            case VoxelGrid.SKY -> cached(sky);
            case VoxelGrid.INVISIBLE -> cached(Material.BARRIER);
            case VoxelGrid.LADDER -> ladder(x, y, z);
            case VoxelGrid.DOOR -> door(grid.doors.get(i));
            case VoxelGrid.BUTTON -> button(grid.buttons.get(i));
            case VoxelGrid.LIGHT -> {
                Light light = (Light) Material.LIGHT.createBlockData();
                light.setLevel(Math.max(1, Math.min(15, grid.shape[i])));
                yield light;
            }
            default -> null;
        };
    }

    // ---------------------------------------------------------------- partial blocks

    private static final int BOTTOM = 0x33;
    private static final int TOP = 0xCC;
    private static final int[] VERTICAL_HALVES = {0x55, 0xAA, 0x0F, 0xF0};

    /**
     * Picks the block that matches which eighths are filled: whole, a slab, stairs facing the tall
     * side, or a thin block (pane, bars, fence, wall) for slivers. Falls back to the whole block when
     * the texture has no such variant.
     */
    private BlockData shaped(BlockPalette.Style st, int mask, int x, int y, int z) {
        int count = Integer.bitCount(mask);
        boolean seeThrough = st.full() == Material.IRON_BARS || st.thin() != null && st.thin().name().endsWith("_PANE");
        if (st.full() == Material.IRON_BARS) return thin(Material.IRON_BARS, x, y, z);
        if (count >= 7) return cached(st.full());
        int bottom = mask & BOTTOM, top = mask & TOP;
        if (bottom == BOTTOM && top == 0 && st.slab() != null) return slab(st.slab(), Slab.Type.BOTTOM);
        if (top == TOP && bottom == 0 && st.slab() != null) return slab(st.slab(), Slab.Type.TOP);
        if (bottom == BOTTOM && Integer.bitCount(top) == 2 && st.stairs() != null) {
            BlockFace side = sideOf(top >> 2 & 0x3 | (top >> 4 & 0xC));
            if (side != null) return stairs(st.stairs(), side, Bisected.Half.BOTTOM);
        }
        if (top == TOP && Integer.bitCount(bottom) == 2 && st.stairs() != null) {
            BlockFace side = sideOf(bottom & 0x3 | (bottom >> 2 & 0xC));
            if (side != null) return stairs(st.stairs(), side, Bisected.Half.TOP);
        }
        boolean verticalHalf = false;
        for (int h : VERTICAL_HALVES) if (mask == h) verticalHalf = true;
        if (st.thin() != null && (count <= 2 || verticalHalf && seeThrough)) return thin(st.thin(), x, y, z);
        if (count > 0 && top == 0 && st.slab() != null) return slab(st.slab(), Slab.Type.BOTTOM);
        if (count > 0 && bottom == 0 && st.slab() != null) return slab(st.slab(), Slab.Type.TOP);
        return cached(st.full());
    }

    /**
     * Which side two eighths in one layer sit on, as a 4-bit layer mask (bit = sx + 2*sz):
     * the tall back of a stair faces that way.
     */
    private static BlockFace sideOf(int layer) {
        return switch (layer) {
            case 0b0011 -> BlockFace.NORTH; // sz = 0
            case 0b1100 -> BlockFace.SOUTH; // sz = 1
            case 0b0101 -> BlockFace.WEST;  // sx = 0
            case 0b1010 -> BlockFace.EAST;  // sx = 1
            default -> null;
        };
    }

    private BlockData slab(Material m, Slab.Type type) {
        if (!(m.createBlockData() instanceof Slab slab)) return cached(m);
        slab.setType(type);
        return slab;
    }

    private BlockData stairs(Material m, BlockFace facing, Bisected.Half half) {
        if (!(m.createBlockData() instanceof Stairs stairs)) return cached(m);
        stairs.setFacing(facing);
        stairs.setHalf(half);
        stairs.setShape(Stairs.Shape.STRAIGHT);
        return stairs;
    }

    /** Panes, bars, fences and walls reach out to solid neighbours, as they would when placed by hand. */
    private BlockData thin(Material m, int x, int y, int z) {
        BlockData bd = m.createBlockData();
        BlockFace[] faces = {BlockFace.NORTH, BlockFace.EAST, BlockFace.SOUTH, BlockFace.WEST};
        int[][] step = {{0, -1}, {1, 0}, {0, 1}, {-1, 0}};
        boolean[] link = new boolean[4];
        int links = 0;
        for (int f = 0; f < 4; f++) {
            byte k = grid.at(x + step[f][0], y, z + step[f][1]);
            link[f] = k == VoxelGrid.SOLID || k == VoxelGrid.INVISIBLE;
            if (link[f]) links++;
        }
        if (bd instanceof Wall wall) {
            for (int f = 0; f < 4; f++) wall.setHeight(faces[f], link[f] ? Wall.Height.LOW : Wall.Height.NONE);
            boolean straight = links == 2 && (link[0] && link[2] || link[1] && link[3]);
            wall.setUp(!straight);
        } else if (bd instanceof MultipleFacing mf) {
            for (int f = 0; f < 4; f++) {
                if (mf.getAllowedFaces().contains(faces[f])) mf.setFace(faces[f], link[f]);
            }
        }
        return bd;
    }

    private BlockData door(VoxelGrid.Door d) {
        if (d == null) return null;
        Material m = d.linked() ? linkedDoor : d.metal() ? metalDoor : woodDoor;
        if (!(m.createBlockData() instanceof Door door)) return null;
        door.setHalf(d.upper() ? Bisected.Half.TOP : Bisected.Half.BOTTOM);
        // A panel running along x closes a north-south passage, so it faces south; along z, east.
        door.setFacing(d.alongX() ? BlockFace.SOUTH : BlockFace.EAST);
        door.setHinge(d.rightHinge() ? Door.Hinge.RIGHT : Door.Hinge.LEFT);
        door.setOpen(false);
        return door;
    }

    private static final BlockFace[] BUTTON_FACING = {BlockFace.NORTH, BlockFace.EAST, BlockFace.SOUTH, BlockFace.WEST};

    /** A button stuck on the block behind it, pointing the way the map's button faces the room. */
    private BlockData button(VoxelGrid.Button b) {
        if (b == null || !(button.createBlockData() instanceof FaceAttachable bd)) return null;
        if (b.facing() == 4) bd.setAttachedFace(FaceAttachable.AttachedFace.FLOOR);
        else if (b.facing() == 5) bd.setAttachedFace(FaceAttachable.AttachedFace.CEILING);
        else bd.setAttachedFace(FaceAttachable.AttachedFace.WALL);
        if (bd instanceof Directional d) d.setFacing(b.facing() < 4 ? BUTTON_FACING[b.facing()] : BlockFace.NORTH);
        return bd;
    }

    /** A ladder hangs on the wall next to it, facing away from it. No wall, no ladder. */
    private BlockData ladder(int x, int y, int z) {
        BlockFace facing = null;
        if (solid(x + 1, y, z)) facing = BlockFace.WEST;
        else if (solid(x - 1, y, z)) facing = BlockFace.EAST;
        else if (solid(x, y, z + 1)) facing = BlockFace.NORTH;
        else if (solid(x, y, z - 1)) facing = BlockFace.SOUTH;
        if (facing == null) return null;
        Directional d = (Directional) Material.LADDER.createBlockData();
        d.setFacing(facing);
        return d;
    }

    private boolean solid(int x, int y, int z) {
        byte k = grid.at(x, y, z);
        return k == VoxelGrid.SOLID;
    }

    private BlockData cached(Material m) {
        return data.computeIfAbsent(m, mat -> {
            BlockData bd = mat.createBlockData();
            // leaves with no log nearby would decay away
            if (bd instanceof Leaves leaves) leaves.setPersistent(true);
            return bd;
        });
    }

}
