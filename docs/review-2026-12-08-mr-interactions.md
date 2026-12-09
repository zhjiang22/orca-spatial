# Orca Spatial：MR 交互与提醒优化 review

> **落实情况（2026-12-09）**：第二轮实现了 P0-1、P0-2、P0-3、P1-1 和 B1–B3。第三轮实现了其余各项：P1-2（朝向用户所在一侧、随窗口缩放）、P1-3（淡出、失败红环）、P1-4（固定距离衰减、尊重 Orca 的 worktree 静音）、手柄震动、P2-1（卫星）、P2-3（清除和已读回写）和 B6（规模、`truncated`）。实现和验证见 [orca-spatial-design.md](orca-spatial-design.md) 第 4、7 节。下文保持评审时的原样，其中的行号指评审时的代码。
>
> 本文 P1-2 的风险判断"模拟器可能不上报视点"后来查明另有原因：SDK 6.3.4 只有注册了 `VolumeViewPointListener` 才会更新 `viewpoint` 状态，注册后模拟器能正常上报。

只读评审，仓库未改动。Kotlin 路径省略前缀 `app/src/main/java/com/example/orcaspatial/p56f38d9d/`，`assets/` 和 `AndroidManifest.xml` 在 `app/src/main/` 下。项目 SDK 为 `spatialBom = 6.3.4`（`gradle/libs.versions.toml`）。

**结论**：现在的星图是一张会动的状态图，能看、能点，但提醒只响一次，不知道你看没看见，星球也拿不起来。建议本轮做提醒阶梯（P0-1）、直接操作星球（P0-2）、工作台边缘浮条（P0-3）、核心环境光（P1-1），并修掉 B1–B3。

**决定方案的约束**：共享空间里拿不到头、手、眼的位姿，相关追踪和 `WorldTrackingManager` 都要求 Full Space。能用的空间信号只有三个：窗口是否在视野里（`isSighted`）、用户在体积哪一侧（`ViewPoint`）、手势的 `InteractionKind`。

**核实标记**：`J` = 对 Gradle 缓存里 6.3.4 的 aar 跑 javap，确认类和方法存在；`D` = 文档确认了语义（本机 6.3 知识库 `~/Library/PICO/sdk/6.3/agent-vault/spatial/`，或 `.claude/skills` 参考）；`✗` = 未验证。知识库直接读本地文件，没走 MCP（环境体检会写用户级缓存）。Orca 侧字段核对自 `projects/pico-dev-upstream/orca` 源码。

## 1. 现状诊断

1. **提醒只有一下**。进入"需要你"时闪 1.2 秒、响一声，之后只剩恒定脉动；不随等待时长升级，也没有"看过"的概念。`orbit/OrbitScene.kt:466`、`core/AttentionTracker.kt:40-42`
2. **提醒不感知视野**。星图在不在视野里、是否被最小化，行为都一样。`data/AgentHub.kt:116-122`、`ui/WorkbenchWindow.kt:261`
3. **没有合并和免打扰**。一次快照里有 N 个变化，同一瞬间响 N 声。`data/AgentHub.kt:126`、`ui/AgentOrbitWindow.kt:131`
4. **星球只能点**。只有 tap 和整体横拖，不能抓取单颗，也不区分近场直触和远场捏合。而且核心和轨道环没有碰撞体，按文档空白处拖不动（D）。`ui/AgentOrbitWindow.kt:178-189`、`orbit/OrbitScene.kt:195-227`
5. **体积窗口只有正面**。注意力弧固定朝前，用户绕到侧面时，"需要你"的星球背对用户。`core/OrbitLayout.kt:56,165`
6. **位置和尺寸不随人**。星图贴在 1600dp 工作台右侧，正视工作台的 14 号截图里它已在画面之外；`fitScale` 只按默认尺寸算一次，放大窗口星图不变大。`Main.kt:66-69`、`ui/AgentOrbitWindow.kt:106-111`
7. **工作台侧几乎没有空间化提醒**。只有工具栏的数字徽标和一行小字；从星图只能跳到主窗口。`ui/WorkbenchToolbar.kt:64,72-77`、`ui/WorkbenchWindow.kt:187-193`
8. **状态迁移没有过程**。新星球凭空出现，移除直接销毁，换坐标系是瞬移；完成和失败只靠颜色区分。`orbit/OrbitScene.kt:252-259,363`
9. **数据没用足**。`childOf` 已解析但没用于布局；`worktree.ps` 每行自带的 `stateStartedAt` 没透传，做不了"已等 N 分钟"。`core/BridgeProtocol.kt:86`、`assets/orca-bridge.js:44-57`

