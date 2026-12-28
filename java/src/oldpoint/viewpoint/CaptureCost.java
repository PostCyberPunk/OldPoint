package oldpoint.viewpoint;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import viewpoint.platform.Profile;

/** Main-thread stage timings, alongside InteriorCost. Read only the latest completed VP report, never GPU queries. */
final class CaptureCost {
    private static final String GPU_PARTS = " | gpu parts ms/frame: ";
    // Match the complete VP label and its per-frame mean. Skip optional per-run timings and percentages.
    private static final Pattern GPU_DETAIL = Pattern.compile(
            "(?:^|, )((?:world|models|composite|taa|fxaa or smaa|glass world|glass models"
                    + "|near cascade|mid cascade|far cascade|flashlight map|lamp maps|headlight maps|muzzle map"
                    + "|far map|far wide map|air|air main|sun air|sun rooms) "
                    + "\\p{Nd}{1,6}[.,\\u066B]\\p{Nd}{2})(?=, | \\(|$)");
    private static long start, samples, trees, vision, peakTrees, peakVision;

    private CaptureCost() {}

    static void record(long treeNanos, long visionStart, long now) {
        if (samples == 0) {
            start = now;
        }
        long visionNanos = now - visionStart;
        samples++;
        trees += treeNanos;
        vision += visionNanos;
        peakTrees = Math.max(peakTrees, treeNanos);
        peakVision = Math.max(peakVision, visionNanos);
        if (now - start < 10_000_000_000L) {
            return;
        }
        double scale = samples * 1e6;
        // The game's log sink prefixes every print call, including individual printf fields.
        String timings = String.format(Locale.ROOT,
                "[OldPoint] capture ms trees=%.3f max=%.3f vision=%.3f max=%.3f samples=%d",
                trees / scale, peakTrees / 1e6, vision / scale, peakVision / 1e6, samples);
        System.out.println(timings + summary(Profile.report()) + MidframeCost.take());
        samples = trees = vision = peakTrees = peakVision = 0;
    }

    static String summary(String report) {
        if (report == null || report.isEmpty()) {
            return "";
        }
        int end = report.indexOf(" | gpu parts ms/frame");
        if (end < 0) {
            end = report.indexOf(" | render cpu ms");
        }
        if (end < 0 || end > 512) {
            return "";
        }
        StringBuilder out = new StringBuilder(" | VP ").append(report, 0, end);
        // Keep the two grass counters without crowding out main-thread and streaming costs.
        int grass = report.indexOf("grass ", end);
        int blades = report.indexOf("grass blades ", end);
        if (grass >= end && blades >= grass) {
            int stop = report.indexOf(", ", blades);
            int next = report.indexOf(" | ", blades);
            if (stop < 0 || next >= 0 && next < stop) {
                stop = next;
            }
            if (stop > blades && stop - grass <= 96) {
                out.append(" | ").append(report, grass, stop);
            }
        }
        section(out, report, " | render cpu ms");
        section(out, report, " | draws/frame");
        section(out, report, " | main ms cache");
        section(out, report, " | builds/frame");
        section(out, report, " | builds by cause");
        section(out, report, " | rebuilds/frame");
        section(out, report, " | main thread frame");
        section(out, report, " | cascade layers");
        gpuDetails(out, report, end);
        return out.toString();
    }

    private static void gpuDetails(StringBuilder out, String report, int start) {
        if (!report.startsWith(GPU_PARTS, start)) {
            return;
        }
        int from = start + GPU_PARTS.length();
        int end = report.indexOf(" | ", from);
        Matcher detail = GPU_DETAIL.matcher(report).region(from, end < 0 ? report.length() : end);
        String prefix = " | gpu detail ms ";
        while (detail.find()) {
            out.append(prefix).append(detail.group(1));
            prefix = ", ";
        }
    }

    private static void section(StringBuilder out, String report, String label) {
        int from = report.indexOf(label);
        if (from >= 0) {
            int end = report.indexOf(" | ", from + label.length());
            int to = end < 0 ? report.length() : end;
            out.append(report, from, Math.min(to, from + 350));
        }
    }
}
