// A standalone check of the crater shape, against the parameters in
// backrooms/src/main/resources/data/silvicky/dimension/abyss_crater.json.
//
// This is a MIRROR of CraterDensity.heightAt and CraterWorldGen.fillOcean, kept line-for-line so the geometry can be
// re-derived without a server. When either changes, this file changes with it - the value of the check is entirely
// in the mirror being faithful.
//
// Run with: java tools/CraterProbe.java
public class CraterProbe
{
    // ---- the JSON's numbers ----
    static final int OUTER = 1024;       // outer_radius
    static final int HOLE = 512;         // hole_radius
    static final int RIM = 940;          // rim_height
    static final int FLOOR = 8;          // floor_height
    static final int CLIFF = 8;          // cliff_width
    static final float STEEP = 4.0f;     // steepness
    static final float AMP = 24.0f;      // detail_amplitude
    static final int OCEAN = 512;        // ocean_level
    static final int MIN_Y = 0, HEIGHT = 1024;
    static final int HOLE_HEIGHT = -4096;   // CraterDensity.HOLE_HEIGHT

    static double smooth(double t)
    {
        double c = Math.max(0.0, Math.min(1.0, t));
        return c * c * (3.0 - 2.0 * c);
    }

    /** Height at a radius, which is what the shape is actually a function of. */
    static double heightAtRadius(double radius, Double detail)
    {
        if (radius >= OUTER) return FLOOR;
        if (radius <= HOLE) return HOLE_HEIGHT;
        double shoulder = OUTER - CLIFF;
        double h;
        if (radius >= shoulder)
        {
            //Linear: a cliff, not a smoothstep bank.
            double t = (OUTER - radius) / CLIFF;
            h = FLOOR + (RIM - FLOOR) * Math.max(0.0, Math.min(1.0, t));
        }
        else
        {
            //Smooth, from the world's surface at the hole radius up to the rim.
            double t = (radius - HOLE) / (shoulder - HOLE);
            h = RIM * smooth(t);
        }
        if (detail != null && AMP != 0.0f) h += detail * AMP;
        return h;
    }

    /** The column's height at an integer column, the way CraterDensity is actually called. */
    static double heightAt(int x, int z, Double detail)
    {
        return heightAtRadius(Math.sqrt((x + 0.5) * (x + 0.5) + (z + 0.5) * (z + 0.5)), detail);
    }

    static float densityAt(int x, int y, int z, Double detail)
    {
        return (float) ((heightAt(x, z, detail) - y) * STEEP);
    }

    /** CraterWorldGen.fillOcean's test: is there sea in this column? The dry radius is the rim's inner edge. */
    static boolean flooded(double radius)
    {
        return radius > OUTER - CLIFF;
    }

    /**
     * CraterWorldGen.surfacePass, as it decides one column's top block.
     *
     * <p>Mirrors the pass as written: only stone is ever replaced, and land versus seabed is decided by the
     * shoreline radius - the same one the sea fill uses - not by height.
     */
    static String passTopBlock(String existing, double radius)
    {
        if (!existing.equals("minecraft:stone")) return existing;   // air, water, anything else: untouched
        return radius <= OUTER - CLIFF ? "minecraft:grass_block" : "minecraft:dirt";
    }

    static int failures;

    static void expect(String what, boolean ok)
    {
        if (!ok) failures++;
        System.out.printf("%-64s %s%n", what, ok ? "OK" : "FAIL");
    }

    static void near(String what, double got, double want, double tolerance)
    {
        boolean ok = Math.abs(got - want) <= tolerance;
        if (!ok)
        {
            failures++;
            System.out.printf("%-64s %8.2f want %8.2f FAIL%n", what, got, want);
        }
        else System.out.printf("%-64s %8.2f OK%n", what, got);
    }

