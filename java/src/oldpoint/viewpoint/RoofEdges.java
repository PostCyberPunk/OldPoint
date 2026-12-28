package oldpoint.viewpoint;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import viewpoint.packs.ModelPacks;
import viewpoint.world.WorldMesher;
import zombie.characters.IsoGameCharacter;
import zombie.iso.IsoCell;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoObject;
import zombie.iso.IsoWorld;
import zombie.iso.SpriteDetails.IsoFlagType;
import zombie.iso.sprite.IsoSprite;

/** Bounds of roof art that hangs below the next level or outside its footprint. */
final class RoofEdges {
    private static final float STOREY = 2.4494896f;
    private static final float PADDING = 0.025f;
    private static final OpeningFade.Art NO_ART = new OpeningFade.Art(0, 0, 0, 0);

    record Bounds(
            float x,
            float y,
            float up,
            float x2,
            float y2,
            float up2,
            float r0,
            float r1,
            float r2,
            float r3,
            int atlas) {}

    record Capture(List<Bounds> edges, List<OpeningFade.Instance> fascia) {
        static final Capture EMPTY = new Capture(List.of(), List.of());

        OpeningFade.Capture apply(OpeningFade.Capture openings) {
            if (fascia.isEmpty()) {
                return openings;
            }
            if (openings.instances().isEmpty()) {
                return new OpeningFade.Capture(fascia, openings.furniture());
            }
            // A structural cut takes precedence over any old furniture fade still recovering.
            var instances = new ArrayList<OpeningFade.Instance>(fascia.size() + openings.instances().size());
            instances.addAll(fascia);
            instances.addAll(openings.instances());
            return new OpeningFade.Capture(Collections.unmodifiableList(instances), openings.furniture());
        }
    }

    private record Cached(
            RoofSelection key, long time, Capture result, List<RoofSelection.Source<Bounds>> sources,
            List<RoofSelection.Source<OpeningFade.Instance>> fascia) {}

    private static Cached cached;
    private static RoofSelection request;
    private static CaptureScan scan;
    private static ArrayList<Bounds> pending;
    private static ArrayList<RoofSelection.Source<Bounds>> sources;
    private static ArrayList<RoofSelection.Source<OpeningFade.Instance>> fascia;
    private static Capture retained;

    static void clear() {
        cached = null;
        request = null;
        scan = null;
        pending = null;
        sources = null;
        fascia = null;
        retained = null;
    }

    static Capture capture(
            IsoGameCharacter player, List<Layout.Rect> regions, int top, OutdoorCutaway.Selection outdoor) {

        var current = StairView.square(player);
        if (current == null || regions.isEmpty()) {
            clear();
            return Capture.EMPTY;
        }
        int cx = (int) Math.floor(player.getX()), cy = (int) Math.floor(player.getY());
        int floor = StairView.floor(player);
        var cell = IsoWorld.instance.getCell();
        long now = System.nanoTime();
        Cached old = cached;
        var key = RoofSelection.of(cell, player, current, cx, cy, floor, top, regions, outdoor);
        if (old != null && now - old.time < 200_000_000L && key.matches(old.key, 0)) {
            return old.result;
        }
        if (!key.matches(request, 4)) {
            boolean eavesOnly = outdoor != null && outdoor.filtersRoofs() && outdoor.buildings().isEmpty();
            scan = key.scan(eavesOnly, outdoor == null ? 2 : 1);
            pending = new ArrayList<>();
            sources = new ArrayList<>();
            fascia = new ArrayList<>();
            request = key;
            retained = null;
        }
        ArrayList<Bounds> result = pending;
        scan.begin();
        while (scan.next()) {
            int x = scan.x, y = scan.y, z = scan.z;
            var square = cell.getGridSquare(x, y, z);
            if (square == null) {
                continue;
            }
            boolean checkOwner = outdoor != null && outdoor.filtersRoofs();
            boolean selectedAnchor = !checkOwner || outdoor.roofOwner(square, x, y);
            // A roof accent can be anchored one tile beyond an upper slope, even in another building.
            if (!selectedAnchor && (z < floor || !request.borders(x, y))) {
                continue;
            }
            Object objects = SquareObjects.of(square);
            for (int i = scan.objectIndex, count = SquareObjects.size(objects); i < count; i++) {
                if (!scan.allowObject(i)) {
                    break;
                }
                var object = SquareObjects.get(objects, i);
                capturePiece(cell, square, object, object.getSprite(), false, selectedAnchor, outdoor);
                if (z < floor) {
                    continue;
                }
                // VP also packs overlays and attachment sprites as distinct instances at the host's rise.
                var overlay = object.getOverlaySprite();
                if (overlay != null) {
                    capturePiece(cell, square, object, overlay, true, selectedAnchor, outdoor);
                }
                var attached = object.getAttachedAnimSprite();
                for (int j = 0; attached != null && j < attached.size(); j++) {
                    var part = attached.get(j);
                    if (part != null && part.parentSprite != overlay) {
                        capturePiece(cell, square, object, part.parentSprite, true, selectedAnchor, outdoor);
                    }
                }
            }
        }
        scan.finish();
        if (!scan.done()) {
            if (old == null) {
                return Capture.EMPTY;
            }
            if (retained == null) {
                retained = request.covers(old.key) ? old.result
                        : new Capture(retain(request, old.key, old.sources), retain(request, old.key, old.fascia));
            }
            return retained;
        }
        result.sort(
                java.util.Comparator.comparingDouble(
                        b ->
                                Math.pow((b.x + b.x2) * 0.5 - player.getX(), 2)
                                        + Math.pow((b.y + b.y2) * 0.5 - player.getY(), 2)));

        Capture immutable = new Capture(List.copyOf(result), fascia.stream().map(RoofSelection.Source::value).toList());
        cached = new Cached(request.outdoor ? key : request, System.nanoTime(), immutable, sources, fascia);
        request = null;
        scan = null;
        pending = null;
        sources = null;
        fascia = null;
        retained = null;
        return immutable;
    }

