// A standalone check of the respawn search in AbyssWindow, run against the geometry the demo bands actually generate.
//
// This is a MIRROR of AbyssWindow.respawnPosition / bandContaining / nearestBand / standingSpot / standableFrom /
// freeSpot / standable / fits, kept line-for-line so it can be re-derived against a real level without a server.
// A previous version of this file dropped a loop guard and passed inputs the real code fails on, so when the Java
// changes, this file changes with it - the value of the check is entirely in the mirror being faithful.
//
// Run with: java tools/SpawnProbe.java     (Java 11+ single-file source launcher; no build, no dependencies)
//
// The dimensions of a band slice are fixed by AbyssWindow.BAND_HEIGHT = 64, WINDOW_MIN_Y = 0.
public class SpawnProbe
{
    // ---- AbyssWindow constants ----
    static final int BAND_HEIGHT = 64;
    static final int RADIUS = 8;                 // AbyssWindow.RESPAWN_SEARCH_RADIUS

    // ---- A level, as much of one as the search needs. dx/dz are offsets from the respawn column, in blocks. ----
    interface World
    {
        boolean solid(int dx, int dz, int y);
        boolean loaded(int dx, int dz);
        default boolean fluid(int dx, int dz, int y){ return false; }
    }

    /** AbyssLayerRule: floor solid 0..3 (surface at 3), ceiling solid 60..63, air between. */
    static World demo()
    {
        return new World()
        {
            public boolean solid(int dx, int dz, int y){ return y <= 3 || y >= 60; }
            public boolean loaded(int dx, int dz){ return true; }
        };
    }
    /**
     * AbyssLayerRule.column: a pillar fills 4..59 and carries a light at 59, so the column is solid 0..63 and the
     * only standable place near it is the floor of a neighbouring column.
     */
    static World pillar()
    {
        return new World()
        {
            public boolean solid(int dx, int dz, int y){ return Math.abs(dx) == 0 && Math.abs(dz) == 0 || y <= 3 || y >= 60; }
            public boolean loaded(int dx, int dz){ return true; }
        };
    }
    /** A shaft chunk: no geometry at all inside shaftRadius blocks. AbyssDecayRule makes this 8 chunks wide. */
    static World shaft(int shaftRadius)
    {
        return new World()
        {
            public boolean solid(int dx, int dz, int y)
            {
                if (Math.abs(dx) <= shaftRadius && Math.abs(dz) <= shaftRadius) return false;
                return y <= 3 || y >= 60;
            }
            public boolean loaded(int dx, int dz){ return true; }
        };
    }
    /** No floor, and lava where it would be: free, but not somewhere to put a player. */
    static World lava()
    {
        return new World()
        {
            public boolean solid(int dx, int dz, int y){ return y >= 60; }
            public boolean loaded(int dx, int dz){ return true; }
            public boolean fluid(int dx, int dz, int y){ return y <= 3; }
        };
    }
    /** Nothing is loaded and everything is solid: the case that must still not leave an out-of-slice position. */
    static World unprobeable()
    {
        return new World()
        {
            public boolean solid(int dx, int dz, int y){ return true; }
            public boolean loaded(int dx, int dz){ return false; }
        };
    }
    /** Two slices of one level with a gap between, to check that the death hint does not steal a good bed. */
    static World twoSlices()
    {
        return new World()
        {
            // slice A 0..63: floor 0..3 / ceiling 60..63; slice B 128..191: floor 128..131 / ceiling 188..191
            public boolean solid(int dx, int dz, int y)
            {
                if (y <= 3 || y >= 60 && y <= 63) return true;
                if (y >= 128 && y <= 131) return true;
                if (y >= 188) return true;
                return false;
            }
            public boolean loaded(int dx, int dz){ return true; }
        };
    }

    // ---- the algorithm ----

    static boolean fits(World w, int dx, int dz, int y)
    {
        return !w.solid(dx, dz, y) && !w.solid(dx, dz, y + 1)
                && !w.fluid(dx, dz, y) && !w.fluid(dx, dz, y + 1);
    }
    static boolean standable(World w, int dx, int dz, int y)
    {
        return fits(w, dx, dz, y) && w.solid(dx, dz, y - 1);
    }

