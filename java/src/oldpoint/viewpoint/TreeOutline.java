package oldpoint.viewpoint;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GLCapabilities;
import static org.lwjgl.opengl.GL11.*;
import static org.lwjgl.opengl.GL13.*;
import static org.lwjgl.opengl.GL14.glBlendFuncSeparate;
import static org.lwjgl.opengl.GL20.*;
import static org.lwjgl.opengl.GL30.*;
import static org.lwjgl.opengl.GL33.GL_SAMPLER_BINDING;
import static org.lwjgl.opengl.GL33.glBindSampler;
import viewpoint.platform.Gl;
import viewpoint.platform.GlProgram;
import viewpoint.render.FrameContext;
import viewpoint.render.SceneData;
import viewpoint.render.Targets;
import viewpoint.render.WorldRenderer;

/** A raw, depth-tested tree mask independent of loot targets and their glow. */
final class TreeOutline {
    // Temporarily borrow the VP target mask unit. Restore it before returning to VP.
    private static final int DEPTH_UNIT = 51;
    private static TreeOutline instance;

    private final Field targets = field(WorldRenderer.class, "targets");
    private final Field depth = field(Targets.class, "depth");
    private final Field irisDrawn = field(WorldRenderer.class, "irisDrawn");
    private final Field plain = field(FrameContext.class, "plainViewProjection");
    private final GLCapabilities context = GL.getCapabilities();
    private int fbo, texture, width, height;
    private static final float[] CLEAR = new float[4];
    private final Method drawMeshes;
    private final Matrix4f irisViewProjection = new Matrix4f();
    private final int[] viewport = new int[4];
    private Field pipeline, irisTargets, irisUniforms, irisProjection, irisDepth;
    private GlProgram mask, edge;

    private static Field field(Class<?> type, String name) throws ReflectiveOperationException {
        Field result = type.getDeclaredField(name);
        result.setAccessible(true);
        return result;
    }

    private TreeOutline() throws ReflectiveOperationException {
        drawMeshes = Class.forName("viewpoint.render.Meshes")
                .getDeclaredMethod("draw", SceneData.class, GlProgram.class, byte.class, boolean[].class);
        drawMeshes.setAccessible(true);
    }

    static boolean draw(FrameContext frame, boolean[] chosen) throws ReflectiveOperationException {
        if (instance == null || instance.context != GL.getCapabilities()) {
            instance = new TreeOutline();
        }
        return instance.render(frame, chosen);
    }

    private void ensure(int w, int h) {
        if (fbo != 0 && width == w && height == h) {
            return;
        }
        int next = Gl.texture(GL_R8, w, h, GL_RED, GL_UNSIGNED_BYTE, GL_NEAREST);
        int buffer = glGenFramebuffers();
        if (next != 0 && buffer != 0) {
            glBindFramebuffer(GL_DRAW_FRAMEBUFFER, buffer);
            glFramebufferTexture2D(GL_DRAW_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, next, 0);
            if (glCheckFramebufferStatus(GL_DRAW_FRAMEBUFFER) == GL_FRAMEBUFFER_COMPLETE) {
                if (fbo != 0) {
                    glDeleteFramebuffers(fbo);
                    glDeleteTextures(texture);
                }
                fbo = buffer;
                texture = next;
                width = w;
                height = h;
                return;
            }
        }
        glDeleteFramebuffers(buffer);
        glDeleteTextures(next);
        throw new IllegalStateException("Incomplete tree mask");
    }

