package oldpoint.viewpoint;

import java.util.ArrayList;
import java.util.List;
import zombie.characters.IsoPlayer;
import zombie.iso.BuildingDef;
import zombie.iso.IsoCell;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoWorld;
import zombie.iso.RoomDef;

/** Capture native-style outdoor points of interest in the current camera's orientation. */
final class OutdoorTargets {
    /** Vanilla cuts away around the player within this many tiles; the range option reaches further. */
    static final int NATIVE_RANGE = 4;
    /** Peek a View's wall cutaway range. */
    private static final int RANGE = 10;
    /** Peek a View: the camera-side band narrows to 0.9 of the range across its iso diamond. */
    private static final float BAND_WIDTH = 0.64f;
    /** Keep the wall scan affordable: at most this many extra targets. */
    private static final int MOST_EXTRA = 64;

    private OutdoorTargets() {}

    /** The native roof room can see adjacent indoor rooms without entering them. */
    record Balcony(BuildingDef owner, List<RoomDef> rooms) {
        boolean obstructs(IsoPlayer player, IsoGridSquare square, int kind, CutawayProjection.Footprint footprint) {
            var cell = IsoWorld.instance.getCell();
            int floor = square.getZ();
            var other = cell.getGridSquare(square.getX() - (kind == 2 ? 1 : 0),
                    square.getY() - (kind == 1 ? 1 : 0), floor);
            if (other == null) {
                return false;
            }
            var inside = square.getRoom() == null ? other : square;
            var outside = inside == square ? other : square;
            if (outside.getRoomID() != -1 || outside.associatedBuilding != owner || !outside.TreatAsSolidFloor()
                    || inside.getRoom() == null || !rooms.contains(inside.getRoom().getRoomDef())) {
                return false;
            }
            // Match the room's visible tiles behind this segment, without propagating a cut
            // around a corner, across a partition or to the next room along the deck.
            int cx = (int) Math.floor(player.getX()), cy = (int) Math.floor(player.getY());
            var bounds = footprint.bounds(cx - NATIVE_RANGE, cy - NATIVE_RANGE,
                    cx + NATIVE_RANGE + 1, cy + NATIVE_RANGE + 1);
            if (bounds == null) {
                return false;
            }
            for (int y = bounds.y(); y < bounds.y() + bounds.height(); y++) {
                for (int x = bounds.x(); x < bounds.x() + bounds.width(); x++) {
                    var target = cell.getGridSquare(x, y, floor);
                    if (target != null && target.getRoomID() == inside.getRoomID()
                            && target.isCouldSee(player.getIndex()) && !SquareObjects.isEmpty(SquareObjects.of(target))
                            && footprint.overlaps(x, y, x + 1, y + 1)) {
                        return true;
                    }
                }
            }
            return false;
        }
    }

    /** Follow SetCutawayRoomsForPlayer's nearby scan without replacing the game's room lists. */
    static Balcony balcony(IsoPlayer player, int floor, BuildingDef owner) {
        var cell = IsoWorld.instance.getCell();
        var rooms = new ArrayList<RoomDef>();
        float px = player.getX(), py = player.getY();
        float fx = player.getForwardDirectionX(), fy = player.getForwardDirectionY();
        for (int x = (int) (px - 1.5f); x <= (int) (px + 1.5f); x++) {
            for (int y = (int) (py - 1.5f); y <= (int) (py + 1.5f); y++) {
                if ((x + 0.5f - px) * fx + (y + 0.5f - py) * fy <= 0) {
                    continue;
                }
                var tile = cell.getGridSquare(x, y, floor);
                if (tile == null || tile.getRoom() == null || tile.getBuildingDef() != owner
                        || !tile.getCanSee(player.getIndex())) {
                    continue;
                }
                var room = tile.getRoom().getRoomDef();
                if (room != null && !rooms.contains(room)) {
                    rooms.add(room);
                }
            }
        }
        return new Balcony(owner, List.copyOf(rooms));
    }

    static List<CutawayGeometry.Target> capture(IsoPlayer player, Layout.Sight eye) {
        return capture(player, eye, IsoWorld.instance.getCell().playerWindowPeekingRoomId[player.getIndex()]);
    }