## 2. 优化提案

### P0-1 提醒阶梯：升级、看见即确认、合并、免打扰（M；风险：阈值要真机调）

- **场景**：我在看工作台左半边，一个智能体在等授权。现在只响一声，没听到就错过。
- **设计**：
  - L0（立刻）：保留现有的飞到注意力弧、闪烁、定位音。
  - L1（45 秒未处理，或触发时星图不在视野里）：星球每 4 秒发一圈琥珀涟漪，标签显示已等时长；视野内的工作台弹一条带"查看"按钮的 Snackbar。
  - L2（3 分钟）：以 60% 音量重播一次，最多两次，之后只留视觉。
  - 确认：星图连续 1.5 秒在视野内就算看到，停止升级；选中或打开后这一轮不再提醒。
  - 合并：600 毫秒内同类事件达到 3 个，只由核心响一声，显示"3 个智能体等你"；全局每 2 秒最多一声。
  - 免打扰：工具栏开关，只留视觉。
- **实现**：新增纯 Kotlin 的 `core/AttentionPolicy.kt`（级别、合并、免打扰，带单测）；`AgentHub` 增加级别流和"星图是否在视野"；`OrbComponent` 加 `level`，由 `OrbitSystem` 驱动涟漪。API：`LocalSpatialContainerStateManager.current.isSighted/isFocused`（J+D）；`LocalSnackbarHostState.current.show(message, description, action = …)`，返回 `SnackbarResult.ActionPerformed`（J+D，`PicoTheme` 自带 host）；涟漪用 `MeshResource.createTorus` 加 `BlendingMode.ADD` 材质（J，项目已在用）；`AudioPlayerController.setVolume`（J+D）。数据：桥多传一个字段 `stateStartedAt`，来源是 `worktree.ps` 的 `RuntimeWorktreeAgentRow.stateStartedAt`。
- **无障碍**：级别和等待时长写进星球的 `AccessibilityComponent.value`；涟漪是装饰，沿用轨道环的做法不发布语义，跑 `project-audit` 确认。
- **验证**：模拟器上跑策略单测，用 `simulate_agent_hooks.sh … permission` 触发后截图，转动视角看 `isSighted` 是否变化（模拟器是否上报 ✗）。音量和涟漪频率上真机。

### P0-2 直接操作星球：拖进核心是打开，甩出去是稍后（M；风险：tap 与 drag 冲突）

- **场景**：像拨弄桌上的物件一样处理智能体，不用瞄准小按钮。
- **设计**：捏住星球，它跟手移动。松手时离核心小于 6 厘米，被吸入并"在工作台中打开"；向外超过 8 厘米，弹到外环并"稍后提醒 10 分钟"；否则弹回。给核心加一个略大的球形碰撞体当转盘，拖它旋转星图，松手后惯性衰减。近场直触（`DirectPinch`、`Poke`）位移 1:1，远场（`GazePinch`、`RayBasedPinch`）加倍。拖起和落下播系统音；用手柄时越过阈值给一次触觉。
- **实现**：`ui/AgentOrbitWindow.kt` 加一个独立的 `pointerInput`，调 `detectSpatialDragGesture(context, targetedToEntity, onDragStart, onDragEnd, onDragCancel, onDrag)`（J+D）。`SpatialDragValue.dragAmount` 是像素，要用 `LocalDensity` 和 `LocalPhysicalLengthConverter` 转成米并翻转 Y（D）；`interactionKind`、`targetEntity`（J）。核心加 `InteractableComponent`、`CollisionComponent`、`HoverEffectComponent`（J+D）。系统音 `SpatialSoundEffect.OpDragBegin/OpDragEnd`（J+D）。触觉 `LocalHandControllerHaptic.current.feedback(HandControllerHapticType.Step, HandController.Right)`（J+D，只对手柄有效）。
- **无障碍**：星球的 `customActions` 增加"稍后提醒"，和手势调同一个函数；核心用 `setAccessibilityActions(core, "orbit.core") { rotate { … } }` 暴露旋转（J+D）。改了 `publishOrbSemantics` 要按 `AGENTS.md` 重新锚定 contract。
- **验证**：模拟器上用 `pico-cli interact act` 触发自定义动作并截图。阈值、命中率、近场是否够得着上真机。

