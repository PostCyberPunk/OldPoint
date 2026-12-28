package oldpoint.viewpoint;

import java.lang.reflect.Field;
import viewpoint.platform.GlProgram;
import viewpoint.render.FrameContext;
import viewpoint.render.SceneData;
import viewpoint.render.WorldRenderer;

/**
 * Overhead shading of everything outside the player's field of view, applied in the lighting pass so the arc
 * indicator, outlines and UI stay untouched. Like vanilla, it also covers squares hidden behind walls (the
 * player's line of sight on its own level). Darken follows vanilla's dimming; grade desaturates and cools the
 * area like PZ optimisation mods do. The cone is the native viewing angle used for zombie visibility.
 */
public final class VisionShade {
    static final int OFF = 0, DARKEN = 1, GRADE = 2;
    private static final String MODE = "uOPVisionMode";
    private static final String DATA =
            """
        uniform float uOPVisionMode;
        uniform float uOPVisionStrength;
        uniform vec3 uOPVisionCone; // render xz, half angle
        uniform vec4 uOPVisionAxis; // direction, inner and outer cosine thresholds
        uniform uvec4 uOPVisionBits[32];
        uniform vec4 uOPVisionGrid;
        uniform vec3 uOPVisionOrigin;
        float oldPointSeen(vec2 c) {
          if (c.x < 0.0 || c.y < 0.0 || c.x > 63.0 || c.y > 63.0) return 1.0;
          int i = int(c.y) * 64 + int(c.x);
          uint word = uOPVisionBits[i >> 7][(i >> 5) & 3];
          return float((word >> uint(i & 31)) & 1u);
        }
        float oldPointHidden(vec3 p, vec2 local, float radius) {
          if (uOPVisionGrid.z <= 0.0) return 0.0;
          // Back to game squares: render x and z are negated game x and y, storeys SQRT6 apart.
          vec2 game = -(p.xz + uOPVisionOrigin.xz);
          float level = floor((p.y + uOPVisionOrigin.y) / 2.4494896 + 0.02);
          if (abs(level - uOPVisionGrid.w) > 0.5) return 0.0;
          // Step a little toward the player so a wall's face reads the square in front of it.
          if (radius > 0.001) game -= local * (min(0.35, radius) / radius);
          // Blend the four nearest squares' centres for soft edges.
          vec2 g = game - uOPVisionGrid.xy - 0.5;
          vec2 b = floor(g);
          vec2 f = g - b;
          float seen = mix(
              mix(oldPointSeen(b), oldPointSeen(b + vec2(1.0, 0.0)), f.x),
              mix(oldPointSeen(b + vec2(0.0, 1.0)), oldPointSeen(b + vec2(1.0, 1.0)), f.x),
              f.y);
          return 1.0 - seen;
        }
        float oldPointOutsideView(vec2 local, float radius) {
          if (radius <= 0.9 || uOPVisionCone.z >= 3.1) return 0.0;
          // Only the feathered edge needs an angle. The dot product also handles the +/- pi seam.
          float facing = clamp(dot(local, uOPVisionAxis.xy) / radius, -1.0, 1.0);
          if (facing >= uOPVisionAxis.z) return 0.0;
          float outside = 1.0;
          if (facing > uOPVisionAxis.w) {
            // A direction near pi loses precision with acos, especially in a wide cone.
            float side = abs(dot(local, vec2(-uOPVisionAxis.y, uOPVisionAxis.x))) / radius;
            float angle = facing == 0.0 ? 1.57079633 : atan(side, facing);
            outside = smoothstep(uOPVisionCone.z - 0.14, uOPVisionCone.z + 0.14, angle);
          }
          return outside * smoothstep(0.9, 1.7, radius);
        }
        void main() {
          oldPointLightMain();
          if (uOPVisionMode < 0.5) return;
          float opDepth = texture(uDepth, vUv).r;
          if (opDepth >= 0.9999999) return;
          vec3 opPos = scenePos(vUv, opDepth);
          vec2 opLocal = uOPVisionCone.xy - opPos.xz;
          float opRadius = length(opLocal);
          float o = oldPointOutsideView(opLocal, opRadius);
          if (o < 1.0) o = max(o, oldPointHidden(opPos, opLocal, opRadius));
          o *= uOPVisionStrength;
          if (o <= 0.0) return;
          vec3 c = fragColor.rgb;
          if (uOPVisionMode < 1.5) {
            c *= 1.0 - 0.65 * o;
          } else {
            float l = dot(c, vec3(0.2126, 0.7152, 0.0722));
            c = mix(c, l * vec3(0.74, 0.83, 1.0) * 0.75, o);
          }
          fragColor.rgb = c;
        }
        """;

