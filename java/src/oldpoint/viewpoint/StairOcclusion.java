package oldpoint.viewpoint;

import static oldpoint.viewpoint.BodySight.*;

import java.util.ArrayList;
import java.util.List;
import viewpoint.packs.ModelPacks;
import viewpoint.render.PackModel;
import viewpoint.world.WorldMesher;
import zombie.characters.IsoGameCharacter;
import zombie.iso.IsoObject;
import zombie.iso.SpriteDetails.IsoObjectType;

/** Fade only stair pieces between the camera and the standing player's upper body. */
final class StairOcclusion {
    private static final float STOREY = 2.4494896f;
    private static final float STEP = STOREY / 12;
    private static final float FADE = 0.70f;
    private static final OpeningFade.Art NO_ART = new OpeningFade.Art(0, 0, 0, 0);

    private StairOcclusion() {}

    static OpeningFade.Capture capture(OpeningFade.Capture original, IsoGameCharacter player, Layout.Sight sight) {
        var current = player.getCurrentSquare();
        if (current == null || current.getZ() != sight.floor()) {
            return original;
        }
        if (current.HasStairs() && riding(player.getZ(), current.getApparentZ(
                player.getX() - current.getX(), player.getY() - current.getY()))) {
            return original;
        }
        var cell = current.getCell();
        float dx = sight.cx() - sight.px(), dy = sight.cy() - sight.py();
        if (cell == null || !(sight.cup() > sight.up()) || !Float.isFinite(dx) || !Float.isFinite(dy)) {
            return original;
        }
        // The ray from the waist reaches the ceiling last. Cap shallow camera angles at five tiles.
        float waist = sight.up() + WAIST;
        float t = Math.min(1f, ((sight.floor() + 1) * STOREY - waist) / (sight.cup() - waist));
        t = Math.min(t, 5f / Math.max(Math.abs(dx), Math.abs(dy)));
        if (!(t > 0)) {
            return original;
        }
        int x0 = (int) Math.floor(sight.px() + Math.min(0, dx * t) - RADIUS);
        int x1 = (int) Math.floor(sight.px() + Math.max(0, dx * t) + RADIUS);
        int y0 = (int) Math.floor(sight.py() + Math.min(0, dy * t) - RADIUS);
        int y1 = (int) Math.floor(sight.py() + Math.max(0, dy * t) + RADIUS);
        ArrayList<OpeningFade.Instance> result = null;
        for (int y = y0; y <= y1; y++) {
            for (int x = x0; x <= x1; x++) {
                var square = cell.getGridSquare(x, y, sight.floor());
                if (square == null || !square.HasStairs()) {
                    continue;
                }
                var objects = SquareObjects.of(square);
                for (int i = 0, count = SquareObjects.size(objects); i < count; i++) {
                    var object = SquareObjects.get(objects, i);
                    if (object == null || object.getSprite() == null || !stair(object.getSprite().getType())) {
                        continue;
                    }
                    if (result == null) {
                        result = new ArrayList<>(2);
                    }
                    collect(result, object, sight, x + 0.5f, y + 0.5f);
                }
            }
        }
        if (result == null || result.isEmpty()) {
            return original;
        }
        result.addAll(0, original.instances());
        return new OpeningFade.Capture(List.copyOf(result), original.furniture());
    }

    // IsoMovingObject.doStairs uses the local walk height, in floors. Allow movement between
    // updates, but keep testing an overhead flight when the player is on the ground under it.
    static boolean riding(float feet, float walkHeight) {
        return feet >= walkHeight - 0.2f;
    }

