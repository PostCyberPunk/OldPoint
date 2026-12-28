package oldpoint.viewpoint;

import static oldpoint.viewpoint.BodySight.*;

import java.util.ArrayList;
import java.util.List;
import viewpoint.world.RoofPiece;
import viewpoint.world.RoofPieces;
import zombie.iso.BuildingDef;
import zombie.iso.IsoCell;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoWorld;

/** Project VP's mapped sloping eaves against the upper body, without requesting tile meshes. */
final class RoofSight {
    private static final float STOREY = 2.4494896f;
    private static final int RANGE = 10;

    private RoofSight() {}

    static List<Layout.Rect> eaves(IsoCell cell, Layout.Sight eye, List<BuildingDef> selected) {
        int level = eye.floor() + 1;
        float base = level * STOREY;
        var grid = IsoWorld.instance.metaGrid;
        if (grid == null || level > 31 || !(eye.cup() > base) || !(eye.up() + HEAD < base)) {
            return List.of();
        }
        // The head reaches the bottom of the roof band first, the waist leaves its top last.
        float dx = eye.cx() - eye.px(), dy = eye.cy() - eye.py();
        float head = eye.up() + HEAD, waist = eye.up() + WAIST;
        float start = (base - head) / (eye.cup() - head);
        float end = Math.min(1f, (base + STOREY - waist) / (eye.cup() - waist));
        end = Math.min(end, RANGE / Math.max(Math.abs(dx), Math.abs(dy)));
        if (!(end > start) || !Float.isFinite(dx) || !Float.isFinite(dy)) {
            return List.of();
        }
        int x0 = (int) Math.floor(eye.px() + Math.min(dx * start, dx * end) - RADIUS);
        int x1 = (int) Math.floor(eye.px() + Math.max(dx * start, dx * end) + RADIUS);
        int y0 = (int) Math.floor(eye.py() + Math.min(dy * start, dy * end) - RADIUS);
        int y1 = (int) Math.floor(eye.py() + Math.max(dy * start, dy * end) + RADIUS);
        for (int y = y0; y <= y1; y++) {
            for (int x = x0; x <= x1; x++) {
                var tile = cell.getGridSquare(x, y, level);
                if (tile == null || !tile.HasSlopedRoof() || !blocks(tile, eye, base)) {
                    continue;
                }
                var outside = grid.getEmptyOutsideAt(x, y, level);
                if (outside == null || outside.getBuilding() == null || selected.contains(outside.getBuilding())) {
                    continue;
                }
                // One continuous canopy can span several metadata rectangles. Never open its indoor rooms.
                var result = new ArrayList<Layout.Rect>();
                for (var r : outside.getRects()) {
                    result.add(new Layout.Rect(r.x, r.y, r.w, r.h));
                }
                return List.copyOf(result);
            }
        }
        return List.of();
    }

    private static boolean blocks(IsoGridSquare tile, Layout.Sight eye, float base) {
        Object objects = SquareObjects.of(tile);
        for (int i = 0, n = SquareObjects.size(objects); i < n; i++) {
            var sprite = SquareObjects.get(objects, i).getSprite();
            var piece = sprite == null ? null : RoofPieces.of(sprite.name);
            if (piece != null && piece.kind == RoofPiece.SLOPE
                    && intersects(eye, tile.getX(), tile.getY(), base, piece)) {
                return true;
            }
        }
        return false;
    }

    static boolean intersects(Layout.Sight eye, int x, int y, float base, RoofPiece piece) {
        float px = eye.px() - x, py = eye.py() - y, cx = eye.cx() - x, cy = eye.cy() - y;
        float waist = eye.up() + WAIST, head = eye.up() + HEAD, up = eye.cup();
        float start = Math.max(entry(px - RADIUS, px + RADIUS, cx, cx, 0, 1),
                entry(py - RADIUS, py + RADIUS, cy, cy, 0, 1));
        float end = Math.max(entry(cx, cx, px - RADIUS, px + RADIUS, 0, 1),
                entry(cy, cy, py - RADIUS, py + RADIUS, 0, 1));
        if (start + end >= 1) {
            return false;
        }
        // A straight pitch varies on one horizontal axis. Clip against its height range
        // and its plane normal as well as the tile edges, leaving the void below the slope clear.
        float a = base + piece.height(-0.5f, -0.5f);
        float b = base + piece.height(0.5f, 0.5f);
        float low = Math.min(a, b), high = Math.max(a, b);
        start = Math.max(start, entry(waist, head, up, up, low, high));
        end = Math.max(end, entry(up, up, waist, head, low, high));
        boolean eastWest = piece.facing == RoofPiece.E || piece.facing == RoofPiece.W;
        float slope = b - a, shift = slope * (eastWest ? px : py);
        float bottom = waist - shift - Math.abs(slope) * RADIUS;
        float top = head - shift + Math.abs(slope) * RADIUS;
        float camera = up - slope * (eastWest ? cx : cy);
        start = Math.max(start, entry(bottom, top, camera, camera, a, a));
        end = Math.max(end, entry(camera, camera, bottom, top, a, a));
        return start + end < 1f;
    }
}
