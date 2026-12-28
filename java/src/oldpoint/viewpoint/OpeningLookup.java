package oldpoint.viewpoint;

import java.nio.FloatBuffer;
import java.util.List;

/** Resolve source identity at vertices; fragments receive an immutable flat rule index. */
final class OpeningLookup {
    static final int BUCKETS = 256;

    private OpeningLookup() {}

    static int rows(int count) {
        return count == 0 ? 0 : BUCKETS + (count + 3) / 4;
    }

    private static int bucket(OpeningFade.Instance o) {
        int hash = o.model() * 73856093;
        if (o.model() < 0) {
            var a = o.art();
            hash ^= CutawayData.atlasCode(a.x()) * 19349663;
            hash ^= CutawayData.atlasCode(a.y()) * 83492791;
            hash ^= CutawayData.atlasCode(a.z()) * 49979687;
            hash ^= CutawayData.atlasCode(a.w()) * 86028121;
        }
        return hash & (BUCKETS - 1);
    }

    static ObjectBounds write(FloatBuffer out, List<OpeningFade.Instance> objects) {
        if (objects.isEmpty()) {
            return null;
        }
        float x = Float.POSITIVE_INFINITY, y = x, z = x;
        float x2 = Float.NEGATIVE_INFINITY, y2 = x2, z2 = x2;
        int[] sizes = new int[BUCKETS], starts = new int[BUCKETS];
        for (var o : objects) {
            sizes[bucket(o)]++;
            // Model vertices are matched by their common root, tile vertices by the actual geometry.
            boolean model = o.model() >= 0;
            var b = o.bounds();
            x = Math.min(x, model ? o.x() : b.x());
            y = Math.min(y, model ? o.y() : b.y());
            z = Math.min(z, model ? o.up() : b.z());
            x2 = Math.max(x2, model ? o.x() : b.x2());
            y2 = Math.max(y2, model ? o.y() : b.y2());
            z2 = Math.max(z2, model ? o.up() : b.z2());
        }
        int total = 0;
        for (int i = 0; i < BUCKETS; i++) {
            starts[i] = total;
            out.put(total).put(sizes[i]).put(0).put(0);
            total += sizes[i];
        }
        float[] indices = new float[(total + 3) / 4 * 4];
        for (int i = 0; i < objects.size(); i++) {
            indices[starts[bucket(objects.get(i))]++] = i;
        }
        out.put(indices);
        // Enclose the shader's 0.06 match tolerance, including rounding in world coordinates.
        return new ObjectBounds(x - 0.07f, y - 0.07f, z - 0.07f, x2 + 0.07f, y2 + 0.07f, z2 + 0.07f);
    }

    static final String SHADER =
            CutawayData.SHADER
                    + """
        uniform int uOPInterior;
        uniform vec3 uOPOrigin;
        uniform int uOPAtlasIdentity;
        uniform int uOPOpeningLookup;
        uniform vec3 uOPOpeningMin;
        uniform vec3 uOPOpeningMax;
        flat out int vOPOpening;
        int oldPointOpeningIndex(vec3 position,vec3 root,int kind,int model,vec4 rect,int flags) {
          if (uOPInterior==0 || uOPOpeningLookup<0 || (flags & (FLAG_SOLID_FLOOR|FLAG_WATER|FLAG_GRASS))!=0) return -1;
          vec3 world=(kind==2 ? root : position)+uOPOrigin;
          vec3 game=vec3(-world.x,-world.z,world.y);
          if (any(lessThan(game,uOPOpeningMin)) || any(greaterThan(game,uOPOpeningMax))) return -1;
          int identity=kind==2?model:-uOPAtlasIdentity-2;
          uint hash=uint(identity)*73856093u;
          vec4 q=vec4(0.0);
          if (kind!=2) {
            q=opAtlasCodes(rect);
            hash^=uint(q.x)*19349663u; hash^=uint(q.y)*83492791u;
            hash^=uint(q.z)*49979687u; hash^=uint(q.w)*86028121u;
          }
          vec4 bucket=texelFetch(uOPData,uOPOpeningLookup+int(hash & 255u));
          for (int n=0;n<int(bucket.y);n++) {
            int slot=int(bucket.x)+n;
            int i=int(texelFetch(uOPData,uOPOpeningLookup+256+slot/4)[slot%4]);
            vec4 source=opOpeningRoot(i);
            if (int(source.w)!=identity) continue;
            if (kind==2) {
              if (any(greaterThan(abs(game-source.xyz),vec3(0.06)))) continue;
            } else {
              if (any(notEqual(q,opOpeningArt(i)))) continue;
              if (any(lessThan(game,opOpeningMin(i).xyz-vec3(0.06)))
                  || any(greaterThan(game,opOpeningMax(i).xyz+vec3(0.06)))) continue;
            }
            return i;
          }
          return -1;
        }
        """;
}
