# Overhead performance logs

The `tile batches` line shows `nearSunReused` as reused near sun draws divided by eligible checks. Compare the same route with `-Doldpoint.nativeSunUpdates=true` to restore VP's per-draw near updates. Shadow resolution and sampling settings stay unchanged. Watch fast-moving shadows during intermediate draws.

Look for `[OldPoint] capture ms` in the game log. Roughly every ten seconds of overhead play, the line combines OldPoint's capture measurements with Viewpoint's latest completed `Profile.report()`. VP has its own reporting interval. Its numbers can lag the current camera or span a view change.

| Field | How to read it on Viewpoint 0.1.7.2 |
| --- | --- |
| `gpu ms` and `render cpu ms` | Per-frame stage timings on the GPU and elapsed time on the render thread. The two can overlap. The `air` stage runs from the end of weather to the start of bloom. |
| `gpu detail ms` | Per-frame means from VP's existing GPU timers. `air` covers the volume pass, with `air main`, `sun air` and `sun rooms` inside it when available. The shadow details include near, mid and far cascades and individual light maps. Nested timings already contribute to their parent stage. |
| `cascade layers` | VP reports layer redraws per frame for near and mid shadows, reasons for mid-layer rebuilds, and caster counts. These figures are counts per frame, distinct from the GPU times. |
| `midframe ms` | OldPoint measures the mean and maximum elapsed time per completed overhead call to `FrameGenPass.midframe()`, plus the call count. A call can return immediately or present a saved frame, including a blit and a possibly blocking buffer swap. |

On the default shader path, the render CPU `air` interval includes midframe presentation, add-on drawing before post-processing and the volume pass. A high value alone cannot identify a fog bottleneck. Compare the GPU volume detail with midframe timings during steady play. Changing only frame generation at the same location and camera angle helps isolate presentation cost. Skip windows spanning pauses, saves and camera switches.

Missing details mean the corresponding measurement was unavailable. OldPoint reads VP's completed text and uses the CPU clock for midframe. It issues no GPU queries or synchronization commands. The offline hook test exercises VP's fast return without graphics. Actual buffer swaps and visual performance require in-game measurement.

---

# 俯视模式性能日志

`tile batches` 行的 `nearSunReused` 记录近景太阳阴影的复用次数和检查次数。启动参数 `-Doldpoint.nativeSunUpdates=true` 可恢复 VP 的逐次绘制，便于在同一路线对比。阴影分辨率和采样设置保持原值。测试时留意快速移动的物体和阴影是否同步。

在游戏日志中搜索 `[OldPoint] capture ms`。俯视游玩期间，OldPoint 约每十秒输出一次采集耗时，并附上 Viewpoint 最近完成的 `Profile.report()`。VP 独立统计，数据可能滞后或跨越一次视角切换。

| 字段 | Viewpoint 0.1.7.2 中的含义 |
| --- | --- |
| `gpu ms` 和 `render cpu ms` | 前者为各阶段 GPU 每帧耗时，后者为渲染线程每帧经过的时间，两者可以重叠。`air` 从天气阶段结束计到泛光阶段开始。 |
| `gpu detail ms` | VP 自带 GPU 计时的每帧均值。`air` 对应体积渲染，其中可能包含 `air main`、`sun air`、`sun rooms`。阴影分项包含近、中、远三级阴影和独立光源的阴影贴图。子项已经计入上级耗时。 |
| `cascade layers` | VP 记录近、中层阴影每帧重绘次数、中层重绘原因和投影物数量。单位为每帧次数或数量。 |
| `midframe ms` | 俯视绘制中，OldPoint 统计 `FrameGenPass.midframe()` 每次正常返回的平均耗时、最大耗时和调用次数。调用可能立即返回，也可能复制并显示保留的画面，其中交换缓冲区可能发生等待。 |

默认光影下，渲染线程的 `air` 包含帧生成换帧、后处理前的附加绘制和体积渲染。单看这个数值无法认定雾效是瓶颈。可在同一地点和相机角度只切换帧生成，对照稳定游玩时的 GPU 体积渲染分项与换帧耗时。避开暂停、存档和切换视角的统计区间。

缺少分项表示该项没有可用的计时。OldPoint 读取 VP 已完成的报告，并用 CPU 时钟测量换帧流程，不额外发起 GPU 查询或同步。离线测试覆盖 VP 无需换帧时的快速返回，真实换帧和游戏表现仍需实测。
