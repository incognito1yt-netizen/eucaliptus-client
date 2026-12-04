package com.eucaliptus.client.util;

import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtList;
import net.minecraft.nbt.NbtSizeTracker;
import net.minecraft.registry.Registries;
import net.minecraft.state.property.Property;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3i;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.stream.Stream;

/**
 * Reader for Litematica (.litematic) schematic files.
 *
 * The file is a gzipped NBT compound: Size, Metadata.Offset and one or more Regions.
 * Every Region stores its own BlockStatePalette plus a flat index array addressing that
 * palette, ordered X fastest, then Z, then Y. Index arrays come in three shapes depending
 * on the writer version: a byte array of unsigned varints (v6+), a long array of packed
 * fixed-width indices (v4/v5) or a plain int array for very large palettes.
 */
public class LitematicSchematic {
    public record Entry(BlockPos pos, BlockState state) {}

    private static final Direction[] ALL_DIRECTIONS = Direction.values();

    private final String name;
    private final int sizeX;
    private final int sizeY;
    private final int sizeZ;
    private final List<Entry> blocks;

    private LitematicSchematic(String name, int sizeX, int sizeY, int sizeZ, List<Entry> blocks) {
        this.name = name;
        this.sizeX = sizeX;
        this.sizeY = sizeY;
        this.sizeZ = sizeZ;
        this.blocks = blocks;
    }

    public String getName() {
        return name;
    }

    public int getSizeX() {
        return sizeX;
    }

    public int getSizeY() {
        return sizeY;
    }

    public int getSizeZ() {
        return sizeZ;
    }

    public int getBlockCount() {
        return blocks.size();
    }

    /** Schematic folders checked in order; the first existing one wins. */
    public static List<Path> schematicDirs() {
        Path game = FabricLoader.getInstance().getGameDir();
        return List.of(game.resolve("schematics"), game.resolve("litematica"),
                game.resolve("schematics").resolve("saved"));
    }

