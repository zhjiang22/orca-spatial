# Orca Spatial：项目说明（给开发者和 AI 助手）

Orca 的 PICO 空间版：

- **工作台**窗口承载完整的 Orca Web，功能与电脑端对等。
- **智能体星图**用 3D 和空间音频呈现各个智能体当前需要的关注。

完整设计见 [docs/orca-spatial-design.md](docs/orca-spatial-design.md)。本文件是项目级说明，优先级高于通用插件指南。

## 关键文件（`app/src/main/java/com/example/orcaspatial/p56f38d9d/`）

| 文件 | 作用 |
| --- | --- |
| `Main.kt` | 三个窗口容器：工作台、额外工作台、智能体星图 |
| `ui/WorkbenchWindow.kt`、`ui/WorkbenchToolbar.kt`、`ui/ConnectPage.kt` | 工作台、工具栏 ornament（星图开关）、连接页 |
| `ui/AgentOrbitWindow.kt`、`orbit/OrbitScene.kt` | 星图窗口和 ECS 场景（实体、动画系统、拖拽、涟漪、附件面板、空间音频、无障碍） |
| `ui/NeedsYouRail.kt` | 工作台左缘的"等你处理"浮条（`Augment`） |
| `web/WorkbenchWebView.kt`、`assets/orca-bridge.js` | WebView 安全配置，以及只对配对 origin 开放的状态桥 |
| `data/AgentHub.kt`、`data/LaunchLinks.kt`、`data/ServerStore.kt` | 进程内状态中心（数据源归属、注意力阶梯、工作台在场信息）、深链、最近服务器 |
| `platform/LinkActivity.kt` | 无界面的深链跳板：把 `orcaspatial://` 链接交给已打开的工作台 |
| `core/AttentionPolicy.kt` | 注意力阶梯：何时闪烁、响、弹通知条，何时因看过、已处理、稍后提醒或免打扰而停止 |
| `core/*` | 纯 Kotlin 逻辑（配对链接、导航策略、桥协议、布局、视觉、提示规则、注意力阶梯），均有单元测试 |
| `.pico/accessibility/contract.json` | 无障碍 contract。注意：`.pico/` 被 pico-cli 管理的 `.gitignore` 区块忽略了 |

## 规则

- 2D UI 只能使用 SpatialUI（`com.pico.spatial.ui.*`），并包在 `PicoTheme` 里；禁止使用 Material。
- 不保存配对链接或凭据：`ServerStore` 只保存去掉 `#pairing` 的主页地址。日志、截图和提交里都不能出现配对码或 hook token。
- 原生桥只对已配对的**精确 origin** 和主 frame 生效。新增桥能力时只传最小数据（不传提示词和回复）。
- **ECS 资源所有权**：`destroy(true)` 会释放实体拥有的资源。多个实体共享的资源要 `toGlobal()`，并在 `OrbitScene.destroy()` 里 `close()`；不要复用已销毁实体上的资源句柄。违反这条会导致整个应用崩溃（工作台也会一起退出）。
- **无障碍**：新增的 3D 元素必须设置 `AccessibilityComponent` 和 `setAccessibilityActions`，`semanticId` 只能是字面量或文件内的 `const`，动作要与手势调用同一个业务函数。
- 动态无障碍组件（星球、星球标签）在 contract 里**按源码位置锚定**。如果改动了 `OrbitScene.publishOrbSemantics` 或 `AgentOrbitWindow.syncScene` 中标签调用点**之前**的行，需要重新锚定（见下文"验证"一节）。
- **提醒规则只放在 `core/AttentionPolicy`**：什么时候闪烁、响、弹通知条，什么时候停，都由它决定（时钟由调用方注入，规则有单元测试）。界面和 `AgentHub` 只执行它给出的动作，不要在界面里另加计时或判断。
- **日志**：注意力和拖拽相关的日志只记动作类型、数量和距离，不记标题、pane key 或 worktree id。
- **深链**：PICO 的空间 Activity 不能设置 `launchMode`。`orcaspatial://` 链接由无界面的 `platform/LinkActivity` 接收，再交给已打开的工作台弹窗确认；不要把 VIEW intent-filter 加回 `LaunchActivity`，否则一个链接会多开一个工作台。

## 构建与运行

```bash
# 需要 JDK 17+。本机没有系统 JDK，可以使用 PICO 自带的：
export JAVA_HOME=~/.pico/primer-cli/jdk/jdk-21.0.13.1+2/Contents/Home
./gradlew testDebugUnitTest assembleDebug

pico-cli emulator start --avd Pico_Emulator_6_3
pico-cli app install app/build/outputs/apk/debug/app-debug.apk --device emulator-5554
pico-cli app launch com.example.orcaspatial.p56f38d9d --device emulator-5554
```

没有电脑可配对时，在连接页点"用示例智能体预览"，即可体验星图。

## 端到端测试（不会影响你真实的 Orca）

1. 启动隔离的测试运行时。之后所有 `orca` 命令都要带上同一个 `ORCA_USER_DATA_PATH`；模拟器通过 `10.0.2.2` 访问宿主机。

   ```bash
   mkdir -m 700 -p /tmp/orca-pico-e2e/userdata
   ORCA_SERVE_RUNTIME=orcad ORCA_USER_DATA_PATH=/tmp/orca-pico-e2e/userdata \
     orca serve --port 6790 --bind 127.0.0.1 --pairing-address 10.0.2.2 --json > /tmp/orca-pico-e2e/serve.out
   ```

