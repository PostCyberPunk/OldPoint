# Wall Cutaway

Wall cutaway consists of target-space selection, continuous projection, endpoint contours and GPU clipping. Capture supplies room, visibility, peeking and object-existence semantics; projection does not replace game semantics.

Outdoor cutaways protect the player, nearby visible outdoor space and native window peeking. Tiles in the native peeked room remain cutaway targets even when ordinary outdoor visibility excludes them. A peeked room can also select its own building roof even when the player and camera are on the same exterior side. Window and door-wall flags identify those wall segments even when generic cut flags are absent. Moving the reticle does not add targets. Extended wall targets exclude building interiors. The player's position determines roof selection otherwise.

`OutdoorCutaway` checks the viewed square for a native roof owner or matching `emptyoutside` room. A mapped outdoor landing, its deck or the flight of stairs below can select the entire building for roof removal, including both wings of a motel. The walkway test checks for a solid floor, stairs to the next floor, or a railing adjacent to a floor in the same outdoor room. Decorative eaves alone leave the building intact and suppress the local player-built roof search. Moving to a new viewed square refreshes the selection immediately.

A double-height entrance can also select its building. The tile directly above the player must be part of a mapped `emptyoutside` room with no sloped roof on that level. Check the same coordinates one level higher for a solid floor, a sloped roof or a room belonging to the same building. A mapped room can span gaps in the roof mesh at a raised ridge. Conflicting ownership leaves that entrance unselected. The test does not expand the porch across neighbouring tiles or add nearby outdoor points to the roof selection.

For a lower canopy, `RoofSight` checks straight slopes in the storey above the standing player within ten tiles along each horizontal axis. It reads `RoofPieces.of` and tests the pitch against the waist-to-head volume projected toward the actual camera. The test uses the roof plane and the tile bounds, so a clear line under the pitch leaves the slope visible. A hit selects the rectangles of the first obstructing `emptyoutside` room for upper geometry only. This can span a metadata seam. A slope hit alone cannot select the building’s rooms or lower its walls. The test uses the existing outdoor refresh interval and does not request meshes. Hips, valleys and custom roofs without a matching slope definition use the other cutaway rules.

On a solid upper gallery belonging to the same building as the player's actual square, extra wall cuts apply only to nearby rooms visible ahead. Scan 1.5 tiles in each axis for rooms and check that the camera projects the shared wall onto a visible, occupied tile in that room within four tiles. Changes to this room list refresh the selection immediately. The gallery ignores stale window peek data. Projected stair landings and walkways overhead do not activate this rule.

The extended search also checks the edge of the four-tile square around the player. On this edge it adds only missing, visible outdoor tiles beside walls within the camera-facing band. The limit of 64 extra targets still applies.

Elsewhere outdoors without window peeking, a building that obscures the player also contributes same-floor physical wall segments within the local scan. Check the two squares beside each segment against the selected building and its padded bounds. Skip empty squares and `forceRender` for this extra selection. Direct projection hits get priority within the 128-wall budget. This approximates the native collapse rule per tile, so a longer wall spanning unassigned tiles may still differ from the native continuous run. Peeking invalidates the cached selection immediately.

```text
room / outdoor targets → project walls or buildings → intersect target area
                      → prioritize main walls and limit capacity
                      → physical adjacency and endpoint contours → upload and clip
```

The stock `roofs_accents_01_*` and `roofs_accents_30_01_*` sheets follow selected roof supports. Hanging strips check the storey above at the matching edge or corner. Other pieces can share a tile with a gable or touch an adjacent slope. Selected elevated solid floors can support flat-roof trim. A strip alone cannot open a building. A missing or unrelated support leaves the trim visible.

Shop overhangs use `industry_01_24–27` and `location_shop_zippee_01_48–51`. Straight runs can face inwards, so a roof tile directly overhead can also support them. A plain floor directly overhead is insufficient. The strip's own wall flag is ignored when checking for a separate supporting wall. The red base trim at indices 52–55 stays in place.

## Continuous Projection

`CutawayProjection` builds view-frustum side planes from a complete unit wall and clips against target rectangles on the player's floor. Edge-only and point-only contact are not area hits. The player protection area is a continuous 0.6 × 0.6 tile region; other targets use complete tiles.