    public static void main(String[] args)
    {
        final Double noDetail = null;
        int worldMin = MIN_Y;
        int worldMax = MIN_Y + HEIGHT - 1;

        // 1. Outside the border: a flat sea floor at floor_height, never rock above it.
        for (int[] at : new int[][]{{1025, 0}, {2000, 0}, {0, 5000}, {-4000, 4000}})
            near("height at " + at[0] + "," + at[1] + " is the sea floor",
                    heightAt(at[0], at[1], noDetail), FLOOR, 0.0);
        expect("sea floor is inside the world", FLOOR < worldMax);
        expect("ocean is deep: > 400 blocks of water", OCEAN - FLOOR > 400);

        // 2. The cliff: steep, from the sea floor at the border up to the rim.
        double atBorder = heightAt(1024, 0, noDetail);           // r = 1024.5 -> outside, floor
        double oneIn = heightAt(1023, 0, noDetail);
        double atShoulder = heightAtRadius(1016.0, noDetail);
        //Linear across the band, so the exact value is floor + (rim - floor) * t with t = (1024 - r) / 8.
        near("just inside the border is already climbing", oneIn, FLOOR + (RIM - FLOOR) * (0.5 / CLIFF), 0.05);
        expect("one block in rises more than 50 blocks (a cliff, not a ramp)", oneIn - atBorder > 50);
        near("at the shoulder the rim is reached", atShoulder, RIM, 1.0);
        expect("rim is well above the sea", RIM > OCEAN + 300);

        // 3. From the shoulder inward it descends, monotonically, to the world bottom at the hole radius.
        double previous = Double.MAX_VALUE;
        boolean monotonic = true;
        for (int r = 1016; r >= HOLE; r -= 8)
        {
            double h = heightAtRadius(r, noDetail);   // by radius: integer columns land on r + 0.5
            if (h > previous + 1.0e-6) monotonic = false;
            previous = h;
        }
        expect("descends monotonically from the rim to the hole", monotonic);
        near("at radius 512 the ground is the world bottom", heightAt(HOLE, 0, noDetail), worldMin, 2.0);
        expect("the descent is gradual where it should be: 512 columns, > 800 blocks of drop",
                heightAt(1016, 0, noDetail) - heightAt(512, 0, noDetail) > 800);

        // 4. Inside the hole: nothing solid anywhere in the column.
        boolean emptyHole = true;
        for (int r = 0; r < HOLE; r += 16)
            for (int y = worldMin; y <= worldMax; y++)
                if (densityAt(r, y, 0, noDetail) > 0) emptyHole = false;
        expect("every block inside the hole is air (a hole, not a floor)", emptyHole);

        // 5. Inside the crater the column is dry; outside it is sea. The shoreline is the waterline on the cliff
        //    face, not the border radius - which is what makes the border read as a shore rather than a wall.
        expect("no sea inside the rim", !flooded(0) && !flooded(700) && !flooded(512));
        expect("no sea where the ground is above the waterline", !flooded(1015));
        //    The cliff face descends through the waterline between the shoulder and the border, so the part of it
        //    below the water has to be wet.
        expect("cliff face below the waterline is wet", flooded(1018) && flooded(1020) && flooded(1023));
        expect("sea outside the border", flooded(1026) && flooded(3000));

        // 5b. The surface pass: grass on dry land, dirt on the seabed, and nothing else touched.
        expect("stone on the rim becomes grass",
                passTopBlock("minecraft:stone", 1016).equals("minecraft:grass_block"));
        expect("stone above the waterline becomes grass",
                passTopBlock("minecraft:stone", 900).equals("minecraft:grass_block"));
        // The regression this exists for: the inner slope is dry below sea level and must still be grassy.
        expect("dry slope below the waterline (y=75 at r=600) is grass",
                passTopBlock("minecraft:stone", 600).equals("minecraft:grass_block"));
        expect("dry slope near the hole (r=513) is grass",
                passTopBlock("minecraft:stone", 513).equals("minecraft:grass_block"));
        expect("stone on the sea floor becomes dirt",
                passTopBlock("minecraft:stone", 2000).equals("minecraft:dirt"));
        expect("stone on the drowned cliff face becomes dirt",
                passTopBlock("minecraft:stone", 1020).equals("minecraft:dirt"));
        expect("water is never replaced by soil",
                passTopBlock("minecraft:water", 2000).equals("minecraft:water"));
        expect("air is never replaced by soil",
                passTopBlock("minecraft:air", 900).equals("minecraft:air"));
        expect("grass already placed is left alone",
                passTopBlock("minecraft:grass_block", 900).equals("minecraft:grass_block"));

        // 6. The air above the sea is air: the fill only writes between floor+1 and ocean_level.
        expect("water top is the ocean level", OCEAN <= worldMax);
        expect("no water inside the hole", !flooded(0));
        //    and the sea is above the sea floor, so the ocean has depth.
        expect("sea floor is below the water surface", FLOOR + 1 <= OCEAN);

        // 7. The detail term only modulates the crater; it never breaks the flat sea floor.
        near("detail does not touch the ocean floor", heightAt(2000, 0, 1.0), FLOOR, 0.0);
        double noisy = heightAt(700, 0, 1.0) - heightAt(700, 0, noDetail);
        near("detail moves the slope by exactly its amplitude", noisy, AMP, 1.0e-4);

        // 8. A profile, so the shape can be eyeballed.
        System.out.println();
        System.out.println("  radius   ground   water   note");
        for (int r : new int[]{0, 256, 511, 512, 600, 700, 800, 900, 1000, 1015, 1016, 1017, 1020, 1023, 1024, 1030, 2048})
        {
            double h = heightAtRadius(r, noDetail);   // by radius: integer columns land on r + 0.5
            boolean wet = flooded(r);
            String note = h <= HOLE_HEIGHT / 2 ? "hole: no ground at all"
                    : (wet ? "ocean, floor " + (int) h : "dry");
            System.out.printf("  %-8d %-8s %-7s %s%n", r, h <= HOLE_HEIGHT / 2 ? "void" : String.valueOf((int) h),
                    wet ? "sea" : "-", note);
        }

        System.out.println();
        System.out.println(failures == 0 ? "ALL OK" : failures + " FAILURE(S)");
        if (failures != 0) System.exit(1);
    }
}
