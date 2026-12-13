package com.github.xaxys.metro.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.UUID;

import org.bukkit.block.BlockFace;
import org.bukkit.util.Vector;
import org.junit.jupiter.api.Test;

class BlockPosAndDirectionTest {

    @Test
    void blockPosEqualityHashAndChunkCoords() {
        UUID w1 = UUID.randomUUID();
        UUID w2 = UUID.randomUUID();

        BlockPos a = new BlockPos(w1, 16, 64, -1);
        BlockPos b = new BlockPos(w1, 16, 64, -1);
        BlockPos c = new BlockPos(w2, 16, 64, -1);

        assertEquals(a, b);
        assertEquals(a.hashCode(), b.hashCode());
        assertNotEquals(a, c);
        assertEquals(1, a.chunkX());
        assertEquals(-1, a.chunkZ());
        assertEquals(BlockPos.chunkKey(1, -1), a.chunkKey());

        BlockPos neg = new BlockPos(w1, -17, -64, -32);
        assertEquals(-2, neg.chunkX());
        assertEquals(-2, neg.chunkZ());
        assertEquals(new BlockPos(w1, -17, -65, -32), neg.down());
        assertEquals(new BlockPos(w1, -17, -62, -32), neg.up(2));
        assertEquals(new BlockPos(w1, -16, -64, -32), neg.relative(Direction.EAST));
    }

    @Test
    void blockPosPackUnpackRoundTrip() {
        UUID world = UUID.randomUUID();
        int[][] samples = new int[][] {
                {0, 0, 0},
                {123, 64, -456},
                {-1, -1, -1},
                {30000000, 319, -30000000},
                {-30000000, -64, 30000000},
                {33554431, 2047, -33554432},
                {-33554432, -2048, 33554431}
        };
        for (int[] s : samples) {
            BlockPos pos = new BlockPos(world, s[0], s[1], s[2]);
            long packed = pos.packed();
            assertEquals(BlockPos.pack(s[0], s[1], s[2]), packed);
            assertEquals(pos, BlockPos.unpack(world, packed));
        }
    }

    @Test
    void directionOppositesFlatsAndRotations() {
        for (Direction d : Direction.values()) {
            assertEquals(d, d.opposite().opposite(), "opposite must be involution for " + d);
            assertEquals(-d.dx(), d.opposite().dx());
            assertEquals(-d.dy(), d.opposite().dy());
            assertEquals(-d.dz(), d.opposite().dz());
            assertFalse(d.flat().isSloped());
            assertEquals(d.dx(), d.flat().dx());
            assertEquals(d.dz(), d.flat().dz());
        }

        assertEquals(Direction.DESCENDING_WEST, Direction.ASCENDING_EAST.opposite());
        assertEquals(Direction.ASCENDING_NORTH, Direction.DESCENDING_SOUTH.opposite());
        assertEquals(Direction.SOUTH_WEST, Direction.NORTH_EAST.opposite());

        assertEquals(Direction.EAST, Direction.NORTH.rotateClockwise());
        assertEquals(Direction.SOUTH, Direction.EAST.rotateClockwise());
        assertEquals(Direction.WEST, Direction.SOUTH.rotateClockwise());
        assertEquals(Direction.NORTH, Direction.WEST.rotateClockwise());
        assertEquals(Direction.WEST, Direction.NORTH.rotateCounterClockwise());
        assertEquals(Direction.EAST, Direction.ASCENDING_NORTH.rotateClockwise());
    }

    @Test
    void directionParsingVariants() {
        for (Direction d : Direction.values()) {
            assertEquals(d, Direction.parseShort(d.shortName()));
            assertEquals(d, Direction.parseShort(d.shortName().toLowerCase()));
            assertEquals(d, Direction.parse(d.shortName()));
            assertEquals(d, Direction.parse(d.name()));
            assertEquals(d, Direction.parse(d.name().toLowerCase()));
        }
        assertEquals(Direction.SOUTH_EAST, Direction.parseShort("Se"));
        assertEquals(Direction.ASCENDING_NORTH, Direction.parseShort("aN"));
        assertNull(Direction.parseShort("NORTH"));
        assertNull(Direction.parseShort(" E "));
        assertNull(Direction.parseShort("NONE"));
        assertNull(Direction.parseShort(""));
        assertNull(Direction.parseShort(null));

        assertEquals(Direction.NORTH, Direction.parseCardinalShort("n"));
        assertNull(Direction.parseCardinalShort("NE"));
        assertNull(Direction.parseCardinalShort("AN"));
        assertNull(Direction.parseCardinalShort("NORTH"));
        assertEquals(Direction.EAST, Direction.parseCardinal("east"));
        assertNull(Direction.parseCardinal("NORTH_EAST"));
    }

