package oldpoint.viewpoint;

import java.lang.reflect.Field;
import java.nio.ByteBuffer;
import java.util.WeakHashMap;
import me.zed_0xff.zombie_buddy.Patch;
import org.joml.FrustumIntersection;
import org.joml.Matrix4f;
import viewpoint.platform.GlProgram;
import viewpoint.platform.ShaderPacks;
import viewpoint.render.ChunkMeshData;
import viewpoint.render.FrameContext;
import viewpoint.render.SceneData;

/** Cull only ordinary tile batches. Plants, models, draw plans and shadow residency belong to Viewpoint. */
public final class TileVisibility {
    private static final boolean BYPASS = Boolean.getBoolean("oldpoint.nativeTileDraws");
    private static final ThreadLocal<State> states = ThreadLocal.withInitial(State::new);

    private TileVisibility() {}

    static final class State {
        final WeakHashMap<ChunkMeshData, TileMeshBounds> boxes = new WeakHashMap<>();
        private final FrustumIntersection view = new FrustumIntersection();
        private final Matrix4f sides = new Matrix4f();
        private Field vertices, corners;
        private boolean unavailable;
        private SceneData scene;
        private boolean planned;
        private Matrix4f cascade;
        private SceneData shadowScene;
        private long nextReport, surfaces, skipped, shadows, skippedShadows, missing;
        private long measured, measureNanos, peakNanos;

        void observe(ChunkMeshData mesh) {
            if (unavailable || mesh.vertices() <= 0 || boxes.containsKey(mesh)) {
                return;
            }
            try {
                if (vertices == null) {
                    vertices = ChunkMeshData.class.getDeclaredField("verts");
                    vertices.setAccessible(true);
                    corners = ChunkMeshData.class.getDeclaredField("corners");
                    corners.setAccessible(true);
                }
                // On a successful upload VP frees this buffer. Retain only the measured bounds.
                // vertices() includes packed plant and model records after the ordinary tile corners.
                int count = corners.getInt(mesh);
                if (count <= 0 || count > mesh.vertices()) {
                    return;
                }
                long start = System.nanoTime();
                var box = TileMeshBounds.read((ByteBuffer) vertices.get(mesh), count);
                long elapsed = System.nanoTime() - start;
                measured++;
                measureNanos += elapsed;
                peakNanos = Math.max(peakNanos, elapsed);
                if (box != null) {
                    boxes.put(mesh, box);
                }
            } catch (ReflectiveOperationException | RuntimeException error) {
                unavailable = true;
                boxes.clear();
                System.out.println("[OldPoint] tile bounds unavailable, using native draws: " + error);
            }
        }

        void begin(SceneData target, Matrix4f matrix, boolean main) {
            scene = null;
            if (target == null || matrix == null || !matrix.isFinite() || unavailable) {
                return;
            }
            float determinant = matrix.determinant();
            if (!Float.isFinite(determinant) || determinant == 0f) {
                return;
            }
            // VP pulls decals along the eye ray. Ignore both depth planes, retaining the four side planes.
            // Shadow casters use their own light-space matrix, never the player's screen rectangle.
            sides.set(matrix).m02(0).m12(0).m22(0).m32(0);
            view.set(sides, false);
            planned = main;
            scene = target;
        }

        boolean outside(SceneData current, int index, boolean plan) {
            if (scene == null || scene != current || planned != plan) {
                return false;
            }
            var box = boxes.get(scene.meshes[index]);
            if (box == null) {
                missing++;
                return false;
            }
            int offset = index * 3;
            float[] pos = scene.meshOffsets;
            boolean culled = box.outside(view, pos[offset], pos[offset + 1], pos[offset + 2], scene.relief);
            if (plan) {
                surfaces++;
                if (culled) {
                    skipped++;
                }
            } else {
                shadows++;
                if (culled) {
                    skippedShadows++;
                }
            }
            return culled;
        }

        void end() {
            scene = null;
        }

        void report(long now) {
            if (now < nextReport) {
                return;
            }
            if (nextReport != 0) {
                System.out.println("[OldPoint] tile batches skipped/checked surfaces=" + skipped + "/" + surfaces
                        + " sun=" + skippedShadows + "/" + shadows + " unmeasured=" + missing
                        + " scans=" + measured + " scanUs(total/max)=" + measureNanos / 1000 + "/" + peakNanos / 1000
                        + NearShadow.report());
            }
            nextReport = now + 10_000_000_000L;
            surfaces = skipped = shadows = skippedShadows = missing = 0;
            measured = measureNanos = peakNanos = 0;
        }
    }

