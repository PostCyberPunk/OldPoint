package oldpoint.viewpoint;

import java.util.List;

/** Packs captured cutaway rules for the GPU, reusing data when geometry is unchanged. No GL calls. */
final class OcclusionRules {
    private static final float STOREY = 2.4494896f;
    static final int MAX_ROOMS = 32, MAX_WALLS = 128;

    private OcclusionRules() {}

    static CutawayData.Data forSnapshot(OcclusionSnapshot snapshot) {
        if (packedState != snapshot) {
            boolean sameGeometry = packedState != null
                    && samePrefix(packedState.walls(), snapshot.walls(), MAX_WALLS)
                    && packedState.roofs().equals(snapshot.roofs());
            if (!sameGeometry || !sameOtherRules(packedState, snapshot)) {
                // Tree and opening fades change independently of the tile index.
                float[] spatial = sameGeometry ? packedSpatial : spatialIndex(snapshot);
                packedRules = packRules(snapshot, spatial);
                packedSpatial = spatial;
            }
            packedState = snapshot;
            snapshotVersion++;
        }
        return packedRules;
    }

    private static OcclusionSnapshot packedState;
    private static CutawayData.Data packedRules;
    private static float[] packedSpatial;
    private static long snapshotVersion;

    /** A fresh camera or tree origin needs new uniforms even if every buffer row is unchanged. */
    static long snapshotVersion() {
        return snapshotVersion;
    }

    private static boolean samePrefix(List<?> a, List<?> b, int limit) {
        if (a == b) {
            return true;
        }
        int count = Math.min(limit, a.size());
        if (count != Math.min(limit, b.size())) {
            return false;
        }
        for (int i = 0; i < count; i++) {
            if (!a.get(i).equals(b.get(i))) {
                return false;
            }
        }
        return true;
    }

    private static boolean sameOtherRules(OcclusionSnapshot a, OcclusionSnapshot b) {
        return samePrefix(a.upperFloors(), b.upperFloors(), MAX_ROOMS)
                && a.boundary().equals(b.boundary())
                && a.openings().instances().equals(b.openings().instances())
                && a.roomShades().equals(b.roomShades())
                && java.util.Arrays.equals(a.trees().cells(), b.trees().cells());
    }

    private static void put(java.nio.FloatBuffer out, float x, float y, float z, float w) {
        out.put(x).put(y).put(z).put(w);
    }

    private static void putAtlasRect(java.nio.FloatBuffer out, float x, float y, float z, float w) {
        put(out, CutawayData.atlasCode(x), CutawayData.atlasCode(y),
                CutawayData.atlasCode(z), CutawayData.atlasCode(w));
    }

    private static float[] spatialIndex(OcclusionSnapshot s) {
        int walls = Math.min(s.walls().size(), MAX_WALLS);
        SpatialRules index = new SpatialRules();
        for (int i = 0; i < walls; i++) {
            var w = s.walls().get(i).wall();
            index.wall(i, w.x(), w.y(), w.kind());
        }
        for (int i = 0; i < s.roofs().size(); i++) {
            var r = s.roofs().get(i);
            index.roof(i, r.x(), r.y(), r.x2(), r.y2());
        }
        return index.pack();
    }

    private static CutawayData.Data packRules(OcclusionSnapshot s, float[] spatial) {
        int rooms = Math.min(MAX_ROOMS, s.upperFloors().size());
        int walls = Math.min(s.walls().size(), MAX_WALLS);
        int totalWalls = walls + s.roofs().size() * 2;
        int rows =
                s.openings().instances().size() * 4
                        + s.boundary().size()
                        + rooms
                        + totalWalls * 2
                        + s.roofs().size()
                        + OpeningLookup.rows(s.openings().instances().size())
                        + (s.trees().cells().length + 3) / 4
                        + spatial.length / 4
                        + s.roomShades().size() * 2;
        float[] values = new float[Math.max(4, rows * 4)];
        var out = java.nio.FloatBuffer.wrap(values);
        for (var o : s.openings().instances()) {
            var b = o.bounds();
            var a = o.art();
            put(out, o.x(), o.y(), o.up(), o.model());
            put(out, b.x(), b.y(), b.z(), o.fade());
            put(out, b.x2(), b.y2(), b.z2(), o.model() >= 0 ? o.indicator() : 0);
            putAtlasRect(out, a.x(), a.y(), a.z(), a.w());
        }
        int occupiedOffset = out.position() / 4;
        for (var r : s.boundary()) {
            put(out, r.x(), r.y(), r.length(), r.kind() * r.side());
        }
        int roomOffset = out.position() / 4;
        for (int i = 0; i < rooms; i++) {
            var r = s.upperFloors().get(i);
            put(out, r.x() - 0.75f, r.y() - 0.75f, r.x() + r.width() + 0.75f, r.y() + r.height() + 0.75f);
        }
        int wallOffset = out.position() / 4;
        for (int i = 0; i < walls; i++) {
            var f = s.walls().get(i);
            var w = f.wall();
            put(out, w.x(), w.y(), w.floor() * STOREY, w.kind());
            // Capture resolved camera-relative endpoints and combined-face masks.
            put(out, f.amount(), f.startArc() ? 1 : 0, f.endArc() ? 1 : 0, (f.window() ? 1 : 0) + (f.direct() ? 2 : 0));
        }
        for (var r : s.roofs()) {
            put(out, r.x(), r.y(), r.up(), 3);
            put(out, r.atlas(), 0, 0, 0);
            put(out, r.x2(), r.y2(), r.up2(), 4);
            put(out, 0, 0, 0, 0);
        }
        int roofOffset = out.position() / 4;
        for (var r : s.roofs()) {
            putAtlasRect(out, r.r0(), r.r1(), r.r2(), r.r3());
        }
        int lookupOffset = out.position() / 4;
        var openingBounds = OpeningLookup.write(out, s.openings().instances());
        int treeOffset = out.position() / 4;
        out.put(s.trees().cells());
        while (out.position() % 4 != 0) {
            out.put(0);
        }
        int spatialOffset = out.position() / 4;
        out.put(spatial);
        int shadeOffset = out.position() / 4;
        int minX = Integer.MAX_VALUE, minY = minX, maxX = Integer.MIN_VALUE, maxY = maxX;
        for (var shade : s.roomShades()) {
            var r = shade.rect();
            minX = Math.min(minX, r.x());
            minY = Math.min(minY, r.y());
            maxX = Math.max(maxX, r.x() + r.width());
            maxY = Math.max(maxY, r.y() + r.height());
            put(out, r.x(), r.y(), r.x() + r.width(), r.y() + r.height());
            put(out, shade.ratio(), 0, 0, 0);
        }
        return new CutawayData.Data(
                values,
                occupiedOffset,
                roomOffset,
                wallOffset,
                roofOffset,
                totalWalls,
                lookupOffset,
                openingBounds,
                treeOffset,
                spatialOffset,
                shadeOffset,
                s.roomShades().isEmpty() ? null : new Layout.Rect(minX, minY, maxX - minX, maxY - minY));
    }
}
