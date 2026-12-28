package oldpoint.viewpoint;

import static oldpoint.viewpoint.ViewpointVisibilityAdapter.RoomReadPatch.enter;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.List;
import java.util.Map;
import viewpoint.core.Frame;
import viewpoint.core.View;
import viewpoint.input.ClaimedCamera;
import viewpoint.input.FreeCam;

/** Check the installed VP read contract and transitions without starting a room selection job. */
public final class RoomReadTest {
    private RoomReadTest() {}

    public static void main(String[] args) throws Exception {
        var rooms = Class.forName("viewpoint.visibility.Rooms", false, RoomReadTest.class.getClassLoader());
        var read = rooms.getDeclaredMethod("read", Frame.class);
        if (!Modifier.isStatic(read.getModifiers()) || read.getReturnType() != boolean.class) {
            throw new AssertionError("Rooms.read no longer returns a static boolean selection decision");
        }
        var hiding = rooms.getDeclaredField("hiding");
        hiding.setAccessible(true);
        boolean savedHiding = hiding.getBoolean(null);
        var frame = new Frame();
        var overhead = CameraController.class.getDeclaredField("topDown");
        overhead.setAccessible(true);
        boolean savedOverhead = overhead.getBoolean(null);
        boolean savedEnabled = View.enabled;
        boolean savedFree = FreeCam.active;
        try {
            View.enabled = true;
            FreeCam.active = false;
            overhead.setBoolean(null, false);
            check(frame, hiding, false, "normal");
            overhead.setBoolean(null, true);
            check(frame, hiding, false, "before first capture");
            var indoor = snapshot(true);
            Interior.publish(frame.scene, indoor);
            check(frame, hiding, true, "overhead");
            checkCurrent(true);
            ClaimedCamera.hold(0, 0, 0, 0, 0, 0, 0, true);
            try {
                var feed = new Frame();
                if (enter(feed)) {
                    throw new AssertionError("A new scene borrowed the previous scene's selection");
                }
                cameraFeed(feed, hiding);
                if (Interior.snapshot(frame.scene) != indoor || !Interior.hidePoint(frame.scene, 5.5f, 5.5f, 1)) {
                    throw new AssertionError("Camera feed discarded the scene still being drawn");
                }
                cameraFeed(frame, hiding);
            } finally {
                ClaimedCamera.release();
            }
            frame.onCamera = FreeCam.centre() != null;
            Interior.publish(frame.scene, snapshot(false));
            check(frame, hiding, true, "overhead outdoors without any rooms");
            checkCurrent(false);
            FreeCam.active = true;
            check(frame, hiding, false, "free camera");
            FreeCam.active = false;
            View.enabled = false;
            check(frame, hiding, false, "Viewpoint disabled");
            View.enabled = true;
            check(frame, hiding, true, "overhead restored");
            overhead.setBoolean(null, false);
            CameraCapture.capture(frame, null);
            check(frame, hiding, false, "normal restored");
        } finally {
            Interior.reset(frame.scene);
            hiding.setBoolean(null, savedHiding);
            overhead.setBoolean(null, savedOverhead);
            View.enabled = savedEnabled;
            FreeCam.active = savedFree;
        }
        System.out.println("PASS: Viewpoint room selection bypass and camera transitions");
    }

    private static void cameraFeed(Frame frame, Field hiding) throws IllegalAccessException {
        frame.onCamera = FreeCam.centre() != null;
        if (!frame.onCamera || !CameraController.topDownActive()) {
            throw new AssertionError("Expected a physical camera with the overhead toggle still on");
        }
        CameraCapture.capture(frame, null);
        check(frame, hiding, false, "camera feed");
        checkCurrent(false);
        if (Interior.snapshot(frame.scene) != null) {
            throw new AssertionError("Camera feed retained the reused scene's overhead snapshot");
        }
    }

    private static void check(Frame frame, Field hiding, boolean expected, String mode) throws IllegalAccessException {
        if (enter(frame) != expected) {
            throw new AssertionError("Unexpected Rooms.read skip in " + mode);
        }
        // Simulate a completed VP job. The selected() tail must leave its result alone outside overhead.
        hiding.setBoolean(null, true);
        Bridge.RoomSelectionPatch.exit();
        if (hiding.getBoolean(null) == expected) {
            throw new AssertionError("Unexpected Rooms.selected override in " + mode);
        }
    }

    private static void checkCurrent(boolean expected) {
        if (Interior.hideModel(5, 5, 6, 6, 1) != expected
                || Interior.hidePoint(null, 5.5f, 5.5f, 1) != expected
                || Interior.blackRoom(null, 5, 5, 0) != expected) {
            throw new AssertionError("Scene-independent visibility used the wrong capture");
        }
    }

    private static OcclusionSnapshot snapshot(boolean indoor) {
        var area = new Layout.Rect(5, 5, 2, 2);
        List<Layout.Rect> rooms = indoor ? List.of(area) : List.of();
        return new OcclusionSnapshot(
                0, 0, 0, rooms, rooms, false, false, List.of(), List.of(), List.of(),
                new OpeningFade.Capture(List.of(), Map.of()),
                new TreeClearing.Selection(0, 0, 0, 0, 0, new float[0], Map.of()),
                indoor ? List.of(new NativeRooms.Shade(area, 0f)) : List.of(),
                0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, null);
    }
}