### P0-3 工作台边缘的"等你"浮条（S–M；风险：和底部工具栏、Snackbar 互相遮挡）

- **场景**：眼睛大部分时间在工作台上，提醒应该出现在正在看的窗口边缘。
- **设计**：有"需要你"时，工作台右缘前方浮出一条竖排，最多 4 项，每项是色点、标题、已等时长，越紧急越靠前（Z +8/16/24 dp）。点一项，就在这个窗口里聚焦对应 worktree。清零后淡出。
- **实现**：新增 `ui/NeedsYouRail.kt`，在 `WorkbenchWindow` 里挂 `Augment(anchor = NormalizedPoint3D.RightFront, alignment = AugmentContentAlignment.CenterLeft, offset = DpOffset3D(…))`（J+D），条目用 SpatialUI 的 `ListItem`。聚焦改为各窗口调自己的 `controller.evaluate`，顺带修掉"只能跳主窗口"。不需要新数据。
- **无障碍**：Compose 原生语义，按钮名用"标题 + 状态"。
- **验证**：模拟器截图，再用 `interact act --text` 点击，看侧边栏是否选中（需要隔离的 `orca serve`）。边缘可读性上真机。

### P1-1 核心即环境光（S；风险低）

- **场景与设计**：隔着房间看一眼就知道全局。全静时核心是冷白蓝；有"需要你"时变琥珀慢呼吸，光晕随数量变大；有失败时外圈变红。核心标签从"Orca"改成"2 等你 · 5 进行中"。
- **实现**：`OrbitScene.buildCore` 保留两个材质的引用，`sync` 设目标色，`OrbitSystem` 插值；改 `AgentOrbitWindow` 的 `CoreLabel`。没有新实体和新 API。
- **无障碍**：沿用 `describeCore`。**验证**：模拟器上在示例循环的第 10、30、40 秒截图，对应全静、有等你、等你加失败。

### P1-2 朝向和缩放自适应（S；风险：模拟器可能不上报视点）

- **场景与设计**：用户走到哪一侧，注意力弧和详情面板就转向哪一侧。缩放体积窗口时星图跟着变大，缩到阈值以下只留核心、等你的星球和数字。
- **实现**：`LocalVolumeViewPointManager.current.viewpoint`（`State<ViewPoint>`，J+D）驱动 `attentionRoot` 绕 Y 轴旋转；`Modifier.onSizeChanged` 重算 `fitScale`；`windowConstraints` 的六参数重载锁定尺寸范围（J）；`Main.kt` 可试 `VolumeAlignment.Tilted`（J+D）。
- **无障碍**：无新增。**验证**：模拟器上移动相机绕体积截图，不上报就上真机。

### P1-3 迁移动效和形状编码（M；风险：延迟销毁要守资源所有权）

- **场景与设计**：新星球从核心飞出；进入"需要你"时沿弧线飞到注意力弧；完成时扩散一圈绿环；移除时淡出再销毁。失败的星球加一道倾斜红环，不只靠颜色。
- **实现**：`OrbComponent` 加 `spawnAt/despawnAt`；跨坐标系用 `Entity.convertPositionTo` 保持世界位置（J）；淡出用 `OpacityControllerComponent`（J+D）；销毁仍走 `destroy(true)`，共享网格继续 `toGlobal()`。
- **无障碍**：红环是装饰子实体。**验证**：模拟器截图序列，流畅度上真机。

### P1-4 声音打磨（S；只能真机验证）

- **设计与实现**：现在用默认的 `ObjectAudioComponent()`（`orbit/OrbitScene.kt:470`），按平方反比衰减（D），星图放远提示音就变小。改用 `ObjectAudioComponent(volume, Directivity, DistanceAttenuationMode.FIXED, reverbVolume)`（J+D），方位感保留。在 `AudioEvents.PlaybackCompleted` 时关闭 `AudioPlayerController`（J+D）。尊重 Orca 自带的工作区静音：桥读 `ui.get` 的 `notificationsMutedByWorktree`，每个 worktree 多传一个布尔值 `muted`。
- **无障碍**：无。**验证**：模拟器只能在 logcat 确认播放和完成事件。

