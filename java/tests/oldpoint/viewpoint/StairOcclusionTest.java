package oldpoint.viewpoint;

import zombie.iso.SpriteDetails.IsoObjectType;

/** Geometry checks using the heights and orientations of the native three-piece staircase. */
public final class StairOcclusionTest {
    private static final float STOREY = 2.4494896f;

    private StairOcclusionTest() {}

    public static void main(String[] args) {
        if (!StairOcclusion.riding(0.82f, 0.82f) || !StairOcclusion.riding(-0.31f, -0.20f)
                || !StairOcclusion.riding(0.06f, 0.01f) || StairOcclusion.riding(0, 0.96f)) {
            throw new AssertionError("walk surface and ground below stairs must stay distinct");
        }
        var underneath = new Layout.Sight(1.1f, 1.5f, 0.8f, 31.1f, 31.5f, 25.3f, 0);
        Layout.Sight diagonal = new Layout.Sight(0.5f, 0.5f, 0.8f, 30.5f, 30.5f, 25.3f, 0);
        var top = new ObjectBounds(1, 1, 1.74f, 2, 2, STOREY);
        var middle = new ObjectBounds(1, 1, 0.96f, 2, 2, 1.63f);
        var bottom = new ObjectBounds(1, 1, 0.14f, 2, 2, 0.82f);
        check(true, underneath, IsoObjectType.stairsTW, top, "same square under top tread");
        check(true, diagonal, IsoObjectType.stairsTW, top, "west head");
        check(true, diagonal, IsoObjectType.stairsTN, top, "north head");
        check(true, diagonal, IsoObjectType.stairsMW, middle, "west torso");
        check(true, diagonal, IsoObjectType.stairsMN, middle, "north torso");
        check(false, diagonal, IsoObjectType.stairsBW, bottom, "west legs only");
        check(false, diagonal, IsoObjectType.stairsBN, bottom, "north legs only");
        check(false, diagonal, IsoObjectType.normal, top, "post or railing on the same square");
        check(false, diagonal, IsoObjectType.stairsTW, new ObjectBounds(-1, -1, 1.74f, 0, 0, STOREY),
                "behind player");
        check(false, diagonal, IsoObjectType.stairsTN, new ObjectBounds(0, 2, 1.74f, 1, 3, STOREY),
                "to the side");
        check(false, diagonal, IsoObjectType.stairsTW, new ObjectBounds(4, 4, 1.74f, 5, 5, STOREY),
                "view already above stairs");
        check(false, diagonal, IsoObjectType.stairsTN, new ObjectBounds(1, 1, 1.74f, 1, 2, STOREY),
                "empty mesh");

        // At this steep pitch the near edge intersects only when the highest tread is nearest.
        Layout.Sight east = new Layout.Sight(0.5f, 1.5f, 0.8f, 100.5f, 1.5f, 440.8f, 0);
        Layout.Sight west = new Layout.Sight(2.5f, 1.5f, 0.8f, -97.5f, 1.5f, 440.8f, 0);
        Layout.Sight south = new Layout.Sight(1.5f, 0.5f, 0.8f, 1.5f, 100.5f, 440.8f, 0);
        Layout.Sight north = new Layout.Sight(1.5f, 2.5f, 0.8f, 1.5f, -97.5f, 440.8f, 0);
        check(true, east, IsoObjectType.stairsTW, top, "west high edge");
        check(false, west, IsoObjectType.stairsTW, top, "west low edge clears head");
        check(true, south, IsoObjectType.stairsTN, top, "north high edge");
        check(false, north, IsoObjectType.stairsTN, top, "north low edge clears head");

        Layout.Sight close = new Layout.Sight(0.5f, 0.5f, 0.8f, 0.9f, 0.9f, 2.2f, 0);
        check(false, close, IsoObjectType.stairsTN, top, "behind camera");
        Layout.Sight basement = new Layout.Sight(7924.5f, 11457.5f, 0.8f - STOREY,
                7954.5f, 11487.5f, 25.3f - STOREY, -1);
        check(true, basement, IsoObjectType.stairsTW,
                new ObjectBounds(7925, 11458, 1.74f - STOREY, 7926, 11459, 0), "basement and world offset");
        System.out.println("PASS stair treads, placement below and on stairs, supports and camera angles");
    }

    private static void check(boolean expected, Layout.Sight eye, IsoObjectType type, ObjectBounds b, String name) {
        if (StairOcclusion.blocks(eye, type, b) != expected) {
            throw new AssertionError(name);
        }
    }
}
