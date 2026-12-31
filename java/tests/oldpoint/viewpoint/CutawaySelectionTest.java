package oldpoint.viewpoint;

import java.util.List;
import zombie.characters.IsoPlayer;
import zombie.iso.BuildingDef;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoWorld;
import zombie.iso.RoomDef;
import zombie.iso.SpriteDetails.IsoFlagType;
import zombie.iso.areas.IsoBuilding;
import zombie.iso.areas.IsoRoom;

/** Runs real world-capture selectors against the fixture world in run_cutaway_tests.py. */
public final class CutawaySelectionTest {
    private static final Layout.Sight NORTH = new Layout.Sight(0.5f, 1, 0.8f, 0.5f, -4, 3, 0);
    private static final List<Layout.Rect> ROOM = List.of(new Layout.Rect(0, 0, 4, 4));

    private static IsoGridSquare square(int x, int y) {
        return square(x, y, 0);
    }

    private static IsoGridSquare square(int x, int y, int z) {
        var cell = IsoWorld.instance.getCell();
        var square = cell.getGridSquare(x, y, z);
        if (square == null) {
            square = new IsoGridSquare();
            square.x = x;
            square.y = y;
            square.z = z;
            cell.put(square);
        }
        return square;
    }

    private static IsoGridSquare roomSquare(RoomDef room, int x, int y) {
        var square = square(x, y, room.level);
        square.room = new IsoRoom(room);
        square.visible = true;
        return square;
    }

    private static IsoPlayer reset() {
        IsoWorld.instance = new IsoWorld();
        RoomWallOcclusion.clear();
        OutdoorCutaway.clear();
        NativeCutaway.clear();
        var player = new IsoPlayer();
        player.square = square(0, 1);
        return player;
    }

    private static void check(String name, boolean condition) {
        if (!condition) {
            throw new AssertionError(name);
        }
        System.out.println("PASS " + name);
    }

    private static RoomWallOcclusion.Selection indoor(IsoPlayer player, Layout.Sight eye) {
        return indoor(player, ROOM, eye);
    }

    private static RoomWallOcclusion.Selection indoor(IsoPlayer player, List<Layout.Rect> regions, Layout.Sight eye) {
        RoomWallOcclusion.Selection selection = RoomWallOcclusion.Selection.EMPTY;
        // Complete a budgeted production scan without sleeping or disabling its budget.
        for (int frame = 0; frame < 128; frame++) {
            CaptureScan.startFrame();
            try {
                selection = RoomWallOcclusion.capture(player, regions, eye);
            } finally {
                CaptureScan.endFrame();
            }
        }
        return selection;
    }

    private static boolean wall(RoomWallOcclusion.Selection selection, int x, int y) {
        return selection.hidden().contains(new RoomWallOcclusion.Segment(x, y, 0, 1));
    }

    private static IsoPlayer room() {
        var player = reset();
        var room = new IsoRoom();
        room.def.rects.add(new RoomDef.RoomRect(0, 0, 4, 4));
        var building = new IsoBuilding();
        for (int y = 0; y < 4; y++) {
            for (int x = 0; x < 4; x++) {
                square(x, y).room = room;
                square(x, y).building = building;
            }
        }
        for (int x = 0; x < 4; x++) {
            square(x, 0).props.flags.add("WallN");
            square(x, 4).props.flags.add("WallN");
        }
        return player;
    }

    private static IsoGridSquare physicalWall(int x, int y, boolean north, IsoBuilding building) {
        var owner = square(x, y);
        owner.visible = false;
        owner.building = building;
        owner.props.flags.add(north ? IsoFlagType.WallN : IsoFlagType.WallW);
        if (north) {
            owner.northWall = new Object();
        } else {
            owner.westWall = new Object();
        }
        return owner;
    }

