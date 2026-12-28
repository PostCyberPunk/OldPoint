package oldpoint.viewpoint;

import static org.lwjgl.opengl.GL20.glGetUniformi;
import static org.lwjgl.opengl.GL42.glMemoryBarrier;
import static org.lwjgl.opengl.GL43.GL_SHADER_STORAGE_BARRIER_BIT;
import static org.lwjgl.opengl.GL43.glDispatchCompute;

import java.lang.reflect.Field;
import me.zed_0xff.zombie_buddy.Patch;
import org.joml.FrustumIntersection;
import org.joml.Vector3f;
import viewpoint.platform.GlProgram;
import viewpoint.render.FarRelief;
import viewpoint.render.FrameContext;

/** Grows the nearest grass profile across the overhead view, using Viewpoint's existing buffers. */
public final class OverheadGrass {
    private static final boolean NATIVE_GRASS = Boolean.getBoolean("oldpoint.nativeGrass");
    private static final String ACTIVE = "uOPOverheadGrass";
    private static final String STRIDE = "uOPGrassTileStride";
    private static final String TILE_QUEUE = "uOPGrassTileQueue";
    private static final String MAIN = "void main() {";
    private static final String FAR_BASE = "uOPGrassFarBase";
    private static final String CULL =
            "if (outsideView(foot + vec3(0.0, 0.5 * tallest, 0.0), tallest * BLADE_SPREAD)) return;";
    private static final String CANDIDATE = """
            uint per = uint(uSlots), squareIndex = i / per, k = i - squareIndex * per;
              if (squareIndex >= uint(uSquaresX * uSquaresY)) return;""";
    private static final String NEAR_LIGHT = "uOPGrassNearLight";
    private static final String BAND_DENSITY =
            "float away = length(place - uEyeWorld), share = shareAt(away), u = (float(k) + 0.5) / float(uBlades);";
    private static final String BAND_TEST = "if (away < uInner || away >= uOuter || u >= share) return;";
    private static final String CAMERA_DISTANCE = "float fromEye = distance(foot, uEye);";
    private static final String CAMERA_DIRECTION = "vec2 toEye = uEye.xz - foot.xz;";
    private static final String TIER_TEST = "int tier = fromEye < uLodReach";
    private static final String WIDTH_SCALE = "min(pow(1.0 / share, WIDER_POWER), WIDER_MOST)";
    private static final String RANGE_FADE = "smoothstep(float(uReach), 0.85 * float(uReach), away)";
    private static final String PIXEL_FADE = """
            height *= smoothstep(PIXELS_NONE, PIXELS_FULL,
                  abs(uViewProjection[1].y) * height / max(clip.w, 0.001) * 0.5 * uScreenHeight);""";
    private static final String NORMAL_BLEND =
            "mix(NEAR_GROUND, FAR_GROUND, smoothstep(GROUND_FROM, GROUND_TO, distance(foot, uEye)))";

    private static final int MAP_SIDE = 256;
    private static final int COMPUTE_GROUP_SIZE = 64;
    private static final int DRAW_GROUP_SIZE = 16;
    private static final int VEC4S_PER_BLADE = 4;
    private static final int BATCH_SIZE = 4;
    private static final int BLOCK_SIDE = 16;
    private static final int RELIEF_SPACING = 4;
    // Viewpoint's longest blade is 0.8 units, with a height scale of up to 3.
    private static final int BLADE_MARGIN = 3;
    // VP tests a radius of 1.5 * height, plus the tile diagonal and half a square at the fringe.
    private static final float TILE_MARGIN = 5f;
    private static final ThreadLocal<Draw> current = new ThreadLocal<>();
    private static final ThreadLocal<FrustumIntersection> frusta = ThreadLocal.withInitial(FrustumIntersection::new);
    private static boolean reportedActive, reportedStorage;

    private OverheadGrass() {}

