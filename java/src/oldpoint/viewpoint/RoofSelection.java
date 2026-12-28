package oldpoint.viewpoint;

import java.util.List;
import zombie.iso.BuildingDef;
import zombie.iso.IsoGridSquare;

/** Capture-thread selection shared by tile-art and packed roof scans. */
final class RoofSelection {
    // Keep source coordinates before joining eaves or packing 8x8 masks. A merged result can span two buildings.
    record Source<T>(int x, int y, int z, Object owner, T value) {}

    final Object cell, player, home;
    final int x, y, floor, top;
    final List<Layout.Rect> regions;
    final boolean outdoor;
    private final List<?> buildings;

    RoofSelection(Object cell, Object player, Object home, int x, int y, int floor, int top,
            List<Layout.Rect> regions, List<?> buildings) {
        this.cell = cell;
        this.player = player;
        this.home = home;
        this.x = x;
        this.y = y;
        this.floor = floor;
        this.top = top;
        this.regions = List.copyOf(regions);
        this.outdoor = buildings != null;
        this.buildings = outdoor ? List.copyOf(buildings) : List.of();
    }

    static RoofSelection of(Object cell, Object player, IsoGridSquare square, int x, int y, int floor, int top,
            List<Layout.Rect> regions, OutdoorCutaway.Selection outdoor) {
        var own = outdoor == null ? square.getBuilding() : null;
        return new RoofSelection(cell, player, own == null ? null : own.getDef(), x, y, floor, top, regions,
                outdoor == null ? null : outdoor.buildings());
    }

    CaptureScan scan(boolean eavesOnly, int fringe) {
        // A slope-only cut selects exact exterior rectangles. No other anchor can pass the owner check,
        // except a trim attached one tile away. Preserve the local search for indoor and full building cuts.
        int minX = eavesOnly ? Integer.MAX_VALUE : x - RoofModels.NEARBY_RADIUS;
        int maxX = eavesOnly ? Integer.MIN_VALUE : x + RoofModels.NEARBY_RADIUS;
        int minY = eavesOnly ? Integer.MAX_VALUE : y - RoofModels.NEARBY_RADIUS;
        int maxY = eavesOnly ? Integer.MIN_VALUE : y + RoofModels.NEARBY_RADIUS;
        for (var r : regions) {
            minX = Math.min(minX, r.x() - fringe);
            minY = Math.min(minY, r.y() - fringe);
            maxX = Math.max(maxX, r.x() + r.width() - 1 + fringe);
            maxY = Math.max(maxY, r.y() + r.height() - 1 + fringe);
        }
        return new CaptureScan(Math.max(x - 48, minX), Math.min(x + 48, maxX),
                Math.max(y - 48, minY), Math.min(y + 48, maxY), floor - 1, Math.min(31, top));
    }

    boolean borders(int x, int y) {
        for (var r : regions) {
            if (x >= r.x() - 1 && x <= r.x() + r.width() && y >= r.y() - 1 && y <= r.y() + r.height()) {
                return true;
            }
        }
        return false;
    }

    private static boolean containsOwner(List<?> buildings, Object owner) {
        for (Object building : buildings) {
            if (owner == building) {
                return true;
            }
        }
        return false;
    }

    private boolean includesOwners(RoofSelection old) {
        if (buildings != old.buildings) {
            for (Object owner : old.buildings) {
                if (!containsOwner(buildings, owner)) {
                    return false;
                }
            }
        }
        return true;
    }

    private boolean sameView(RoofSelection old) {
        return old != null && cell == old.cell && player == old.player && home == old.home
                && floor == old.floor && outdoor == old.outdoor;
    }

    boolean matches(RoofSelection old, int tolerance) {
        if (!sameView(old) || top != old.top || Math.abs(x - old.x) > tolerance || Math.abs(y - old.y) > tolerance
                || buildings.size() != old.buildings.size() || regions.size() != old.regions.size()) {
            return false;
        }
        // Moving across a metadata chunk can reorder an otherwise identical selection.
        boolean sameRegions = regions.equals(old.regions)
                || regions.containsAll(old.regions) && old.regions.containsAll(regions);
        return sameRegions && includesOwners(old) && old.includesOwners(this);
    }

    // A wider selection can immediately reuse the complete joined result with no per-source work.
    boolean covers(RoofSelection old) {
        return sameView(old) && top >= old.top && Math.abs(x - old.x) <= 4 && Math.abs(y - old.y) <= 4
                && buildings.isEmpty() == old.buildings.isEmpty() && includesOwners(old)
                && (regions.equals(old.regions) || regions.containsAll(old.regions));
    }

    <T> Source<T> source(IsoGridSquare square, int x, int y, int z, T value) {
        Object owner = null;
        if (outdoor && !buildings.isEmpty()) {
            // Same precedence as OutdoorCutaway.Selection.roofOwner.
            if (square.associatedBuilding != null) {
                owner = square.associatedBuilding;
            } else if (square.getBuilding() != null) {
                owner = square.getBuilding().getDef();
            } else if (square.getRoofHideBuilding() != null) {
                owner = square.getRoofHideBuilding().getDef();
            } else {
                // Assign an overhang only if its one-tile margin identifies a single selected building.
                for (var item : buildings) {
                    if (item instanceof BuildingDef b && x >= b.getX() - 1 && y >= b.getY() - 1
                            && x <= b.getX() + b.getW() && y <= b.getY() + b.getH()) {
                        if (owner != null && owner != b) {
                            owner = null;
                            break;
                        }
                        owner = b;
                    }
                }
            }
        }
        return new Source<>(x, y, z, owner, value);
    }

    boolean retains(RoofSelection old, Source<?> source) {
        if (!sameView(old) || source.z < floor - 1 || source.z > top
                || Math.abs(source.x - x) > 48 || Math.abs(source.y - y) > 48) {
            return false;
        }
        if (source.owner != null) {
            return containsOwner(buildings, source.owner);
        }
        if (outdoor && !includesOwners(old)) {
            // An unassigned overhang on a shared edge has no reliable owner after a building leaves.
            return false;
        }
        for (var r : regions) {
            if (source.x >= r.x() - 1 && source.y >= r.y() - 1
                    && source.x <= r.x() + r.width() && source.y <= r.y() + r.height()
                    && old.regions.contains(r)) {
                return true;
            }
        }
        return !outdoor && Math.abs(source.x - x) <= RoofModels.NEARBY_RADIUS
                && Math.abs(source.y - y) <= RoofModels.NEARBY_RADIUS;
    }
}
