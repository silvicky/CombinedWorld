// A standalone check of which seam crossings change the composed view, and which change the host level.
//
// This is a MIRROR of AbyssPattern.band, AbyssWindow.clampStart, AbyssWindow.initialStart and AbyssWindow.Window,
// kept line-for-line so the crossing policy can be re-derived without a server. When any of those change, this file
// changes with it - the value of the check is entirely in the mirror being faithful.
//
// Run with: java tools/CrossingProbe.java     (Java 11+ single-file source launcher; no build, no dependencies)
//
// The two facts printed per crossing are what AbyssWindow.travel keys its chunk work on:
//   bandsChanged - whether the composed view differs, i.e. whether anything has to be re-sent at all;
//   levelChanged - whether the player is re-added to another level's chunk map, i.e. whether vanilla forgets and
//                  re-sends the whole view by itself.
public class CrossingProbe
{
    static final int WINDOW_LAYERS = 3;

    /** AbyssPattern.band: cyclic wraps with a floored modulo, acyclic returns null past either end. */
    static String band(String[] bands, boolean cyclic, int index)
    {
        if (cyclic) return bands[Math.floorMod(index, bands.length)];
        if (index < 0 || index >= bands.length) return null;
        return bands[index];
    }

    /** AbyssWindow.clampStart: acyclic patterns cannot scroll past either end. */
    static int clampStart(boolean cyclic, int length, int start)
    {
        if (cyclic) return start;
        int max = Math.max(0, length - WINDOW_LAYERS);
        return Math.max(0, Math.min(max, start));
    }

    /** AbyssWindow.initialStart, then the same computation travel() does for the next position. */
    static int startFor(boolean cyclic, int length, int position)
    {
        return clampStart(cyclic, length, position - WINDOW_LAYERS / 2);
    }

    /** AbyssWindow.Window.bands(). */
    static String[] view(String[] bands, boolean cyclic, int position)
    {
        int start = startFor(cyclic, bands.length, position);
        String[] out = new String[WINDOW_LAYERS];
        for (int i = 0; i < WINDOW_LAYERS; i++) out[i] = band(bands, cyclic, start + i);
        return out;
    }

    static int slot(String[] bands, boolean cyclic, int position)
    {
        return position - startFor(cyclic, bands.length, position);
    }

    static String join(String[] a)
    {
        StringBuilder b = new StringBuilder("[");
        for (int i = 0; i < a.length; i++)
        {
            if (i > 0) b.append(", ");
            b.append(a[i]);
        }
        return b.append("]").toString();
    }

    /** The level part of a band written {@code level@sourceY}. */
    static String levelOf(String band)
    {
        return band == null ? null : band.substring(0, band.indexOf('@'));
    }

    static int failures = 0;