    public static String shader(String path, String source) {
        if (NATIVE_GRASS || source == null) {
            return source;
        }
        if ("grass.vert".equals(path) && !source.contains(NEAR_LIGHT)
                && source.contains("uniform int uSegments;") && source.contains(NORMAL_BLEND)
                && source.contains("int blade = uFirst +")) {
            return source.replace("uniform int uSegments;",
                            "uniform int uSegments;\nuniform int " + NEAR_LIGHT + ", " + FAR_BASE + ";")
                    .replace("int blade = uFirst +", "int blade = (uOPGrassNearLight == 1 && uFirst > 0"
                            + " ? uOPGrassFarBase : uFirst) +")
                    .replace(NORMAL_BLEND, NEAR_LIGHT + " == 1 ? NEAR_GROUND : " + NORMAL_BLEND);
        }
        if (!"grass_blades.comp".equals(path) || source.contains(ACTIVE)) {
            return source;
        }
        String shader = source.replace("\r\n", "\n");
        if (!shader.contains("layout(local_size_x = 64) in;") || !shader.contains("if (i == 0u) finish();")
                || !shader.contains("uniform int uFinish;") || !shader.contains(BAND_DENSITY)
                || !shader.contains(BAND_TEST) || !shader.contains(TIER_TEST) || !shader.contains(PIXEL_FADE)
                || !shader.contains(MAIN) || !shader.contains(CULL) || !shader.contains(CANDIDATE)
                || !shader.contains(WIDTH_SCALE) || !shader.contains(RANGE_FADE)
                || !shader.contains(CAMERA_DISTANCE) || !shader.contains(CAMERA_DIRECTION)) {
            return source;
        }
        return shader.replace("uniform int uFinish;",
                        "uniform int " + ACTIVE + ", " + STRIDE + ", " + TILE_QUEUE + ";\nuniform int uFinish;")
                .replace(MAIN, """
                        void oldPointQueueGrassTile(uint index) {
                          if (index >= uint(uSquaresX * uSquaresY)) return;
                          ivec2 square = ivec2(uCorner)
                              + ivec2(int(index) % uSquaresX, int(index) / uSquaresX);
                          uint value = valueAt(square);
                          bool grass = (value & 0xFFFFu) != 0u;
                          if (!grass && (value >> 18 & 1u) != 0u) {
                            for (int y = -1; y <= 1; y++) {
                              for (int x = -1; x <= 1; x++) {
                                uint beside = valueAt(square + ivec2(x, y));
                                grass = grass || ((beside & 0xFFFFu) != 0u && (beside >> 19 & 1u) == 0u);
                              }
                            }
                          }
                          if (!grass) return;
                          vec2 place = vec2(square) + 0.5;
                          float tallest = HEIGHTS[GRASS_WILD].y * uHeightScale;
                          vec3 foot = vec3(-place.x, 0.0, -place.y) - uSceneOrigin;
                          vec3 center = reliefLifted(foot) + vec3(0.0, 0.5 * tallest, 0.0);
                          float spread = 0.72 + tallest * BLADE_SPREAD;
                          // Variation can only expand the accepted sphere. Probe corners only on rejection.
                          if (outsideView(center, spread + 0.5)) {
                            if (uReliefGrid.z <= 0.0) return;
                            float lift = center.y - foot.y - 0.5 * tallest;
                            float variation = 0.0;
                            for (int y = -1; y <= 1; y += 2) {
                              for (int x = -1; x <= 1; x += 2) {
                                float corner = relief(reliefWorld(foot) + 0.5 * vec2(x, y)) * SQRT6;
                                variation = max(variation, abs(corner - lift));
                              }
                            }
                            if (outsideView(center, spread + variation + 0.5)) return;
                          }
                          // begin zeros the instance count. finish replaces it after the compute barrier.
                          uint slot = atomicAdd(draws[1], 1u);
                          if (slot >= uint(uSquaresX * uSquaresY)) return;
                          blades[uint(uOPGrassTileQueue) + slot] = vec4(float(index), 0.0, 0.0, 0.0);
                        }

                        void oldPointBlade(uint i, uint per, bool nearestGrass);

                        void main() {""")
                .replace(CULL, """
                        vec3 bladeCenter = foot + vec3(0.0, 0.5 * tallest, 0.0);
                          if (outsideView(bladeCenter, tallest * BLADE_SPREAD)) {
                            if (!nearestGrass || outsideView(bladeCenter, tallest * BLADE_SPREAD + 0.5)
                                || uFarMost == 0) return;
                            tier = GRASS_FAR;
                          }
                        """)
                .replace(CANDIDATE, """
                        if (uOPOverheadGrass == 2) {
                            oldPointQueueGrassTile(i);
                            return;
                          }
                          bool nearestGrass = uOPOverheadGrass == 1;
                          uint tileCount = uint(uSquaresX * uSquaresY);
                          uint per = uint(uSlots);
                          if (nearestGrass && uOPGrassTileQueue > 0) {
                            uint queued = draws[1];
                            if (queued == 0u || queued > tileCount) return;
                            per = min(uint(uBlades), uint(uNearMost) / queued);
                            // Each lane processes a few candidates only when the queue actually needs them.
                            uint stepSize = gl_NumWorkGroups.x * gl_WorkGroupSize.x;
                            for (; i < per * queued; i += stepSize) oldPointBlade(i, per, true);
                          } else if (per > 0u) {
                            oldPointBlade(i, per, nearestGrass);
                          }
                        }

                        void oldPointBlade(uint i, uint per, bool nearestGrass) {
                          uint tileCount = uint(uSquaresX * uSquaresY);
                          uint squareIndex = i / per, k = i % per;
                          if (nearestGrass && uOPGrassTileQueue > 0) {
                            squareIndex = uint(blades[uint(uOPGrassTileQueue) + squareIndex].x);
                          } else if (nearestGrass && uOPGrassTileStride > 1) {
                            uint first = squareIndex * uint(uOPGrassTileStride);
                            if (first >= tileCount) return;
                            ivec2 tile = ivec2(uCorner)
                                + ivec2(int(first) % uSquaresX, int(first) / uSquaresX);
                            uint span = min(uint(uOPGrassTileStride), tileCount - first);
                            squareIndex = first + min(uint(grassHash(tile, 0u).z * float(span)), span - 1u);
                          }
                          if (squareIndex >= tileCount) return;""")
                .replace(BAND_DENSITY, """
                        float away = nearestGrass ? 0.0 : length(place - uEyeWorld);
                          float share = nearestGrass ? 1.0 : shareAt(away);
                          float u = (float(k) + 0.5) / float(nearestGrass ? int(per) : uBlades);""")
                .replace(BAND_TEST, "if ((!nearestGrass && (away < uInner || away >= uOuter)) || u >= share) return;")
                .replace(CAMERA_DISTANCE,
                        "float fromEye = nearestGrass ? 0.0 : distance(foot, uEye);")
                .replace(TIER_TEST, "int tier = nearestGrass ? GRASS_NEAR : fromEye < uLodReach")
                .replace(RANGE_FADE, "(nearestGrass ? 1.0 : " + RANGE_FADE + ")")
                .replace(PIXEL_FADE, "if (!nearestGrass) { " + PIXEL_FADE + " }")
                .replace(CAMERA_DIRECTION,
                        "vec2 toEye = uOPOverheadGrass == 1"
                                + " ? -vec2(uViewProjection[0].w, uViewProjection[2].w) : uEye.xz - foot.xz;")
                .replace(WIDTH_SCALE, "(nearestGrass ? 1.0 : " + WIDTH_SCALE + ")");
    }

