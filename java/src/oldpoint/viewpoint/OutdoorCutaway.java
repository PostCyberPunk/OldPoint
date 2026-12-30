package oldpoint.viewpoint;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import zombie.characters.IsoPlayer;
import zombie.iso.BuildingDef;
import zombie.iso.IsoCell;
import zombie.iso.IsoWorld;
import zombie.iso.IsoGridSquare;
import zombie.iso.RoomDef;
import zombie.iso.SpriteDetails.IsoFlagType;

/** Camera-dependent outdoor selection over cached local building topology. */
final class OutdoorCutaway {
    record Wall(int x, int y, int kind) {}

    record Selection(List<BuildingDef> buildings, List<Layout.Rect> upper, List<Wall> walls, boolean mappedCover,
            List<Layout.Rect> eaves) {
        boolean opening(int x, int y, int kind) {
            return walls.contains(new Wall(x, y, kind));
        }

        boolean filtersRoofs() {
            return !buildings.isEmpty() || !eaves.isEmpty();
        }

        boolean roofOwner(IsoGridSquare square, int x, int y) {
            if (Layout.contains(eaves, x, y)) {
                return true;
            }
            if (square != null) {
                if (square.associatedBuilding != null) {
                    return buildings.contains(square.associatedBuilding);
                }
                if (square.getBuilding() != null) {
                    return buildings.contains(square.getBuilding().getDef());
                }
                if (square.getRoofHideBuilding() != null) {
                    return buildings.contains(square.getRoofHideBuilding().getDef());
                }
            }
            // Unassigned eaves may sit one tile beyond their building's footprint.
            for (var r : upper) {
                if (x >= r.x() - 1 && y >= r.y() - 1 && x < r.x() + r.width() + 1 && y < r.y() + r.height() + 1) {
                    return true;
                }
            }
            return false;
        }
    }

    private static final float STOREY = 2.4494896f;
    private static final int RADIUS = 32;

    private record Candidates(Object cell, Object grid, int x, int y, long time, List<BuildingDef> buildings) {}

    private record Cached(
            Object cell,
            Object player,
            int floor,
            boolean includeWalls,
            IsoGridSquare viewSquare,
            OutdoorTargets.Balcony balcony,
            long peekRoom,
            Layout.Sight eye,
            long time,
            OutdoorCutaway.Selection result) {}

    private static Candidates candidates;
    private static Cached cached;
    private static final Map<BuildingDef, Long> held = new HashMap<>();

    private OutdoorCutaway() {}

    static void clear() {
        candidates = null;
        cached = null;
        held.clear();
    }

    static OutdoorCutaway.Selection capture(IsoPlayer player, Layout.Sight eye) {
        return capture(player, eye, true);
    }

    /** Indoor views need building collapse only; retain their own wall rules. */
    static OutdoorCutaway.Selection captureUpper(IsoPlayer player, Layout.Sight eye) {
        return capture(player, eye, false);
    }

    private record Cover(BuildingDef owner, boolean mapped, boolean sameFloor) {
        static final Cover UNMAPPED = new Cover(null, false, false);
        static final Cover EAVES = new Cover(null, true, false);
    }

    // Native outdoor landings are separate from getRooms(). A stair opening can have only
    // railings and roof art above it. Its exact map footprint still belongs to the whole building.
    private static Cover coverAt(IsoCell cell, IsoGridSquare view, int floor) {
        if (view == null || view.getZ() != floor) {
            return Cover.UNMAPPED;
        }
        var roof = view.getRoofHideBuilding();
        BuildingDef owner = roof == null ? null : roof.getDef();
        if (owner != null && !owner.getRooms().isEmpty()) {
            return new Cover(owner, true, true);
        }
        Cover cover = Cover.UNMAPPED;
        var grid = IsoWorld.instance.metaGrid;
        if (grid != null) {
            // Check this tile, its overhead walkway and the roof over a stair opening.
            // associatedBuilding includes an exterior margin and would reveal rooms through solid walls.
            for (int z = floor; z <= Math.min(floor + 2, 31); z++) {
                var outside = grid.getEmptyOutsideAt(view.getX(), view.getY(), z);
                if (outside != null && outside.getBuilding() != null && !outside.getBuilding().getRooms().isEmpty()) {
                    if (z == floor || walkway(cell, view, outside) || tallPorch(cell, view, outside)) {
                        return new Cover(outside.getBuilding(), true, z == floor);
                    }
                    // A purely decorative overhang may set haveRoof. Do not flood it as a player-built room.
                    cover = Cover.EAVES;
                }
            }
        }
        return cover;
    }

