package oldpoint.viewpoint;

/** Candidate roof squares for Build 42.23's accents and shop trim, in game coordinates. */
final class RoofAccents {
    static final int WEST = 1;
    static final int NORTH = 2;
    static final int NORTH_WEST = 4;
    static final int HERE = 8;
    static final int EAST = 16;
    static final int SOUTH = 32;
    static final int SOUTH_EAST = 64;
    static final int UP = 128;

    private static final String STANDARD = "roofs_accents_01_";
    private static final String SHALLOW = "roofs_accents_30_01_";

    private RoofAccents() {}

    static boolean name(String name) {
        return owners(name) != 0;
    }

    // Only the high strips. Zippee 52-55 have the same colour but sit at street level.
    // A reversed run has its flat roof directly overhead instead of across the tile edge.
    static int shop(String name) {
        if (name == null || name.isEmpty() || name.charAt(0) != 'i' && name.charAt(0) != 'l') {
            return 0;
        }
        return switch (name) {
            case "industry_01_24", "location_shop_zippee_01_48" -> UP | WEST | HERE;
            case "industry_01_25", "location_shop_zippee_01_49" -> UP | NORTH | HERE;
            case "industry_01_26", "location_shop_zippee_01_50" -> UP | NORTH_WEST;
            case "industry_01_27", "location_shop_zippee_01_51" -> UP | HERE | WEST | NORTH;
            default -> 0;
        };
    }

    /** UP applies to all directions in the result. HERE needs independent evidence of a roof or gable. */
    static int owners(String name) {
        if (name == null || name.length() <= STANDARD.length()) {
            return 0;
        }
        if (name.startsWith(STANDARD)) {
            return standard(index(name, STANDARD.length()));
        }
        if (name.startsWith(SHALLOW)) {
            return shallow(index(name, SHALLOW.length()));
        }
        return 0;
    }

    private static int index(String name, int start) {
        int length = name.length() - start;
        if (length < 1 || length > 2) {
            return -1;
        }
        int first = name.charAt(start) - '0';
        if (first < 0 || first > 9) {
            return -1;
        }
        if (length == 1) {
            return first;
        }
        int second = name.charAt(start + 1) - '0';
        return first != 0 && second >= 0 && second <= 9 ? first * 10 + second : -1;
    }

    private static int standard(int tile) {
        return switch (tile) {
            // These short strips hang one level below the roof. End caps can sit beyond both edges.
            case 20 -> UP | NORTH_WEST | HERE;
            case 21, 22 -> UP | WEST;
            case 23 -> UP | NORTH | WEST | NORTH_WEST;
            case 44 -> UP | NORTH;
            // A recessed edge can sit directly under a slope, e.g. (11725,6972,0).
            case 45 -> UP | NORTH | HERE;
            case 46, 47 -> UP | NORTH_WEST;

            // Depth templates 0 and 8 give the edge orientation. The attached flags for 12-14
            // and 36-38 are reversed relative to the templates and to the mapped gable faces.
            case 0, 1, 2, 3, 4, 5, 6, 12, 13, 14, 17, 32, 33, 40, 49 -> NORTH | HERE;
            case 8, 9, 10, 11, 18, 25, 26, 28, 29, 30, 36, 37, 38, 41, 50, 52 -> WEST | HERE;
            case 24 -> WEST | HERE | SOUTH;
            case 34 -> NORTH | HERE | EAST;
            case 51 -> NORTH | HERE | SOUTH;
            case 54 -> WEST | HERE | NORTH_WEST;
            case 55 -> NORTH | HERE | NORTH_WEST;

            // Inside corners can surround a cutout. A cap on the outer southeast corner
            // has its supporting square to the northwest, even when tagged attachedSE.
            case 15, 42 -> WEST | NORTH | NORTH_WEST | HERE;
            case 16, 19, 43, 53 -> NORTH_WEST | HERE;
            case 48 -> HERE | SOUTH_EAST;
            default -> 0;
        };
    }

    private static int shallow(int tile) {
        // Several 30-degree tiles lack attached flags. Their depth templates still follow the runs.
        return switch (tile) {
            case 6, 14 -> UP | WEST;
            case 22, 30 -> UP | NORTH;
            case 0, 1, 2, 3, 4, 5, 8, 9, 10, 11, 12, 13, 32, 33, 34, 35, 36, 37 -> WEST | HERE;
            case 16, 17, 18, 19, 20, 21, 24, 25, 26, 27, 28, 29, 40, 41, 42, 43, 44, 45 -> NORTH | HERE;
            default -> 0;
        };
    }
}