    /**
     * Returns true to skip the grass pass. Grass grows on the ground floor; from a basement the overhead view cuts
     * that floor away, but Viewpoint's grass map still holds it, so blades floated over the basement.
     */
    public static boolean beginDraw(Object pass, FrameContext frame) {
        if (NATIVE_GRASS || frame == null || frame.scene == null || !CameraDrawing.drawTopDown()) {
            return false;
        }
        var player = zombie.characters.IsoPlayer.getInstance();
        if (player != null && Math.floor(player.getZ()) < 0) {
            return true;
        }
        current.set(new Draw(pass, frame));
        return false;
    }

    public static void endDraw() {
        current.remove();
    }

    public static void afterStorageBegin(Object storage, boolean cards, GlProgram program) {
        if (NATIVE_GRASS) {
            return;
        }
        if (!cards && !reportedStorage && CameraDrawing.drawTopDown()) {
            reportedStorage = true;
            System.out.println("[OldPoint] overhead grass: frame hook=" + (current.get() != null)
                    + ", compute shader=" + program.has(ACTIVE));
        }
        if (!program.has(ACTIVE)) {
            return;
        }
        program.setInt(ACTIVE, 0);
        Draw draw = current.get();
        if (draw != null && !cards) {
            draw.program = program;
            draw.capacity = storageCapacity(storage);
        }
    }

    private static Field renderField(String owner, String name, Class<?> type) {
        try {
            var loader = OverheadGrass.class.getClassLoader();
            var field = Class.forName("viewpoint.render." + owner, false, loader).getDeclaredField(name);
            return field.getType() == type && field.trySetAccessible() ? field : null;
        } catch (ReflectiveOperationException | LinkageError | SecurityException ignored) {
            return null;
        }
    }

    // Resolve after GrassStorage loads. VP 0.1.7.2 begin sets both uNearMost and uFarFirst from nearMost.
    private static final class StorageFields {
        private static final Field NEAR = renderField("GrassStorage", "nearMost", int.class);
        private static final Field FAR = renderField("GrassStorage", "farMost", int.class);
    }