2. 配对。`serve.out` 第一行 JSON 里的 `pairing.webClientUrl` 就是浏览器链接，**其中含有配对密钥**。可以把它粘贴到连接页，或者发送深链（仅限本地测试）：

   ```bash
   url=$(python3 -I -c 'import json,sys,urllib.parse; u=json.loads(open(sys.argv[1]).readline())["pairing"]["webClientUrl"]; print("orcaspatial://open?url="+urllib.parse.quote(u, safe=""))' /tmp/orca-pico-e2e/serve.out)
   pico-cli shell --device emulator-5554 "am start -a android.intent.action.VIEW -d '$url'"
   # 工作台会先弹窗确认要打开的地址（只显示 origin），点"打开"：
   pico-cli interact act --package com.example.orcaspatial.p56f38d9d --device emulator-5554 --text 打开 --action click --format json
   ```

   之后 Orca Web 自己还会显示一次连接确认，点其中的连接按钮。

3. 准备测试数据：用 `orca repo add` / `orca worktree create --setup skip` 建测试仓库和 worktree。然后模拟智能体状态（token 从 endpoint 文件读取，不会打印出来）：

   ```bash
   tools/simulate_agent_hooks.sh /tmp/orca-pico-e2e/userdata/agent-hooks/endpoint.env \
     <pane-key> <tab-id> <worktree-id> prompt|permission|stop
   ```

4. 收尾：
   - 停止 `orca serve`。
   - 用 `orca worktree rm --worktree id:<…> --force` 删除测试 worktree。它们会建在真实的 `~/orca/workspaces/<repo>/` 下面，必须删掉。如果测试运行时已经没了（例如机器重启清空了 `/tmp`，worktree 的 git 元数据也随之丢失），先确认 `~/orca/workspaces/<repo>/` 里只有测试文件，再直接删除这个目录。
   - 删除 `/tmp/orca-pico-e2e`。
   - 停止模拟器（`pico-cli emulator stop --adb-device emulator-5554`）。

## 验证

```bash
./gradlew testDebugUnitTest                                   # 56 个单元测试
tools/orbit_lifecycle_check.sh emulator-5554                  # 星图生命周期回归（应用已启动、工作台工具栏可见）
python3 -I .claude/skills/spatial-sdk-guideline/scripts/check_experimental_api_opt_in.py --target .

pico-cli accessibility project-audit --project . --format json
# 运行时审计 1：开启示例数据，并选中 "Update API docs" 星球（semanticId orbit.agent.demo_docs-sweep）
pico-cli accessibility runtime-audit --project . --device emulator-5554 --package com.example.orcaspatial.p56f38d9d \
  --scenario sample-agents-selected \
  --components "entity:0e083665430e56eb,attachment:04317a87e56b0c2b,attachment:af927f0c0e133aad,entity:d991480ea365bddf,attachment:88fb85c004e3712d"
# 运行时审计 2：没有智能体（实时数据为空，或尚未连接），此时星图显示空状态提示
pico-cli accessibility runtime-audit --project . --device emulator-5554 --package com.example.orcaspatial.p56f38d9d \
  --scenario no-agents \
  --components "entity:0e083665430e56eb,attachment:04317a87e56b0c2b,attachment:cc045581b087095f"
```

**重新锚定动态组件**：

1. 运行 `pico-cli accessibility inventory --project . --format json`。
2. 找到两个候选：`symbol` 为 `publishOrbSemantics` 的 entity，以及 `syncScene` 中 `ownerExpression` 为 `label` 的 attachment。最快的办法是找 inventory 里 `candidateId` 还不在 contract 中的那两个。
3. 用它们的 `candidateId`、`semanticAnchor` 和 `source` 替换 contract 中 `orbit.agent.demo_docs-sweep` 和 `orbit.agent.demo_docs-sweep.label` 两个条目，以及 `unresolved` 列表里的对应项。其他四个静态组件的 ID 不变，但最好把它们的 `source` 行号也按 inventory 更新。
4. 更新上面运行时审计命令里的组件 ID，再重跑审计。

**在模拟器上测手势**：

- `pico-cli emulator input drag/tap --source eye_hand` 的捏合会落在**上一次注视停留的实体**上，而不是这次起点下的实体。先在目标上做一次极短拖动（相当于点一下，会切换选中），再从同一点开始真正的拖动。
- 拖动距离和屏幕距离不是 1:1，取决于相机到目标的距离。先做一次试拖，从日志里的 `raw drag (m)` 算出比例，再定路径。
- 示例数据 90 秒一循环："Fix checkout rounding bug" 在第 15–70 秒等你，"Refactor session auth" 在第 60–80 秒需要授权，两个同时等你只有第 60–70 秒。无障碍树的状态可能比画面晚十几秒，用 logcat 里的 `Attention: flash` 判断状态切换更准。
- 日志标签：`OrcaAgentHub`（注意力动作）、`OrcaOrbit`（拿起、松手、视点）、`OrcaOrbitScene`（松手时离核心的距离和速度）。

**性能**：`pico-app-performance-check` 只能在真机上采样，模拟器会直接得到 SKIPPED。真机验证请使用 Release 构建。

## 下一步

见设计文档第 9 节：

- 真机验证（FPS、空间音频、手势手感和拖动阈值、提醒节奏、可读性）
- review 中留到下一轮的项：注意力弧转向用户、缩放自适应、淡出动画和失败星球的形状编码、固定距离衰减和 worktree 静音、父子卫星、清除和已读回写、规模问题（原文见 `docs/review-2026-12-08-mr-interactions.md`）
- 专注模式（Full Space）
- 空间锚点，以及在星球上直接批准授权
- 正式包名、签名和启动器图标
