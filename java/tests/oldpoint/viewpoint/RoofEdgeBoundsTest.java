package oldpoint.viewpoint;

import java.util.List;

/** Checks tile-art bounds in the same game coordinates the cutaway shader samples. */
public final class RoofEdgeBoundsTest {
    private static final float STOREY = 2.4494896f;
    private static final float[] RECT = {0.125f, 0.25f, 0.375f, 0.5f};

    private static void check(String name, boolean value) {
        if (!value) {
            throw new AssertionError(name);
        }
        System.out.println("PASS " + name);
    }

    private static boolean close(float actual, float expected) {
        // At map coordinates above 8192, one float step is nearly 0.001 tiles.
        return Math.abs(actual - expected) < 0.002f;
    }

    private static int visits(CaptureScan scan) {
        int count = 0;
        while (!scan.done()) {
            scan.begin();
            while (scan.next()) {
                count++;
            }
            scan.finish();
        }
        return count;
    }

    public static void main(String[] args) {
        var entrance = new RoofSelection(new Object(), new Object(), null, 8018, 11240, 0, 1,
                List.of(new Layout.Rect(8017, 11230, 3, 21)), List.of());
        check("GigaMart slope scan keeps the lower trim ring",
                visits(entrance.scan(true, 1)) == 5 * 23 * 3);
        check("GigaMart model scan visits only selected roof anchors",
                visits(entrance.scan(true, 0)) == 3 * 21 * 3);
        check("whole-building scan retains the local search",
                visits(entrance.scan(false, 2)) == 25 * 25 * 3);
        // roofs_accents_01_21 uses roofs_accents_01_8 in tileDepthTextureAssignments.txt.
        // Its tileGeometry.txt box extends a whole tile north of the owning square.
        float[] west = {-0.5f, -1f, -1.5f, -0.2f, 2.45f, 0.75f};
        var edge = RoofEdges.bounds(7924, 11457, 1, STOREY, west, false, RECT, 19);
        check("west trim stays on the west edge",
                close(edge.x(), 7923.975f) && close(edge.x2(), 7924.325f));
        check("north overhang survives the tile-to-world transform",
                close(edge.y(), 11455.975f) && close(edge.y2(), 11458.275f));
        check("same-floor trim extends below the walking plane",
                close(edge.up(), STOREY - 1.025f) && close(edge.up2(), STOREY + 2.475f));
        check("atlas and texture rectangle remain unchanged",
                edge.atlas() == 19 && edge.r0() == RECT[0] && edge.r1() == RECT[1]
                        && edge.r2() == RECT[2] && edge.r3() == RECT[3]);
        var room = List.of(new Layout.Rect(7918, 11456, 6, 2));
        check("roofs_accents_01_21 remains selected on the room's east edge",
                RoofEdges.selectedIndoor(7922, 11457, room, 7924, 11457, west));
        check("one-tile border still selects trim beyond the local radius",
                RoofEdges.selectedIndoor(7905, 11457, room, 7924, 11457, west));

        var hall = List.of(new Layout.Rect(0, 0, 32, 4));
        float[] unit = {-0.5f, 0, -0.5f, 0.5f, STOREY, 0.5f};
        check("unrelated roof nine tiles from a long hall stays visible",
                !RoofEdges.selectedIndoor(0, 0, hall, 20, -10, unit));
        check("generated roof outside the hall needs evidence of overlap",
                !RoofEdges.selectedIndoor(0, 0, hall, 20, -10, null));
        check("indoor near area includes its twelve-tile corners",
                RoofEdges.selectedIndoor(0, 0, hall, 12, -12, null)
                        && !RoofEdges.selectedIndoor(0, 0, hall, 13, -12, null));
        check("mesh touching the hall boundary does not gain overlap from shader padding",
                !RoofEdges.selectedIndoor(0, 0, hall, 20, 5, west));
        float[] overhang = {-0.5f, -1f, -1.75f, -0.2f, STOREY, 0.75f};
        check("a second-ring anchor is accepted when its overhang extends into the hall",
                RoofEdges.selectedIndoor(0, 0, hall, 20, 5, overhang));

        var combined = RoofEdges.bounds(7924, 11457, 1, STOREY, west, true, RECT, 19);
        check("generated coverage keeps the full hanging trim",
                close(combined.y(), edge.y()) && close(combined.up(), edge.up())
                        && close(combined.x(), 7923.675f) && close(combined.x2(), 7925.325f)
                        && close(combined.up2(), 2 * STOREY + 0.825f));
        var fallback = RoofEdges.bounds(2, 3, 1, 0, null, true, RECT, 19);
        check("generated roof without ready tile art uses the player's floor",
                close(fallback.x(), 1.675f) && close(fallback.y(), 2.675f)
                        && close(fallback.x2(), 3.325f) && close(fallback.y2(), 4.325f)
                        && close(fallback.up(), STOREY + 1.875f) && close(fallback.up2(), 2 * STOREY + 0.825f));
        check("ordinary roof waits for existing geometry",
                RoofEdges.bounds(2, 3, 1, 0, null, false, RECT, 19) == null);

        float[] north = {-1.5f, -1f, -0.5f, 0.75f, 2.45f, -0.2f};
        var shifted = RoofEdges.bounds(-8, -3, 0, 0.125f, north, false, RECT, 19);
        check("north trim at negative coordinates retains orientation and rise",
                close(shifted.x(), -9.025f) && close(shifted.x2(), -6.725f)
                        && close(shifted.y(), -3.025f) && close(shifted.y2(), -2.675f)
                        && close(shifted.up(), -0.9f) && close(shifted.up2(), 2.6f));
        movingSelection();
    }