    static int storageCapacity(Object storage) {
        if (storage == null || StorageFields.NEAR == null || StorageFields.FAR == null) {
            return 0;
        }
        try {
            int near = StorageFields.NEAR.getInt(storage);
            int far = StorageFields.FAR.getInt(storage);
            if (near % DRAW_GROUP_SIZE != 0 || far % DRAW_GROUP_SIZE != 0) {
                return 0;
            }
            return checkedCapacity(near, far, near);
        } catch (IllegalAccessException | IllegalArgumentException unavailable) {
            return 0;
        }
    }

    static int checkedCapacity(int near, int far, int farFirst) {
        int capacity = near + far;
        if (farFirst != near || near < 0 || far < 0 || capacity <= 0 || capacity % DRAW_GROUP_SIZE != 0
                || capacity > Integer.MAX_VALUE / VEC4S_PER_BLADE) {
            return 0;
        }
        return capacity;
    }

    // The compute and vertex sources can be replaced independently by shader packs. A native vertex
    // program still reads VP's original far offset, so only draw the near tier in that case.
    private static final class VertexProgram {
        private static final Field DRAWN = renderField("GrassPass", "drawn", GlProgram.class);

        static boolean hasFringe(Object pass) {
            try {
                return DRAWN != null && DRAWN.get(pass) instanceof GlProgram program
                        && program.has(NEAR_LIGHT) && program.has(FAR_BASE);
            } catch (IllegalAccessException | IllegalArgumentException unavailable) {
                return false;
            }
        }
    }

    record Budget(int usable, int fringe, int queueOffset, int stride, int slots, int groups) {}

    static Budget budget(int capacity, int squareCount, int blades, boolean allowQueue, boolean hasFringe) {
        // Reserve at most 1/128 of the buffer for low-poly grass outside the view.
        int fringe = hasFringe ? capacity / (128 * DRAW_GROUP_SIZE) * DRAW_GROUP_SIZE : 0;
        int available = capacity - fringe;
        int queueGroups = 1 + (squareCount - 1) / (DRAW_GROUP_SIZE * VEC4S_PER_BLADE);
        int temporaryBlades = queueGroups * DRAW_GROUP_SIZE;
        boolean queue = allowQueue && available - temporaryBlades >= squareCount;
        int usable = queue ? available - temporaryBlades : available;
        int stride = queue ? 1 : 1 + (squareCount - 1) / usable;
        int sampledSquares = 1 + (squareCount - 1) / stride;
        int slots = queue ? blades : Math.min(blades, usable / sampledSquares);
        int candidates = (int) Math.min(usable, (long) sampledSquares * slots);
        int groupSize = queue ? COMPUTE_GROUP_SIZE * BATCH_SIZE : COMPUTE_GROUP_SIZE;
        int groups = 1 + (candidates - 1) / groupSize;
        int offset = queue ? (usable + fringe) * VEC4S_PER_BLADE : 0;
        return new Budget(usable, fringe, offset, stride, slots, groups);
    }

    public static boolean dispatch(Object[] arguments) {
        Draw draw = current.get();
        // The other overload takes two floats and returns the native table of distance bands.
        if (draw == null || draw.program == null || arguments.length != 4
                || !(arguments[2] instanceof Double) || !(arguments[1] instanceof Integer blades) || blades <= 0) {
            return false;
        }
        GlProgram program = draw.program;
        int nearLocation = program.location("uNearMost");
        int farLocation = program.location("uFarMost");
        int firstLocation = program.location("uFarFirst");
        int id = program.id();
        if (id == 0 || nearLocation < 0 || farLocation < 0 || firstLocation < 0) {
            return false;
        }
        int capacity = draw.capacity;
        if (capacity == 0) {
            capacity = checkedCapacity(glGetUniformi(id, nearLocation), glGetUniformi(id, farLocation),
                    glGetUniformi(id, firstLocation));
            if (capacity == 0) {
                return false;
            }
        }

        Tiles tiles = visibleTiles(draw.frame);
        int squareCount = tiles.width * tiles.height;
        boolean allowQueue = program.has(TILE_QUEUE);
        Budget budget = budget(capacity, squareCount, blades, allowQueue, VertexProgram.hasFringe(draw.pass));

        // Buffer layout: visible blades, offscreen fringe, temporary tile queue.
        program.setInt("uNearMost", budget.usable);
        program.setInt("uFarMost", budget.fringe);
        program.setInt("uFarFirst", budget.usable);
        draw.farBase = budget.usable;
        program.setInt("uSquaresX", tiles.width);
        program.setInt("uSquaresY", tiles.height);
        program.setInt("uSlots", budget.slots);
        program.set("uCorner", tiles.x, tiles.y);
        program.set("uViewProjection", draw.frame.viewProjection);
        program.setInt(STRIDE, budget.stride);
        if (allowQueue) {
            program.setInt(TILE_QUEUE, budget.queueOffset);
        }
        if (budget.queueOffset != 0) {
            program.setInt(ACTIVE, 2);
            glDispatchCompute(1 + (squareCount - 1) / COMPUTE_GROUP_SIZE, 1, 1);
            glMemoryBarrier(GL_SHADER_STORAGE_BARRIER_BIT);
        }
        program.setInt(ACTIVE, 1);
        glDispatchCompute(budget.groups, 1, 1);
        draw.nearest = true;

        if (!reportedActive) {
            reportedActive = true;
            System.out.println("[OldPoint] overhead grass: nearest profile across the visible ground, capacity="
                    + capacity);
        }
        return true;
    }

