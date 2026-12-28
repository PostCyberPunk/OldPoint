package oldpoint.viewpoint;

import java.util.Locale;
import me.zed_0xff.zombie_buddy.Patch;

/** Elapsed time inside VP's air stage for the optional mid-frame presentation, including fast returns. */
@Patch(className = "viewpoint.render.FrameGenPass", methodName = "midframe", strictMatch = true)
public final class MidframeCost {
    private static long calls, total, peak;

    private MidframeCost() {}

    @Patch.OnEnter
    public static void enter(@Patch.Local("oldPointMidframeStart") long start) {
        start = Bridge.drawTopDown() ? System.nanoTime() : 0L;
    }

    @Patch.OnExit
    public static void exit(@Patch.Local("oldPointMidframeStart") long start) {
        if (start != 0L) {
            MidframeCost.record(System.nanoTime() - start);
        }
    }

    public static synchronized void record(long elapsed) {
        calls++;
        total += elapsed;
        peak = Math.max(peak, elapsed);
    }

    static String take() {
        long count, sum, max;
        // Do not hold the render thread while the capture thread formats the log.
        synchronized (MidframeCost.class) {
            count = calls;
            sum = total;
            max = peak;
            calls = total = peak = 0;
        }
        if (count == 0) {
            return "";
        }
        return String.format(Locale.ROOT, " | midframe ms mean=%.3f max=%.3f calls=%d",
                sum / (count * 1e6), max / 1e6, count);
    }
}