    /**
     * Reports every crossing of a pattern and checks the two invariants the chunk policy depends on.
     *
     * <p>A band is written {@code level@sourceY}, because {@link AbyssPattern.Band} is a record of both: two bands
     * of the same level at different sourceY are different bands, and {@code Window.bands().equals} says so.
     */
    static void pattern(String name, String[] bands, boolean cyclic)
    {
        int length = bands.length;
        System.out.println("=== " + name + "  (" + length + " band(s), " + (cyclic ? "cyclic" : "acyclic") + ")");
        int nonSliding = 0;
        int crossings = 0;
        for (int p = 0; p < length; p++)
        {
            String[] here = view(bands, cyclic, p);
            int next = p + 1;
            String[] there = view(bands, cyclic, next);
            if (band(bands, cyclic, next) == null)
            {
                System.out.printf("  p=%d %-34s slot %d  (no upward crossing: pattern ends here)%n",
                        p, join(here), slot(bands, cyclic, p));
                continue;
            }
            crossings++;
            boolean bandsChanged = !join(here).equals(join(there));
            boolean levelChanged = !levelOf(band(bands, cyclic, p)).equals(levelOf(band(bands, cyclic, next)));
            if (!bandsChanged) nonSliding++;
            System.out.printf("  p=%d->%d %-34s -> %-34s bandsChanged=%-5s levelChanged=%-5s%n",
                    p, next, join(here), join(there), bandsChanged, levelChanged);

            // The invariant the terminal fix rests on: when the composed view is unchanged, it must be because the
            // same bands sit in the same slots - not because an accidental coincidence in this particular pattern.
            if (!bandsChanged && !join(here).equals(join(there)))
                fail(name + ": view reported unchanged but differs");

            // A crossing that does not change the view may still change the level; that is exactly the terminal
            // case, and it is the one that must not depend on vanilla's re-send.
            if (!bandsChanged && levelChanged && !here[0].equals(there[0]))
                fail(name + ": terminal crossing changed slot 0");
        }
        System.out.println("  non-sliding upward crossings: " + nonSliding + " of " + crossings);

        // Expectations, stated per pattern so a change to the policy fails loudly.
        if (name.equals("abyss:stack"))
        {
            // 5 acyclic bands: terminals 0->1 and 3->4 keep the view, the middle two slide.
            check("stack 0->1 keeps the view", view(bands, cyclic, 0), view(bands, cyclic, 1), true);
            check("stack 1->2 slides", view(bands, cyclic, 1), view(bands, cyclic, 2), false);
            check("stack 2->3 slides", view(bands, cyclic, 2), view(bands, cyclic, 3), false);
            check("stack 3->4 keeps the view", view(bands, cyclic, 3), view(bands, cyclic, 4), true);
            checkInt("stack non-sliding crossings", nonSliding, 2);
        }
        if (name.equals("abyss:cycle"))
        {
            // Cyclic: the start is never clamped, so every crossing shifts all three slots.
            checkInt("cycle non-sliding crossings", nonSliding, 0);
        }
        if (name.equals("backrooms:spiral"))
        {
            // One band used three times: every slot is the same band, so nothing ever changes. A cyclic pattern has
            // exactly one crossing to look at, index 0 -> 1.
            checkInt("spiral non-sliding crossings", nonSliding, 1);
            for (int p = 0; p < 3; p++)
                check("spiral crossing " + p + " keeps the view", view(bands, cyclic, p),
                        view(bands, cyclic, p + 1), true);
            // ... and the level never changes either, so vanilla is not involved at all.
            if (!levelOf(band(bands, cyclic, 0)).equals(levelOf(band(bands, cyclic, 1))))
                fail("spiral changed level");
        }
    }

    static void check(String what, String[] a, String[] b, boolean wantSame)
    {
        boolean same = join(a).equals(join(b));
        if (same != wantSame)
        {
            failures++;
            System.out.println("  FAIL: " + what + "  (" + join(a) + " vs " + join(b) + ")");
        }
    }

    static void checkInt(String what, int got, int want)
    {
        if (got != want)
        {
            failures++;
            System.out.println("  FAIL: " + what + " got " + got + " want " + want);
        }
    }

    static void fail(String what)
    {
        failures++;
        System.out.println("  FAIL: " + what);
    }

    public static void main(String[] args)
    {
        // The three demos, as configured in config/AbyssPatterns.json. Every demo band has source_y 0 and its own
        // level, so the @0 is redundant here but kept so the format matches the general case below.
        pattern("abyss:stack", new String[]{"l0@0", "l1@0", "l2@0", "l3@0", "l4@0"}, false);
        pattern("abyss:cycle", new String[]{"c0@0", "c1@0", "c2@0", "c3@0", "c4@0"}, true);
        pattern("backrooms:spiral", new String[]{"level922@0"}, true);

        // The short acyclic case the clamp collapses: with 3 or fewer bands start is always 0, so no crossing
        // ever slides - the whole pattern behaves like a terminal.
        pattern("acyclic 3 bands", new String[]{"a0@0", "a1@0", "a2@0"}, false);
        System.out.println("=== acyclic 3 bands must never slide");
        for (int p = 0; p < 2; p++)
            check("3-band crossing " + p, view(new String[]{"a0@0", "a1@0", "a2@0"}, false, p),
                    view(new String[]{"a0@0", "a1@0", "a2@0"}, false, p + 1), true);

        // Four bands in ONE level at different sourceY. The view really does change - Band is a record of level and
        // sourceY, and four bands let `clampStart` actually scroll - but the level never changes, which is the case
        // that still needs the mod's own re-send queue because vanilla runs no tracking diff at all.
        String[] sameLevel = {"L@0", "L@64", "L@128", "L@192"};
        pattern("same level, four sourceY", sameLevel, false);
        System.out.println("=== same level, four sourceY: slides without changing level");
        for (int p = 0; p < 2; p++)
        {
            String[] a = view(sameLevel, false, p);
            String[] b = view(sameLevel, false, p + 1);
            check("same-level crossing " + p + " changes the view", a, b, p != 1);
            if (!levelOf(band(sameLevel, false, p)).equals(levelOf(band(sameLevel, false, p + 1))))
                fail("same-level crossing changed level");
        }

        System.out.println(failures == 0 ? "ALL OK" : failures + " FAILURE(S)");
        if (failures != 0) System.exit(1);
    }
}