    // A tall porch has an emptyoutside volume immediately above the pavement. Its ceiling
    // is one level higher and the intervening square may not exist at all.
    private static boolean tallPorch(IsoCell cell, IsoGridSquare view, RoomDef outside) {
        int x = view.getX(), y = view.getY(), z = outside.level;
        if (z != view.getZ() + 1 || z >= 31) {
            return false;
        }
        var lower = cell.getGridSquare(x, y, z);
        if (lower != null && lower.HasSlopedRoof()) {
            return false;
        }
        var owner = outside.getBuilding();
        var top = cell.getGridSquare(x, y, z + 1);
        if (top != null) {
            var building = top.getBuildingDef();
            var roof = top.getRoofHideBuilding();
            if ((building != null && building != owner)
                    || (roof != null && roof.getDef() != owner)
                    || (top.associatedBuilding != null && top.associatedBuilding != owner)) {
                return false;
            }
        }
        // A raised ridge can be a mapped room with neither a floor nor a loaded square at this height.
        var room = IsoWorld.instance.metaGrid.getRoomAt(x, y, z + 1);
        if (room != null) {
            return room.getBuilding() == owner;
        }
        return top != null && (top.has(IsoFlagType.solidfloor) || top.HasSlopedRoof());
    }

    // A stair flight or a walkable deck also selects its building from below.
    private static boolean walkway(IsoCell cell, IsoGridSquare view, RoomDef outside) {
        if (outside.level == view.getZ() + 1 && view.HasStairs()) {
            return true;
        }
        int x = view.getX(), y = view.getY();
        var above = cell.getGridSquare(x, y, outside.level);
        if (above == null) {
            return false;
        }
        if (above.has(IsoFlagType.solidfloor)) {
            return true;
        }
        if (!above.has(IsoFlagType.HoppableN) && !above.has(IsoFlagType.HoppableW)) {
            return false;
        }
        // A railing can remain in the stair opening after the floor is removed.
        for (int side = 0; side < 4; side++) {
            int nx = x + (side == 0 ? -1 : side == 1 ? 1 : 0);
            int ny = y + (side == 2 ? -1 : side == 3 ? 1 : 0);
            var adjacent = cell.getGridSquare(nx, ny, outside.level);
            if (adjacent != null && adjacent.has(IsoFlagType.solidfloor) && outside.contains(nx, ny)) {
                return true;
            }
        }
        return false;
    }