    private static void movingSelection() {
        Object cell = new Object(), player = new Object(), motel = new Object(), neighbour = new Object();
        var a = new Layout.Rect(0, 0, 4, 5);
        var b = new Layout.Rect(4, 0, 4, 5);
        var both = new RoofSelection(cell, player, null, 2, 1, 0, 2, List.of(a, b), List.of(motel, neighbour));
        var reordered = new RoofSelection(cell, player, null, 2, 1, 0, 2, List.of(b, a), List.of(neighbour, motel));
        var only = new RoofSelection(cell, player, null, 2, 1, 0, 2, List.of(a), List.of(motel));
        check("reordering selected buildings does not restart a scan", both.matches(reordered, 0));
        check("a wider selection reuses the complete mask, a narrower selection must filter it",
                both.covers(only) && !only.covers(both));
        check("changed ownership invalidates even identical rectangles",
                !only.matches(new RoofSelection(cell, player, null, 2, 1, 0, 2, List.of(a), List.of(neighbour)), 0));

        // Adjacent roofs with one atlas rectangle can be joined or packed into the same chunk.
        var left = RoofEdges.bounds(3, 1, 0, STOREY, null, true, RECT, 19);
        var right = RoofEdges.bounds(4, 1, 0, STOREY, null, true, RECT, 19);
        var trim = List.of(new RoofSelection.Source<>(3, 1, 1, motel, left),
                new RoofSelection.Source<>(4, 1, 1, neighbour, right));
        check("departing neighbour restores its own trim immediately",
                RoofEdges.retain(only, both, trim).equals(List.of(left)));
        check("adding a neighbour keeps existing trim while the next scan runs",
                RoofEdges.retain(both, only, trim.subList(0, 1)).equals(List.of(left)));
        check("shared unassigned trim does not guess which building remains",
                !only.retains(both, new RoofSelection.Source<>(4, 1, 1, null, right)));

        var packed = List.of(new RoofSelection.Source<>(3, 1, 1, motel, "roof"),
                new RoofSelection.Source<>(4, 1, 1, neighbour, "roof"),
                new RoofSelection.Source<>(3, 1, 2, motel, "roof"));
        var lower = new RoofSelection(cell, player, null, 2, 1, 0, 1, List.of(a), List.of(motel));
        var masks = RoofModels.retain(lower, both, packed).get("roof");
        check("same-model chunk mask loses only removed building and upper level",
                masks.size() == 1 && masks.containsValue(1L << 11));
        check("higher scan limit retains already confirmed lower pieces",
                both.retains(lower, packed.get(0)) && !both.matches(lower, 4));
        var upstairs = new RoofSelection(cell, player, null, 2, 1, 1, 2, List.of(a), List.of(motel));
        check("walking upstairs never inherits the lower selection",
                RoofModels.retain(upstairs, both, packed).isEmpty()
                        && RoofEdges.retain(upstairs, both, trim).isEmpty());
        var inside = new RoofSelection(cell, player, motel, 2, 1, 0, 2, List.of(a), null);
        var changed = new RoofSelection(cell, player, neighbour, 2, 1, 0, 2, List.of(a), null);
        var moved = new RoofSelection(cell, player, motel, 8, 1, 0, 2, List.of(a), null);
        var own = new RoofSelection.Source<>(3, 1, 1, null, left);
        check("inside and outside, distinct buildings and new worlds stay independent",
                !inside.retains(both, own) && !changed.retains(inside, own)
                        && !new RoofSelection(new Object(), player, motel, 2, 1, 0, 2, List.of(a), null)
                                .retains(inside, own));
        check("walking past the four-tile scan tolerance retains the occupied building",
                !moved.matches(inside, 4) && moved.retains(inside, own));
        check("movement does not carry an obsolete nearby roof",
                !moved.retains(inside, new RoofSelection.Source<>(-10, 1, 1, null, left)));
    }
}