    static Tiles visibleTiles(FrameContext frame) {
        double originX = frame.scene.originX;
        double originZ = frame.scene.originZ;
        int mapX = (int) Math.floor(-originX) - MAP_SIDE / 2;
        int mapY = (int) Math.floor(-originZ) - MAP_SIDE / 2;
        Tiles map = new Tiles(mapX, mapY, MAP_SIDE, MAP_SIDE);
        if (frame.scene.relief != null && frame.scene.relief.levels() > 0f) {
            return reliefTiles(frame, map, frame.scene.relief);
        }
        double ground = -frame.scene.originY;
        double minX = Double.POSITIVE_INFINITY;
        double minY = Double.POSITIVE_INFINITY;
        double maxX = Double.NEGATIVE_INFINITY;
        double maxY = Double.NEGATIVE_INFINITY;
        Vector3f ray = new Vector3f();
        for (int corner = 0; corner < 4; corner++) {
            float x = (corner & 1) == 0 ? -1f : 1f;
            float y = (corner & 2) == 0 ? -1f : 1f;
            frame.invViewProjection.transformProject(x, y, 0f, ray).sub(frame.eyeX, frame.eyeY, frame.eyeZ);
            if (!ray.isFinite() || ray.y >= -0.0001f) {
                return map;
            }
            // Include grass overhanging the screen edges, even if its root is outside the view.
            for (int height = 0; height <= BLADE_MARGIN; height += BLADE_MARGIN) {
                double distance = Math.max(0.0, (ground + height - frame.eyeY) / ray.y);
                double worldX = -(originX + frame.eyeX + distance * ray.x);
                double worldY = -(originZ + frame.eyeZ + distance * ray.z);
                minX = Math.min(minX, worldX);
                minY = Math.min(minY, worldY);
                maxX = Math.max(maxX, worldX);
                maxY = Math.max(maxY, worldY);
            }
        }
        int left = Math.max(mapX, (int) Math.floor(minX) - BLADE_MARGIN);
        int top = Math.max(mapY, (int) Math.floor(minY) - BLADE_MARGIN);
        int right = Math.min(mapX + MAP_SIDE, (int) Math.ceil(maxX) + BLADE_MARGIN);
        int bottom = Math.min(mapY + MAP_SIDE, (int) Math.ceil(maxY) + BLADE_MARGIN);
        if (left >= right || top >= bottom) {
            return map;
        }
        return new Tiles(left, top, right - left, bottom - top);
    }