### P2

- **P2-1 父子卫星（M）**：worker 作为 coordinator 的小卫星，需要你时带一根细线飞到注意力弧。`childOf` 已有，改 `OrbitLayout` 和单测；无障碍值里加"隶属于 X"。模拟器可验。
- **P2-2 Full Space 专注模式（L；真机）**：`SpatialNavigator.openStage(…, StageStyle.Mixed, …)`（J+D）。进入后才能用头部位姿做"靠近时展开标签"，用 `WorldTrackingManager` 把星图钉在桌面。代价是其他应用的窗口会被收起（D）。新实体都要补语义。
- **P2-3 清除和已读回写（S–M）**：把完成的星球甩出去对应 `agentActivity.clear {paneKeys}`，看过对应 `agentActivity.setRead`。两者是 Orca 现有 RPC，会改用户的 Orca 状态，只允许用户手势触发。无障碍用自定义动作；需要隔离的 `orca serve` 验证。

## 3. 推荐本轮实现的组合

**P0-1、P0-3、P0-2、P1-1，外加修 B1–B3。**

- 四条共用一个 `AttentionPolicy`，先写它和单测，其余都是消费它的界面；合起来覆盖提醒和动态交互两个主诉。
- 主要效果都能在模拟器上留证据：单测、无障碍动作、截图。声音和手感留到真机。
- 建议顺序：策略层 → 核心环境光 → 浮条和 Snackbar → 涟漪 → 拖拽。时间不够时，P0-2 先做"拖进核心、甩开、转盘"，位移增益和触觉留后。

## 4. 发现的 bug 和风险

- **B1 深链不经确认就切换服务器，并被记成"最近使用"（安全）**。`data/LaunchLinks.kt:29-33` 接受任意 http(s) 地址，`AndroidManifest.xml:34-39` 声明为 BROWSABLE，`ui/WorkbenchWindow.kt:85-89` 直接改 `target`，页面加载成功就 `store.remember`（`:114-117`），下次启动自动打开（`:74-78`）。复现：`am start -a android.intent.action.VIEW -d 'orcaspatial://open?url=http%3A%2F%2F<任意主机>%3A8000'`。网页或其他应用可以借此换成仿冒页，骗用户粘贴配对链接。建议切换前弹确认框显示 origin，并且只在桥发来 `Hello` 后才记住。
- **B2 换服务器会补发一串提示音，离开后数据也不清**。`core/AttentionTracker.kt:28` 只按 `SnapshotSource` 重置基线，A、B 都是 LIVE，B 上所有"需要你"和"失败"都被当成新事件。点"服务器"回连接页后（`ui/WorkbenchWindow.kt:131`），`linkState` 没有回到 Offline 的路径，星图和徽标继续显示上一台的数据并标"在线"。渲染进程崩溃同理（`web/WorkbenchWebView.kt:194-199`）。复现：连上有"等你"智能体的 A，点"服务器"，徽标仍在。
- **B3 新出现时就已"需要你"的智能体，在星图打开时不闪也不响**（推理，未在设备复现）。`data/AgentHub.kt:125-126` 先写快照再发事件；事件协程先于重组里的 `scene.sync` 执行，`orbit/OrbitScene.kt:465` 找不到星球就返回 false，`ui/AgentOrbitWindow.kt:131` 丢弃返回值，工作台又因为星图已开不兜底。修法：`OrbitScene` 暂存待播提示，`sync` 建好星球后补播。
- **B4 多个工作台等于多个桥同时写 `AgentHub`**（`ui/WorkbenchWindow.kt:168-170`）。两个窗口连不同服务器时，星图来回跳并互相触发提示。
- **B5 星图最小化或不在视野时提醒可能被吞**（代码位置见诊断 2）。最小化后定位音是否还播放，要在设备上确认。
- **B6 规模**。溢出环的半径正好等于下一条轨道带的半径（`core/OrbitLayout.kt:111`，两个间距都是 0.06），进行中的智能体达到 9 个时，两带同半径、不同转速，星球会互相穿插。8 个示例智能体时已有 33 个以上实体，超过共享空间约 30 个的经验预算（D），而 `MAX_AGENTS = 500`。碰撞球随 `core` 一起缩小（`orbit/OrbitScene.kt:267,293-297`），越挤越难点中。
- **B7 小项**。`playAudio` 返回的 `AudioPlayerController` 没关闭（`orbit/OrbitScene.kt:472`）。桥请求 `limit: 200` 但不看 `truncated`（`assets/orca-bridge.js:94`）。Debug 包把 Orca Web 的 console 原文写进 logcat（`web/WorkbenchWebView.kt:211-215`），取证时留意是否带出配对信息。

