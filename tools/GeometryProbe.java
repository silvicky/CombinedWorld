// A standalone check of AbyssGeometry: the band/window heights, the window's min_y, the section counts, and the
// dimension type name a pattern is announced with.
//
// This is a MIRROR of AbyssGeometry, kept line-for-line so the arithmetic can be re-derived without a server. When
// the record changes, this file changes with it - the value of the check is entirely in the mirror being faithful.
//
// Run with: java tools/GeometryProbe.java     (Java 11+ single-file source launcher)
public class GeometryProbe
{
    // ---- AbyssGeometry constants ----
    static final int LAYERS = 3;
    static final int MAX_TOP = 2032;
    static final int MIN_BOTTOM = -2032;
    static final int MIN_BAND_HEIGHT = 32;
    static final int SECTION = 16;

    record Geometry(int bandHeight, int minY)
    {
        int windowHeight(){ return bandHeight * LAYERS; }
        int sectionsPerBand(){ return bandHeight / SECTION; }
        int windowSections(){ return windowHeight() / SECTION; }
        int slotOffset(int slot, int sourceY){ return minY + slot * bandHeight - sourceY; }
        String windowType()
        {
            return bandHeight == 64 ? "silvicky:abyss_window" : "silvicky:abyss_window_" + bandHeight;
        }
    }

    /** AbyssGeometry.of: place the window as high as the limit allows. */
    static Geometry of(int bandHeight)
    {
        require(bandHeight > 0 && bandHeight % SECTION == 0,
                "band height " + bandHeight + " is not a positive multiple of 16");
        require(bandHeight >= MIN_BAND_HEIGHT, "band height " + bandHeight + " is below the minimum");
        int window = bandHeight * LAYERS;
        int minY = 0;
        if (window > MAX_TOP)
        {
            int below = window - MAX_TOP;
            minY = -(Math.floorDiv(below + SECTION - 1, SECTION) * SECTION);
        }
        require(minY + window <= MAX_TOP, "window does not fit above");
        require(minY >= MIN_BOTTOM, "window " + window + " tall would start at " + minY + ", below " + MIN_BOTTOM);
        return new Geometry(bandHeight, minY);
    }

    /** AbyssGeometry.maxBandHeight. */
    static int maxBandHeight()
    {
        return (MAX_TOP - MIN_BOTTOM) / LAYERS / SECTION * SECTION;
    }

    static void require(boolean ok, String message)
    {
        if (!ok) throw new IllegalArgumentException(message);
    }

    static int failures = 0;

    static void eq(String what, long got, long want)
    {
        boolean ok = got == want;
        if (!ok) failures++;
        System.out.printf("%-46s %-6d want %-6d %s%n", what, got, want, ok ? "OK" : "FAIL");
    }

    static void eq(String what, String got, String want)
    {
        boolean ok = got.equals(want);
        if (!ok) failures++;
        System.out.printf("%-46s %-26s want %-26s %s%n", what, got, want, ok ? "OK" : "FAIL");
    }

    static void rejected(String what, int bandHeight)
    {
        try
        {
            of(bandHeight);
            failures++;
            System.out.printf("%-46s accepted, want rejected                      FAIL%n", what);
        }
        catch (IllegalArgumentException e)
        {
            System.out.printf("%-46s rejected: %-30s OK%n", what, e.getMessage());
        }
    }

    public static void main(String[] args)
    {
        // --- the height every world used before this change: nothing may move ---
        Geometry g64 = of(64);
        eq("64: min_y", g64.minY(), 0);
        eq("64: window height", g64.windowHeight(), 192);
        eq("64: sections per band", g64.sectionsPerBand(), 4);
        eq("64: window sections", g64.windowSections(), 12);
        eq("64: type", g64.windowType(), "silvicky:abyss_window");
        // The offset formula, against the values the old constants produced.
        eq("64: slot 0, sourceY 0", g64.slotOffset(0, 0), 0);
        eq("64: slot 1, sourceY 0", g64.slotOffset(1, 0), 64);
        eq("64: slot 2, sourceY 0", g64.slotOffset(2, 0), 128);
        eq("64: slot 1, sourceY 64", g64.slotOffset(1, 64), 0);

        // --- the abyss: 1024-tall bands ---
        Geometry g1024 = of(1024);
        eq("1024: window height", g1024.windowHeight(), 3072);
        eq("1024: window fits under the cap", g1024.minY() + g1024.windowHeight() <= MAX_TOP ? 1 : 0, 1);
        eq("1024: min_y is a multiple of 16", g1024.minY() % SECTION == 0 ? 1 : 0, 1);
        eq("1024: min_y", g1024.minY(), -1040);
        eq("1024: sections per band", g1024.sectionsPerBand(), 64);
        eq("1024: window sections", g1024.windowSections(), 192);
        eq("1024: type", g1024.windowType(), "silvicky:abyss_window_1024");
        // The middle band must still sit under the player: a server y of 0 in the middle slot maps to minY + band.
        eq("1024: slot 1, sourceY 0", g1024.slotOffset(1, 0), -16);
        eq("1024: slot 0, sourceY 0", g1024.slotOffset(0, 0), -1040);
        eq("1024: slot 2, sourceY 0", g1024.slotOffset(2, 0), 1008);
        // Three bands tile the window exactly, with no gap and no overlap.
        eq("1024: slot 2 top = window top",
                g1024.slotOffset(2, 0) + 1024, g1024.minY() + g1024.windowHeight());

        // --- other admissible heights ---
        for (int h : new int[]{32, 48, 96, 128, 256, 512, 640, 672, 1024})
        {
            Geometry g = of(h);
            eq(h + ": sections per band x 3 = window sections",
                    (long) g.sectionsPerBand() * LAYERS, g.windowSections());
            eq(h + ": fits under the cap", g.minY() + g.windowHeight() <= MAX_TOP ? 1 : 0, 1);
            eq(h + ": starts above the floor", g.minY() >= MIN_BOTTOM ? 1 : 0, 1);
            eq(h + ": min_y multiple of 16", g.minY() % SECTION == 0 ? 1 : 0, 1);
        }

        // --- the tallest band that fits, and one step past it ---
        eq("max band height", maxBandHeight(), 1344);
        Geometry tallest = of(maxBandHeight());
        eq("1344: min_y", tallest.minY(), -2000);
        eq("1344: top at the cap", tallest.minY() + tallest.windowHeight(), MAX_TOP);
        eq("1344: bottom at the floor", tallest.minY(), MIN_BOTTOM + 32);

        // --- rejected ---
        rejected("100 is not a multiple of 16", 100);
        rejected("16 leaves no room to stand", 16);
        rejected("2048 bands need a 6144 window", 2048);
        rejected("1360 is past the tallest that fits", 1360);
        rejected("0", 0);
        rejected("negative", -64);

        System.out.println(failures == 0 ? "ALL OK" : failures + " FAILURE(S)");
        if (failures != 0) System.exit(1);
    }
}