    @Test
    void directionVectorsAreAlwaysFresh() {
        for (Direction d : Direction.values()) {
            Vector v1 = d.toVector();
            Vector v2 = d.toVector();
            assertNotSame(v1, v2, "toVector must return a fresh Vector");
            assertEquals(d.dx(), v1.getBlockX());
            assertEquals(d.dy(), v1.getBlockY());
            assertEquals(d.dz(), v1.getBlockZ());

            // Mutating v1 must never affect subsequent calls
            v1.setX(999).setY(999).setZ(999);
            Vector v3 = d.toVector();
            assertEquals(d.dx(), v3.getBlockX());
            assertEquals(d.dy(), v3.getBlockY());
            assertEquals(d.dz(), v3.getBlockZ());

            assertEquals(d, Direction.fromVector(v3));
        }

        assertNull(Direction.fromVector(null));
        assertNull(Direction.fromVector(new Vector(0, 0, 0)));
        assertNull(Direction.fromVector(new Vector(0.00001, 0, -0.00001)));
        assertNull(Direction.fromVector(new Vector(0, 1, 0)));
        assertNull(Direction.fromVector(new Vector(1, 1, 1)));
        assertNull(Direction.fromVector(new Vector(Double.NaN, 0, 0)));
        assertNull(Direction.fromVector(new Vector(Double.POSITIVE_INFINITY, 0, 0)));
        assertNull(Direction.fromHorizontalVector(new Vector(Double.NaN, 0, 1)));
        assertEquals(Direction.EAST, Direction.fromVector(new Vector(0.4, 0, 0)));
        assertEquals(Direction.NORTH_EAST, Direction.fromHorizontalVector(new Vector(0.5, 2.0, -0.5)));
    }

    @Test
    void directionBlockFaceAndRailShapeConversions() {
        assertEquals(BlockFace.NORTH, Direction.NORTH.toBlockFace());
        assertEquals(BlockFace.EAST, Direction.ASCENDING_EAST.toBlockFace());
        assertEquals(BlockFace.WEST, Direction.DESCENDING_WEST.toBlockFace());
        assertEquals(BlockFace.SOUTH_EAST, Direction.SOUTH_EAST.toBlockFace());

        assertEquals(Direction.SOUTH, Direction.fromBlockFace(BlockFace.SOUTH));
        assertEquals(Direction.NORTH_WEST, Direction.fromBlockFace(BlockFace.NORTH_WEST));
        assertNull(Direction.fromBlockFace(BlockFace.UP));
        assertNull(Direction.fromBlockFace(BlockFace.SELF));
        assertNull(Direction.fromBlockFace(null));

        assertEquals(RailShape.NORTH_SOUTH, Direction.NORTH.toRailShape());
        assertEquals(RailShape.NORTH_SOUTH, Direction.SOUTH.toRailShape());
        assertEquals(RailShape.EAST_WEST, Direction.EAST.toRailShape());
        assertEquals(RailShape.EAST_WEST, Direction.WEST.toRailShape());
        assertEquals(RailShape.ASCENDING_EAST, Direction.ASCENDING_EAST.toRailShape());
        assertEquals(RailShape.ASCENDING_WEST, Direction.DESCENDING_EAST.toRailShape());
        assertEquals(RailShape.ASCENDING_EAST, Direction.DESCENDING_WEST.toRailShape());
        assertEquals(RailShape.ASCENDING_SOUTH, Direction.DESCENDING_NORTH.toRailShape());
        assertEquals(RailShape.ASCENDING_NORTH, Direction.DESCENDING_SOUTH.toRailShape());
        assertEquals(RailShape.NORTH_EAST, Direction.NORTH_EAST.toRailShape());

        assertEquals(Direction.SOUTH, Direction.fromRailShape(RailShape.NORTH_SOUTH));
        assertEquals(Direction.EAST, Direction.fromRailShape(RailShape.EAST_WEST));
        assertEquals(Direction.ASCENDING_NORTH, Direction.fromRailShape(RailShape.ASCENDING_NORTH));
        assertEquals(Direction.SOUTH_WEST, Direction.fromRailShape(RailShape.SOUTH_WEST));
        assertNull(Direction.fromRailShape(null));

        for (RailShape shape : RailShape.values()) {
            assertEquals(shape, RailShape.fromLegacyData(shape.legacyData()));
            assertEquals(shape, RailShape.fromName(shape.name()));
        }
        assertNull(RailShape.fromLegacyData(-1));
        assertNull(RailShape.fromLegacyData(10));
        assertNull(RailShape.fromName("UNKNOWN"));

        assertTrue(Direction.NORTH.isCardinal());
        assertTrue(Direction.NORTH_EAST.isDiagonal());
        assertTrue(Direction.ASCENDING_SOUTH.isAscending());
        assertTrue(Direction.DESCENDING_WEST.isDescending());
    }
}