Homogeneous camera coordinates distinguish an orthographic camera direction (`w=0`) from a finite perspective camera position (`w=1`); both use plane constraints and polygon clipping. Native orthographic reference input is `(3,3,H,0)`, where `H=2.4494896`, and positive-area coverage for north and west walls can be compared to the game's six-tile bytecode template. Viewpoint's finite perspective camera need not match that fixed orthographic view.

Buildings use projected cuboids refined by actual room rectangles, retaining courtyards and concavities. At or below wall-top height, clipping directly to the finite target region avoids divergent vertices. Query buffers are thread-local rather than allocating polygon arrays per target. For remaining projection candidates, before applying the body and eaves margins, reject a building or individual room when the player centre and camera occupy the same exterior side of one of its faces. This keeps solid walls and upper storeys intact when standing outside against a wall, including open courtyards within a larger building outline.

## Endpoint Contours

`WallContour` evaluates each endpoint independently using the line of sight toward the actual camera:

1. A collinear physical continuation not selected for cutting produces a transition.
2. An unselected perpendicular branch produces a transition when both projected arms lie on the same side and the branch is behind.
3. A camera-facing corner whose arms lie on opposite sides retains the screen-left lowered arm's transition, but only when a selected collinear physical continuation exists at its other end.
4. Other endpoints remain low wall roots; absence of a continuation alone does not require a high endpoint.

The third rule is a visual policy informed by native asymmetry, not a universal occlusion theorem. Independent endpoints allow arcs at both ends; `NativeWallContour` is only a reference for native single-column selection.

At intersection V, let `a` be the lowered wall's outward unit horizontal tangent, `b` the branch tangent, `h` the horizontal unit vector toward the camera, and screen-right `r=(h_y,-h_x)`. Set `u_a=r·a`, `u_b=r·b`, `d_a=h·a`, and `d_b=h·b`. The same-side rear condition is:

```text
u_a * u_b > 0
d_b * abs(u_a) < d_a * abs(u_b)
```

The front-left policy requires `u_a < 0 < u_b`, `d_a > 0`, and `d_b > 0`, then checks for the selected physical continuation at the other end. Perspective computes `h` per intersection; orthographic input shares one direction.

Walls switch directly to the selected contour and restore on deselection. Camera controls → Occlusion options → Hidden wall opacity controls alpha (0–50%, default 20%). The opaque pass discards the cut portion. Near walls use VP's existing translucent pass for the built-in renderer and Iris. Chunks outside VP's translucent range retain the full cut. The low wall and endpoint arcs stay solid. Doors, windows, and furniture fade independently.

## Object Identity and Combined Surfaces

Semantic wall-selection bits, the object's actual mask, and the final surface contour are distinct. `WallTopology` captures physical neighboring and uploaded main walls using native wall-object, opening and garage-door fallbacks, excludes WallSE, and treats missing squares as no wall.

An unselected north or west face may inherit a combined mask only when both faces belong to the same non-null real wall object and a physical collinear continuation in the camera direction is being cut. A rightward junction retains the far transition; a leftward junction uses the ordinary contour.

Companion faces are `maskOnly`: they do not enter main-wall selection, feed adjacency bits, or trigger opening selection. Their strength is the lower of the selected face and continuation strengths. They use only spare rule capacity and do not displace main walls.

## Limits and Validation

- The area threshold is `1e-9`; tile selection may still switch at grid boundaries.
- Coverage is empty when the camera is at or below the current floor. Indoor targets are restricted to ±32 tiles around the player; there are at most 256 candidates and 128 uploaded wall rules.
- The model covers planar walls and building volumes, not cut caps, thickness or outlines. Native room, fence, opening and mask special cases, terrain elevation, actual shadows and all shader packs require separate validation.
- Behavioral tests cover selection, degenerate projections, contours, identity and capacity. Run `scripts/test.ps1 -Suite Reference` for native bytecode and independent projection/model comparisons; see [development commands](../scripts/README.md). Offline tests do not prove in-game visuals or frame time.

---

# 墙体遮挡

墙体遮挡分为目标空间选择、连续投影选墙、端点轮廓和 GPU 裁剪四个阶段。房间、可见性、窥视和对象存在条件由捕获端提供；几何投影不替代游戏语义。

