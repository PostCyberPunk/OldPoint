package oldpoint.viewpoint;

import org.joml.Matrix4f;
import org.joml.Vector4f;
import org.lwjgl.system.MemoryUtil;
import viewpoint.core.View;
import viewpoint.input.FreeCam;
import viewpoint.platform.ShaderPacks;
import viewpoint.platform.VertexFormat;
import viewpoint.render.ChunkMeshData;
import viewpoint.render.FrameContext;
import viewpoint.render.SceneData;
import zombie.core.textures.TextureID;

/** Exercise VP's real tile packer and the two distinct view matrices without allocating GL resources. */
public final class TileVisibilityTest {
    private static void check(boolean result, String label) {
        if (!result) {
            throw new AssertionError(label);
        }
    }

    public static void main(String[] args) throws Exception {
        nearShadows();
        var state = new TileVisibility.State();
        var scene = new SceneData();
        var projection = new Matrix4f().ortho(-6, 6, -4, 4, 0.01f, 60);
        var source = MemoryUtil.memCallocFloat(4 * VertexFormat.STRIDE);
        source.put(VertexFormat.STRIDE, 1f);
        source.put(2 * VertexFormat.STRIDE, 1f);
        source.put(2 * VertexFormat.STRIDE + 1, 1f);
        source.put(3 * VertexFormat.STRIDE + 1, 1f);
        // ChunkMeshData takes ownership of the source buffer.
        var mesh = new ChunkMeshData(new TextureID[1], new int[] {0}, new int[] {4}, source, 0, null, null);
        try {
            scene.meshes[0] = mesh;
            scene.meshCount = 1;
            scene.meshOffsets[0] = 20;
            scene.meshOffsets[2] = -8;
            retainedUpload(scene, projection, mesh);
            state.begin(scene, projection, true);
            check(!state.outside(scene, 0, true), "unmeasured mesh must draw");
            state.observe(mesh);
            check(state.outside(scene, 0, true), "outside main view");
            check(!state.outside(scene, 0, false), "unrelated passes must draw");
            check(!state.outside(new SceneData(), 0, true), "other scene must draw");
            state.end();
            check(!state.outside(scene, 0, true), "no stale main camera");
            projection.translate(-20, 0, 0);
            state.begin(scene, projection, false);
            check(!state.outside(scene, 0, false), "offscreen building still casts into sun view");
            projection.translate(40, 0, 0);
            state.begin(scene, projection, false);
            check(state.outside(scene, 0, false), "changed light matrix applies on the next batch");
            state.begin(scene, projection.zero(), true);
            check(!state.outside(scene, 0, true), "invalid projection must draw");
            state.begin(scene, projection.identity(), true);
            scene.meshOffsets[0] = 0;
            check(!state.outside(scene, 0, true), "eye-ray depth adjustment preserves XY coverage");
            state.end();
            city(state, scene, mesh);
        } finally {
            mesh.discard();
        }
        System.out.println("PASS VP tile packing, main and shadow pass isolation, invalid matrices and cleanup");
    }

    private static final class ShadowPass {
        final boolean[] valid = {true, true, true};
    }

    private static void nearShadows() throws Exception {
        var valid = Class.forName("viewpoint.render.ShadowPass", false, TileVisibilityTest.class.getClassLoader())
                .getDeclaredField("valid");
        check(valid.getType() == boolean[].class && java.lang.reflect.Modifier.isFinal(valid.getModifiers()),
                "VP retains its cascade validity flags");
        var state = new NearShadow.State();
        var scene = new SceneData();
        var pass = new ShadowPass();
        var token = new Object();
        int refresh = 0, reuse = 0;
        long tick = 1_000_000L;
        // Three render draws per game capture. A repeated result must never chain.
        for (int frame = 0; frame < 30; frame++) {
            token = new Object();
            for (int draw = 0; draw < 3; draw++) {
                boolean skip = state.begin(pass, token, scene, 1, tick);
                check(skip == (draw == 1), "Invalid reuse " + frame + "/" + draw);
                if (skip) {
                    reuse++;
                } else {
                    refresh++;
                }
                state.complete();
                tick += 11_111_111L;
            }
        }
        check(refresh == 60 && reuse == 30, "near refresh count");
        check(!state.begin(pass, token, scene, 1, tick + 6_000_000L), "old map");
        check(!state.begin(pass, token, scene, 1, tick + 7_000_000L), "failed draw");
        state.complete();
        tick += 8_000_000L;
        pass.valid[0] = false;
        check(!state.begin(pass, token, scene, 1, tick++), "resized");
        pass.valid[0] = true;
        state.complete();
        scene.originZ = 1;
        check(!state.begin(pass, token, scene, 1, tick++), "shifted origin");
        state.complete();
        scene.sunX = 0.1f;
        check(!state.begin(pass, token, scene, 1, tick++), "sun moved");
        state.complete();
        check(!state.begin(pass, token, scene, 2, tick++), "pack changed");
        state.complete();
        scene.meshCount++;
        check(!state.begin(pass, token, scene, 2, tick++), "mesh count changed");
        state.complete();
        scene.snowLying.depth = 0.1f;
        check(!state.begin(pass, token, scene, 2, tick++), "snow");
        state.complete();
        scene.snowLying.depth = 0;
        check(!state.begin(pass, token, scene, 2, tick++), "after snow");
        state.complete();
        scene.cameraCut = true;
        check(!state.begin(pass, token, scene, 2, tick++), "camera cut");
        state.complete();
        scene.cameraCut = false;
        check(!state.begin(pass, token, scene, 2, tick++), "after camera cut");
        state.complete();
        check(!state.begin(new ShadowPass(), token, scene, 2, tick), "different pass");
        System.out.println("PASS simulated repeated captures: near refresh=" + refresh + " reuse=" + reuse);
    }

