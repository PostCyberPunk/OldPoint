package oldpoint.viewpoint;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;
import org.joml.FrustumIntersection;
import org.joml.Matrix4f;
import viewpoint.render.FarRelief;

/** VP 0.1.7.2 packed tile layout and conservative camera / shadow volume tests without OpenGL. */
public final class TileMeshBoundsTest {
    private static final FrustumIntersection VIEW = new FrustumIntersection(new Matrix4f());

    private TileMeshBoundsTest() {}

    public static void main(String[] args) {
        packed();
        relief();
        standing();
        fallback();
        System.out.println("PASS packed tile bounds, frustum offsets, terrain, standing roots and safe fallbacks");
    }

    private static void packed() {
        var data = ByteBuffer.allocateDirect(127).order(ByteOrder.nativeOrder()).position(7);
        vertex(data, 0, -18, -3, 5, 0);
        vertex(data, 1, 11, 6, 9, 0);
        // VP may append unrelated plant / model data after the tile corners.
        vertex(data, 2, Float.NaN, 0, 0, 0);
        var src = data.asReadOnlyBuffer();
        var order = src.order();
        var box = TileMeshBounds.read(src, 2);
        check(src.order() == order && src.position() == 7 && src.limit() == 127, "Changed upload range");
        check(box != null && box.minX() == -18 && box.maxX() == 11 && box.minY() == -3 && box.maxY() == 6
                && box.minZ() == 5 && box.maxZ() == 9, "Lost a nonstandard mesh extent");
        check(box.outside(VIEW, 0, 0, 0, null), "Ignored local Z");
        check(!box.outside(VIEW, 19.5f, 4.5f, -10.5f, null), "Lost the half-tile fringe");
        check(box.outside(VIEW, 20, 0, -5, null), "Did not cull past the fringe");
        var shadow = new FrustumIntersection(new Matrix4f().translation(-20, 0, 0));
        check(!box.outside(shadow, 20, 0, -5, null), "Reused camera result in the shadow pass");
        check(TileMeshBounds.read(src, 3) == null, "Accepted NaN");
        vertex(data, 2, 0, Float.POSITIVE_INFINITY, 0, 0);
        check(TileMeshBounds.read(src, 3) == null, "Accepted infinity");
        vertex(data, 2, 0, 0, 1e20f, 0);
        check(TileMeshBounds.read(src, 3) == null, "Accepted an implausible extent");
        check(TileMeshBounds.read(src.limit(86), 2) == null, "Read past the limit");
        check(TileMeshBounds.read(null, 1) == null && TileMeshBounds.read(src, 0) == null
                && TileMeshBounds.read(src, -1) == null && TileMeshBounds.read(src, Integer.MAX_VALUE) == null,
                "Invalid corner count");
    }

    private static void relief() {
        var point = point(12, -1, 2, 0, 0);
        var heights = new short[11 * 7];
        Arrays.fill(heights, (short) 45000);
        heights[5 * 11 + 2] = (short) 45200;
        heights[10] = (short) 65535;
        var lift = lift(11, 7, heights, 450, 7.75, 19.75);
        check(VIEW.testPoint(0, -5 + lift.sceneAt(0, 0), 0), "VP relief fixture should enter the view");
        check(point.outside(VIEW, -12, -4, -2, null), "Flat mesh was visible");
        check(!point.outside(VIEW, -12, -4, -2, lift), "Lost an unsigned height or fractional neighbour");
        check(point.outside(VIEW, -12, -24, -2, lift), "Distant terrain peak leaked into local bounds");
        heights[5 * 11 + 2] = (short) 44800;
        check(!point.outside(VIEW, -12, 6, -2, lift), "Missed a negative lift");
        heights[6 * 11] = (short) 45300;
        var edge = lift(11, 7, heights, 450, -10, 70);
        check(!point.outside(VIEW, -12, -6, -2, edge), "Failed to clamp beyond the grid");
        check(!point.outside(VIEW, -12, 1, -2, edge), "Lost flat geometry during a terrain transition");
        var boundary = new short[16];
        boundary[4] = 200;
        check(!point.outside(VIEW, -12, -4, -2, lift(4, 4, boundary, 0, 4, 4)),
                "A rounded grid boundary must keep the neighbouring height sample");
    }