    public static List<String> listSchematics() {
        List<String> out = new ArrayList<>();
        for (Path dir : schematicDirs()) {
            if (!Files.isDirectory(dir)) continue;
            try (Stream<Path> files = Files.list(dir)) {
                files.filter(p -> p.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".litematic"))
                        .sorted(Comparator.comparing(LitematicSchematic::safeLastModified).reversed())
                        .forEach(p -> out.add(p.getFileName().toString()));
            } catch (IOException ignored) {
            }
        }
        return out;
    }

    private static long safeLastModified(Path p) {
        try {
            return Files.getLastModifiedTime(p).toMillis();
        } catch (IOException e) {
            return 0L;
        }
    }

    private static Path resolve(String fileName) throws IOException {
        for (Path dir : schematicDirs()) {
            Path candidate = dir.resolve(fileName);
            if (Files.isRegularFile(candidate)) return candidate;
        }
        throw new IOException("Nie znaleziono pliku " + fileName);
    }

    /** Loads from the first schematic found on disk; used when the Schematic setting is empty. */
    public static LitematicSchematic loadLatest() throws IOException {
        List<String> files = listSchematics();
        if (files.isEmpty()) throw new IOException("Brak plikow .litematic w folderze schematics");
        return load(files.get(0));
    }

    public static LitematicSchematic load(String fileName) throws IOException {
        Path path = resolve(fileName);
        NbtCompound root = NbtIo.readCompressed(path, NbtSizeTracker.ofUnlimitedBytes());

        NbtCompound metadata = root.getCompoundOrEmpty("Metadata");
        int[] enclosing = readVec3(metadata, "EnclosingSize");
        List<NbtCompound> regions = readRegions(root);
        if (regions.isEmpty()) throw new IOException("Schemat nie zawiera regionow");

        int[] offset = readOptionalVec3(metadata, "Offset");

        List<Entry> raw = new ArrayList<>();
        int maxX = 0;
        int maxY = 0;
        int maxZ = 0;
        boolean any = false;

        for (NbtCompound region : regions) {
            int[] pos = readVec3(region, "Position");
            int[] dim = readVec3(region, "Size");
            if (dim[0] == 0 || dim[1] == 0 || dim[2] == 0) dim = enclosing;
            if (dim[0] == 0 || dim[1] == 0 || dim[2] == 0) continue;

            // Position is the selection anchor and Size is signed, so the block array runs
            // from the low corner upwards even when the selection was dragged to -X/-Z.
            int startX = pos[0] + Math.min(0, dim[0]);
            int startY = pos[1] + Math.min(0, dim[1]);
            int startZ = pos[2] + Math.min(0, dim[2]);
            int regionX = Math.abs(dim[0]);
            int regionY = Math.abs(dim[1]);
            int regionZ = Math.abs(dim[2]);
            int total = regionX * regionY * regionZ;

            BlockState[] palette = readPalette(region.getListOrEmpty("BlockStatePalette"));
            int[] indices = readIndices(region, palette.length, total);

            int plane = regionX * regionZ;
            for (int i = 0; i < total && i < indices.length; i++) {
                BlockState state = indices[i] >= 0 && indices[i] < palette.length ? palette[indices[i]] : null;
                if (state == null || state.isAir() || !state.getFluidState().isEmpty()) continue;
                if (state.getBlock() == Blocks.STRUCTURE_VOID || state.getBlock() == Blocks.BARRIER) continue;

                int x = i % regionX;
                int z = (i / regionX) % regionZ;
                int y = i / plane;
                BlockPos at = new BlockPos(startX + x, startY + y, startZ + z);
                raw.add(new Entry(at, state));

                maxX = Math.max(maxX, at.getX());
                maxY = Math.max(maxY, at.getY());
                maxZ = Math.max(maxZ, at.getZ());
                any = true;
            }
        }

        if (!any) throw new IOException("Schemat nie zawiera stawialnych blokow");

        // Shift everything so the copy origin (Metadata.Offset when present, otherwise the
        // minimum corner) sits at (0,0,0) - the builder then places relative to the anchor.
        BlockPos origin = offset != null ? new BlockPos(offset[0], offset[1], offset[2]) : null;
        if (origin == null) {
            int minX = Integer.MAX_VALUE;
            int minY = Integer.MAX_VALUE;
            int minZ = Integer.MAX_VALUE;
            for (Entry e : raw) {
                minX = Math.min(minX, e.pos().getX());
                minY = Math.min(minY, e.pos().getY());
                minZ = Math.min(minZ, e.pos().getZ());
            }
            origin = new BlockPos(minX, minY, minZ);
        }

        List<Entry> local = new ArrayList<>(raw.size());
        for (Entry e : raw) {
            local.add(new Entry(e.pos().subtract(origin), e.state()));
        }
        local.sort(Comparator.comparingInt((Entry e) -> e.pos().getY())
                .thenComparingInt(e -> e.pos().getZ())
                .thenComparingInt(e -> e.pos().getX()));

        return new LitematicSchematic(stripExtension(path.getFileName().toString()),
                Math.max(maxX - origin.getX() + 1, 1), Math.max(maxY - origin.getY() + 1, 1),
                Math.max(maxZ - origin.getZ() + 1, 1), local);
    }

    /**
     * Regions are a list in newer litematica builds and a name-keyed compound in files written
     * by older ones, so accept both shapes.
     */
    private static List<NbtCompound> readRegions(NbtCompound root) {
        List<NbtCompound> out = new ArrayList<>();
        NbtList asList = root.getListOrEmpty("Regions");
        for (int i = 0; i < asList.size(); i++) {
            out.add(asList.getCompoundOrEmpty(i));
        }
        if (!out.isEmpty()) return out;

        NbtCompound asMap = root.getCompoundOrEmpty("Regions");
        for (String key : asMap.getKeys()) {
            out.add(asMap.getCompoundOrEmpty(key));
        }
        return out;
    }

    private static String stripExtension(String fileName) {
        int dot = fileName.lastIndexOf('.');
        return dot > 0 ? fileName.substring(0, dot) : fileName;
    }

    /** Reads a triple that litematica stores either as an int array or as an {x,y,z} compound. */
    private static int[] readVec3(NbtCompound parent, String key) {
        int[] fallback = new int[]{0, 0, 0};
        Optional<int[]> array = parent.getIntArray(key);
        if (array.isPresent() && array.get().length >= 3) return array.get();

        NbtCompound compound = parent.getCompoundOrEmpty(key);
        if (compound.isEmpty()) return fallback;
        return new int[]{compound.getInt("x", 0), compound.getInt("y", 0), compound.getInt("z", 0)};
    }

    private static int[] readOptionalVec3(NbtCompound parent, String key) {
        if (parent.getKeys().contains(key)) {
            int[] value = readVec3(parent, key);
            if (value[0] != 0 || value[1] != 0 || value[2] != 0) return value;
        }
        return null;
    }

    private static BlockState[] readPalette(NbtList palette) {
        BlockState[] out = new BlockState[palette.size()];
        for (int i = 0; i < palette.size(); i++) {
            out[i] = readState(palette.getCompoundOrEmpty(i));
        }
        return out;
    }

    private static BlockState readState(NbtCompound entry) {
        Identifier id = Identifier.tryParse(entry.getString("Name", ""));
        Block block = id == null ? Blocks.AIR : Registries.BLOCK.get(id);
        BlockState state = block.getDefaultState();

        NbtCompound properties = entry.getCompoundOrEmpty("Properties");
        for (String key : properties.getKeys()) {
            String value = properties.getString(key, "");
            for (Property<?> property : state.getProperties()) {
                if (property.getName().equals(key)) {
                    state = applyProperty(state, property, value);
                    break;
                }
            }
        }
        return state;
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private static BlockState applyProperty(BlockState state, Property property, String value) {
        Optional parsed = property.parse(value);
        if (parsed.isEmpty()) return state;
        net.minecraft.state.State rawState = state;
        return (BlockState) rawState.with(property, (Comparable) parsed.get());
    }

    /**
     * Index arrays live under "BlockStates" in files exported by Litematica itself and under
     * "BlockIndices" in the newer spec; both may be packed longs, varint bytes or plain ints.
     */
    private static int[] readIndices(NbtCompound region, int paletteSize, int expected) throws IOException {
        for (String key : new String[]{"BlockStates", "BlockIndices"}) {
            Optional<byte[]> bytes = region.getByteArray(key);
            if (bytes.isPresent()) return fromVarInt(bytes.get(), expected);

            Optional<long[]> longs = region.getLongArray(key);
            if (longs.isPresent()) return fromPackedLongs(longs.get(), paletteSize, expected);

            Optional<int[]> ints = region.getIntArray(key);
            if (ints.isPresent()) return ints.get();
        }

        throw new IOException("Schemat nie zawiera tablicy indeksow (BlockStates/BlockIndices)");
    }

    private static int[] fromVarInt(byte[] data, int expected) {
        int[] out = new int[Math.max(expected, data.length)];
        int index = 0;
        int value = 0;
        int shift = 0;
        for (byte b : data) {
            int unsigned = b & 0xFF;
            value |= (unsigned & 0x7F) << shift;
            if ((unsigned & 0x80) == 0) {
                if (index >= out.length) break;
                out[index++] = value;
                value = 0;
                shift = 0;
            } else {
                shift += 7;
                if (shift > 35) {
                    value = 0;
                    shift = 0;
                }
            }
        }
        if (index < out.length) {
            int[] trimmed = new int[index];
            System.arraycopy(out, 0, trimmed, 0, index);
            return trimmed;
        }
        return out;
    }

    /**
     * Litematica packs the palette indices as one continuous bit stream, so an entry may straddle
     * two longs; the long array is ceil(total * bits / 64) entries long.
     */
    private static int[] fromPackedLongs(long[] data, int paletteSize, int expected) {
        int bits = 1;
        while (bits < 64 && (1L << bits) < paletteSize) bits++;
        long mask = (1L << bits) - 1;

        int capacity = (int) Math.min(expected, ((long) data.length * 64) / bits);
        int[] out = new int[capacity];
        for (int i = 0; i < out.length; i++) {
            long bitPos = (long) i * bits;
            int word = (int) (bitPos >> 6);
            int shift = (int) (bitPos & 63);

            if (shift + bits <= 64) {
                out[i] = (int) ((data[word] >>> shift) & mask);
            } else {
                int lowBits = 64 - shift;
                long low = data[word] >>> shift;
                long high = word + 1 < data.length ? data[word + 1] & ((1L << (bits - lowBits)) - 1) : 0L;
                out[i] = (int) ((low | (high << lowBits)) & mask);
            }
        }
        return out;
    }

    /**
     * World positions for the build plan: mirror, then rotate around Y, then normalise back to
     * the anchor corner. Blocks whose facing/axis property is directional get rotated too.
     */
    public List<Entry> plan(BlockPos anchor, int rotSteps, boolean mirrorX, boolean mirrorZ) {
        int steps = ((rotSteps % 4) + 4) % 4;
        List<Entry> transformed = new ArrayList<>(blocks.size());

        int minX = Integer.MAX_VALUE;
        int minY = Integer.MAX_VALUE;
        int minZ = Integer.MAX_VALUE;
        for (Entry e : blocks) {
            int x = e.pos().getX();
            int y = e.pos().getY();
            int z = e.pos().getZ();
            if (mirrorX) x = -x;
            if (mirrorZ) z = -z;
            for (int i = 0; i < steps; i++) {
                int next = -z;
                z = x;
                x = next;
            }
            BlockPos pos = new BlockPos(x, y, z);
            transformed.add(new Entry(pos, rotateState(e.state(), steps, mirrorX, mirrorZ)));
            minX = Math.min(minX, pos.getX());
            minY = Math.min(minY, pos.getY());
            minZ = Math.min(minZ, pos.getZ());
        }

        List<Entry> out = new ArrayList<>(transformed.size());
        for (Entry e : transformed) {
            BlockPos local = e.pos().subtract(new Vec3i(minX, minY, minZ));
            out.add(new Entry(local.add(anchor), e.state()));
        }
        out.sort(Comparator.comparingInt((Entry e) -> e.pos().getY())
                .thenComparingInt(e -> e.pos().getZ())
                .thenComparingInt(e -> e.pos().getX()));
        return out;
    }

    public int width(int rotSteps) {
        return rotSteps % 2 == 0 ? sizeX : sizeZ;
    }

    public int depth(int rotSteps) {
        return rotSteps % 2 == 0 ? sizeZ : sizeX;
    }

    private static BlockState rotateState(BlockState state, int steps, boolean mirrorX, boolean mirrorZ) {
        if (steps == 0 && !mirrorX && !mirrorZ) return state;
        BlockState out = state;
        for (Property<?> property : state.getEntries().keySet()) {
            String name = property.getName().toLowerCase(Locale.ROOT);
            Comparable<?> current = state.getEntries().get(property);
            if (!(current instanceof String value)) continue;

            if (name.equals("facing") || name.equals("direction") || name.equals("horizontal_facing")) {
                Direction dir = directionByName(value);
                if (dir == null) continue;
                Direction rotated = transform(dir, steps, mirrorX, mirrorZ);
                if (rotated != dir) out = applyProperty(out, property, rotated.getId());
            } else if (name.equals("axis") || name.equals("horizontal_axis")) {
                String rotated = rotateAxis(value, steps);
                if (!rotated.equals(value)) out = applyProperty(out, property, rotated);
            }
        }
        return out;
    }

    private static Direction directionByName(String value) {
        for (Direction d : ALL_DIRECTIONS) {
            if (d.getId().equals(value)) return d;
        }
        return null;
    }

    private static Direction transform(Direction dir, int steps, boolean mirrorX, boolean mirrorZ) {
        Vec3i v = dir.getVector();
        int x = v.getX();
        int y = v.getY();
        int z = v.getZ();
        if (mirrorX) x = -x;
        if (mirrorZ) z = -z;
        for (int i = 0; i < steps; i++) {
            int next = -z;
            z = x;
            x = next;
        }
        for (Direction candidate : ALL_DIRECTIONS) {
            Vec3i cv = candidate.getVector();
            if (cv.getX() == x && cv.getY() == y && cv.getZ() == z) return candidate;
        }
        return dir;
    }

    private static String rotateAxis(String value, int steps) {
        if (steps % 2 == 0) return value;
        return switch (value) {
            case "x" -> "z";
            case "z" -> "x";
            default -> value;
        };
    }
}