    private static void collapsedBuilding() {
        var player = reset();
        var eye = new Layout.Sight(0.5f, 1, 0.8f, 0.5f, -20, 12, 0);
        var building = new IsoBuilding();
        var def = building.getDef();
        def.x = -4;
        def.y = -5;
        def.w = 9;
        def.h = 5;
        var room = new RoomDef();
        room.rects.add(new RoomDef.RoomRect(def.x, def.y, def.w, def.h));
        def.rooms.add(room);
        roomSquare(room, 0, -1);
        // None of the side segments projects onto the player or a visible outdoor tile.
        physicalWall(2, -4, true, building);
        physicalWall(-2, 0, true, null);
        square(-2, -1).building = building;
        physicalWall(5, -3, false, null);
        square(4, -3).building = building;
        var frame = physicalWall(1, -2, true, building);
        frame.props.flags.clear();
        frame.props.flags.add(IsoFlagType.DoorWallN);
        frame.props.flags.add(IsoFlagType.cutN);
        physicalWall(-3, -3, true, building).props.flags.add(IsoFlagType.forceRender);
        physicalWall(-2, -3, true, null).associatedBuilding = def;
        physicalWall(3, -2, true, new IsoBuilding());
        physicalWall(7, -3, true, building);
        physicalWall(4, -4, true, null);
        square(3, -4).building = building;
        physicalWall(2, -2, true, building).objects.clear();
        var missing = physicalWall(-3, -1, true, building);
        missing.northWall = null;
        physicalWall(0, 0, true, null);
        square(0, -1).building = building;

        var projected = OutdoorCutaway.capture(player, eye);
        check("body projection selects only the central segment",
                projected.walls().equals(List.of(new OutdoorCutaway.Wall(0, 0, 1))));
        OutdoorCutaway.clear();
        IsoWorld.instance.metaGrid.buildings.add(def);
        var selected = OutdoorCutaway.capture(player, eye);
        check("collapsed building wall owned by this square", selected.opening(2, -4, 1));
        check("collapsed building wall owned by north neighbour", selected.opening(-2, 0, 1));
        check("collapsed building wall owned by west neighbour", selected.opening(5, -3, 2));
        check("physical door frame follows its building wall", selected.opening(1, -2, 1));
        check("forceRender wall retained", !selected.opening(-3, -3, 1));
        check("roof association alone does not own a wall", !selected.opening(-2, -3, 1));
        check("another building inside the same bounds retained", !selected.opening(3, -2, 1));
        check("wall outside padded building bounds retained", !selected.opening(7, -3, 1));
        check("west neighbour cannot claim a north wall", !selected.opening(4, -4, 1));
        check("empty square cannot supply a building wall", !selected.opening(2, -2, 1));
        check("flags alone cannot supply a building wall", !selected.opening(-3, -1, 1));
        check("directly projected wall counted once", selected.opening(0, 0, 1) && selected.walls().size() == 5);

        // A change of peeking state must take effect even before the stationary refresh interval.
        IsoWorld.instance.getCell().playerWindowPeekingRoomId[0] = 31;
        var peeked = OutdoorCutaway.capture(player, eye);
        check("peeking skips building-wide cutaway but retains body projection",
                peeked.walls().equals(projected.walls()));
        IsoWorld.instance.getCell().playerWindowPeekingRoomId[0] = -1;
        check("stopping peek restores building cutaway immediately",
                OutdoorCutaway.capture(player, eye).walls().equals(selected.walls()));
        player.square.building = new IsoBuilding();
        player.square.room = new IsoRoom();
        check("indoor upper-floor selection adds no outdoor walls",
                OutdoorCutaway.captureUpper(player, eye).walls().isEmpty());
    }

    private static void collapsedBuildingCapacity() {
        var player = reset();
        var eye = new Layout.Sight(0.5f, 1, 0.8f, 0.5f, -20, 12, 0);
        var building = new IsoBuilding();
        var def = building.getDef();
        def.x = -8;
        def.y = -10;
        def.w = 17;
        def.h = 10;
        var room = new RoomDef();
        room.rects.add(new RoomDef.RoomRect(def.x, def.y, def.w, def.h));
        def.rooms.add(room);
        for (int y = def.y; y < def.getY2(); y++) {
            for (int x = def.x; x < def.getX2(); x++) {
                physicalWall(x, y, true, building);
            }
        }
        roomSquare(room, 0, -1);
        // The central obstruction comes after more than 128 physical candidates in scan order.
        physicalWall(0, 0, true, null);
        var projected = OutdoorCutaway.capture(player, eye);
        check("late wall projects onto the body", projected.opening(0, 0, 1));
        OutdoorCutaway.clear();
        IsoWorld.instance.metaGrid.buildings.add(def);
        var selected = OutdoorCutaway.capture(player, eye);
        check("building walls use only spare capacity",
                selected.walls().size() > projected.walls().size()
                        && selected.walls().size() <= OcclusionRules.MAX_WALLS
                        && selected.walls().containsAll(projected.walls()));
    }

    private static void motelExterior() {
        for (int side = 0; side < 4; side++) {
            var player = reset();
            var building = new IsoBuilding();
            var def = building.getDef();
            def.x = def.y = -2;
            def.w = def.h = 4;
            var room = new RoomDef();
            room.rects.add(new RoomDef.RoomRect(-2, -2, 4, 4));
            def.rooms.add(room);
            IsoWorld.instance.metaGrid.buildings.add(def);
            int dx = side == 0 ? -1 : side == 1 ? 1 : 0;
            int dy = side == 2 ? -1 : side == 3 ? 1 : 0;
            player.x = dx * 2.15f;
            player.y = dy * 2.15f;
            player.square = square((int) Math.floor(player.x), (int) Math.floor(player.y));
            physicalWall(dx * 2, dy * 2, dy != 0, building);
            int nearestX = Math.max(room.rects.get(0).x,
                    Math.min((int) Math.floor(player.x), room.rects.get(0).x + room.rects.get(0).w - 1));
            int nearestY = Math.max(room.rects.get(0).y,
                    Math.min((int) Math.floor(player.y), room.rects.get(0).y + room.rects.get(0).h - 1));
            var nearest = roomSquare(room, nearestX, nearestY);
            nearest.visible = false;
            roomSquare(room, -2, -2).visible = true;
            var rear = new Layout.Sight(player.x, player.y, 0.8f, -dx * 18, -dy * 18, 13, 0);
            check("an unseen nearest room tile does not collapse the building " + side,
                    OutdoorCutaway.capture(player, rear).buildings().isEmpty());
            nearest.visible = true;
            OutdoorCutaway.clear();
            check("the visible nearest room tile permits the obstructing-building cut " + side,
                    OutdoorCutaway.capture(player, rear).buildings().contains(def));
        }
    }