    private static void retainedUpload(SceneData scene, Matrix4f matrix, ChunkMeshData mesh) throws Exception {
        var frame = new FrameContext();
        frame.scene = scene;
        frame.viewProjection.set(matrix);
        var overhead = CameraController.class.getDeclaredField("topDown");
        overhead.setAccessible(true);
        boolean saved = overhead.getBoolean(null), enabled = View.enabled, free = FreeCam.active;
        var pack = ShaderPacks.drawn();
        try {
            View.enabled = true;
            FreeCam.active = false;
            overhead.setBoolean(null, false);
            TileVisibility.observe(mesh);
            TileVisibility.surface(frame);
            check(!TileVisibility.outside(scene, 0, true), "normal view must keep native draws");
            TileVisibility.end();
            overhead.setBoolean(null, true);
            ShaderPacks.linked(null);
            TileVisibility.surface(frame);
            check(!TileVisibility.outside(scene, 0, true), "unknown pack must keep native draws");
            TileVisibility.end();
            ShaderPacks.linked(pack);
            TileVisibility.surface(frame);
            check(TileVisibility.outside(scene, 0, true), "lost a mesh uploaded before switching to overhead");
        } finally {
            TileVisibility.end();
            ShaderPacks.linked(pack);
            overhead.setBoolean(null, saved);
            View.enabled = enabled;
            FreeCam.active = free;
        }
    }

    private static void city(TileVisibility.State state, SceneData scene, ChunkMeshData mesh) {
        var slab = new TileMeshBounds(-8, 0, -8, 0, 2.45f, 0, 0, false);
        state.boxes.put(mesh, slab);
        var clip = new Vector4f();
        int cases = 0, visible = 0, skipped = 0;
        for (int angle = 0; angle < 360; angle += 45) {
            float x = (float) Math.sin(Math.toRadians(angle));
            float z = (float) Math.cos(Math.toRadians(angle));
            for (int distance : new int[] {40, 90, 160}) {
                for (boolean main : new boolean[] {true, false}) {
                    var matrix = main ? new Matrix4f().perspective(Layout.FOV, 16f / 9f, 1f, 800f)
                            : new Matrix4f().ortho(-32, 32, -32, 32, 0.1f, 800f);
                    matrix.lookAt(x * distance, distance * 0.8f, z * distance, 0, 0, 0, 0, 1, 0);
                    state.begin(scene, matrix, main);
                    for (int i = -8; i <= 8; i++) {
                        for (int j = -8; j <= 8; j++) {
                            for (int floor = -1; floor <= 7; floor++) {
                                float[] pos = scene.meshOffsets;
                                pos[0] = i * 8;
                                pos[1] = floor * 2.45f;
                                pos[2] = j * 8;
                                int common = 15;
                                // Only a shared clip-plane violation proves that every triangle is outside.
                                for (int c = 0; c < 8; c++) {
                                    clip.set(pos[0] - ((c & 1) == 0 ? 0 : 8), pos[1] + ((c & 2) == 0 ? 0 : 2.45f),
                                            pos[2] - ((c & 4) == 0 ? 0 : 8), 1).mul(matrix);
                                    common &= (clip.x < -clip.w ? 1 : 0) | (clip.x > clip.w ? 2 : 0)
                                            | (clip.y < -clip.w ? 4 : 0) | (clip.y > clip.w ? 8 : 0);
                                }
                                boolean outside = state.outside(scene, 0, main);
                                if (common == 0) {
                                    visible++;
                                    check(!outside, "clipped visible floor or caster at angle " + angle);
                                }
                                if (outside) {
                                    skipped++;
                                }
                                cases++;
                            }
                        }
                    }
                    state.end();
                }
            }
        }
        check(visible > 0 && skipped > 0, "missing visible or offscreen fixtures");
        System.out.println("PASS city clip-plane checks=" + cases + " potentially visible=" + visible);
    }
}