    private static void collect(List<OpeningFade.Instance> result, IsoObject object, Layout.Sight sight,
            float x, float y) {
        var sprite = object.getSprite();
        var type = sprite.getType();
        float base = sight.floor() * STOREY + WorldMesher.rise(object);
        var bind = ModelPacks.bind(sprite);
        if (bind != null && bind.model.state() == PackModel.RESIDENT) {
            float[] b = bind.model.bounds();
            if (b != null && b.length >= 6) {
                // PackBind.turns is false for all six stair types. VP negates the two horizontal axes.
                float rx = x + bind.x, ry = y + bind.y, up = base + bind.z, scale = bind.scale;
                var bounds = new ObjectBounds(rx - b[3] * scale, ry - b[5] * scale, up + b[1] * scale,
                        rx - b[0] * scale, ry - b[2] * scale, up + b[4] * scale);
                if (blocks(sight, type, bounds)) {
                    result.add(new OpeningFade.Instance(bind.model.index, rx, ry, up, bounds, NO_ART, FADE));
                }
            }
        }
        // Retain the shell's native art too, but never trigger a mesh build during capture.
        var texture = sprite.getTextureForCurrentFrame(object.getDir(), object);
        if (texture == null || !texture.isReady()) {
            return;
        }
        float[] b = ReadyMeshes.bounds(sprite, texture, null);
        if (b == null || b.length < 6) {
            return;
        }
        var bounds = new ObjectBounds(x + b[0], y + b[2], base + b[1], x + b[3], y + b[5], base + b[4]);
        if (blocks(sight, type, bounds)) {
            int atlas = texture.getTextureId().getID();
            if (atlas >= 0) {
                float[] r = WorldMesher.textureMapping(texture);
                var art = new OpeningFade.Art(r[0], r[1], r[2], r[3]);
                result.add(new OpeningFade.Instance(-atlas - 2, x, y, base, bounds, art, FADE));
            }
        }
    }

    private static boolean west(IsoObjectType type) {
        return type == IsoObjectType.stairsBW || type == IsoObjectType.stairsMW || type == IsoObjectType.stairsTW;
    }

    private static boolean stair(IsoObjectType type) {
        return west(type) || type == IsoObjectType.stairsBN || type == IsoObjectType.stairsMN
                || type == IsoObjectType.stairsTN;
    }

    static boolean blocks(Layout.Sight eye, IsoObjectType type, ObjectBounds b) {
        if (!stair(type) || !(b.z2() > eye.up() + WAIST) || !(b.z2() > b.z())
                || !(b.x2() > b.x()) || !(b.y2() > b.y())) {
            return false;
        }
        float dx = eye.cx() - eye.px(), dy = eye.cy() - eye.py();
        if (dx * ((dx < 0 ? b.x() : b.x2()) - eye.px()) + dy * ((dy < 0 ? b.y() : b.y2()) - eye.py()) < 0) {
            return false;
        }
        // Four treads per piece rise toward -X (west) or -Y (north). Their overall height
        // includes the three gaps between top faces plus the thickness of one tread.
        boolean west = west(type);
        float run = (west ? b.x2() - b.x() : b.y2() - b.y()) * 0.25f;
        float thickness = Math.max(0.06f, Math.min(0.30f, b.z2() - b.z() - 3 * STEP));
        for (int i = 0; i < 4; i++) {
            float x = west ? b.x() + i * run : b.x(), y = west ? b.y() : b.y() + i * run;
            float x2 = west ? x + run : b.x2(), y2 = west ? b.y2() : y + run;
            float top = b.z2() - i * STEP, bottom = Math.max(b.z(), top - thickness);
            if (top <= eye.up() + WAIST || top <= bottom) {
                break;
            }
            // At a common fraction along all sight lines the upper body is still an axis-aligned box.
            // Test the overlap interval in each direction to keep real gaps between open treads clear.
            float start = Math.max(entry(eye.px() - RADIUS, eye.px() + RADIUS, eye.cx(), eye.cx(), x, x2),
                    entry(eye.py() - RADIUS, eye.py() + RADIUS, eye.cy(), eye.cy(), y, y2));
            start = Math.max(start, entry(eye.up() + WAIST, eye.up() + HEAD, eye.cup(), eye.cup(), bottom, top));
            float end = Math.max(entry(eye.cx(), eye.cx(), eye.px() - RADIUS, eye.px() + RADIUS, x, x2),
                    entry(eye.cy(), eye.cy(), eye.py() - RADIUS, eye.py() + RADIUS, y, y2));
            end = Math.max(end, entry(eye.cup(), eye.cup(), eye.up() + WAIST, eye.up() + HEAD, bottom, top));
            if (start + end < 1f) {
                return true;
            }
        }
        return false;
    }
}