    private static void standing() {
        // Root at world (8,8), vertex at (16,8). The slope extrapolates the four-metre peak to eight metres.
        var heights = new short[8 * 8];
        heights[2 * 8 + 2] = heights[2 * 8 + 3] = 400;
        var lift = lift(8, 8, heights, 0, 16, 8);
        float slope = (lift.scene(10, 8) - lift.scene(6, 8)) / 4;
        float oy = -2 - (lift.scene(8, 8) + 8 * slope);
        var plain = point(-10.5f, 2, -3.5f, 0, 0);
        var standing = point(-10.5f, 2, -3.5f, 8192 | (2 << 16) | (3 << 24), 0);
        check(plain.outside(VIEW, 10.5f, oy, 3.5f, lift), "Plain tile unexpectedly reached the extended plane");
        check(!standing.outside(VIEW, 10.5f, oy, 3.5f, lift), "Standing plane clipped above the grid maximum");
        check(standing.outside(VIEW, 40, oy, 3.5f, lift), "Standing mesh never culled");
    }

    private static void fallback() {
        var grid = lift(64, 64, new short[4096], 0, 0, 0);
        var point = point(0, 0, 0, 0, 0);
        check(!point.outside(VIEW, 10, 0, 0, lift(3, 3, new short[8], 0, 0, 0)), "Short terrain array");
        check(!point.outside(VIEW, 10, 0, 0, lift(1, 1, new short[1], 0, Double.NaN, 0)), "Invalid camera");
        check(!point.outside(VIEW, Float.NaN, 0, 0, null), "Invalid mesh offset");
        check(!point.outside(null, 10, 0, 0, grid), "Missing frustum");
        var data = ByteBuffer.allocate(80).order(ByteOrder.nativeOrder());
        vertex(data, 0, 0, 0, 0, 0);
        vertex(data, 1, -150, 0, -150, 0);
        check(!TileMeshBounds.read(data, 2).outside(VIEW, 0, 12, 0, grid), "Exceeded node budget");
        check(point(0, 0, 0, 2097153, 0).outside(VIEW, 10, 0, 0, grid), "Ordinary wall disabled culling");
        for (var special : new TileMeshBounds[] {
            point(0, 0, 0, 2048, 0), point(0, 0, 0, 2097153, 2048), point(0, 0, 0, 2097153, 8192)
        }) {
            check(!special.outside(VIEW, 10, 0, 0, grid), "Special terrain or baked back face was culled");
            check(special.outside(VIEW, 10, 0, 0, null), "Unlifted special mesh never culled");
        }
    }

    private static FarRelief.Lift lift(int width, int height, short[] heights, float ground, double x, double z) {
        var grid = new FarRelief.Field(width, height, heights, null, null, null, null);
        return new FarRelief.Lift(grid, 1, ground, x, z);
    }

    private static TileMeshBounds point(float x, float y, float z, int flags, int back) {
        var data = ByteBuffer.allocate(40).order(ByteOrder.nativeOrder());
        vertex(data, 0, x, y, z, flags);
        data.putShort(24, (short) back);
        return TileMeshBounds.read(data, 1);
    }

    private static void vertex(ByteBuffer data, int index, float x, float y, float z, int flags) {
        int p = data.position() + 40 * index;
        data.putFloat(p, x).putFloat(p + 4, y).putFloat(p + 8, z).putInt(p + 36, flags);
    }

    private static void check(boolean value, String message) {
        if (!value) {
            throw new AssertionError(message);
        }
    }
}