室外切面保护人物、附近可见室外空间和原版探窗目标。原版探窗房间内的格子即使不属于普通室外可见范围，也仍作为切面目标。探窗命中的室内房间也会选中所属建筑屋顶，即使人物与相机处于建筑同一外侧。窗户和门墙标记即使没有通用 cut 标记，也会识别对应墙段。移动准星不会扩展目标；扩展墙体目标排除建筑内部。其他情况下，屋顶选区依据人物位置。

`OutdoorCutaway` 按当前视角所在格检查原版屋顶归属和 `emptyoutside` 房间。室外平台、平台下方和楼梯可选中整栋所属建筑的屋顶，覆盖旅馆两翼。判断上方外廊时要求有实心地板、通往上一层的楼梯，或与同一外廊地板相邻的栏杆。单独的装饰挑檐保留原有建筑，并跳过自建房屋的局部屋顶搜索。切换视角所在格后立即刷新选择。

挑高门廊也可触发整栋切顶。人物正上方一层必须属于地图标注的 `emptyoutside`，且该层没有斜屋顶。再检查同一坐标上两层是否有实体地板、斜屋顶或同楼房间。挑高屋脊下没有实体方格时，仍可通过同楼房间保持连续。上层归属冲突时不套用这条规则，不向邻格扩张门廊范围。

对于较低的门廊，`RoofSight` 在人物上一层沿相机方向检查直坡，两条水平轴各限十格。从 `RoofPieces.of` 读取坡度，判断腰部至头部投向相机的视线范围是否与格内的真实坡面相交。视线从坡面下方经过时保留屋顶。命中时只将首个挡人的 `emptyoutside` 房间各矩形加入上层裁剪，可跨越房间内的矩形接缝。仅命中斜顶不会选中整栋房间或降低实墙。判断沿用室外选区刷新周期，不请求网格。斜脊、斜谷和缺少对应坡度定义的自定义屋顶沿用其他遮挡规则。

角色实际站在楼上、有实心地板且同层建筑归属一致的外廊时，只为前方可见的邻近房间补选墙段。先沿两轴各扫描正负 1.5 格，再检查外廊与房间之间的墙能否投影到四格内该房间可见且有物体的格子上。房间列表变化时立即刷新，忽略残留的探窗记录。楼梯预判落点和头顶的外廊不会触发这条规则。

扩展搜索也检查以玩家为中心、半径四格的正方形边缘，仅补入朝向相机的范围内尚未收录、可见且紧邻墙面的室外格，扩展目标仍以 64 个为限。

在其他室外区域，角色没有探窗时，已判定遮挡角色的建筑会补选局部扫描范围内的同层实体墙。逐格检查墙两侧的建筑归属和建筑外扩一格的边界，补选跳过空格和 `forceRender`。直接遮挡目标的墙优先使用 128 段配额。原版按连续墙段判断归属，这里按单位墙格判断，跨越无归属格的长墙仍可能有差异。切换探窗状态时立即刷新选择缓存。

```text
房间与室外关注目标 → 墙面或建筑体投影 → 与有效目标面积求交
                 → 主墙排序与容量限制 → 实体邻墙和端点轮廓 → 规则上传与裁剪
```

原版 `roofs_accents_01_*` 和 `roofs_accents_30_01_*` 两套檐边跟随已经选中的屋面。下挂件按朝向或转角检查上一层，其余图块可以依附同格的山墙或相邻坡面。选区内高于人物所在楼层的实体板可作为平顶。檐边本身不能触发整栋建筑隐藏，找不到所选屋面时保留。

商铺高位檐条包括 `industry_01_24–27` 和 `location_shop_zippee_01_48–51`。反向铺设时可匹配正上方的屋面，只有普通地板时保留。判断实体墙支撑时排除檐条自身的墙标记。红色墙脚 52–55 保留。

## 连续投影

`CutawayProjection` 对完整单位墙面建立视锥边平面，与玩家所在楼层的目标矩形裁剪求交。接触边或点不算面积命中。角色保护区为连续的 0.6×0.6 格区域，其他目标按完整格子面积处理。