    static List<CutawayGeometry.Target> capture(IsoPlayer player, Layout.Sight eye, long peekRoom) {
        var targets = new ArrayList<CutawayGeometry.Target>();
        // Protect the full body footprint as a region, not a bundle of sample rays.
        targets.add(CutawayGeometry.Target.body(player.getX(), player.getY()));
        int cx = (int) Math.floor(player.getX()), cy = (int) Math.floor(player.getY());
        var cell = IsoWorld.instance.getCell();
        int playerIndex = player.getIndex();
        for (int y = cy - NATIVE_RANGE; y <= cy + NATIVE_RANGE; y++) {
            for (int x = cx - NATIVE_RANGE; x <= cx + NATIVE_RANGE; x++) {
                var square = cell.getGridSquare(x, y, eye.floor());
                if (square == null) {
                    continue;
                }
                boolean peeked = peekRoom != -1 && square.getRoomID() == peekRoom;
                if ((!peeked && !square.isCouldSee(playerIndex))
                        || (!peeked && (square.getBuilding() != null
                                || !CutawayGeometry.protectsSpace(eye, x + 0.5f, y + 0.5f)))) {
                    continue;
                }
                targets.add(CutawayGeometry.Target.tile(x, y));
            }
        }
        int nativeCount = targets.size();
        addRange(targets, cell, eye, player, cx, cy);
        if (targets.size() - nativeCount > MOST_EXTRA) {
            // Keep the nearest extra targets; the native set always stays.
            var extra = new ArrayList<>(targets.subList(nativeCount, targets.size()));
            extra.sort(java.util.Comparator.comparingDouble(
                    t -> (t.x() - player.getX()) * (t.x() - player.getX())
                            + (t.y() - player.getY()) * (t.y() - player.getY())));
            targets.subList(nativeCount, targets.size()).clear();
            targets.addAll(extra.subList(0, MOST_EXTRA));
        }
        return List.copyOf(targets);
    }

    /**
     * Peek a View's wall cutaway: beyond vanilla's few tiles, seen tiles next to a wall within the range, on the
     * camera side of the player, so doorways, corners and storefronts open up from further away.
     */
    private static void addRange(
            ArrayList<CutawayGeometry.Target> targets, IsoCell cell, Layout.Sight eye, IsoPlayer player, int cx,
            int cy) {
        int reach = RANGE;
        float camX = eye.cx() - eye.px(), camY = eye.cy() - eye.py();
        float length = (float) Math.hypot(camX, camY);
        if (length < 0.0001f) {
            return;
        }
        camX /= length;
        camY /= length;
        int index = player.getIndex();
        for (int y = cy - reach; y <= cy + reach; y++) {
            for (int x = cx - reach; x <= cx + reach; x++) {
                // The native footprint is narrower than its +/-4 scan box. Let the extended
                // wall test fill gaps on that ring, without duplicating native or peek targets.
                int ring = Math.max(Math.abs(x - cx), Math.abs(y - cy));
                if (ring < NATIVE_RANGE) {
                    continue;
                }
                float dx = x + 0.5f - eye.px(), dy = y + 0.5f - eye.py();
                float toward = dx * camX + dy * camY;
                float sideways = Math.abs(dx * camY - dy * camX);
                if (toward < -0.5f || toward > reach || sideways > BAND_WIDTH * reach) {
                    continue;
                }
                var square = cell.getGridSquare(x, y, eye.floor());
                if (square != null && square.getBuilding() == null && square.isCouldSee(index)
                        && nearWall(cell, square)) {
                    var target = CutawayGeometry.Target.tile(x, y);
                    if (ring > NATIVE_RANGE || !targets.contains(target)) {
                        targets.add(target);
                    }
                }
            }
        }
    }

    /** A wall on any edge: its own north or west wall, or the east and south neighbours' west and north walls. */
    private static boolean nearWall(IsoCell cell, IsoGridSquare square) {
        if (square.getWall() != null) {
            return true;
        }
        var east = cell.getGridSquare(square.getX() + 1, square.getY(), square.getZ());
        if (east != null && east.getWall() != null) {
            return true;
        }
        var south = cell.getGridSquare(square.getX(), square.getY() + 1, square.getZ());
        return south != null && south.getWall() != null;
    }
}
