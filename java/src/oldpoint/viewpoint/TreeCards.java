package oldpoint.viewpoint;

/** Native folded cards share the exact CPU-selected IsoTree tiles with 3D trees. */
public final class TreeCards {
    private TreeCards() {}

    // Physical VP units from the foot. A narrow column also removes low, spreading branches.
    static final String CROWN = """
        bool opTreeCrown(vec3 local, float height) {
          float top=clamp(0.25*height,0.18,2.45);
          float radius=clamp(0.05*height,0.08,0.55);
          return local.y>top || dot(local.xz,local.xz)>radius*radius;
        }
        """;

    private static final String DATA =
            CutawayData.SHADER
                    + """
        uniform int uOPTreeEnabled;
        uniform int uOPTreeOffset;
        uniform vec4 uOPTreeGrid;
        uniform vec2 uOPTreeFloors;
        uniform vec3 uOPTreeOrigin;
        bool opTreeCard(int flags) {
          return (flags & (FLAG_GRASS|FLAG_FACING))==0
              && ((flags>>(PLANE_SHIFT+PLANE_BITS))&PLANE_MASK)==3;
        }
        vec3 opTreeState(vec3 root, int model) {
          if (uOPTreeEnabled==0) return vec3(0.0);
          vec3 world=root+uOPTreeOrigin;
          float rise=world.y-uOPTreeFloors.x;
          float layer=floor(rise/SQRT6+0.5);
          if (layer<0.0 || layer>=uOPTreeFloors.y || abs(rise-layer*SQRT6)>0.2) return vec3(0.0);
          ivec2 cell=ivec2(floor(-world.xz))-ivec2(uOPTreeGrid.xy);
          ivec2 size=ivec2(uOPTreeGrid.zw);
          if (any(lessThan(cell,ivec2(0))) || any(greaterThanEqual(cell,size))) return vec3(0.0);
          int row=int(layer)*size.y+cell.y;
          vec4 data=texelFetch(uOPData,uOPTreeOffset+row*size.x+cell.x);
          if (model>=0 && int(data.y)!=model+1) return vec3(0.0);
          return data.xzw;
        }
        """;

    public static String library(String path, String source) {
        if ("oldpoint_tree_edge.frag".equals(path)) {
            return TreeOutline.EDGE;
        }
        if (source == null) {
            return null;
        }
        if (path.equals("lib/mesh_vertex.glsl") && !source.contains("vec3 opTreeState")) {
            return source.replace("MeshVertex meshVertex(vec3 eye, vec3 viewer) {",
                            DATA + "\nMeshVertex meshVertex(vec3 eye, vec3 viewer) {")
                    .replace("float bend;", "float bend;\n  vec3 opTree;")
                    .replace("v.local = vec3(-v.pos.x, v.pos.y - v.mesh.w, -v.pos.z);", """
                            v.opTree = vec3(0.0);
                              if (uPlants!=0 && opTreeCard(v.flags)) {
                                v.opTree=opTreeState(foot+v.mesh.xyz,-1);
                                if (v.opTree.x>=1.0) v.hidden=true;
                              }
                              v.local = vec3(-v.pos.x, v.pos.y - v.mesh.w, -v.pos.z);
                            """);
        }
        if (path.equals("shadow.vert") && !source.contains("uOPTreeMaskPass")) {
            return source.replace("void main() {", DATA + """
                    uniform int uOPTreeMaskPass;
                    out vec3 vOPTreeLocal;
                    flat out vec2 vOPTreeTrim;
                    void main() {
                    """)
                    .replace("  vAnchor = pos;", """
                      if (uOPTreeMaskPass!=0) {
                        // PackDraws has already reduced the model instances to tree tiles.
                        vec3 tree=opTreeState(foot+offset,-1);
                        if ((uModels==0 && (uPlants==0 || !opTreeCard(vFlags))) || tree.x<1.0) {
                          gl_Position=vec4(2.0,2.0,2.0,1.0); return;
                        }
                        vOPTreeLocal=pos-foot;
                        vOPTreeTrim=tree.yz;
                      }
                      vAnchor = pos;
                    """);
        }
        return TreeOutline.shader(path, source);
    }
}