    static Integer standableFrom(World w, int dx, int dz, int from, int step, int minY, int top)
    {
        int at = from;
        while (at >= minY && at <= top)
        {
            if (standable(w, dx, dz, at)) return at;
            at += step;
        }
        return null;
    }

    static Integer standingSpot(World w, int startY, int minY, int top)
    {
        int start = Math.max(minY, Math.min(top, startY));
        for (int radius = 0; radius <= RADIUS; radius++)
            for (int dx = -radius; dx <= radius; dx++)
                for (int dz = -radius; dz <= radius; dz++)
                {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != radius) continue;
                    // the player's own column loads on demand; neighbours are only looked at if already there
                    if (radius > 0 && !w.loaded(dx, dz)) continue;
                    Integer down = standableFrom(w, dx, dz, start, -1, minY, top);
                    if (down != null) return down;
                    Integer up = standableFrom(w, dx, dz, start + 1, 1, minY, top);
                    if (up != null) return up;
                }
        return null;
    }

    static Integer freeSpot(World w, int startY, int minY, int top)
    {
        int start = Math.max(minY, Math.min(top, startY));
        for (int at = start; at >= minY; at--) if (fits(w, 0, 0, at)) return at;
        for (int at = start + 1; at <= top; at++) if (fits(w, 0, 0, at)) return at;
        return null;
    }

    /** Band slices of one level, as (minY, top). */
    static int[][] bands = {{0, 63}};

    static Integer bandContaining(int y)
    {
        for (int[] b : bands) if (y >= b[0] && y <= b[1]) return b[0];
        return null;
    }
    static int[] nearestBand(int y)
    {
        int[] best = null;
        long bestDistance = Long.MAX_VALUE;
        for (int[] b : bands)
        {
            long distance = y < b[0] ? (long) b[0] - y : y > b[1] ? (long) y - b[1] : 0;
            if (distance < bestDistance) { bestDistance = distance; best = b; }
        }
        return best;
    }

    /**
     * AbyssWindow.respawnPosition. Returns the chosen Y, or null for "leave the position alone".
     * `death` is {dx, dz, y} of the place the player died, or null when the caller does not know it.
     */
    static Integer respawn(World w, int y, int[] death, StringBuilder why)
    {
        // `top` is the highest feet block; the helpers below never subtract again, and the Java does not either.
        Integer dyingSource = death != null ? bandContaining(death[2]) : null;
        Integer containingSource = bandContaining(y);
        int[] band = dyingSource != null ? find(dyingSource)
                : containingSource != null ? find(containingSource)
                : nearestBand(death != null ? death[2] : y);
        if (band == null) { why.append("not a band level"); return null; }
        int minY = band[0], maxY = band[1];
        int top = maxY - 1;

        if (y >= minY && y <= top && standable(w, 0, 0, y)) { why.append("kept (standable in slice)"); return null; }

        Integer t = standingSpot(w, y, minY, top);
        if (t != null) { why.append("stood"); return t; }
        if (death != null && death[2] >= minY && death[2] <= top && standable(w, death[0], death[1], death[2]))
        { why.append("death spot"); return death[2]; }
        t = freeSpot(w, y, minY, top);
        if (t != null) { why.append("no floor -> free"); return t; }
        int clamped = Math.max(minY, Math.min(top, y));
        if (clamped == y) { why.append("nothing probeable, already in slice -> kept"); return null; }
        why.append("nothing probeable -> clamped");
        return clamped;
    }
    static int[] at(int dx, int dz, int y){ return new int[]{dx, dz, y}; }
    static int[] find(int source){ for (int[] b : bands) if (b[0] == source) return b; return null; }

    // ---- the checks ----

    static int failures = 0;
    static void check(String what, Integer got, Integer want, StringBuilder why)
    {
        boolean ok = got == null ? want == null : got.equals(want);
        if (!ok) failures++;
        System.out.printf("%-52s y=%-7s want %-7s %-4s [%s]%n", what,
                got == null ? "(kept)" : got, want == null ? "(kept)" : want, ok ? "OK" : "FAIL", why);
    }
    static void fail(String what)
    {
        failures++;
        System.out.println("FAIL: " + what);
    }

    public static void main(String[] args)
    {
        bands = new int[][]{{0, 63}};
        StringBuilder why;

        // The reported bug: a respawn Y at or above the band's ceiling, which is what the overworld's spawn gives.
        for (int y : new int[]{64, 63, 100, 1000})
        {
            why = new StringBuilder();
            check("demo band, respawn y=" + y, respawn(demo(), y, null, why), 4, why);
        }
        // In-slice but mid-air: must reach the floor, not spawn in the air and fall the band's height.
        for (int y : new int[]{30, 59, 5})
        {
            why = new StringBuilder();
            check("demo band, mid-air y=" + y, respawn(demo(), y, null, why), 4, why);
        }
        // Already standing on the floor: left exactly alone.
        why = new StringBuilder();
        check("demo band, y=4 (already stands)", respawn(demo(), 4, null, why), null, why);
        // The feet may not be at 63: the head would be outside the slice.
        why = new StringBuilder();
        Integer atTop = respawn(demo(), 63, null, why);
        if (atTop != null && atTop == 63) fail("feet left at maxY, head outside the slice");

        // Below the slice (-64 side).
        for (int y : new int[]{-1, -30, -64})
        {
            why = new StringBuilder();
            check("demo band, below y=" + y, respawn(demo(), y, null, why), 4, why);
        }

        // A pillar column: solid 0..63, so the answer comes from a neighbouring column's floor.
        why = new StringBuilder();
        check("pillar column, y=64", respawn(pillar(), 64, null, why), 4, why);

        // Lava where the floor would be: never taken as a floor.
        why = new StringBuilder();
        Integer lava = respawn(lava(), 64, null, why);
        if (lava != null && lava <= 3) fail("respawned into lava");
        check("lava floor is not a floor", lava, 58, why);

        // The shaft: nothing standable within the radius, so the place the player died is used - another column.
        why = new StringBuilder();
        check("shaft, death spot used", respawn(shaft(20), 64, at(30, 30, 4), why), 4, why);
        if (!why.toString().contains("death spot")) fail("expected the death-spot fallback");

        // The shaft with no standable death spot (they fell through it): a free block, inside the slice.
        why = new StringBuilder();
        Integer free = respawn(shaft(20), 64, at(0, 0, 62), why);
        check("shaft, death spot is air -> free", free, 62, why);
        if (free == null || free < 0 || free > 63) fail("free spot outside the slice");

        // Nothing probed at all, and the requested Y outside the slice: must be clamped into the slice, never left
        // alone, and never with the feet at the very top (the head would be outside).
        why = new StringBuilder();
        check("unprobeable column, y=64 -> clamp", respawn(unprobeable(), 64, null, why), 62, why);
        if (!why.toString().contains("clamped")) fail("expected the clamp fallback");

        // Nothing probed, requested Y already inside the slice: leaving it alone cannot cause a crossing.
        why = new StringBuilder();
        check("unprobeable column, y=30 -> kept", respawn(unprobeable(), 30, null, why), null, why);

        // A level used twice in one pattern. The mod's convention is that a player returns to the band they died in, so
        // a death inside this level decides the slice even when the borrowed position falls inside another one.
        bands = new int[][]{{0, 63}, {128, 191}};
        why = new StringBuilder();
        check("two slices: death in A wins over a borrowed y in B", respawn(twoSlices(), 132, at(0, 0, 4), why), 4, why);
        why = new StringBuilder();
        check("two slices: borrowed y=100 -> death slice B", respawn(twoSlices(), 100, at(0, 0, 132), why), 132, why);
        // No death hint (the respawn level is not the death level): the borrowed Y is all there is. y=132 stands on
        // slice B's own floor, so it is a position someone chose and is left alone.
        why = new StringBuilder();
        check("two slices: no hint, y=132 stands -> kept", respawn(twoSlices(), 132, null, why), null, why);
        why = new StringBuilder();
        check("two slices: no hint, y=150 mid-air -> B floor", respawn(twoSlices(), 150, null, why), 132, why);
        // The same level twice with a gap: a Y in the gap goes to the nearer slice, never stays in the gap.
        why = new StringBuilder();
        Integer gap = respawn(twoSlices(), 100, null, why);
        if (gap != null && gap > 63 && gap < 128) fail("landed in the gap between slices");
        check("two slices: y in the gap -> a slice", gap, 132, why);
        bands = new int[][]{{0, 63}};

        System.out.println(failures == 0 ? "ALL OK" : failures + " FAILURE(S)");
        if (failures != 0) System.exit(1);
    }
}
