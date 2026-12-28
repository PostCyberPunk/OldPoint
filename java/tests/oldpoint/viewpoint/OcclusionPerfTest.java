package oldpoint.viewpoint;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import oldpoint.viewpoint.OcclusionSnapshot.Fading;
import oldpoint.viewpoint.OcclusionSnapshot.Wall;

/** Checks buffer reuse separately from per-program uniform invalidation. No GL context required. */
public final class OcclusionPerfTest {
    private static void check(String name, boolean value) {
        if (!value) {
            throw new AssertionError(name);
        }
        System.out.println("PASS " + name);
    }

    private static OcclusionSnapshot snapshot(
            List<Layout.Rect> rooms,
            List<Fading> walls,
            List<RoofEdges.Bounds> roofs,
            List<OpeningFade.Instance> openings,
            TreeClearing.Selection trees) {
        return snapshot(rooms, walls, roofs, openings, trees, List.of());
    }

    private static OcclusionSnapshot snapshot(
            List<Layout.Rect> rooms, List<Fading> walls, List<RoofEdges.Bounds> roofs,
            List<OpeningFade.Instance> openings, TreeClearing.Selection trees, List<NativeRooms.Shade> shades) {
        return new OcclusionSnapshot(
                0, 0, 0, List.of(), List.copyOf(rooms), false, true,
                List.copyOf(walls), roofs, List.of(), new OpeningFade.Capture(openings, Map.of()),
                trees, shades, trees.floor(), 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, null);
    }

    private static float[] index(CutawayData.Data data) {
        return Arrays.copyOfRange(data.values(), data.spatial() * 4, data.shades() * 4);
    }

    private static void atlasIdentity(TreeClearing.Selection trees) {
        // Tiles2x.pack: roofs_accents_01_21 at (789,571), 72 by 69 with a half-pixel inset.
        float[] rect = {789.5f / 1024, 571.5f / 1024, 860.5f / 1024, 639.5f / 1024};
        int[] codes = {50527, 36575, 55071, 40927};
        var edge = RoofEdges.bounds(7924, 11457, 1, 2.4494896f, null, true, rect, 19);
        var art = new OpeningFade.Art(rect[0], rect[1], rect[2], rect[3]);
        var tile = new OpeningFade.Instance(-21, 7924, 11457, 2.45f,
                new ObjectBounds(7924, 11456, 1, 7925, 11459, 5), art, 1);
        var data = OcclusionRules.forSnapshot(snapshot(List.of(), List.of(), List.of(edge), List.of(tile), trees));
        for (int i = 0; i < 4; i++) {
            float vertex = codes[i] / 65535f;
            check("packed tile and roof match VP attribute " + i,
                    Math.abs(vertex - rect[i]) > 0.000002f
                            && data.values()[data.roofs() * 4 + i] == codes[i]
                            && data.values()[12 + i] == codes[i]);
        }
        int bucket = (-21 * 73856093 ^ codes[0] * 19349663 ^ codes[1] * 83492791
                ^ codes[2] * 49979687 ^ codes[3] * 86028121) & 255;
        check("opening hash uses the same codes as the vertex shader",
                data.values()[(data.lookup() + bucket) * 4 + 1] == 1);
        for (int i = 0; i <= 65535; i++) {
            if (CutawayData.atlasCode(i / 65535f) != i) {
                throw new AssertionError("Lost atlas coordinate " + i);
            }
        }
        check("atlas endpoints clamp and distinct texels remain distinct",
                CutawayData.atlasCode(-1) == 0 && CutawayData.atlasCode(2) == 65535
                        && CutawayData.atlasCode(rect[0] + 1f / 1024) != codes[0]);
    }