    private static Layout.Sight motelEye(IsoPlayer player, int x, int y, int level) {
        player.x = x + 0.5f;
        player.y = y + 0.5f;
        player.z = level;
        player.square = square(x, y, level);
        return new Layout.Sight(player.x, player.y, level * 2.4494896f + 0.8f,
                player.x + 30, player.y + 30, level * 2.4494896f + 24.5f, level);
    }

    private static void motelWalkway() {
        // The two guest wings and the outdoor landing belong to the same Muldraugh map building.
        var player = reset();
        var grid = IsoWorld.instance.metaGrid;
        var motel = new IsoBuilding();
        var def = motel.getDef();
        def.x = 8063;
        def.y = 11403;
        def.w = 23;
        def.h = 30;
        var rooms = new RoomDef();
        rooms.rects.add(new RoomDef.RoomRect(8070, 11403, 16, 7));
        rooms.rects.add(new RoomDef.RoomRect(8063, 11410, 7, 17));
        rooms.rects.add(new RoomDef.RoomRect(8070, 11427, 8, 6));
        def.rooms.add(rooms);
        grid.buildings.add(def);
        var landing = new RoomDef();
        landing.building = def;
        landing.level = 1;
        landing.rects.add(new RoomDef.RoomRect(8070, 11410, 16, 2));
        landing.rects.add(new RoomDef.RoomRect(8070, 11412, 4, 3));
        landing.rects.add(new RoomDef.RoomRect(8070, 11415, 2, 12));
        grid.outside.add(landing);
        var eaves = new RoomDef();
        eaves.building = def;
        eaves.level = 1;
        eaves.rects.add(new RoomDef.RoomRect(8078, 11427, 2, 6));
        grid.outside.add(eaves);
        physicalWall(8078, 11427, false, null);
        square(8077, 11427).building = motel;
        square(8078, 11427, 1).props.flags.add(IsoFlagType.WallW);
        square(8079, 11411, 1).props.flags.add(IsoFlagType.solidfloor);
        square(8071, 11413, 1).props.flags.add(IsoFlagType.solidfloor);
        square(8070, 11413, 1).props.flags.add(IsoFlagType.solidfloor);
        physicalWall(8078, 11410, true, null);
        square(8078, 11409).building = motel;
        physicalWall(8070, 11415, false, null);
        square(8069, 11415).building = motel;
        physicalWall(8076, 11410, true, new IsoBuilding());

        // The stairwell has railings and a sloped roof, with no solid floor in the six stair tiles.
        for (int x = 8072; x <= 8073; x++) {
            square(x, 11411, 1).props.flags.add(IsoFlagType.solidfloor);
            check("under the upper stair landing " + x,
                    OutdoorCutaway.capture(player, motelEye(player, x, 11411, 0)).mappedCover());
            for (int y = 11412; y <= 11414; y++) {
                square(x, y).stairs = true;
                if (x == 8072) {
                    square(x, y, 1).props.flags.add(IsoFlagType.HoppableW);
                }
                var selection = OutdoorCutaway.capture(player, motelEye(player, x, y, 0));
                check("stairwell selects both wings " + x + "," + y,
                        selection.buildings().equals(List.of(def)) && selection.upper().size() == 1
                        && selection.upper().get(0).contains(8078, 11405)
                        && selection.upper().get(0).contains(8065, 11414));
                check("both guest wings supply walls, other building stays intact",
                        selection.opening(8078, 11410, 1) && selection.opening(8070, 11415, 2)
                        && !selection.opening(8076, 11410, 1));
            }
        }
        var yard = motelEye(player, 8074, 11414, 0);
        player.square.associatedBuilding = def;
        check("leaving the landing immediately releases the motel in the courtyard",
                OutdoorCutaway.capture(player, yard).buildings().isEmpty());
        var covered = motelEye(player, 8079, 11411, 0);
        check("ground below the balcony selects the motel",
                OutdoorCutaway.capture(player, covered).buildings().equals(List.of(def)));
        var rail = square(8071, 11413, 1);
        rail.props.flags.remove(IsoFlagType.solidfloor);
        rail.props.flags.add(IsoFlagType.HoppableW);
        check("a missing floor at the railing beside the stairs retains the landing",
                OutdoorCutaway.capture(player, motelEye(player, 8071, 11413, 0)).mappedCover());
        var office = OutdoorCutaway.capture(player, motelEye(player, 8078, 11427, 0));
        check("roof-only office overhang skips the self-built flood and keeps both wings and the solid wall",
                office.mappedCover() && office.upper().isEmpty() && !office.opening(8078, 11427, 2));
        check("outer strip of office overhang has no upper walkway",
                OutdoorCutaway.capture(player, motelEye(player, 8079, 11429, 0)).buildings().isEmpty());
        square(8078, 11429, 1).props.flags.add(IsoFlagType.HoppableN);
        square(8077, 11429, 1).props.flags.add(IsoFlagType.solidfloor);
        check("a railing cannot borrow the floor from a different room",
                OutdoorCutaway.capture(player, motelEye(player, 8078, 11429, 0)).buildings().isEmpty());
        var courtyard = OutdoorCutaway.capture(player, motelEye(player, 8075, 11415, 0));
        check("empty courtyard inside the bounding box stays available for player construction",
                !courtyard.mappedCover() && courtyard.upper().isEmpty());
        OutdoorCutaway.clear();
        grid.buildings.clear();
        check("a long walkway can select a building absent from nearby room candidates",
                OutdoorCutaway.capture(player, motelEye(player, 8072, 11413, 0)).buildings().equals(List.of(def)));
        var balcony = motelEye(player, 8079, 11411, 1);
        player.square.roofHideBuilding = motel;
        grid.outside.clear();
        check("viewed landing uses its native roof owner",
                OutdoorCutaway.capture(player, balcony).buildings().equals(List.of(def)));
        check("the railing's exterior side stays outside the mapped landing",
                OutdoorCutaway.capture(player, motelEye(player, 8079, 11412, 1)).upper().isEmpty());
        OutdoorCutaway.clear();
        landing.building = new BuildingDef();
        grid.outside.add(landing);
        check("standalone outdoor structure has no guest rooms to cut",
                OutdoorCutaway.capture(player, motelEye(player, 8072, 11413, 0)).buildings().isEmpty());
        landing.building = def;
        check("indoor neighbour selection ignores the outdoor landing rule",
                OutdoorCutaway.captureUpper(player, motelEye(player, 8072, 11413, 0)).buildings().isEmpty());
    }

