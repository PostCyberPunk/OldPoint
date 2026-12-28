package oldpoint.viewpoint;

import java.nio.IntBuffer;
import java.util.Arrays;
import java.util.Map;
import java.util.WeakHashMap;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import viewpoint.platform.GlProgram;

/**
 * Hands the light pass the player's line of sight as a uniform bit array. A texture would need a sampler unit, and
 * the heavier shader packs' light passes already use every one the driver allows.
 */
final class SightBits {
    private static final String NAME = "uOPVisionBits";
    private static final Map<GlProgram, Upload> uploads = new WeakHashMap<>();
    private record Upload(int id, int links, int location, int[] bits) {}
    private static final IntBuffer buffer = BufferUtils.createIntBuffer(VisionSystem.SIGHT_SIZE * VisionSystem.SIGHT_SIZE / 32);
    private static boolean failed;

    private SightBits() {}

    static boolean set(GlProgram program, VisionSystem.LineOfSight sight) {
        if (failed) {
            return false;
        }
        try {
            Upload cached = uploads.get(program);
            int id = program.id();
            int links = GlProgram.links();
            if (cached == null || cached.id != id || cached.links != links) {
                cached = new Upload(id, links, GL20.glGetUniformLocation(id, NAME + "[0]"), null);
                uploads.put(program, cached);
            }
            if (cached.location < 0) {
                return false;
            }
            if (Arrays.equals(cached.bits, sight.bits())) {
                return true;
            }
            buffer.clear();
            buffer.put(sight.bits()).flip();
            GL30.glUniform4uiv(cached.location, buffer);
            uploads.put(program, new Upload(id, links, cached.location, sight.bits()));
            return true;
        } catch (RuntimeException | LinkageError error) {
            failed = true;
            System.out.println("[OldPoint] line-of-sight shading disabled: " + error);
            return false;
        }
    }
}