    static <T> List<T> retain(RoofSelection next, RoofSelection old, List<RoofSelection.Source<T>> previous) {
        // Filter once per changed request. Joining an entire previous scan here would defeat the frame budget.
        ArrayList<T> edges = new ArrayList<>();
        for (var source : previous) {
            if (next.retains(old, source)) {
                edges.add(source.value());
            }
        }
        return List.copyOf(edges);
    }

    private static void capturePiece(IsoCell cell, IsoGridSquare square, IsoObject object, IsoSprite sprite,
            boolean attached, boolean selectedAnchor, OutdoorCutaway.Selection outdoor) {
        if (sprite == null) {
            return;
        }
        int x = square.getX(), y = square.getY(), z = square.getZ();
        int floor = request.floor;
        int directions = RoofAccents.owners(sprite.name);
        if (directions == 0 && z >= floor) {
            int shop = RoofAccents.shop(sprite.name);
            if (shop != 0) {
                if (onWall(square, attached ? null : object, shop)) {
                    return;
                }
                directions = shop;
            }
        }
        if (attached && directions == 0) {
            return;
        }
        var owner = square;
        boolean nativeFascia = directions == 0 && z == floor && object.isFascia();
        if (directions != 0 || nativeFascia) {
            if (directions != 0) {
                owner = accentOwner(cell, square, directions, request, outdoor);
            } else {
                owner = object.getFasciaAttachedSquare();
                boolean checkOwner = outdoor != null && outdoor.filtersRoofs();
                if (owner != null && (owner.getZ() != floor + 1
                        || !Layout.contains(request.regions, owner.getX(), owner.getY())
                        || checkOwner && !outdoor.roofOwner(owner, owner.getX(), owner.getY()))) {
                    return;
                }
            }
            if (owner == null) {
                return;
            }
            // PackGather resolves providers only for the host. The index is stable before GPU upload.
            var bind = attached ? ModelPacks.bind(sprite) : ModelPacks.bind(object, sprite);
            if (bind != null && bind.model != null) {
                // Match the instance root even at chunk boundaries, leaving adjacent visibility bits alone.
                float rx = x + 0.5f + bind.x, ry = y + 0.5f + bind.y;
                float up = z * STOREY + WorldMesher.rise(object) + bind.z;
                var root = new ObjectBounds(rx, ry, up, rx, ry, up);
                var part = new OpeningFade.Instance(bind.model.index, rx, ry, up, root, NO_ART, 1f);
                fascia.add(request.source(owner, owner.getX(), owner.getY(), owner.getZ(), part));
            }
        } else if (!selectedAnchor || !RoofModels.roofObject(object, sprite, ModelPacks.bind(sprite))) {
            return;
        }
        // Tile art may still draw in a different pass. Only read meshes already built by VP.
        var texture = sprite.getTextureForCurrentFrame(object.getDir(), object);
        if (texture == null || !texture.isReady() || texture.getTextureId() == null) {
            return;
        }
        float[] meshBounds = ReadyMeshes.bounds(sprite, texture, attached ? object.getSprite() : null);
        if ((directions != 0 || nativeFascia) && meshBounds == null) {
            meshBounds = ReadyMeshes.bounds(sprite, texture, attached ? null : sprite);
        }
        boolean hanging = nativeFascia || (directions & RoofAccents.UP) != 0;
        boolean generated = directions == 0 && sprite.name != null && viewpoint.world.MapRoofs.vanilla(sprite)
                || hanging && meshBounds == null;
        if (meshBounds == null && !generated) {
            return;
        }
        if (!request.outdoor && !selectedIndoor(request.x, request.y, request.regions, x, y, meshBounds)) {
            return;
        }
        float base = z * STOREY + WorldMesher.rise(object);
        float[] rect = WorldMesher.textureMapping(texture);
        int atlas = texture.getTextureId().getID();
        if (atlas < 0) {
            return;
        }
        Bounds edge = bounds(x, y, hanging ? z : floor, base, meshBounds, generated, rect, atlas);
        if (edge != null) {
            sources.add(request.source(owner, owner.getX(), owner.getY(), owner.getZ(), edge));
            addJoined(pending, edge);
        }
    }