    private static OutdoorCutaway.Selection storefront(IsoPlayer player, float x, float y) {
        player.x = x;
        player.y = y;
        player.square = square((int) x, (int) y);
        return OutdoorCutaway.capture(player, new Layout.Sight(x, y, 0.8f, x + 30, y + 30, 25.3f, 0));
    }

    private static void tallPorch() {
        // Rosewood GigaMart. The two entrance doors straddle the map cell boundary at y=11264.
        var player = reset();
        var grid = IsoWorld.instance.metaGrid;
        var store = new IsoBuilding();
        var def = store.getDef();
        def.x = 7978;
        def.y = 11230;
        def.w = 43;
        def.h = 71;
        grid.buildings.add(def);
        var sales = new RoomDef();
        sales.building = def;
        sales.rects.add(new RoomDef.RoomRect(7989, 11254, 28, 20));
        def.rooms.add(sales);
        var porch = new RoomDef();
        porch.building = def;
        porch.level = 1;
        porch.rects.add(new RoomDef.RoomRect(8017, 11251, 4, 6));
        porch.rects.add(new RoomDef.RoomRect(8017, 11257, 3, 8));
        porch.rects.add(new RoomDef.RoomRect(8017, 11265, 4, 6));
        grid.outside.add(porch);
        var ridge = new RoomDef();
        ridge.building = def;
        ridge.level = 2;
        ridge.rects.add(new RoomDef.RoomRect(8014, 11260, 6, 2));
        def.rooms.add(ridge);
        for (int y = 11255; y <= 11267; y++) {
            square(8016, y).building = store;
            var panel = physicalWall(8017, y, false, null);
            panel.props.flags.clear();
            panel.props.flags.add(IsoFlagType.cutW);
            boolean door = y == 11256 || y == 11257 || y == 11265 || y == 11266;
            panel.props.flags.add(door ? IsoFlagType.DoorWallW : IsoFlagType.WindowW);
            // The first storey over the pavement has no square. Room 120 spans the two gaps in the roof.
            if (y == 11260 || y == 11261) {
                continue;
            }
            var top = square(8019, y, 2);
            top.slopedRoof = true;
            if (y >= 11256 && y <= 11266) {
                top.props.flags.add(IsoFlagType.solidfloor);
            }
        }
        var atDoor = storefront(player, 8019.137695f, 11259.423828f);
        check("tall porch selects one building footprint above the glass storefront",
                atDoor.buildings().equals(List.of(def))
                        && atDoor.upper().equals(List.of(new Layout.Rect(7978, 11230, 43, 71)))
                        && atDoor.roofOwner(square(8020, 11259, 1), 8020, 11259));
        check("glass front and both doors follow the selected store",
                atDoor.opening(8017, 11259, 2) && atDoor.opening(8017, 11257, 2)
                        && atDoor.opening(8017, 11265, 2));
        for (int y = 11255; y <= 11267; y++) {
            check("tall porch stays cut along the ridge and both slopes " + y,
                    storefront(player, 8019.5f, y + 0.5f).buildings().equals(List.of(def)));
        }
        square(8021, 11259, 2).props.flags.add(IsoFlagType.solidfloor);
        check("leaving the mapped porch immediately restores the store",
                storefront(player, 8021.5f, 11259.5f).buildings().isEmpty());
        check("empty outside metadata alone keeps the building",
                storefront(player, 8019.5f, 11251.5f).buildings().isEmpty());
        square(8019, 11252, 2).props.flags.add(IsoFlagType.solidfloor);
        check("a flat upper slab covers the porch without a sloped roof",
                storefront(player, 8019.5f, 11252.5f).buildings().equals(List.of(def)));
        square(8019, 11253, 1).slopedRoof = true;
        square(8019, 11253, 2).slopedRoof = true;
        check("stacked decorative slopes do not form a tall porch",
                storefront(player, 8019.5f, 11253.5f).buildings().isEmpty());
        square(8019, 11259, 2).associatedBuilding = new BuildingDef();
        check("a different building's roof cannot select the store",
                storefront(player, 8019.5f, 11259.5f).buildings().isEmpty());
        def.rooms.remove(ridge);
        ridge.building = new BuildingDef();
        ridge.building.rooms.add(ridge);
        grid.buildings.add(ridge.building);
        check("a different building's room cannot bridge the ridge",
                storefront(player, 8019.5f, 11260.5f).buildings().isEmpty());
    }

