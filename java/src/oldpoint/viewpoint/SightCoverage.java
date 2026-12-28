package oldpoint.viewpoint;

import java.util.Arrays;

/** Blocks whose native visibility can affect VisionShade, for any position in the current tile. */
record SightCoverage(float heading, float degrees, int[] rows) {
    static final int BLOCK = 4;
    private static final int COUNT = VisionSystem.SIGHT_SIZE / BLOCK;
    private static final int ALL = (1 << COUNT) - 1;

    // Per axis: the outermost square centre, a bilinear neighbour, and motion within the tile.
    // Add the wall-face offset and room for rounding in the shader's world coordinates.
    private static final double PAD = Math.sqrt(2) * ((BLOCK - 1) * 0.5 + 1 + 0.5) + 0.35 + 0.1;
    private static final double NEAR = 1.7 + PAD;

    /** Within one lighting sample, turning only adds blocks. Published masks are never changed. */
    static SightCoverage extend(SightCoverage previous, float heading, float degrees) {
        if (previous != null && previous.heading == heading && previous.degrees == degrees) {
            return previous;
        }
        int[] rows = previous == null ? new int[COUNT] : previous.rows.clone();
        double outer = Math.toRadians(degrees) * 0.5 + 0.14;
        if (!Float.isFinite(heading) || !Double.isFinite(outer) || outer >= Math.PI) {
            Arrays.fill(rows, ALL);
        } else {
            double dx = Math.cos(heading);
            double dy = Math.sin(heading);
            double sin = Math.sin(outer);
            double cos = Math.cos(outer);
            for (int j = 0; j < COUNT; j++) {
                double y = centre(j);
                for (int i = 0; i < COUNT; i++) {
                    double x = centre(i);
                    double front = x * dx + y * dy;
                    double side = Math.abs(y * dx - x * dy);
                    // Signed distance to the nearer angular boundary line on this side of the axis.
                    // The same inequality holds for cones wider than a half turn.
                    if (x * x + y * y <= NEAR * NEAR || front * sin - side * cos >= -PAD) {
                        rows[j] |= 1 << i;
                    }
                }
            }
        }
        if (previous != null && Arrays.equals(previous.rows, rows)) {
            return previous;
        }
        return new SightCoverage(heading, degrees, rows);
    }

    private static double centre(int block) {
        return block * BLOCK + BLOCK * 0.5 - VisionSystem.SIGHT_RADIUS - 0.5;
    }

    int added(int y, SightCoverage previous) {
        int row = y / BLOCK;
        return previous == null ? rows[row] : rows[row] & ~previous.rows[row];
    }
}