    static boolean shopTrim(IsoGridSquare anchor, IsoObject object, String name) {
        int directions = RoofAccents.shop(name);
        return directions != 0 && !onWall(anchor, object, directions);
    }

    private static boolean onWall(IsoGridSquare anchor, IsoObject excluded, int directions) {
        // Zippee 48/49 supply their own cutW/cutN. An attached trim must still check its host wall.
        return (directions & RoofAccents.WEST) != 0 && anchor.getWallExcludingObject(false, excluded) != null
                || (directions & RoofAccents.NORTH) != 0 && anchor.getWallExcludingObject(true, excluded) != null;
    }

    // Evaluate just the supports of this individual piece. No flood fill or expansion of the cutaway.
    private static IsoGridSquare accentOwner(IsoCell cell, IsoGridSquare anchor, int directions,
            RoofSelection key, OutdoorCutaway.Selection outdoor) {
        int level = anchor.getZ() + ((directions & RoofAccents.UP) == 0 ? 0 : 1);
        if (anchor.getZ() < key.floor || level > key.top) {
            return null;
        }
        int remaining = directions & ~RoofAccents.UP;
        while (remaining != 0) {
            int side = Integer.lowestOneBit(remaining);
            remaining &= ~side;
            int x = anchor.getX() + switch (side) {
                case RoofAccents.WEST, RoofAccents.NORTH_WEST -> -1;
                case RoofAccents.EAST, RoofAccents.SOUTH_EAST -> 1;
                default -> 0;
            };
            int y = anchor.getY() + switch (side) {
                case RoofAccents.NORTH, RoofAccents.NORTH_WEST -> -1;
                case RoofAccents.SOUTH, RoofAccents.SOUTH_EAST -> 1;
                default -> 0;
            };
            if (!Layout.contains(key.regions, x, y)) {
                continue;
            }
            var support = cell.getGridSquare(x, y, level);
            if (support == null || outdoor != null && outdoor.filtersRoofs() && !outdoor.roofOwner(support, x, y)) {
                continue;
            }
            // A vertical fallback for a hanging strip requires actual roof art, not a floor overhead.
            boolean vertical = side == RoofAccents.HERE && level != anchor.getZ();
            if (!vertical && level > key.floor && support.has(IsoFlagType.solidfloor)) {
                return support;
            }
            Object objects = SquareObjects.of(support);
            for (int i = 0, count = SquareObjects.size(objects); i < count; i++) {
                var sprite = SquareObjects.get(objects, i).getSprite();
                if (sprite != null && sprite.name != null && !sprite.name.startsWith("roofs_accents_")
                        && RoofModels.roofSprite(sprite)) {
                    return support;
                }
            }
            // Some exterior gables are anchored just outside the last emptyoutside square.
            // A gable on the trim's own square and a selected neighbour must agree on ownership.
            if (level == anchor.getZ() && side != RoofAccents.HERE && (directions & RoofAccents.HERE) != 0
                    && attachedGable(anchor, support)) {
                return support;
            }
        }
        return null;
    }