    private static void slope(int x, int y, String name) {
        var tile = square(x, y, 1);
        tile.slopedRoof = true;
        tile.objects.clear();
        var object = new zombie.iso.IsoObject();
        object.getSprite().name = name;
        tile.objects.add(object);
    }

    private static void entranceSlope() {
        var player = reset();
        var store = new IsoBuilding();
        var def = store.getDef();
        def.x = 7978;
        def.y = 11230;
        def.w = 43;
        def.h = 71;
        var sales = new RoomDef();
        sales.building = def;
        sales.rects.add(new RoomDef.RoomRect(7989, 11238, 28, 15));
        def.rooms.add(sales);
        var strip = new RoomDef();
        strip.level = 1;
        strip.building = def;
        strip.rects.add(new RoomDef.RoomRect(8017, 11230, 3, 21));
        strip.rects.add(new RoomDef.RoomRect(8017, 11251, 4, 6));
        IsoWorld.instance.metaGrid.outside.add(strip);
        IsoWorld.instance.metaGrid.buildings.add(def);
        physicalWall(8017, 11246, false, null);
        square(8016, 11246).building = store;
        // Only the head ray hits this exact upper tile, across a room rectangle boundary.
        slope(8017, 11251, "roofs_02_3");
        player.x = 8017.5f;
        player.y = 11246.5f;
        player.square = square(8017, 11246);
        var along = new Layout.Sight(player.x, player.y, 0.8f, player.x, player.y + 60.622f, 35.8f, 0);
        var hit = OutdoorCutaway.capture(player, along);
        check("the GigaMart high slope hides across adjacent porch rectangles",
                Layout.contains(hit.eaves(), 8017, 11251) && hit.roofOwner(square(8017, 11251, 1), 8017, 11251));
        check("an isolated slope never cuts through the solid wall or opens the sales floor",
                hit.upper().isEmpty() && hit.buildings().isEmpty() && !hit.opening(8017, 11246, 2)
                        && !hit.roofOwner(square(8016, 11246, 1), 8016, 11246));
        OutdoorCutaway.clear();
        var away = new Layout.Sight(player.x, player.y, 0.8f, player.x, player.y - 60.622f, 35.8f, 0);
        check("the same slope behind the player remains visible",
                OutdoorCutaway.capture(player, away).eaves().isEmpty());
        for (int y = 11245; y <= 11252; y++) {
            for (int x = 8017; x < 8020; x++) {
                slope(x, y, "roofs_02_" + (x - 8014));
            }
        }
        var under = storefront(player, 8017.5f, 11249.5f);
        check("low end of the three-piece slope covers the body from the default view",
                Layout.contains(under.eaves(), 8019, 11251));
        check("standing just under the rim with a clear view leaves it intact",
                storefront(player, 8019.5f, 11249.5f).eaves().isEmpty());
        OutdoorCutaway.clear();
        var turned = new Layout.Sight(player.x, player.y, 0.8f, player.x, player.y - 60.622f, 35.8f, 0);
        check("turning the camera under the same rim reveals the player",
                Layout.contains(OutdoorCutaway.capture(player, turned).eaves(), 8019, 11247));
        var motel = reset();
        var office = new IsoBuilding();
        office.getDef().rooms.add(new RoomDef());
        var eave = new RoomDef();
        eave.level = 1;
        eave.building = office.getDef();
        eave.rects.add(new RoomDef.RoomRect(8078, 11427, 2, 6));
        IsoWorld.instance.metaGrid.outside.add(eave);
        int[] pitches = {29, 28, 27, 2, 1, 0};
        for (int i = 0; i < pitches.length; i++) {
            slope(8078, 11427 + i, "roofs_30_02_" + pitches[i]);
            slope(8079, 11427 + i, "roofs_30_02_" + pitches[i]);
        }
        var clear = storefront(motel, 8079.5f, 11429.5f);
        check("unobstructed motel eaves remain intact", clear.upper().isEmpty() && clear.eaves().isEmpty());
        OutdoorCutaway.clear();
        var across = new Layout.Sight(motel.x, motel.y, 0.8f, motel.x, motel.y + 60.622f, 35.8f, 0);
        var covered = OutdoorCutaway.capture(motel, across);
        check("motel slope turns away without exposing rooms",
                covered.buildings().isEmpty() && covered.upper().isEmpty()
                        && Layout.contains(covered.eaves(), 8079, 11431));
    }