    private static volatile int mode = OFF;
    private static volatile float strength = 0.7f;
    private static Field frameField;
    private static volatile boolean failed;
    private static boolean reported;

    private VisionShade() {}

    public static void configure(int value, double percent) {
        mode = Math.max(OFF, Math.min(GRADE, value));
        strength = (float) Math.max(0, Math.min(1, percent / 100.0));
    }

    static boolean needsSight() {
        return mode != OFF && strength > 0 && !failed;
    }

    /** Wrap each light pass (base and shader packs) so the shading runs after its own output. */
    public static String shader(String path, String source) {
        if (source == null || !path.equals("light.frag") || source.contains(MODE)) {
            return source;
        }
        int main = source.indexOf("void main()");
        if (main < 0
                || !source.contains("out vec4 fragColor;")
                || !source.contains("scenePos(")
                || !source.contains("uDepth")
                || !source.contains("vUv")) {
            report("light pass layout not recognised; outside-view shading unavailable");
            return source;
        }
        String body = source.substring(main).replaceFirst("void main\\(\\)", "void oldPointLightMain()");
        report("outside-view shading attached");
        return source.substring(0, main) + body + "\n" + DATA;
    }

    public static void uniforms(Object value) {
        GlProgram program = (GlProgram) value;
        if (!program.has(MODE)) {
            return;
        }
        SceneData scene = needsSight() ? scene() : null;
        VisionSystem.Visual v = scene == null ? null : VisionSystem.visual(scene);
        if (v == null) {
            program.set(MODE, 0f);
            return;
        }
        program.set(MODE, (float) mode);
        program.set("uOPVisionStrength", strength);
        float half = (float) Math.toRadians(v.degrees()) * 0.5f;
        program.set("uOPVisionCone", (float) (-v.x() - scene.originX), (float) (-v.y() - scene.originZ), half);
        // Wide cones can have a feather that extends past pi. No direction is fully outside in that case.
        program.set(
                "uOPVisionAxis",
                (float) Math.cos(v.shadeHeading()),
                (float) Math.sin(v.shadeHeading()),
                (float) Math.cos(half - 0.14f),
                half + 0.14f > Math.PI ? -2f : (float) Math.cos(half + 0.14f));
        program.set("uOPVisionOrigin", (float) scene.originX, (float) scene.originY, (float) scene.originZ);
        VisionSystem.LineOfSight sight = VisionSystem.sight(scene);
        if (sight == null || !SightBits.set(program, sight)) {
            program.set("uOPVisionGrid", 0f, 0f, 0f, 0f);
            return;
        }
        program.set(
                "uOPVisionGrid",
                (float) sight.x0(),
                (float) sight.y0(),
                (float) VisionSystem.SIGHT_SIZE,
                (float) sight.level());
    }

    private static SceneData scene() {
        try {
            FrameContext frame = frame();
            return frame == null ? null : frame.scene;
        } catch (ReflectiveOperationException | RuntimeException error) {
            failed = true;
            System.out.println("[OldPoint] outside-view shading disabled: " + error);
            return null;
        }
    }

    private static FrameContext frame() throws ReflectiveOperationException {
        if (frameField == null) {
            Field field = WorldRenderer.class.getDeclaredField("frame");
            field.setAccessible(true);
            frameField = field;
        }
        return (FrameContext) frameField.get(null);
    }

    private static void report(String message) {
        if (!reported) {
            reported = true;
            System.out.println("[OldPoint] " + message);
        }
    }
}