    private boolean render(FrameContext frame, boolean[] chosen) throws ReflectiveOperationException {
        int sceneDepth;
        Matrix4f vp, projection;
        float shiftX = 0, shiftY = 0;
        if (irisDrawn.getBoolean(null)) {
            if (pipeline == null) {
                Class<?> type = Class.forName("viewpoint.render.IrisPipeline");
                irisTargets = field(type, "targets");
                irisUniforms = field(type, "uniforms");
                irisDepth = field(irisTargets.getType(), "depth");
                irisProjection = field(irisUniforms.getType(), "projection");
                pipeline = field(Class.forName("viewpoint.render.IrisMode"), "pipeline");
            }
            Object current = pipeline.get(null);
            if (current == null) {
                return false;
            }
            sceneDepth = irisDepth.getInt(irisTargets.get(current));
            projection = (Matrix4f) irisProjection.get(irisUniforms.get(current));
            vp = irisViewProjection.set(projection).mul(frame.view);
        } else {
            sceneDepth = depth.getInt(targets.get(null));
            vp = (Matrix4f) plain.get(frame);
            projection = frame.jitteredProjection;
            // Keep the silhouette still. Only move the depth lookup to the raster sample.
            // For a perspective matrix clip.w = -view.z, hence the minus sign on the jitter.
            shiftX = depthShift(frame.scene.projection.m20(), projection.m20());
            shiftY = depthShift(frame.scene.projection.m21(), projection.m21());
        }
        if (sceneDepth == 0 || !vp.isFinite() || !projection.isFinite() || projection.m32() == 0) {
            return false;
        }

        boolean test = glIsEnabled(GL_DEPTH_TEST), blend = glIsEnabled(GL_BLEND);
        boolean cull = glIsEnabled(GL_CULL_FACE), scissor = glIsEnabled(GL_SCISSOR_TEST);
        int previousDraw = glGetInteger(GL_DRAW_FRAMEBUFFER_BINDING);
        int previousProgram = glGetInteger(GL_CURRENT_PROGRAM);
        int previousVao = glGetInteger(GL_VERTEX_ARRAY_BINDING);
        int active = glGetInteger(GL_ACTIVE_TEXTURE);
        glGetIntegerv(GL_VIEWPORT, viewport);
        glActiveTexture(GL_TEXTURE0);
        int previousArt = glGetInteger(GL_TEXTURE_BINDING_2D);
        int previousArtSampler = glGetInteger(GL_SAMPLER_BINDING);
        glActiveTexture(GL_TEXTURE0 + DEPTH_UNIT);
        int previousDepth = glGetInteger(GL_TEXTURE_BINDING_2D);
        int sampler = glGetInteger(GL_SAMPLER_BINDING);
        try {
            // Match the final output resolution even when the scene is rendered at a smaller size.
            ensure(frame.outputWidth > 0 ? frame.outputWidth : frame.width,
                    frame.outputHeight > 0 ? frame.outputHeight : frame.height);
            glBindSampler(DEPTH_UNIT, 0);
            glBindTexture(GL_TEXTURE_2D, sceneDepth);
            glActiveTexture(GL_TEXTURE0);
            if (mask == null) {
                mask = GlProgram.create("OldPoint visible trees", "shadow.vert", "target_mask.frag");
                mask.sampler("uTexture", 0);
                mask.sampler("uPlantSlots", 48);
                mask.sampler("uFloorPages", 41);
                mask.sampler("uOPTreeDepth", DEPTH_UNIT);
                edge = GlProgram.create("OldPoint tree line", "screen.vert", "oldpoint_tree_edge.frag");
                edge.sampler("uOPTreeMask", DEPTH_UNIT);
                if (!mask.has("uOPTreeDepth") || !mask.has("uOPTreeMaskPass") || !edge.has("uOPTreeMask")) {
                    throw new IllegalStateException("Missing tree shader inputs");
                }
            }
            glDisable(GL_SCISSOR_TEST);
            glDisable(GL_DEPTH_TEST);
            glDisable(GL_BLEND);
            glDisable(GL_CULL_FACE);
            glBindFramebuffer(GL_DRAW_FRAMEBUFFER, fbo);
            glViewport(0, 0, width, height);
            glClearBufferfv(GL_COLOR, 0, CLEAR);
            mask.use();
            mask.set("uViewProjection", vp);
            // FrameUniforms uploads time even in still air. Only freeze the hidden silhouette.
            mask.set("uPlantSway", 0f, 0f, 0f, 0f);
            mask.set("uEye", frame.eyeX, frame.eyeY, frame.eyeZ);
            mask.set("uOPTreeDepthUV", 1f / width, 1f / height, shiftX, shiftY);
            mask.set("uOPTreeDepthScale", projection.m32());
            mask.setInt("uOPTreeMaskPass", 1);
            drawMeshes.invoke(null, frame.scene, mask, SceneData.VISIBLE, chosen);

            return true;
        } finally {
            glBindFramebuffer(GL_DRAW_FRAMEBUFFER, previousDraw);
            glViewport(viewport[0], viewport[1], viewport[2], viewport[3]);
            restore(GL_SCISSOR_TEST, scissor);
            restore(GL_DEPTH_TEST, test);
            restore(GL_BLEND, blend);
            restore(GL_CULL_FACE, cull);
            glUseProgram(previousProgram);
            glBindVertexArray(previousVao);
            Gl.bind(DEPTH_UNIT, previousDepth);
            glBindSampler(DEPTH_UNIT, sampler);
            Gl.bind(0, previousArt);
            glBindSampler(0, previousArtSampler);
            glActiveTexture(active);
        }
    }

    private static void restore(int flag, boolean enabled) {
        if (enabled) {
            glEnable(flag);
        } else {
            glDisable(flag);
        }
    }