    private static boolean supportedPack() {
        if (BYPASS) {
            return false;
        }
        var pack = ShaderPacks.drawn();
        return pack != null && pack.pack != null && pack.pack.builtIn;
    }

    public static void observe(Object value) {
        // VP can keep uploaded chunks across camera switches. The CPU vertices only exist at upload.
        if (value instanceof ChunkMeshData mesh && supportedPack()) {
            states.get().observe(mesh);
        }
    }

    public static void surface(FrameContext frame) {
        if (frame != null && CameraDrawing.drawTopDown() && supportedPack()) {
            var state = states.get();
            state.begin(frame.scene, frame.viewProjection, true);
            state.report(System.nanoTime());
        }
    }

    public static void cascade(SceneData scene, Matrix4f matrix) {
        var state = states.get();
        state.shadowScene = scene;
        state.cascade = matrix;
    }

    public static void shadow(SceneData scene) {
        var state = states.get();
        // CascadeLayer.aim and .cascade rewrite the matrix between the static and extra draws.
        if (state.shadowScene == scene && state.cascade != null) {
            state.begin(scene, state.cascade, false);
        }
    }

    public static void startCascade(SceneData scene, Matrix4f matrix) {
        if (CameraDrawing.drawTopDown() && supportedPack()) {
            cascade(scene, matrix);
        }
    }

    public static boolean outside(SceneData scene, int index, boolean planned) {
        return states.get().outside(scene, index, planned);
    }

    public static void end() {
        states.get().end();
    }

    @Patch(className = "viewpoint.render.ChunkMeshData", methodName = "upload", strictMatch = true)
    public static final class UploadPatch {
        @Patch.OnEnter
        public static void enter(@Patch.This Object mesh) {
            TileVisibility.observe(mesh);
        }
    }

    @Patch(className = "viewpoint.render.SurfacePass", methodName = "gbuffer", strictMatch = true)
    public static final class SurfacePatch {
        @Patch.OnEnter
        public static void enter(@Patch.Argument(0) FrameContext frame) {
            TileVisibility.surface(frame);
        }

        @Patch.OnExit(onThrowable = Throwable.class)
        public static void exit() {
            TileVisibility.end();
        }
    }

    @Patch(className = "viewpoint.render.SurfacePass", methodName = "translucent", strictMatch = false)
    public static final class GlassPatch {
        @Patch.OnEnter
        public static void enter(@Patch.Argument(0) FrameContext frame) {
            TileVisibility.surface(frame);
        }

        @Patch.OnExit(onThrowable = Throwable.class)
        public static void exit() {
            TileVisibility.end();
        }
    }

    @Patch(className = "viewpoint.render.CascadeLayers", methodName = "draw", strictMatch = false)
    public static final class CascadePatch {
        @Patch.OnEnter
        public static void enter(@Patch.Argument(0) SceneData scene, @Patch.Argument(5) Matrix4f matrix) {
            TileVisibility.startCascade(scene, matrix);
        }

        @Patch.OnExit(onThrowable = Throwable.class)
        public static void exit() {
            TileVisibility.cascade(null, null);
        }
    }

    @Patch(className = "viewpoint.render.Meshes", methodName = "draw", strictMatch = true)
    public static final class ShadowPatch {
        // ZombieBuddy unwraps array argument types. Cloneable matches the boolean[] overload but not the
        // six-argument overload, which takes an int here and is called again by the four-argument one.
        @Patch.OnEnter
        public static void enter(@Patch.Argument(0) SceneData scene, @Patch.Argument(1) GlProgram program,
                @Patch.Argument(2) byte mask, @Patch.Argument(3) Cloneable chosen) {
            TileVisibility.shadow(scene);
        }

        @Patch.OnExit(onThrowable = Throwable.class)
        public static void exit() {
            TileVisibility.end();
        }
    }

    @Patch(className = "viewpoint.render.Meshes", methodName = "collect", strictMatch = true)
    public static final class CollectPatch {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) SceneData scene, @Patch.Argument(1) int index,
                @Patch.Argument(2) boolean planned) {
            return TileVisibility.outside(scene, index, planned);
        }
    }
}