    private static boolean attachedGable(IsoGridSquare anchor, IsoGridSquare support) {
        var building = anchor.associatedBuilding != null ? anchor.associatedBuilding : anchor.getBuildingDef();
        var neighbour = support.associatedBuilding != null ? support.associatedBuilding : support.getBuildingDef();
        if (building != null && building != neighbour) {
            return false;
        }
        Object objects = SquareObjects.of(anchor);
        for (int i = 0, count = SquareObjects.size(objects); i < count; i++) {
            var sprite = SquareObjects.get(objects, i).getSprite();
            if (sprite != null && sprite.name != null && sprite.name.startsWith("walls_exterior_roofs")) {
                return true;
            }
        }
        return false;
    }

    /** The scan rectangle between selected buildings can also cover unrelated roofs. */
    static boolean selectedIndoor(int cx, int cy, List<Layout.Rect> regions, int x, int y, float[] mesh) {
        if (Math.abs(x - cx) <= RoofModels.NEARBY_RADIUS && Math.abs(y - cy) <= RoofModels.NEARBY_RADIUS) {
            return true;
        }
        for (var r : regions) {
            int right = r.x() + r.width(), bottom = r.y() + r.height();
            if (x >= r.x() - 1 && x <= right && y >= r.y() - 1 && y <= bottom) {
                return true;
            }
            // Test the actual tile mesh before adding the shader's numerical padding or generated coverage.
            if (mesh != null && x + 0.5f + mesh[3] > r.x() && y + 0.5f + mesh[5] > r.y()
                    && x + 0.5f + mesh[0] < right && y + 0.5f + mesh[2] < bottom) {
                return true;
            }
        }
        return false;
    }

    static Bounds bounds(
            int x, int y, int floor, float base, float[] mesh, boolean generated, float[] rect, int atlas) {
        float minX = Float.POSITIVE_INFINITY, minY = minX, low = minX;
        float maxX = Float.NEGATIVE_INFINITY, maxY = maxX, high = maxX;
        if (mesh != null) {
            // TileMesh X/Z are offsets from the tile centre. The shader undoes Cook's render-axis signs.
            minX = x + 0.5f + mesh[0];
            minY = y + 0.5f + mesh[2];
            low = base + mesh[1];
            maxX = x + 0.5f + mesh[3];
            maxY = y + 0.5f + mesh[5];
            high = base + mesh[4];
        }
        if (generated) {
            // RoofBuilder seats its own geometry. Keep the full source mesh too, including hanging trim.
            minX = Math.min(minX, x - 0.3f);
            minY = Math.min(minY, y - 0.3f);
            maxX = Math.max(maxX, x + 1.3f);
            maxY = Math.max(maxY, y + 1.3f);
            low = Math.min(low, floor * STOREY + 1.9f);
            high = Math.max(high, (floor + 1) * STOREY + 0.8f);
        }
        if (high < low - PADDING) {
            return null;
        }
        return new Bounds(
                minX - PADDING, minY - PADDING, low - PADDING,
                maxX + PADDING, maxY + PADDING, high + PADDING,
                rect[0], rect[1], rect[2], rect[3], atlas);
    }

    private static void addJoined(ArrayList<Bounds> boxes, Bounds value) {
        // Merge straight continuous eaves before applying the uniform budget.
        // Matching cross sections avoids filling gaps between perpendicular runs.
        for (int i = 0; i < boxes.size(); i++) {
            Bounds b = boxes.get(i);
            if (b.atlas != value.atlas
                    || b.r0 != value.r0
                    || b.r1 != value.r1
                    || b.r2 != value.r2
                    || b.r3 != value.r3) {
                continue;
            }
            if (Math.abs(b.up - value.up) > 0.01f || Math.abs(b.up2 - value.up2) > 0.01f) {
                continue;
            }
            boolean alongX =
                    Math.abs(b.y - value.y) < 0.01f
                            && Math.abs(b.y2 - value.y2) < 0.01f
                            && b.x <= value.x2 + 0.01f
                            && value.x <= b.x2 + 0.01f;
            boolean alongY =
                    Math.abs(b.x - value.x) < 0.01f
                            && Math.abs(b.x2 - value.x2) < 0.01f
                            && b.y <= value.y2 + 0.01f
                            && value.y <= b.y2 + 0.01f;
            if (!alongX && !alongY) {
                continue;
            }
            boxes.remove(i);
            addJoined(
                    boxes,
                    new Bounds(
                            Math.min(b.x, value.x),
                            Math.min(b.y, value.y),
                            value.up,
                            Math.max(b.x2, value.x2),
                            Math.max(b.y2, value.y2),
                            value.up2,
                            value.r0,
                            value.r1,
                            value.r2,
                            value.r3,
                            value.atlas));
            return;
        }
        boxes.add(value);
    }
}
