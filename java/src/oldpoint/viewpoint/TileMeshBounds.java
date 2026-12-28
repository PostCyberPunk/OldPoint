package oldpoint.viewpoint;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import org.joml.FrustumIntersection;
import viewpoint.platform.Space;
import viewpoint.platform.VertexFormat;
import viewpoint.render.FarRelief;

/** VP tile vertices before upload. Plant and model records following the tile corners have a different layout. */
record TileMeshBounds(
        float minX, float minY, float minZ, float maxX, float maxY, float maxZ, float slopeReach, boolean special) {
    private static final float MARGIN = 0.75f;
    private static final int MAX_CORNERS = 1 << 20;
    private static final int MAX_NODES = 128;
    private static final float SPACING = Space.RELIEF_SPACING;
    private static final float ROUNDING = 0.0625f;

    static TileMeshBounds read(ByteBuffer verts, int count) {
        if (verts == null || count <= 0 || count > MAX_CORNERS
                || count > verts.remaining() / VertexFormat.PACKED_BYTES) {
            return null;
        }
        // A read-only view may have reset its byte order. Never change the uploader's position, limit or order.
        var data = verts.order() == ByteOrder.nativeOrder() ? verts : verts.duplicate().order(ByteOrder.nativeOrder());
        float minX = Float.MAX_VALUE, minY = Float.MAX_VALUE, minZ = Float.MAX_VALUE;
        float maxX = -Float.MAX_VALUE, maxY = -Float.MAX_VALUE, maxZ = -Float.MAX_VALUE;
        float reach = 0;
        boolean special = false;
        int end = data.position() + count * VertexFormat.PACKED_BYTES;
        for (int p = data.position(); p < end; p += VertexFormat.PACKED_BYTES) {
            float x = data.getFloat(p), y = data.getFloat(p + 4), z = data.getFloat(p + 8);
            if (!(Math.abs(x) <= 4096 && Math.abs(y) <= 4096 && Math.abs(z) <= 4096)) {
                return null;
            }
            minX = Math.min(minX, x);
            minY = Math.min(minY, y);
            minZ = Math.min(minZ, z);
            maxX = Math.max(maxX, x);
            maxY = Math.max(maxY, y);
            maxZ = Math.max(maxZ, z);
            int flags = data.getInt(p + VertexFormat.PACKED_FLAGS);
            if ((flags & VertexFormat.WATER) != 0) {
                special = true;
            }
            if ((flags & VertexFormat.BAKED_WALL) == VertexFormat.BAKED_WALL) {
                // mesh_vertex.glsl may replace the flags with rectBits(aRect.zw) on the far face.
                int back = Short.toUnsignedInt(data.getShort(p + VertexFormat.PACKED_RECT + 4));
                if ((back & (VertexFormat.WATER | VertexFormat.STANDING)) != 0
                        || (flags & VertexFormat.CEILING) == VertexFormat.CEILING) {
                    special = true;
                }
            }
            if ((flags & VertexFormat.STANDING) != 0) {
                float rootX = -((flags >>> VertexFormat.ROOT_X_SHIFT & 255) + 0.5f);
                float rootZ = -((flags >>> VertexFormat.ROOT_Y_SHIFT & 255) + 0.5f);
                // L1 distance bounds both terms in reliefOnPlane's dot product. Allow for scene/world rounding.
                reach = Math.max(reach, Math.abs(x - rootX) + Math.abs(z - rootZ) + ROUNDING);
            }
        }
        return new TileMeshBounds(minX, minY, minZ, maxX, maxY, maxZ, reach, special);
    }

    /** Fail open for unbounded terrain inputs. All computations here are allocation-free. */
    boolean outside(FrustumIntersection view, float ox, float oy, float oz, FarRelief.Lift lift) {
        if (view == null || !coordinate(ox) || !coordinate(oy) || !coordinate(oz)) {
            return false;
        }
        float x0 = ox + minX, x1 = ox + maxX;
        float y0 = oy + minY, y1 = oy + maxY;
        float z0 = oz + minZ, z1 = oz + maxZ;
        if (lift != null && lift.levels() != 0) {
            if (special || !(lift.levels() > 0 && lift.levels() <= 16) || !(Math.abs(lift.ground()) <= 1024)) {
                return false;
            }
            var grid = lift.grid();
            float cx = (float) lift.camX(), cz = (float) lift.camY();
            if (grid == null || !coordinate(cx) || !coordinate(cz)) {
                return false;
            }
            int w = grid.width(), h = grid.height();
            short[] ground = grid.ground();
            if (w <= 0 || h <= 0 || ground == null || (long) w * h > ground.length) {
                return false;
            }
            // reliefWorld = camera - scene.xz. A standing root also samples a half-spacing on either side.
            float pad = slopeReach > 0 ? slopeReach + SPACING * 0.5f : ROUNDING;
            int left = node(cx - x1 - pad, w, 0), right = node(cx - x0 + pad, w, 1);
            int top = node(cz - z1 - pad, h, 0), bottom = node(cz - z0 + pad, h, 1);
            if ((long) (right - left + 1) * (bottom - top + 1) > MAX_NODES) {
                return false;
            }
            int lo = 65535, hi = 0;
            for (int z = top; z <= bottom; z++) {
                int row = z * w;
                for (int x = left; x <= right; x++) {
                    int cm = Short.toUnsignedInt(ground[row + x]);
                    lo = Math.min(lo, cm);
                    hi = Math.max(hi, cm);
                }
            }
            // Wall bends remain convex interpolations. Each slope component is bounded by the full local
            // height range divided by node spacing. Include the unlifted mesh during relief transitions.
            float scale = lift.levels() * Space.SQRT6;
            float slope = (hi - lo) * 0.01f * scale / SPACING * slopeReach;
            y0 += Math.min(0, (lo * 0.01f - lift.ground()) * scale - slope);
            y1 += Math.max(0, (hi * 0.01f - lift.ground()) * scale + slope);
        }
        return !view.testAab(x0 - MARGIN, y0 - MARGIN, z0 - MARGIN, x1 + MARGIN, y1 + MARGIN, z1 + MARGIN);
    }

    private static boolean coordinate(float value) {
        return Math.abs(value) <= 65536;
    }

    private static int node(float world, int size, int neighbour) {
        return Math.max(0, Math.min(size - 1, (int) Math.floor(world / SPACING) + neighbour));
    }
}