    private static void motelBalcony(boolean north) {
        // Muldraugh, upper outdoor room 421. Each wing has four-tile guest rooms along the deck.
        var player = reset();
        var cell = IsoWorld.instance.getCell();
        var motel = new IsoBuilding();
        var def = motel.getDef();
        def.x = 8063;
        def.y = 11403;
        def.w = 23;
        def.h = 30;
        int x = north ? 8078 : 8070, y = north ? 11410 : 11414;
        int dx = north ? 1 : 0, dy = north ? 0 : 1;
        int kind = north ? 1 : 2, window = north ? 1 : 2;
        var deck = new RoomDef();
        deck.level = 1;
        deck.building = def;
        deck.rects.add(new RoomDef.RoomRect(x, y, north ? 8 : 2, north ? 2 : 8));
        IsoWorld.instance.metaGrid.outside.add(deck);
        var near = new IsoRoom();
        near.id = north ? 409 : 406;
        var far = new IsoRoom();
        far.id = north ? 405 : 410;
        def.rooms.add(near.def);
        def.rooms.add(far.def);
        for (int i = 0; i < 8; i++) {
            int wx = x + i * dx, wy = y + i * dy;
            var wall = square(wx, wy, 1);
            wall.associatedBuilding = def;
            wall.props.flags.add(IsoFlagType.solidfloor);
            if (north) {
                wall.roofHideBuilding = motel;
                wall.northWall = new Object();
                wall.props.flags.add(IsoFlagType.cutN);
                wall.props.flags.add(i % 4 == 1 ? IsoFlagType.WindowN
                        : i % 4 == 2 ? IsoFlagType.DoorWallN : IsoFlagType.WallN);
            } else {
                wall.westWall = new Object();
                wall.props.flags.add(IsoFlagType.cutW);
                wall.props.flags.add(i % 4 == 2 ? IsoFlagType.WindowW
                        : i % 4 == 1 ? IsoFlagType.DoorWallW : IsoFlagType.WallW);
            }
            var inside = square(wx - dy, wy - dx, 1);
            inside.room = i < 4 ? near : far;
            inside.building = motel;
            inside.canSee = i == window || i >= 5;
        }
        int px = x + window * dx, py = y + window * dy;
        var eye = motelEye(player, px, py, 1);
        player.forwardX = -dy;
        player.forwardY = -dx;
        var selected = OutdoorCutaway.capture(player, eye);
        String wing = north ? "north" : "west";
        check("visible balcony room opens the window and door along " + wing + " facade",
                selected.opening(x + dx, y + dy, kind) && selected.opening(x + 2 * dx, y + 2 * dy, kind));
        check("far " + wing + " room stays solid despite belonging to the selected motel",
                !selected.opening(x + 4 * dx, y + 4 * dy, kind));
        var target = square(px - dy, py - dx, 1);
        target.canSee = false;
        check("unseen room behind a solid " + wing + " facade stays intact",
                OutdoorCutaway.capture(player, eye).walls().isEmpty());
        target.canSee = true;
        cell.playerWindowPeekingRoomId[0] = far.id;
        var peeked = OutdoorCutaway.capture(player, eye);
        check("stale peek cannot replace " + wing + " balcony targets or mutate the native array",
                peeked.walls().equals(selected.walls()) && cell.playerWindowPeekingRoomId[0] == far.id);
        for (int i = 0; i < 4; i++) {
            square(x + i * dx - dy, y + i * dy - dx, 1).visible = i == window;
        }
        OutdoorCutaway.clear();
        var left = OutdoorCutaway.capture(player, eye);
        var rotated = new Layout.Sight(player.x, player.y, eye.up(),
                player.x + 30 * (dy - dx), player.y + 30 * (dx - dy), eye.cup(), 1);
        OutdoorCutaway.clear();
        var right = OutdoorCutaway.capture(player, rotated);
        check("camera rotation follows the only visible tile in the " + wing + " room",
                left.opening(px + dx, py + dy, kind) && !left.opening(px - dx, py - dy, kind)
                && right.opening(px - dx, py - dy, kind) && !right.opening(px + dx, py + dy, kind));
        target.objects.clear();
        OutdoorCutaway.clear();
        check("empty tiles do not lower the " + wing + " balcony wall",
                OutdoorCutaway.capture(player, eye).walls().isEmpty());
        target.objects.add(new Object());
        OutdoorCutaway.clear();
        check("restored " + wing + " room visible before turning",
                OutdoorCutaway.capture(player, eye).opening(px, py, kind));
        player.forwardX = dy;
        player.forwardY = dx;
        check("turning away on " + wing + " balcony closes rooms immediately",
                OutdoorCutaway.capture(player, eye).walls().isEmpty());
        var reverse = new Layout.Sight(player.x, player.y, eye.up(), player.x - dy * 30, player.y - dx * 30,
                eye.cup(), 1);
        OutdoorCutaway.clear();
        check("body obstruction wins over room selection on " + wing + " balcony",
                OutdoorCutaway.capture(player, reverse).opening(px, py, kind));
        player.forwardX = -dy;
        player.forwardY = -dx;
        var outer = motelEye(player, px + dy, py + dx, 1);
        player.square.associatedBuilding = def;
        player.square.props.flags.add(IsoFlagType.solidfloor);
        cell.playerWindowPeekingRoomId[0] = 0;
        check("guest room beyond the nearby scan stays intact on " + wing + " walkway",
                OutdoorCutaway.capture(player, outer).walls().isEmpty());
        motelEye(player, px, py, 1);
        player.square.associatedBuilding = new BuildingDef();
        check("another building's association cannot enable " + wing + " balcony selection",
                OutdoorCutaway.capture(player, eye).walls().isEmpty());
        player.square.associatedBuilding = def;
        player.square.props.flags.remove(IsoFlagType.solidfloor);
        check("missing deck floor does not enable " + wing + " balcony selection",
                OutdoorCutaway.capture(player, eye).walls().isEmpty());
        player.square.props.flags.add(IsoFlagType.solidfloor);
        player.square.roofHideBuilding = null;
        deck.level = 2;
        square(px, py, 2).props.flags.add(IsoFlagType.solidfloor);
        OutdoorCutaway.clear();
        var above = OutdoorCutaway.capture(player, eye);
        check("an overhead deck alone cannot enable " + wing + " balcony selection",
                above.buildings().contains(def) && above.walls().isEmpty());
    }