    public static void main(String[] args) {
        var a = new CutawayData.Samplers(10);
        var b = new CutawayData.Samplers(20);
        float[] cells = {1, 0, 0, 11, 0, 7, 1, 6};
        var trees = new TreeClearing.Selection(1, 2, 2, 1, 0, cells, Map.of());
        var walls = List.of(new Fading(new Wall(1, 1, 0, 1), 1));
        var first = snapshot(List.of(), walls, List.of(), List.of(), trees);
        var packed = OcclusionRules.forSnapshot(first);
        check("first use requires uniforms", !a.uniformsCurrent());
        a.uniformsApplied();
        check("same snapshot and program reuse constants",
                OcclusionRules.forSnapshot(first) == packed && a.uniformsCurrent());
        check("separate program needs constants", !b.uniformsCurrent());
        check("relinked program needs constants", !new CutawayData.Samplers(10).uniformsCurrent());
        check("empty scenes omit all opening buckets and bounds",
                packed.trees() == packed.lookup() && packed.openingBounds() == null);
        for (int i = packed.lookup() * 4; i < packed.trees() * 4; i++) {
            if (packed.values()[i] != 0) {
                throw new AssertionError("Nonempty lookup for an empty scene");
            }
        }

        check("tree texels retain independent fade, model, crown and height",
                Arrays.equals(cells, Arrays.copyOfRange(packed.values(), packed.trees() * 4, packed.trees() * 4 + 8)));
        var moved = new TreeClearing.Selection(8, 9, 1, 2, 1, cells.clone(), Map.of());
        var second = snapshot(List.of(), walls, List.of(), List.of(), moved);
        check("tree grid origin, shape and floor are uniforms", OcclusionRules.forSnapshot(second) == packed);
        check("new snapshot refreshes constants even with identical buffer", !a.uniformsCurrent());
        b.uniformsApplied();
        float[] altered = cells.clone();
        altered[0] = 0.5f;
        var changed = new TreeClearing.Selection(8, 9, 1, 2, 1, altered, Map.of());
        var faded = OcclusionRules.forSnapshot(snapshot(List.of(), walls, List.of(), List.of(), changed));
        check("tree fade changes buffer and preserves previous snapshot",
                faded != packed && faded.values()[faded.trees() * 4] == 0.5f
                        && packed.values()[packed.trees() * 4] == 1);
        check("new buffer invalidates program constants", !b.uniformsCurrent());
        check("tree fade preserves spatial index", Arrays.equals(index(packed), index(faded)));

        var opening = new OpeningFade.Instance(
                1, 1, 2, 3, new ObjectBounds(0, 1, 2, 3, 4, 5), new OpeningFade.Art(1, 2, 3, 4), 0.5f);
        var opened = OcclusionRules.forSnapshot(snapshot(List.of(), walls, List.of(), List.of(opening), changed));
        var root = opened.openingBounds();
        check("packed objects use their root plus tolerance", root.x() > 0 && root.x() <= 0.94f
                && root.y() <= 1.94f && root.z() <= 2.94f && root.x2() >= 1.06f && root.x2() < 2);
        check("nonempty opening lookup shifts offsets and preserves index",
                opened.trees() - opened.lookup() == OpeningLookup.rows(1)
                        && opened.values()[(opened.lookup() + (73856093 & 255)) * 4 + 1] == 1
                        && Arrays.equals(index(faded), index(opened)));
        var roofs = List.of(new RoofEdges.Bounds(9, 0, 0, 10, 1, 1, 0, 0, 1, 1, 1));
        var roof = OcclusionRules.forSnapshot(snapshot(List.of(), walls, roofs, List.of(opening), changed));
        check("new roof rebuilds index", !Arrays.equals(index(opened), index(roof)));
        var shifted = List.of(new Fading(new Wall(5, 1, 0, 1), 1));
        var wall = OcclusionRules.forSnapshot(snapshot(List.of(), shifted, roofs, List.of(opening), changed));
        check("moved wall rebuilds index", !Arrays.equals(index(roof), index(wall)));

        var rooms = new ArrayList<Layout.Rect>();
        var segments = new ArrayList<Fading>();
        for (int i = 0; i < OcclusionRules.MAX_ROOMS; i++) {
            rooms.add(new Layout.Rect(i, 0, 1, 1));
        }
        for (int i = 0; i < OcclusionRules.MAX_WALLS; i++) {
            segments.add(new Fading(new Wall(i, 0, 0, 1), 1));
        }
        var capped = OcclusionRules.forSnapshot(snapshot(rooms, segments, List.of(), List.of(), trees));
        rooms.add(new Layout.Rect(64, 0, 1, 1));
        segments.add(new Fading(new Wall(256, 0, 0, 1), 1));
        check("unpacked tail does not force an upload",
                OcclusionRules.forSnapshot(snapshot(rooms, segments, List.of(), List.of(), trees)) == capped);
        rooms.set(OcclusionRules.MAX_ROOMS - 1, new Layout.Rect(128, 0, 1, 1));
        var roomEdit = OcclusionRules.forSnapshot(snapshot(rooms, segments, List.of(), List.of(), trees));
        check("last packed room still invalidates the buffer", roomEdit != capped);
        segments.set(OcclusionRules.MAX_WALLS - 1, new Fading(new Wall(200, 0, 0, 1), 1));
        var wallEdit = OcclusionRules.forSnapshot(snapshot(rooms, segments, List.of(), List.of(), trees));
        check("last packed wall still invalidates the index", !Arrays.equals(index(roomEdit), index(wallEdit)));
        atlasIdentity(trees);
        var shadeRects = List.of(new NativeRooms.Shade(new Layout.Rect(-2, 7, 9, 1), 0),
                new NativeRooms.Shade(new Layout.Rect(1, -5, 2, 3), 0.5f));
        var hotel = OcclusionRules.forSnapshot(snapshot(List.of(), walls, List.of(), List.of(), trees, shadeRects));
        check("room bounds include distant and partially visible rooms",
                hotel.shadeBounds().equals(new Layout.Rect(-2, -5, 9, 13)));
        check("leaving the building clears cached shade bounds",
                OcclusionRules.forSnapshot(first).shadeBounds() == null);
        var light = new OpeningFade.Instance(29, 1.5f, 2.5f, 0, new ObjectBounds(1, 2, 0, 2, 3, 2),
                new OpeningFade.Art(0, 0, 0, 0), 0.5f, null, 6);
        var lit = OcclusionRules.forSnapshot(snapshot(List.of(), walls, List.of(), List.of(light), trees));
        check("switch face is independent of the shared fade", lit.values()[7] == 0.5f && lit.values()[11] == 6);
        var off = light.withFade(0.5f, false);
        var dark = OcclusionRules.forSnapshot(snapshot(List.of(), walls, List.of(), List.of(off), trees));
        check("switch power change refreshes a cached model", dark != lit && dark.values()[11] == 0
                && dark.values()[7] == lit.values()[7]);
        var tile = new OpeningFade.Instance(-4, 1, 2, 3, new ObjectBounds(-4, 4, 5, 8, 6, 7),
                new OpeningFade.Art(0, 0, 1, 1), 1);
        var mixed = OcclusionRules.forSnapshot(snapshot(
                List.of(), walls, List.of(), List.of(opening, tile), trees)).openingBounds();
        check("opening broad phase includes both tile extents and packed roots",
                mixed.x() <= -4.06f && mixed.y() <= 1.94f && mixed.z() <= 2.94f
                        && mixed.x2() >= 8.06f && mixed.y2() >= 6.06f && mixed.z2() >= 7.06f);
    }
}