    private static OutdoorCutaway.Selection capture(IsoPlayer player, Layout.Sight eye, boolean includeWalls) {
        var cell = IsoWorld.instance.getCell();
        int floor = StairView.floor(player);
        var view = includeWalls ? StairView.square(player) : null;
        // Mirror isRoofRoomSquare only on the player's own upper deck. A projected landing,
        // an overhead walkway or associatedBuilding's exterior margin alone is insufficient.
        Cover mapped = null;
        OutdoorTargets.Balcony balcony = null;
        if (view != null && floor > 0 && view == player.getCurrentSquare() && view.getZ() == floor
                && view.getRoomID() == -1 && view.associatedBuilding != null && view.TreatAsSolidFloor()) {
            mapped = coverAt(cell, view, floor);
            if (mapped.sameFloor && mapped.owner == view.associatedBuilding) {
                balcony = OutdoorTargets.balcony(player, floor, mapped.owner);
            }
        }
        // Native FBO rendering normally refreshes peek state. A balcony uses room selection instead.
        long peekRoom = includeWalls && balcony == null ? cell.playerWindowPeekingRoomId[player.getIndex()] : -1;
        long now = System.nanoTime();
        var old = cached;
        boolean same =
                old != null
                        && old.cell == cell
                        && old.player == player
                        && old.floor == floor
                        && old.includeWalls == includeWalls;
        if (!same) {
            held.clear();
            candidates = null;
        }
        // A change of selected rooms invalidates the result immediately, even while standing still.
        if (same && old.viewSquare == view && old.peekRoom == peekRoom && Objects.equals(old.balcony, balcony)
                && (now - old.time < 75_000_000L || near(old.eye, eye) && now - old.time < 200_000_000L)) {
            return old.result;
        }
        var camera = CutawayProjection.Camera.perspective(eye);
        // Extended wall targets must never collapse distant roofs.
        var body = CutawayGeometry.Target.body(player.getX(), player.getY());
        List<CutawayGeometry.Target> targets = includeWalls ? OutdoorTargets.capture(player, eye, peekRoom) : List.of();
        List<CutawayGeometry.Target> peeked = peekedTargets(player, cell, floor, peekRoom);
        var buildings = local(player, now);
        List<BuildingDef> peekedBuildings = peekedBuildings(cell, floor, peeked);
        for (var building : buildings) {
            if (obstructs(building, camera, body) || obstructsPeekedRoom(building, camera, peeked)) {
                held.put(building, now);
            }
        }
        held.entrySet().removeIf(e -> now - e.getValue() > 250_000_000L || !buildings.contains(e.getKey()));
        ArrayList<BuildingDef> selected = new ArrayList<>();
        ArrayList<Layout.Rect> upper = new ArrayList<>();
        // The local metadata query can omit a building if only its outdoor tiles intersect.
        // A mapped owner leaves immediately at the edge, independently of projected occluder hysteresis.
        if (mapped == null) {
            mapped = coverAt(cell, view, floor);
        }
        var cover = mapped.owner();
        if (cover != null) {
            selected.add(cover);
            upper.add(new Layout.Rect(cover.getX(), cover.getY(), cover.getW(), cover.getH()));
        }
        // Keep stable candidate order so small camera changes do not invalidate
        // roof caches merely by reordering the same selected buildings.
        for (var b : buildings) {
            if (b != cover && (held.containsKey(b) || peekedBuildings.contains(b))) {
                selected.add(b);
                upper.add(new Layout.Rect(b.getX(), b.getY(), b.getW(), b.getH()));
            }
        }
        for (var b : peekedBuildings) {
            if (b != cover && !selected.contains(b)) {
                selected.add(b);
                upper.add(new Layout.Rect(b.getX(), b.getY(), b.getW(), b.getH()));
            }
        }
        ArrayList<OutdoorCutaway.Wall> walls = new ArrayList<>();
        int cx = (int) Math.floor(player.getX()), cy = (int) Math.floor(player.getY());
        if (includeWalls) {
            // Vanilla's outdoor collapse also lowers physical walls belonging to a building that
            // obstructs the player. Keep this separate from visible-space and window-peek targets.
            boolean collapse = peekRoom == -1 && !selected.isEmpty() && (balcony == null || !balcony.rooms().isEmpty());
            ArrayList<Wall> extra = new ArrayList<>();
            // Walls that can hide a target lie between it and the camera: scan the targets' extent plus a margin,
            // never less than the native 12 tiles around the player.
            int minX = cx - 12, maxX = cx + 12, minY = cy - 12, maxY = cy + 12;
            for (var target : targets) {
                minX = Math.min(minX, (int) Math.floor(target.x()) - 4);
                maxX = Math.max(maxX, (int) Math.floor(target.x()) + 4);
                minY = Math.min(minY, (int) Math.floor(target.y()) - 4);
                maxY = Math.max(maxY, (int) Math.floor(target.y()) + 4);
            }
            minX = Math.max(minX, cx - 26);
            maxX = Math.min(maxX, cx + 26);
            minY = Math.max(minY, cy - 26);
            maxY = Math.min(maxY, cy + 26);
            for (int y = minY; y <= maxY; y++) {
                for (int x = minX; x <= maxX; x++) {
                    var square = cell.getGridSquare(x, y, floor);
                    if (square == null) {
                        continue;
                    }
                    var p = square.getProperties();
                    for (int kind = 1; kind <= 2; kind++) {
                        if (!p.has(kind == 1 ? IsoFlagType.WallN : IsoFlagType.WallW)
                                && !p.has(kind == 1 ? "WallN" : "WallW")
                                && !p.has(kind == 1 ? IsoFlagType.cutN : IsoFlagType.cutW)
                                && !p.has(kind == 1 ? IsoFlagType.WindowN : IsoFlagType.WindowW)
                                && !p.has(kind == 1 ? IsoFlagType.DoorWallN : IsoFlagType.DoorWallW)
                                && !p.has(kind == 1 ? "WallNW" : "WallSE")) {
                            continue;
                        }
                        var wall = new OcclusionSnapshot.Wall(x, y, floor, kind);
                        var footprint = CutawayProjection.wall(wall, camera);
                        boolean projected = false;
                        for (var target : targets) {
                            if (CutawayGeometry.blocks(wall, target, camera, footprint)) {
                                projected = true;
                                break;
                            }
                        }
                        if (projected) {
                            walls.add(new Wall(x, y, kind));
                        } else if (collapse && !p.has(IsoFlagType.forceRender)
                                && member(cell, square, wall, selected)
                                && (balcony == null || balcony.obstructs(player, square, kind, footprint))) {
                            extra.add(new Wall(x, y, kind));
                        }
                    }
                }
            }
            // Additional walls must never displace a wall that actually covers the player or a target.
            int remaining = OcclusionRules.MAX_WALLS - walls.size();
            if (remaining > 0 && !extra.isEmpty()) {
                if (extra.size() > remaining) {
                    extra.sort(java.util.Comparator.comparingDouble(w -> {
                        double x = w.x - eye.px(), y = w.y - eye.py();
                        return x * x + y * y;
                    }));
                }
                walls.addAll(extra.subList(0, Math.min(remaining, extra.size())));
            }
        }
        // An obstructing overhang alone never adds its building to the wall or room selection.
        var eaves = cover == null && view != null && view == player.getCurrentSquare() && view.getZ() == floor
                ? RoofSight.eaves(cell, eye, selected) : List.<Layout.Rect>of();
        var result = new Selection(
                List.copyOf(selected), List.copyOf(upper), List.copyOf(walls), mapped.mapped(), eaves);
        cached = new Cached(cell, player, floor, includeWalls, view, balcony, peekRoom, eye, now, result);
        return result;
    }

