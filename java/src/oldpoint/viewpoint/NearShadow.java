package oldpoint.viewpoint;

import java.lang.ref.WeakReference;
import me.zed_0xff.zombie_buddy.Patch;
import viewpoint.platform.ShaderPacks;
import viewpoint.render.SceneData;

/** Keep VP's completed near sun map for at most one intermediate on-foot draw of the same capture. */
public final class NearShadow {
    private static final boolean NATIVE = Boolean.getBoolean("oldpoint.nativeSunUpdates");
    private static final ThreadLocal<State> states = ThreadLocal.withInitial(State::new);

    private NearShadow() {}

    static final class State {
        private WeakReference<Object> owner = new WeakReference<>(null);
        private boolean[] valid;
        private Object capture;
        private boolean ready;
        private long drawnAt, stamp;
        private int generation, meshes;
        private float sunX, sunY, sunZ, reach, ground, levels;
        private double x, y, z;
        private int reused, checked;

        // ShadowPass.makeCascades clears this array on resize. Keep only the array, never the renderer.
        private void bind(Object pass) {
            owner = new WeakReference<>(pass);
            ready = false;
            valid = null;
            try {
                var field = pass.getClass().getDeclaredField("valid");
                field.setAccessible(true);
                valid = (boolean[]) field.get(pass);
            } catch (ReflectiveOperationException | RuntimeException unavailable) {
                System.out.println("[OldPoint] using native near sun updates: " + unavailable);
            }
        }

        boolean begin(Object pass, Object snapshot, SceneData scene, int pack, long now) {
            if (snapshot == null || scene.cameraCut || scene.snow != 0 || scene.snowLying.depth > 0
                    || scene.snowLying.cover > 0) {
                clear();
                return false;
            }
            if (owner.get() != pass) {
                bind(pass);
            }
            if (valid == null || valid.length == 0) {
                return false;
            }
            checked++;
            // originY includes FarRelief.sink. Both inputs must match before VP can keep its drawn matrix.
            float elevation = scene.relief == null ? 0 : scene.relief.ground();
            float scale = scene.relief == null ? 0 : scene.relief.levels();
            long age = now - drawnAt;
            if (ready && capture == snapshot && generation == pack && valid[0]
                    && age > 0 && age <= 16_666_667L && stamp == scene.timeNanos && meshes == scene.meshCount
                    && x == scene.originX && y == scene.originY && z == scene.originZ
                    && ground == elevation && levels == scale && reach == scene.shadowReach
                    && sunX == scene.sunX && sunY == scene.sunY && sunZ == scene.sunZ) {
                reused++;
                clear();
                return true;
            }
            ready = false;
            capture = snapshot;
            generation = pack;
            drawnAt = now;
            stamp = scene.timeNanos;
            meshes = scene.meshCount;
            x = scene.originX;
            y = scene.originY;
            z = scene.originZ;
            ground = elevation;
            levels = scale;
            reach = scene.shadowReach;
            sunX = scene.sunX;
            sunY = scene.sunY;
            sunZ = scene.sunZ;
            return false;
        }

        void clear() {
            ready = false;
            capture = null;
        }

        void complete() {
            ready = capture != null;
        }
    }

    public static boolean begin(Object pass, SceneData scene) {
        var state = states.get();
        var snapshot = CameraDrawing.shadowCapture(scene);
        var pack = ShaderPacks.drawn();
        if (NATIVE || snapshot == null || pack == null || pack.pack == null || !pack.pack.builtIn
                || pack.pipeline == null || pack.pipeline.shadowResolution < 4096) {
            state.clear();
            return false;
        }
        return state.begin(pass, snapshot, scene, pack.generation, System.nanoTime());
    }

    public static void complete() {
        states.get().complete();
    }

    static String report() {
        var state = states.get();
        String report = " nearSunReused=" + state.reused + "/" + state.checked;
        state.reused = state.checked = 0;
        return report;
    }

    @Patch(className = "viewpoint.render.ShadowPass", methodName = "cascade", strictMatch = true)
    public static final class CascadePatch {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object pass, @Patch.Argument(0) SceneData scene,
                @Patch.Argument(1) int index, @Patch.Argument(2) byte mask) {
            return index == 0 && NearShadow.begin(pass, scene);
        }

        @Patch.OnExit
        public static void exit(@Patch.Argument(1) int index) {
            if (index == 0) {
                NearShadow.complete();
            }
        }
    }
}