    // VP 0.1.7.2 stores one height every four tiles. Its wall bends still interpolate between
    // the four enclosing nodes. Include an extra node on each edge for fractional camera positions.
    private static Tiles reliefTiles(FrameContext frame, Tiles map, FarRelief.Lift lift) {
        var grid = lift.grid();
        if (grid == null || grid.width() <= 0 || grid.height() <= 0 || grid.ground() == null
                || (long) grid.width() * grid.height() > grid.ground().length || !frame.viewProjection.isFinite()) {
            return map;
        }
        float x0 = -(float) frame.scene.originX - map.x;
        float z0 = -(float) frame.scene.originZ - map.y;
        // As in reliefWorld(), convert the grass pass's scene coordinates using the lift camera.
        double worldX = (float) lift.camX() - x0;
        double worldY = (float) lift.camY() - z0;
        int left = node(worldX - RELIEF_SPACING, grid.width());
        int top = node(worldY - RELIEF_SPACING, grid.height());
        int right = node(worldX + MAP_SIDE + RELIEF_SPACING * 2, grid.width());
        int bottom = node(worldY + MAP_SIDE + RELIEF_SPACING * 2, grid.height());
        int min = 65535, max = 0;
        short[] heights = grid.ground();
        for (int y = top; y <= bottom; y++) {
            int row = y * grid.width();
            for (int x = left; x <= right; x++) {
                int cm = Short.toUnsignedInt(heights[row + x]);
                min = Math.min(min, cm);
                max = Math.max(max, cm);
            }
        }
        float scale = lift.levels() * 2.4494896f;
        float low = (min * 0.01f - lift.ground()) * scale - (float) frame.scene.originY;
        float high = (max * 0.01f - lift.ground()) * scale - (float) frame.scene.originY;
        if (!Float.isFinite(low) || !Float.isFinite(high)) {
            return map;
        }
        // Always include flat ground during terrain transitions. The shader does the precise per-tile test.
        float floor = -(float) frame.scene.originY;
        low = Math.min(low, floor) - TILE_MARGIN;
        high = Math.max(high, floor) + BLADE_MARGIN + TILE_MARGIN;
        FrustumIntersection view = frusta.get().set(frame.viewProjection, false);
        int minX = MAP_SIDE, minY = MAP_SIDE, maxX = 0, maxY = 0;
        for (int y = 0; y < MAP_SIDE; y += BLOCK_SIDE) {
            float z = z0 - y;
            for (int x = 0; x < MAP_SIDE; x += BLOCK_SIDE) {
                float sx = x0 - x;
                if (view.testAab(sx - BLOCK_SIDE - TILE_MARGIN, low, z - BLOCK_SIDE - TILE_MARGIN,
                        sx + TILE_MARGIN, high, z + TILE_MARGIN)) {
                    minX = Math.min(minX, x);
                    minY = Math.min(minY, y);
                    maxX = Math.max(maxX, x + BLOCK_SIDE);
                    maxY = Math.max(maxY, y + BLOCK_SIDE);
                }
            }
        }
        if (minX >= maxX || minY >= maxY) {
            return map;
        }
        return new Tiles(map.x + minX, map.y + minY, maxX - minX, maxY - minY);
    }

    private static int node(double world, int size) {
        return Math.min(size - 1, Math.max(0, (int) Math.floor(world / RELIEF_SPACING)));
    }

    public static void drawLighting(GlProgram program) {
        if (!NATIVE_GRASS && program.has(NEAR_LIGHT)) {
            Draw draw = current.get();
            program.setInt(NEAR_LIGHT, draw != null && draw.nearest ? 1 : 0);
            if (draw != null && draw.nearest && program.has(FAR_BASE)) {
                program.setInt(FAR_BASE, draw.farBase);
            }
        }
    }

    record Tiles(int x, int y, int width, int height) {}

    private static final class Draw {
        private final Object pass;
        private final FrameContext frame;
        private GlProgram program;
        private int capacity;
        private boolean nearest;
        private int farBase;

        private Draw(Object pass, FrameContext frame) {
            this.pass = pass;
            this.frame = frame;
        }
    }

    @Patch(className = "viewpoint.render.GrassPass", methodName = "draw", strictMatch = false)
    public static final class FramePatch {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object pass, @Patch.Argument(0) FrameContext frame) {
            return OverheadGrass.beginDraw(pass, frame);
        }

        @Patch.OnExit(onThrowable = Throwable.class)
        public static void exit() {
            OverheadGrass.endDraw();
        }
    }

    @Patch(className = "viewpoint.render.GrassStorage", methodName = "begin", strictMatch = false)
    public static final class StoragePatch {
        @Patch.OnExit
        public static void exit(@Patch.This Object storage, @Patch.Argument(1) boolean cards,
                @Patch.Argument(2) GlProgram program) {
            OverheadGrass.afterStorageBegin(storage, cards, program);
        }
    }

    @Patch(className = "viewpoint.render.GrassPass", methodName = "bands", strictMatch = false)
    public static final class BandsPatch {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.AllArguments Object[] arguments) {
            return OverheadGrass.dispatch(arguments);
        }
    }

    @Patch(className = "viewpoint.render.GrassStorage", methodName = "draw", strictMatch = false)
    public static final class LightingPatch {
        @Patch.OnEnter
        public static void enter(@Patch.Argument(0) GlProgram program) {
            OverheadGrass.drawLighting(program);
        }
    }
}
