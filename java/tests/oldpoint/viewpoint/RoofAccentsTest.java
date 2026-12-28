package oldpoint.viewpoint;

import static oldpoint.viewpoint.RoofAccents.EAST;
import static oldpoint.viewpoint.RoofAccents.HERE;
import static oldpoint.viewpoint.RoofAccents.NORTH;
import static oldpoint.viewpoint.RoofAccents.NORTH_WEST;
import static oldpoint.viewpoint.RoofAccents.SOUTH;
import static oldpoint.viewpoint.RoofAccents.SOUTH_EAST;
import static oldpoint.viewpoint.RoofAccents.UP;
import static oldpoint.viewpoint.RoofAccents.WEST;

/** Independent of the game and VP. The fixtures use the stock Build 42.23 map and tile definitions. */
public final class RoofAccentsTest {
    private static final String STANDARD = "roofs_accents_01_";
    private static final String SHALLOW = "roofs_accents_30_01_";

    private static void expect(String sprite, int expected) {
        int actual = RoofAccents.owners(sprite);
        if (actual != expected || RoofAccents.name(sprite) != (expected != 0)) {
            throw new AssertionError(sprite + " expected mask " + expected + ", got " + actual);
        }
    }

    private static void sheet(String prefix, int limit, int[] gaps, int[] hanging) {
        for (int i = 0; i < 100; i++) {
            String sprite = prefix + i;
            boolean valid = i < limit && !contains(gaps, i);
            if (!valid) {
                expect(sprite, 0);
                continue;
            }
            int mask = RoofAccents.owners(sprite);
            boolean hasDirection = (mask & (WEST | NORTH | NORTH_WEST | HERE | EAST | SOUTH | SOUTH_EAST)) != 0;
            if (!RoofAccents.name(sprite) || !hasDirection || ((mask & UP) != 0) != contains(hanging, i)) {
                throw new AssertionError("unexpected tile or level for " + sprite);
            }
        }
    }

    private static boolean contains(int[] values, int tile) {
        for (int value : values) {
            if (value == tile) {
                return true;
            }
        }
        return false;
    }

    public static void main(String[] args) {
        sheet(STANDARD, 56, new int[] {7, 27, 31, 35, 39}, new int[] {20, 21, 22, 23, 44, 45, 46, 47});
        sheet(SHALLOW, 46, new int[] {7, 15, 23, 31, 38, 39}, new int[] {6, 14, 22, 30});

        // GigaMart, east porch. The anchor (8020,11239,0) hangs from (8019,11239,1).
        expect(STANDARD + 22, UP | WEST);
        expect(STANDARD + 45, UP | NORTH | HERE);
        expect(STANDARD + 23, UP | NORTH | WEST | NORTH_WEST);
        expect(STANDARD + 36, WEST | HERE);
        expect(STANDARD + 38, WEST | HERE);
        // Two accents at (8009,11405,1) follow different storeys.
        expect(STANDARD + 29, WEST | HERE);
        expect(STANDARD + 46, UP | NORTH_WEST);
        // A small roof at (8048,11569,2) is directly above its end cap.
        expect(STANDARD + 20, UP | NORTH_WEST | HERE);
        expect(STANDARD + 21, UP | WEST);
        expect(STANDARD + 44, UP | NORTH);
        expect(STANDARD + 47, UP | NORTH_WEST);

        expect(STANDARD + 12, NORTH | HERE);
        expect(STANDARD + 15, WEST | NORTH | NORTH_WEST | HERE);
        expect(STANDARD + 16, NORTH_WEST | HERE);
        expect(STANDARD + 24, WEST | HERE | SOUTH);
        expect(STANDARD + 34, NORTH | HERE | EAST);
        expect(STANDARD + 43, NORTH_WEST | HERE);
        expect(STANDARD + 48, HERE | SOUTH_EAST);
        expect(STANDARD + 51, NORTH | HERE | SOUTH);
        expect(STANDARD + 54, WEST | HERE | NORTH_WEST);
        expect(STANDARD + 55, NORTH | HERE | NORTH_WEST);

        // The second sheet reuses numeric IDs with different directions and vertical offsets.
        expect(SHALLOW + 6, UP | WEST);
        expect(SHALLOW + 14, UP | WEST);
        expect(SHALLOW + 22, UP | NORTH);
        expect(SHALLOW + 30, UP | NORTH);
        expect(SHALLOW + 8, WEST | HERE);
        expect(SHALLOW + 16, NORTH | HERE);
        expect(SHALLOW + 36, WEST | HERE);
        expect(SHALLOW + 45, NORTH | HERE);

        int[] shop = {UP | WEST | HERE, UP | NORTH | HERE, UP | NORTH_WEST, UP | HERE | WEST | NORTH};
        for (int i = 0; i < 64; i++) {
            int green = i >= 24 && i <= 27 ? shop[i - 24] : 0;
            int red = i >= 48 && i <= 51 ? shop[i - 48] : 0;
            if (RoofAccents.shop("industry_01_" + i) != green
                    || RoofAccents.shop("location_shop_zippee_01_" + i) != red) {
                throw new AssertionError("Unexpected shop fascia at index " + i);
            }
        }
        if (RoofAccents.shop(null) != 0 || RoofAccents.shop("industry_01_24_b") != 0
                || RoofAccents.shop("mod_location_shop_zippee_01_48") != 0) {
            throw new AssertionError("Foreign shop art accepted");
        }

        expect(null, 0);
        expect("", 0);
        expect("roofs_02_5", 0);
        expect("roofs_accents_01_other_22", 0);
        expect("roofs_accents_30_02_22", 0);
        expect("mod_" + STANDARD + "22", 0);
        for (String suffix : new String[] {"", "00", "01", "010", "-1", "+3", "2/", "2:", "4a", "2 ", "22_x"}) {
            expect(STANDARD + suffix, 0);
            expect(SHALLOW + suffix, 0);
        }
        System.out.println("PASS roof accent sheets, storeys, corners and malformed sprite names");
    }
}