    // The same final output and viewport used by PlayerOutline. Draw first so the player wins.
    static void composite() {
        if (instance == null || instance.context != GL.getCapabilities()) {
            return;
        }
        int program = glGetInteger(GL_CURRENT_PROGRAM), vao = glGetInteger(GL_VERTEX_ARRAY_BINDING);
        int active = glGetInteger(GL_ACTIVE_TEXTURE);
        boolean test = glIsEnabled(GL_DEPTH_TEST), blend = glIsEnabled(GL_BLEND), cull = glIsEnabled(GL_CULL_FACE);
        int src = glGetInteger(GL_BLEND_SRC_RGB), dst = glGetInteger(GL_BLEND_DST_RGB);
        int srcA = glGetInteger(GL_BLEND_SRC_ALPHA), dstA = glGetInteger(GL_BLEND_DST_ALPHA);
        glActiveTexture(GL_TEXTURE0 + DEPTH_UNIT);
        int previous = glGetInteger(GL_TEXTURE_BINDING_2D), sampler = glGetInteger(GL_SAMPLER_BINDING);
        try {
            glDisable(GL_DEPTH_TEST);
            glDisable(GL_CULL_FACE);
            glEnable(GL_BLEND);
            glBlendFuncSeparate(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA, GL_ZERO, GL_ONE);
            instance.edge.use();
            Gl.bind(DEPTH_UNIT, instance.texture);
            glBindSampler(DEPTH_UNIT, 0);
            Gl.screenTriangle();
        } finally {
            Gl.bind(DEPTH_UNIT, previous);
            glBindSampler(DEPTH_UNIT, sampler);
            glActiveTexture(active);
            glUseProgram(program);
            glBindVertexArray(vao);
            glBlendFuncSeparate(src, dst, srcA, dstA);
            restore(GL_DEPTH_TEST, test);
            restore(GL_BLEND, blend);
            restore(GL_CULL_FACE, cull);
        }
    }

    static float depthShift(float plain, float jittered) {
        return (plain - jittered) * 0.5f;
    }

    static String shader(String path, String source) {
        if (path.equals("target_mask.frag") && !source.contains("uOPTreeDepth")) {
            return source.replace("out vec4 fragColor;", TreeCards.CROWN + """
                    in vec3 vOPTreeLocal;
                    flat in vec2 vOPTreeTrim;
                    out vec4 fragColor;
                    uniform int uOPTreeMaskPass;
                    uniform sampler2D uOPTreeDepth;
                    uniform vec4 uOPTreeDepthUV;
                    uniform float uOPTreeDepthScale;
                    """).replace("fragColor = vec4(1.0);", """
                    if (uOPTreeMaskPass!=0) {
                      if (vOPTreeTrim.x>=0.5 && opTreeCrown(vOPTreeLocal,vOPTreeTrim.y)) discard;
                      vec2 uv=gl_FragCoord.xy*uOPTreeDepthUV.xy+uOPTreeDepthUV.zw;
                      ivec2 size=textureSize(uOPTreeDepth,0);
                      float scene=texelFetch(uOPTreeDepth,clamp(ivec2(uv*vec2(size)),ivec2(0),size-1),0).r;
                      // gl_FragCoord already includes VP's relief and the actual near/far planes.
                      // Allow 0.06 scene units along the view axis, with either depth ordering.
                      float bias=0.03*abs(uOPTreeDepthScale)*gl_FragCoord.w*gl_FragCoord.w+0.0000002;
                      if ((scene-gl_FragCoord.z)*sign(uOPTreeDepthScale)>bias) discard;
                    }
                    fragColor = vec4(1.0);
                    """);
        }
        return source;
    }

    // A one-pixel inner edge. Leave all the original gaps in the leaves and between branches.
    static final String EDGE = """
            #version 330
            in vec2 vUv;
            uniform sampler2D uOPTreeMask;
            out vec4 fragColor;
            #include "lib/panini.glsl"
            void main() {
              ivec2 size=textureSize(uOPTreeMask,0);
              ivec2 p=clamp(ivec2(paniniFrame(vUv)*vec2(size)),ivec2(0),size-1);
              if (texelFetch(uOPTreeMask,p,0).r<0.5) discard;
              float sides=texelFetch(uOPTreeMask,max(p-ivec2(1,0),ivec2(0)),0).r
                         +texelFetch(uOPTreeMask,max(p-ivec2(0,1),ivec2(0)),0).r
                         +texelFetch(uOPTreeMask,min(p+ivec2(1,0),size-1),0).r
                         +texelFetch(uOPTreeMask,min(p+ivec2(0,1),size-1),0).r;
              if (sides>3.5) discard;
              fragColor=vec4(0.02,0.015,0.01,0.78);
            }
            """;
}
