package oldpoint.viewpoint;

import java.nio.charset.StandardCharsets;
import org.joml.FrustumIntersection;
import viewpoint.render.FarRelief;
import viewpoint.render.FrameContext;
import viewpoint.render.SceneData;

/** Exercises CPU bounds and the dispatch arithmetic against the installed VP resources, without a GL context. */
public final class GrassBudgetTest {
    private GrassBudgetTest() {}

    public static void main(String[] args) throws Exception {
        shaders();
        if (Boolean.getBoolean("oldpoint.nativeGrass")) {
            var frame = new FrameContext();
            frame.scene = new SceneData();
            require(!OverheadGrass.beginDraw(null, frame), "Native pass skipped");
            // No GL object is needed when every hook leaves Viewpoint's draw alone.
            OverheadGrass.afterStorageBegin(null, false, null);
            require(!OverheadGrass.dispatch(new Object[]{64, 96, 0.0, 0.0}), "Native bands replaced");
            OverheadGrass.drawLighting(null);
            OverheadGrass.endDraw();
            System.out.println("PASS: Native grass bypass");
            return;
        }
        storage();
        budgets();
        bounds();
        System.out.println("PASS: Grass budgets, queue coverage, relief bounds and shader branches");
    }

    private static void storage() throws Exception {
        var type = Class.forName("viewpoint.render.GrassStorage");
        var constructor = type.getDeclaredConstructor();
        var tiers = type.getDeclaredMethod("tiers", long.class, long.class, int.class);
        var near = type.getDeclaredField("nearMost");
        var far = type.getDeclaredField("farMost");
        require(constructor.trySetAccessible() && tiers.trySetAccessible()
                && near.trySetAccessible() && far.trySetAccessible(), "VP storage layout inaccessible");
        Object storage = constructor.newInstance();
        require(OverheadGrass.storageCapacity(null) == 0 && OverheadGrass.storageCapacity(new Object()) == 0
                && OverheadGrass.storageCapacity(storage) == 0, "Missing or empty storage accepted");
        for (int capacity : new int[]{300000, 16384, 16}) {
            int[] split = (int[]) tiers.invoke(null, 64L * capacity, 0L, capacity);
            near.setInt(storage, split[0]);
            far.setInt(storage, split[1]);
            require(OverheadGrass.storageCapacity(storage) == capacity, "Stale or wrong VP storage size");
            require(OverheadGrass.checkedCapacity(split[0], split[1], split[0]) == capacity, "Uniform fallback");
        }
        near.setInt(storage, 1);
        far.setInt(storage, 15);
        require(OverheadGrass.storageCapacity(storage) == 0, "Incompatible tier layout did not fall back");
        require(OverheadGrass.checkedCapacity(16, 16, 32) == 0
                && OverheadGrass.checkedCapacity(-16, 32, -16) == 0
                && OverheadGrass.checkedCapacity(16, 1, 16) == 0
                && OverheadGrass.checkedCapacity(1 << 30, 1 << 30, 1 << 30) == 0
                && OverheadGrass.checkedCapacity(1 << 29, 0, 1 << 29) == 0, "Bad uniform range accepted");
    }

    private static void shaders() throws Exception {
        for (String file : new String[]{"grass_blades.comp", "grass.vert"}) {
            try (var stream = GrassBudgetTest.class.getResourceAsStream("/viewpoint/shaders/" + file)) {
                String source = new String(stream.readAllBytes(), StandardCharsets.UTF_8);
                String output = OverheadGrass.shader(file, source);
                if (Boolean.getBoolean("oldpoint.nativeGrass")) {
                    require(output == source, "Native grass source changed");
                } else if (file.endsWith(".comp")) {
                    require(output.contains("gl_NumWorkGroups.x * gl_WorkGroupSize.x"), "Missing batched queue");
                    require(output.contains("queued > tileCount") && output.contains("slot >= uint(uSquaresX"),
                            "Missing queue bounds");
                    require(output.contains("tier = GRASS_FAR;") && output.contains("uFarMost == 0"),
                            "Fringe disabled path missing");
                    String unknown = source.replace("local_size_x = 64", "local_size_x = 32");
                    require(OverheadGrass.shader(file, unknown) == unknown, "Unknown group size patched");
                } else {
                    require(output.contains("uOPGrassFarBase"), "Missing fringe base");
                    String unknown = source.replace("int blade = uFirst +", "int blade = 0 +");
                    require(OverheadGrass.shader(file, unknown) == unknown, "Unknown vertex layout patched");
                }
            }
        }
    }

