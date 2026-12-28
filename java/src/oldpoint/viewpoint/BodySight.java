package oldpoint.viewpoint;

/** At each fraction of the way to the eye the standing player's upper body is a shrinking box. */
final class BodySight {
    static final float RADIUS = 0.22f;
    static final float WAIST = -0.12f;
    static final float HEAD = 0.90f;

    private BodySight() {}

    /** Earliest fraction where the linearly moving interval [a,b] reaches [lo,hi]. */
    static float entry(float a, float b, float toA, float toB, float lo, float hi) {
        if (b < lo) {
            return toB > lo ? (lo - b) / (toB - b) : 1f;
        }
        if (a > hi) {
            return toA < hi ? (a - hi) / (a - toA) : 1f;
        }
        return 0;
    }
}
