package oldpoint.viewpoint;

import java.lang.reflect.Field;
import me.zed_0xff.zombie_buddy.Patch;
import viewpoint.core.Frame;

/** Adapts Viewpoint portal visibility to OldPoint's independently selected cutaway geometry. */
public final class ViewpointVisibilityAdapter {
    private static Field roomsView;
    private static Field[] roomViewFields;
    private static Field roomsHiding;

    private ViewpointVisibilityAdapter() {}

    // VP 0.1.7.2 calls read after updating topology. Returning false leaves hiding off and avoids
    // reading every door and launching a selection job whose result roomCulling would discard.
    @Patch(className = "viewpoint.visibility.Rooms", methodName = "read", strictMatch = true)
    public static final class RoomReadPatch {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) Frame frame) {
            return Interior.ownsRoomSelection(frame);
        }
    }

    // Compatibility entry point for Bridge.roomView. The read hook does not need to change the eye.
    static void roomView(Object value) {
        if (!(value instanceof Frame frame) || !Interior.ownsRoomSelection(frame)) {
            return;
        }
        try {
            if (roomsView == null) {
                roomsView = Class.forName("viewpoint.visibility.Rooms").getDeclaredField("view");
                roomsView.setAccessible(true);
                Object view = roomsView.get(null);
                String[] names = {"x", "y", "h", "tanX", "tanY"};
                roomViewFields = new Field[names.length];
                for (int i = 0; i < names.length; i++) {
                    roomViewFields[i] = view.getClass().getDeclaredField(names[i]);
                    roomViewFields[i].setAccessible(true);
                }
            }
            Object view = roomsView.get(null);
            // The overhead eye can be tens of storeys above the room graph. That makes
            // Rooms.choose return "eye in no sector" and disables all room culling.
            // Anchor visibility to the player's valid floor, independently of camera zoom.
            roomViewFields[0].setFloat(view, frame.camX);
            roomViewFields[1].setFloat(view, frame.camY);
            roomViewFields[2].setFloat(view, frame.camZ * 2.4494896f + 0.8f);
            float wide = (float) Math.tan(Math.toRadians(85));
            roomViewFields[3].setFloat(view, wide);
            roomViewFields[4].setFloat(view, wide);
        } catch (ReflectiveOperationException error) {
            report(error);
        }
    }

    static void roomCulling() {
        if (!CameraController.topDownActive()) {
            return;
        }
        try {
            // Portal culling is designed for an eye inside a room. Anchoring that
            // eye to the player while drawing an overhead exterior view omits
            // interior walls but leaves their doors/models visible. OldPoint's
            // local structural cutaway now owns indoor visibility in this mode.
            // Keep this fallback after Rooms.selected() for paths where VP did run a selection job.
            // Writing this at select() exit races with choose(), which writes true.
            if (roomsHiding == null) {
                roomsHiding = Class.forName("viewpoint.visibility.Rooms").getDeclaredField("hiding");
                roomsHiding.setAccessible(true);
            }
            roomsHiding.setBoolean(null, false);
        } catch (ReflectiveOperationException error) {
            Interior.report(error);
        }
    }

    private static void report(Throwable error) {
        CompatibilityErrors.report(error);
    }
}