    // Check each unit edge independently. A bounding box alone would cut unrelated courtyard walls.
    private static boolean member(IsoCell cell, IsoGridSquare square, OcclusionSnapshot.Wall wall,
            List<BuildingDef> selected) {
        boolean north = wall.kind() == 1;
        if (square.getZ() != wall.floor() || SquareObjects.isEmpty(SquareObjects.of(square))
                || !WallTopology.capable(square, north)) {
            return false;
        }
        int x = wall.x(), y = wall.y();
        if (owns(selected, square.getBuildingDef(), x, y)) {
            return true;
        }
        var neighbour = cell.getGridSquare(north ? x : x - 1, north ? y - 1 : y, wall.floor());
        return neighbour != null && owns(selected, neighbour.getBuildingDef(), x, y);
    }

    private static boolean owns(List<BuildingDef> selected, BuildingDef building, int x, int y) {
        return building != null && x >= building.getX() - 1 && x <= building.getX2()
                && y >= building.getY() - 1 && y <= building.getY2() && selected.contains(building);
    }

    private static List<BuildingDef> local(IsoPlayer player, long now) {
        var cell = IsoWorld.instance.getCell();
        var grid = IsoWorld.instance.metaGrid;
        int x = (int) Math.floor(player.getX()), y = (int) Math.floor(player.getY());
        var old = candidates;
        if (old != null
                && old.cell == cell
                && old.grid == grid
                && Math.abs(x - old.x) <= 4
                && Math.abs(y - old.y) <= 4
                && now - old.time < 1_000_000_000L) {
            return old.buildings;
        }
        ArrayList<BuildingDef> found = new ArrayList<>();
        // Query only intersecting 8x8 metadata chunks, never the full map's
        // buildings list or the global query's wide meta-cell iteration.
        if (grid != null) {
            for (int cy = Math.floorDiv(y - RADIUS, 8); cy <= Math.floorDiv(y + RADIUS, 8); cy++) {
                for (int cx = Math.floorDiv(x - RADIUS, 8); cx <= Math.floorDiv(x + RADIUS, 8); cx++) {
                    var chunk = grid.getChunkData(cx, cy);
                    if (chunk != null) {
                        chunk.getBuildingsIntersecting(x - RADIUS, y - RADIUS, RADIUS * 2 + 1, RADIUS * 2 + 1, found);
                    }
                }
            }
        }
        found.removeIf(b -> b == null || b.getW() <= 0 || b.getH() <= 0);
        candidates = new Candidates(cell, grid, x, y, now, List.copyOf(found));
        return candidates.buildings;
    }

    private static boolean near(Layout.Sight a, Layout.Sight b) {
        return Math.abs(a.px() - b.px()) < 0.08f
                && Math.abs(a.py() - b.py()) < 0.08f
                && Math.abs(a.up() - b.up()) < 0.08f
                && Math.abs(a.cx() - b.cx()) < 0.08f
                && Math.abs(a.cy() - b.cy()) < 0.08f
                && Math.abs(a.cup() - b.cup()) < 0.08f;
    }

    // A whole building must not collapse just because the body and eaves margins overlap.
    // Reject each unpadded room on the far side of an exterior face, including courtyard wings.
    private static boolean sameExterior(CutawayProjection.Camera camera, CutawayGeometry.Target body,
            int left, int top, int right, int bottom) {
        return body.x() <= left && camera.x() <= left * camera.w()
                || body.x() >= right && camera.x() >= right * camera.w()
                || body.y() <= top && camera.y() <= top * camera.w()
                || body.y() >= bottom && camera.y() >= bottom * camera.w();
    }