## 5. 不建议做的事

- **跟随视线的浮窗**。共享空间做不了（见开头的约束），常驻视野中心的 HUD 也容易疲劳。用正在看的窗口的边缘（P0-3）代替。
- **逐星球的注视停留触发**。需要眼动权限 `com.picovr.permission.EYE_TRACKING` 加 Full Space（D），隐私成本高，看一眼就触发也容易误操作。`isSighted` 只用来降噪，不用来执行动作。
- **在星球上一键批准授权**。批准前必须看到工具和参数，而桥的规则不允许传这些。保留"拖进核心，到工作台里确认"。
- **循环播放提示音、高于 2 Hz 的大面积闪烁、让星图自动移动或跟随用户**。窗口位置归用户，升级封顶在 L2。
- **靠手柄触觉做提醒**。只对手柄有效（D），用手势的人感受不到。
- **现在上粒子**。`ParticleComponent` 存在（J+D），但共享空间的开销没测过，模拟器给不出 FPS；先用环形网格。
- **把 `toolName`、`toolInput`、`prompt`、`lastAssistantMessage` 接进桥**，即使 `worktree.ps` 里有。

## 附：已核实 API 的包路径

| 用途 | 符号 | 核实 |
| --- | --- | --- |
| 窗口视野 | `com.pico.spatial.ui.platform.LocalSpatialContainerStateManager` → `isFocused/isOnstage/isSighted: State<Boolean>` | J+D |
| 体积视点 | `com.pico.spatial.ui.platform.LocalVolumeViewPointManager`、`ViewPoint.{Front,Right,Back,Left}` | J+D |
| 通知条 | `com.pico.spatial.ui.design.windows.LocalSnackbarHostState`、`SnackbarResult`、`SnackbarDuration.custom` | J+D |
| 窗口挂件 | `com.pico.spatial.ui.foundation.window.Augment`、`AugmentContentAlignment`；`…foundation.geometry.NormalizedPoint3D`、`DpOffset3D` | J+D |
| 手势 | `com.pico.spatial.ui.foundation.gesture.detectSpatialDragGesture`（另有 Scale、Rotate、Transform）、`SpatialDragValue`、`…gesture.data.InteractionKind` | J+D |
| 无障碍 | `com.pico.spatial.ui.foundation.content.setAccessibilityActions`，作用域内 `onClick/customActions/move/rotate/scale` | J+D |
| 音频 | `com.pico.spatial.core.ecs.ObjectAudioComponent`、`…ecs.audio.{AudioPlayerController,DistanceAttenuationMode,Directivity}`、`…ecs.event.AudioEvents.PlaybackCompleted` | J+D |
| 触觉 | `com.pico.spatial.ui.platform.LocalHandControllerHaptic`、`HandControllerHapticType.{Press,Hover,Step}`、`HandController` | J+D |
| 渲染 | `com.pico.spatial.core.ecs.OpacityControllerComponent`、`…ecs.resource.{MeshResource,UnlitMaterial,BlendingMode}` | J+D |
| 容器 | `com.pico.spatial.ui.foundation.dsl.{WorldScale,VolumeAlignment,Placement}`；`…ui.platform.containers.SpatialNavigator.openStage` | J+D |
| Full Space | `@RequiredFullSpace` 出现在 `HMDTrackingProvider`、`HandTrackingProvider`、`WorldTrackingManager` 的 class 文件里；眼动的同一限制只有文档依据 | J+D |

另：`HoverEffectComponent` 是无参标记组件，悬停高亮由系统画，应用拿不到回调（J+D）；文档里的 `SnackHost`、`LocalSnackHostState` 在 6.3.4 里实际叫 `SnackbarHost`、`LocalSnackbarHostState`，以 javap 为准。