    public static void main(String[] args) {
        entranceSlope();
        tallPorch();
        motelBalcony(true);
        motelBalcony(false);
        motelWalkway();
        motelExterior();
        var player = room();
        IsoWorld.instance.getCell().tempPlayerCutawayRoomIds.get(0).add(1L);
        zombie.iso.IsoCamera.frameState.playerIndex = 3;
        try (var nativeRooms = new NativeCutaway(IsoWorld.instance.getCell(), player)) {
            nativeRooms.prepare(player);
            check("native selected room captured", nativeRooms.rooms.equals(ROOM));
            check("native room selection uses correct player", zombie.iso.IsoCamera.frameState.playerIndex == 0);
        }
        check("native room selection restores player", zombie.iso.IsoCamera.frameState.playerIndex == 3);
        NativeCutaway.clear();
        IsoWorld.instance.getCell().failSelection = true;
        try (var nativeRooms = new NativeCutaway(IsoWorld.instance.getCell(), player)) {
            nativeRooms.prepare(player);
            throw new AssertionError("fixture should fail");
        } catch (IllegalStateException expected) {
            check("native room failure restores player", zombie.iso.IsoCamera.frameState.playerIndex == 3);
        }
        IsoWorld.instance.getCell().failSelection = false;
        var selected = indoor(player, NORTH);
        check("room foreground wall selected", wall(selected, 0, 0));
        check("room rear wall retained", !wall(selected, 0, 4));
        check("visible tile edge reaches final wall segment", wall(selected, 3, 0));
        var opposite = new Layout.Sight(0.5f, 1, 0.8f, 0.5f, 8, 3, 0);
        selected = indoor(player, opposite);
        check("room selection follows camera", wall(selected, 0, 4) && !wall(selected, 0, 0));

        player = room();
        for (var square : IsoWorld.instance.getCell().squares.values()) {
            square.visible = square.x == 0 && square.y == 1;
        }
        selected = indoor(player, NORTH);
        check("partial visibility does not cut whole contour", wall(selected, 0, 0) && !wall(selected, 3, 0));
        check("no automatic adjacent-wall padding", !wall(selected, 1, 0));
        check("no propagation beyond actual coverage", !wall(selected, 2, 0));
        var narrowRoom = List.of(new Layout.Rect(0, 0, 1, 4));
        square(1, 0).room = new IsoRoom();
        square(1, 0).room.id = 2;
        selected = indoor(player, narrowRoom, NORTH);
        check("same building does not bypass projection", !wall(selected, 1, 0));
        RoomWallOcclusion.clear();
        square(0, -1).props.flags.add("WallN");
        square(0, -1).building = new IsoBuilding();
        selected = indoor(player, narrowRoom, NORTH);
        check("another building remains outside indoor candidates", !wall(selected, 0, -1));
        RoomWallOcclusion.clear();
        square(1, 0).props.flags.clear();
        selected = indoor(player, NORTH);
        check("wall gap does not cause extra selection", !wall(selected, 2, 0));
        square(1, 0).props.flags.add("WallN");
        for (var square : IsoWorld.instance.getCell().squares.values()) {
            square.building = null;
        }
        RoomWallOcclusion.clear();
        selected = indoor(player, narrowRoom, NORTH);
        check("unknown building uses the same projection", wall(selected, 0, 0) && !wall(selected, 1, 0));
        square(0, 1).objects.clear();
        RoomWallOcclusion.clear();
        check("empty target squares cannot select a wall", indoor(player, narrowRoom, NORTH).hidden().isEmpty());

        player = room();
        square(0, 2).props.flags.add("WallN");
        check("visible room partition selected", wall(indoor(player, NORTH), 0, 2));
        RoomWallOcclusion.clear();
        for (int y = 2; y < 4; y++) {
            for (int x = 0; x < 4; x++) {
                square(x, y).visible = false;
            }
        }
        check("partition with no visible space retained", !wall(indoor(player, NORTH), 0, 2));

        player = reset();
        square(1, 0).props.flags.add("WallN");
        square(0, 3).props.flags.add("WallN");
        var outdoor = OutdoorCutaway.capture(player, NORTH);
        check("outdoor nearby visible space protected", outdoor.opening(1, 0, 1));
        check("outdoor rear wall retained", !outdoor.opening(0, 3, 1));
        square(1, 0).visible = false;
        OutdoorCutaway.clear();
        check("unseen outdoor space ignored", !OutdoorCutaway.capture(player, NORTH).opening(1, 0, 1));

        var peeked = square(0, 3);
        peeked.room = new IsoRoom();
        peeked.building = new IsoBuilding();
        check(
                "unselected room excluded outdoors",
                OutdoorTargets.capture(player, NORTH).stream().noneMatch(t -> t.x() == 0.5f && t.y() == 3.5f));
        IsoWorld.instance.getCell().playerWindowPeekingRoomId[0] = peeked.getRoomID();
        check(
                "native peeked room protected",
                OutdoorTargets.capture(player, NORTH).stream().anyMatch(t -> t.x() == 0.5f && t.y() == 3.5f));

        player = reset();
        square(2, 0).visible = true;
        var building = new BuildingDef();
        building.x = 2;
        building.y = -2;
        building.w = 1;
        building.h = 2;
        var room = new RoomDef();
        room.rects.add(new RoomDef.RoomRect(2, -2, 1, 2));
        building.rooms.add(room);
        IsoWorld.instance.metaGrid.buildings.add(building);
        outdoor = OutdoorCutaway.capture(player, NORTH);
        check("nearby space alone does not remove a distant roof", !outdoor.buildings().contains(building));
        player.aiming = true;
        var inside = square(0, -6);
        inside.visible = true;
        inside.building = new IsoBuilding();
        inside.northWall = new Object();
        inside.props.flags.add("WallN");
        check("aim does not protect distant indoor tiles",
                OutdoorTargets.capture(player, NORTH).stream().noneMatch(t -> t.x() == 0.5f && t.y() == -5.5f));
        player.aiming = false;
        square(2, 0).visible = false;
        OutdoorCutaway.clear();
        check("building not hidden by unseen space", OutdoorCutaway.capture(player, NORTH).buildings().isEmpty());
        building.x = 0;
        room.rects.clear();
        room.rects.add(new RoomDef.RoomRect(0, -2, 1, 2));
        OutdoorCutaway.clear();
        check("roof still cut when it obscures the player",
                OutdoorCutaway.capture(player, NORTH).buildings().contains(building));

        player = reset();
        player.square = square(0, 0);
        player.x = 0.5f;
        player.y = 0.85f;
        var touchingWall = square(0, 1);
        touchingWall.props.flags.add("WallN");
        touchingWall.room = new IsoRoom();
        touchingWall.building = new IsoBuilding();
        var sameSide = new Layout.Sight(0.5f, 0.85f, 0.8f, 0.5f, -20, 12, 0);
        check("touching exterior wall behind player retained",
                !OutdoorCutaway.capture(player, sameSide).opening(0, 1, 1));
        OutdoorCutaway.clear();
        var oppositeSide = new Layout.Sight(0.5f, 0.85f, 0.8f, 0.5f, 20, 12, 0);
        check("touching exterior wall between camera and player still hidden",
                OutdoorCutaway.capture(player, oppositeSide).opening(0, 1, 1));

        // Peek a View's wall cutaway: seen tiles beside a wall, up to 10 tiles toward the camera.
        player = reset();
        var far = new Layout.Sight(0.5f, 1, 0.8f, 0.5f, -20, 12, 0);
        var beside = square(0, -6);
        beside.northWall = new Object();
        beside.props.flags.add("WallN");
        check("wall beside a seen tile 7 tiles out cut away", OutdoorCutaway.capture(player, far).opening(0, -6, 1));
        OutdoorCutaway.clear();
        beside.visible = false;
        check("wall beside an unseen tile retained", !OutdoorCutaway.capture(player, far).opening(0, -6, 1));
        OutdoorCutaway.clear();
        beside.visible = true;
        square(0, -8);
        check("open tile without walls not a target",
                OutdoorTargets.capture(player, far).stream().noneMatch(t -> t.y() == -7.5));
        square(0, -12).northWall = new Object();
        check("tile beyond the range not a target",
                OutdoorTargets.capture(player, far).stream().noneMatch(t -> t.y() == -11.5));
        square(0, 8).northWall = new Object();
        check("tile on the far side of the player not a target",
                OutdoorTargets.capture(player, far).stream().noneMatch(t -> t.y() == 8.5));

        player = reset();
        for (int x : new int[] {-4, 4}) {
            var edge = square(x, 0);
            var tile = CutawayGeometry.Target.tile(x, 0);
            check("edge needs a wall " + x, !OutdoorTargets.capture(player, far).contains(tile));
            edge.northWall = new Object();
            edge.props.flags.add("WallN");
            check("visible wall at the native range edge " + x, OutdoorTargets.capture(player, far).contains(tile));
            OutdoorCutaway.clear();
            check("edge wall obstructs the visible tile " + x, OutdoorCutaway.capture(player, far).opening(x, 0, 1));
            edge.visible = false;
            check("unseen edge ignored " + x, !OutdoorTargets.capture(player, far).contains(tile));
            edge.visible = true;
            edge.building = new IsoBuilding();
            check("indoor edge ignored " + x, !OutdoorTargets.capture(player, far).contains(tile));
        }
        square(0, -3).northWall = new Object();
        check("native target counted once",
                OutdoorTargets.capture(player, far).stream().filter(t -> t.equals(CutawayGeometry.Target.tile(0, -3)))
                        .count() == 1);
        square(4, 3).northWall = new Object();
        check("edge behind the player retained",
                !OutdoorTargets.capture(player, far).contains(CutawayGeometry.Target.tile(4, 3)));
        square(1, 5).northWall = new Object();
        var east = new Layout.Sight(0.5f, 1, 0.8f, 20, 1, 12, 0);
        check("edge follows camera rotation",
                OutdoorTargets.capture(player, east).contains(CutawayGeometry.Target.tile(1, 5)));
        collapsedBuilding();
        collapsedBuildingCapacity();
    }
}