    private static boolean obstructs(BuildingDef b, CutawayProjection.Camera camera, CutawayGeometry.Target body) {
        if (sameExterior(camera, body, b.getX(), b.getY(), b.getX2(), b.getY2())) {
            return false;
        }
        int floor = camera.floor();
        int maxLevel = b.getMaxLevel();
        float low = floor * STOREY + 0.12f;
        float high = (Math.max(floor, maxLevel) + 2) * STOREY;
        var broad =
                CutawayProjection.prism(
                        camera, b.getX() - 0.3, b.getY() - 0.3, low, b.getX2() + 0.3, b.getY2() + 0.3, high);
        if (!broad.overlaps(body)) {
            return false;
        }
        var rooms = b.getRooms();
        if (rooms.isEmpty()) {
            return true;
        }
        for (var room : rooms) {
            if (room.level < floor) {
                continue;
            }
            double bottom = Math.max(low, room.level * STOREY);
            double top = (room.level + 1) * STOREY + (room.level == maxLevel ? STOREY : 0);
            for (var r : room.getRects()) {
                if (sameExterior(camera, body, r.x, r.y, r.x + r.w, r.y + r.h)) {
                    continue;
                }
                var volume =
                        CutawayProjection.prism(
                                camera, r.x - 0.25, r.y - 0.25, bottom, r.x + r.w + 0.25, r.y + r.h + 0.25, top);
                if (volume.overlaps(body)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static List<CutawayGeometry.Target> peekedTargets(
            IsoPlayer player, IsoCell cell, int floor, long peekRoom) {
        if (peekRoom == -1) {
            return List.of();
        }
        int cx = (int) Math.floor(player.getX()), cy = (int) Math.floor(player.getY());
        ArrayList<CutawayGeometry.Target> result = new ArrayList<>();
        for (int y = cy - OutdoorTargets.NATIVE_RANGE; y <= cy + OutdoorTargets.NATIVE_RANGE; y++) {
            for (int x = cx - OutdoorTargets.NATIVE_RANGE; x <= cx + OutdoorTargets.NATIVE_RANGE; x++) {
                var square = cell.getGridSquare(x, y, floor);
                if (square != null && square.getRoomID() == peekRoom) {
                    result.add(CutawayGeometry.Target.tile(x, y));
                }
            }
        }
        return List.copyOf(result);
    }

    private static List<BuildingDef> peekedBuildings(
            IsoCell cell, int floor, List<CutawayGeometry.Target> peeked) {
        ArrayList<BuildingDef> result = new ArrayList<>();
        for (var target : peeked) {
            var square = cell.getGridSquare((int) Math.floor(target.x()), (int) Math.floor(target.y()), floor);
            if (square == null) {
                continue;
            }
            var room = square.getRoom();
            var owner = room == null ? null : room.getRoomDef().getBuilding();
            if (owner == null && square.getBuilding() != null) {
                owner = square.getBuilding().getDef();
            }
            if (owner == null) {
                owner = square.associatedBuilding;
            }
            if (owner == null && square.getRoofHideBuilding() != null) {
                owner = square.getRoofHideBuilding().getDef();
            }
            if (owner != null && !result.contains(owner)) {
                result.add(owner);
            }
        }
        return List.copyOf(result);
    }

    private static boolean obstructsPeekedRoom(
            BuildingDef building, CutawayProjection.Camera camera, List<CutawayGeometry.Target> peeked) {
        if (peeked.isEmpty()) {
            return false;
        }
        int floor = camera.floor();
        for (var room : building.getRooms()) {
            if (room.level != floor) {
                continue;
            }
            double bottom = floor * STOREY, top = (floor + 1) * STOREY;
            for (var rect : room.getRects()) {
                for (var target : peeked) {
                    int x = (int) Math.floor(target.x()), y = (int) Math.floor(target.y());
                    if (x >= rect.x && y >= rect.y && x < rect.x + rect.w && y < rect.y + rect.h) {
                        var volume = CutawayProjection.prism(camera, rect.x - 0.25, rect.y - 0.25, bottom,
                                rect.x + rect.w + 0.25, rect.y + rect.h + 0.25, top);
                        if (volume.overlaps(target)) {
                            return true;
                        }
                    }
                }
            }
        }
        return false;
    }
}