相机采用齐次表示：`w=0` 为朝向正交相机的方向，`w=1` 为有限透视相机的位置。两者共用平面约束和多边形裁剪。原版参考正交输入是 `(3,3,H,0)`，`H=2.4494896`；北墙、西墙的正面积覆盖可与游戏字节码中的六格模板对照。实际俯视使用 Viewpoint 的有限透视相机，覆盖不必与原版固定正交视角相同。

建筑使用六面体投影，并按真实房间矩形细化，保留庭院和凹形空隙。相机与墙顶等高或低于墙顶时，直接以平面约束裁剪到有限目标区域，避免发散顶点。查询缓冲为线程局部，不为每个目标分配新的多边形数组。对其余投影候选，在加入人物与屋檐余量前，先检查建筑和每个房间的真实边界。若人物中心与相机在某一面的同一外侧，排除该遮挡候选，避免贴墙或在建筑范围内的露天庭院行走时误切整栋楼。

## 端点轮廓

`WallContour` 在每个交点使用朝向实际相机的视线，独立决定两端圆弧：

1. 与未选中的共线实体延续墙相接时形成过渡。
2. 与未选中的垂直支墙相接，且两臂投影位于交线同侧、支墙在后方时形成过渡。
3. 朝向相机、分处投影交线两侧的转角，保留画面左侧切低臂的过渡，但要求另一端存在已选中的共线实体延续墙。
4. 其余端点保持矮墙根；缺少延续墙本身不要求高端头。

第三条是依据原版非对称表现采用的视觉策略，不能解释为普遍遮挡定理。每个端点独立计算，因此允许双端圆弧；`NativeWallContour` 仅作为原版单列选择的参考实现。

在交点 V，a 为切低墙向外的单位水平切向，b 为支墙切向，h 为交点朝向相机的水平单位向量，屏幕右侧方向为 `r=(h_y,-h_x)`。记 `u_a=r·a`、`u_b=r·b`、`d_a=h·a`、`d_b=h·b`，同侧后方条件为：

```text
u_a * u_b > 0
d_b * abs(u_a) < d_a * abs(u_b)
```

前方左侧策略要求 `u_a < 0 < u_b`、`d_a > 0`、`d_b > 0`，再检查切低臂另一端的已选中实体延续墙。透视相机逐交点计算 h，正交相机共享方向。

墙体按选中状态直接切到最终轮廓，取消选中即恢复。主墙强度固定为 1，不保存 0.22 秒渐变历史；保留区为 10% 矮墙和端点圆弧，使用原材质与既有着色器过滤。门窗及家具的对象淡出独立推进。

## 对象身份与组合面

语义选墙位、对象的实际遮罩范围、最终面轮廓是不同信息。`WallTopology` 捕获实体邻墙和已上传主墙，按原版墙对象、门窗和车库门回退规则判定墙存在，并排除 WallSE；缺失格子视为无墙。

只有北、西面属于同一个非空真实墙对象时，才允许未选中的面继承组合遮罩。它还要求相机方向上的实体直线延续墙正在裁剪。右向交接保留远端过渡，左向交接使用普通轮廓。

伴随面标记 `maskOnly`，不进入主墙选择集合，不反馈邻墙选中位，也不触发门窗选墙查询；强度取同对象选中面和延续墙的较小值。它只占用剩余规则容量，不挤掉主墙。

## 限制与验证

- 面积阈值为 `1e-9`，用于抑制浮点接触噪声。
- 连续投影仍产生离散墙格标志，格边界处可以发生切换。
- 相机位于当前楼层地面及以下时返回空覆盖。
- 室内目标区域受玩家周围 ±32 格范围约束，候选最多 256 条，上传最多 128 条墙规则。
- 当前以平面墙和建筑体为基础，未补切口封面、厚度或描边。
- 原版全部房间、围栏、门窗特殊行和遮罩分支的等价性，以及地形起伏、实际阴影和所有光影包，需要分别验证。

行为测试覆盖室内外选择、投影退化、轮廓、对象身份和容量；原版字节码、独立屏幕投影与轮廓模型对照通过 `scripts/test.ps1 -Suite Reference` 按需运行。运行方式见[开发命令](../scripts/README.md)。这些检查不证明实际游戏画面或帧时间。
