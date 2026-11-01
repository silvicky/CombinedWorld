// A standalone check of the "is this respawn point unchanged" decision, run against sequences of clicks.
//
// This is a MIRROR of the two predicates involved, taken from the 26.3 bytecode:
//
//   ServerPlayer.RespawnConfig.equals          - record equality: respawnData(dimension,pos,yaw,pitch) AND forced
//   ServerPlayer.RespawnConfig.isSamePosition  - respawnData.globalPos().equals(other.respawnData.globalPos())
//                                                i.e. dimension and block position only, ignoring yaw/pitch/forced
//
// and of how the two consumers behave:
//
//   ServerPlayer.setRespawnPosition   - messages iff sendMessage && respawn != null && !isSamePosition(current)
//   ServerPlayer.startSleepInBed      - builds the config with the player's CURRENT yaw and pitch, then calls
//                                       setRespawnPosition(config, true); it does NOT pre-check
//   RespawnAnchorBlock                - pre-checks with isSamePosition and skips the call when unchanged
//
// The question this answers: with `equals` the message repeats on every bed click (because the facing changes),
// and with `isSamePosition` it does not. Run with: java tools/RespawnProbe.java
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

public class RespawnProbe
{
    // ---- LevelData.RespawnData: a record whose globalPos() carries dimension + block, not the angles ----
    record RespawnData(String dimension, int x, int y, int z, float yaw, float pitch)
    {
        record GlobalPos(String dimension, int x, int y, int z) {}

        GlobalPos globalPos()
        {
            return new GlobalPos(dimension, x, y, z);
        }
    }

    // ---- ServerPlayer.RespawnConfig ----
    record RespawnConfig(RespawnData respawnData, boolean forced)
    {
        /** Vanilla's guard: same dimension and same block. Null is "no spawn point", which is never the same. */
        boolean isSamePosition(RespawnConfig other)
        {
            return other != null && respawnData.globalPos().equals(other.respawnData.globalPos());
        }
    }

    /** The message rule, with the comparison swapped for the one under test. */
    enum Compare { RECORD_EQUALS, SAME_POSITION }

    static int messages;

    /** ServerPlayer.setRespawnPosition, as the mod's hook implements it. */
    static RespawnConfig set(RespawnConfig current, RespawnConfig next, boolean sendMessage, Compare how)
    {
        if (next == null) return null;
        boolean same = how == Compare.RECORD_EQUALS
                ? next.equals(current)
                : next.isSamePosition(current);
        if (sendMessage && !same) messages++;
        return next;                       // the new config is stored either way, facing included
    }

    /** One bed click, exactly as startSleepInBed builds it: the player's current facing goes into the config. */
    static RespawnConfig bedClick(String dim, int x, int y, int z, float yaw, float pitch)
    {
        return new RespawnConfig(new RespawnData(dim, x, y, z, yaw, pitch), false);
    }

    /** One anchor use: yaw and pitch are literal zeros in the bytecode, and it pre-checks before calling. */
    static RespawnConfig anchorUse(RespawnConfig current, String dim, int x, int y, int z)
    {
        RespawnConfig next = new RespawnConfig(new RespawnData(dim, x, y, z, 0f, 0f), false);
        if (current != null && current.isSamePosition(next)) return current;   // vanilla skips the call
        return set(current, next, true, Compare.SAME_POSITION);
    }

    static int failures;

    static void expect(String what, int got, int want)
    {
        boolean ok = got == want;
        if (!ok) failures++;
        System.out.printf("%-62s %-4d want %-4d %s%n", what, got, want, ok ? "OK" : "FAIL");
    }

    public static void main(String[] args)
    {
        // The reported case: clicking the same bed repeatedly while looking around a little.
        List<Float> facings = new ArrayList<>(List.of(90f, 91.5f, 93f, 90f, 88.5f, 90.25f));

        messages = 0;
        RespawnConfig current = null;
        for (float yaw : facings) current = set(current, bedClick("minecraft:overworld", 10, 64, 10, yaw, 12f), true, Compare.RECORD_EQUALS);
        int withEquals = messages;
        System.out.println("bed, same block, varying facing:");
        expect("  old rule (record equals) messages", withEquals, facings.size());

        messages = 0;
        current = null;
        for (float yaw : facings) current = set(current, bedClick("minecraft:overworld", 10, 64, 10, yaw, 12f), true, Compare.SAME_POSITION);
        int withSamePos = messages;
        expect("  new rule (isSamePosition) messages", withSamePos, 1);
        // The facing is still stored, so the respawn faces where the player last looked.
        expect("  facing stored after the last click", (int) current.respawnData().yaw(), 90);

        // A different bed must still announce itself.
        messages = 0;
        current = set(current, bedClick("minecraft:overworld", 20, 64, 10, 90f, 0f), true, Compare.SAME_POSITION);
        expect("different block, same dimension messages", messages, 1);

        // The same block in a different dimension is a different place.
        messages = 0;
        current = set(current, bedClick("mymod:world_the_nether", 20, 64, 10, 90f, 0f), true, Compare.SAME_POSITION);
        expect("same block, other dimension messages", messages, 1);

        // sendMessage=false must be silent even when the point really did change: this is copyRespawnPosition
        // during a respawn, and the old group-branch code messaged there anyway.
        messages = 0;
        set(current, bedClick("mymod:world_the_nether", 30, 64, 30, 0f, 0f), false, Compare.SAME_POSITION);
        expect("changed point with sendMessage=false messages", messages, 0);

        // The anchor: constant facing, and it pre-checks, so neither rule can spam it.
        messages = 0;
        current = null;
        for (int i = 0; i < facings.size(); i++) current = anchorUse(current, "minecraft:the_nether", 5, 70, 5);
        expect("anchor, repeated use messages", messages, 1);

        // forced does not count as a change of place - vanilla's choice, mirrored.
        messages = 0;
        RespawnConfig a = new RespawnConfig(new RespawnData("d", 1, 2, 3, 0f, 0f), false);
        RespawnConfig b = new RespawnConfig(new RespawnData("d", 1, 2, 3, 45f, 30f), true);
        expect("same block, different forced and facing messages", a.isSamePosition(b) ? 1 : 0, 1);

        System.out.println(failures == 0 ? "ALL OK" : failures + " FAILURE(S)");
        if (failures != 0) System.exit(1);
    }
}