    private static void budgets() {
        for (int capacity : new int[]{16, 32, 512, 2048, 16384, 81920, 131072, 300000}) {
            for (int count : new int[]{1, 15, 16, 17, 63, 64, 65, 256, 4096, 65536}) {
                for (int blades : new int[]{1, 96, 1152}) {
                    check(capacity, count, blades, true);
                    check(capacity, count, blades, false);
                }
            }
        }
        var full = OverheadGrass.budget(300000, 65536, 1152, true, true);
        require(full.usable() >= 274256 && full.fringe() > 0, "Lost near capacity or fringe");
        require(full.groups() * 64 < 75000, "Sparse dispatch still launches the full buffer");
        var single = OverheadGrass.budget(300000, 65536, 1152, true, false);
        require(single.fringe() == 0 && single.usable() == 283616, "Unpatched vertex needs near-only draw");
    }

    private static void check(int capacity, int count, int blades, boolean queue) {
        var b = OverheadGrass.budget(capacity, count, blades, queue, true);
        require(b.usable() > 0 && b.usable() % 16 == 0 && b.fringe() % 16 == 0, "Unaligned indirect draw");
        require(b.usable() + b.fringe() <= capacity && b.slots() > 0, "Blade range overflow");
        int lanes = b.groups() * 64;
        if (b.queueOffset() == 0) {
            int samples = (count + b.stride() - 1) / b.stride();
            require(samples * b.slots() <= b.usable() && samples * b.slots() <= lanes, "Incomplete native stride");
            return;
        }
        require(queue && b.queueOffset() == (b.usable() + b.fringe()) * 4, "Aliased queue");
        require(b.queueOffset() + count <= capacity * 4, "Queue overflow");
        for (int queued : new int[]{1, Math.min(50, count), count}) {
            int per = Math.min(blades, b.usable() / queued);
            int total = per * queued;
            require(per > 0 && total <= b.usable() && total <= lanes * 4, "Missing work or oversized batch");
            // Each index has a unique lane and iteration, even when the last batch is partial.
            int done = 0;
            for (int lane = 0; lane < lanes; lane++) {
                for (int i = lane; i < total; i += lanes) {
                    require(i / per < queued && i % lanes == lane, "Queue index out of range");
                    done++;
                }
            }
            require(done == total, "Lost candidates");
        }
    }

    private static void bounds() {
        var frame = new FrameContext();
        var scene = new SceneData();
        frame.scene = scene;
        scene.originX = -128.25;
        scene.originZ = -128.5;
        var heights = new short[65 * 65];
        var field = new FarRelief.Field(65, 65, heights, null, null, null, null);
        scene.relief = new FarRelief.Lift(field, 0.5f, 0, 128.25, 128.5);
        for (int i = 0; i < heights.length; i++) {
            heights[i] = (short) ((i * 719) % 1200);
        }
        for (int distance : new int[]{12, 45, 100, 450}) {
            for (int angle = 0; angle < 360; angle += 45) {
                float a = (float) Math.toRadians(angle);
                frame.viewProjection.setPerspective(0.6f, 1.78f, 0.5f, 2000f)
                        .lookAt(distance * (float) Math.sin(a), distance, distance * (float) Math.cos(a),
                                0, 0, 0, 0, 1, 0);
                var tiles = OverheadGrass.visibleTiles(frame);
                if (distance <= 45) {
                    require(tiles.width() * tiles.height() < 65536, "Near view still scans the full map");
                }
                var planes = new FrustumIntersection(frame.viewProjection);
                for (int y = 0; y < 256; y++) {
                    for (int x = 0; x < 256; x++) {
                        float h = scene.relief.scene(x + 0.5, y + 0.5);
                        if (planes.testSphere(127.75f - x, h + 1.2f, 128f - y, 4.1f)) {
                            require(x >= tiles.x() && x < tiles.x() + tiles.width()
                                    && y >= tiles.y() && y < tiles.y() + tiles.height(), "Clipped a visible blade");
                        }
                    }
                }
            }
        }
        scene.relief = new FarRelief.Lift(null, 1, 0, 0, 0);
        var fallback = OverheadGrass.visibleTiles(frame);
        require(fallback.width() * fallback.height() == 65536, "Missing relief grid must fail open");
    }

    private static void require(boolean ok, String what) {
        if (!ok) {
            throw new AssertionError(what);
        }
    }
}
