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
| `ui/AgentOrbitWindow.kt`、`ui/OrbitControls.kt`、`orbit/OrbitScene.kt` | 星图窗口和 ECS 场景（实体、动画系统、拖拽、涟漪、卫星和连线、淡出、朝向用户所在一侧、附件面板、空间音频、无障碍、手柄震动、随窗口缩放） |
| `ui/NeedsYouRail.kt` | 工作台左缘的"等你处理"浮条（`Augment`） |
| `web/WorkbenchWebView.kt`、`assets/orca-bridge.js` | WebView 安全配置，以及只对配对 origin 开放的状态桥 |
| `data/AgentHub.kt`、`data/LaunchLinks.kt`、`data/ServerStore.kt` | 进程内状态中心（数据源归属、注意力阶梯、工作台在场信息）、深链、最近服务器 |
| `data/HubEnvironment.kt` | `AgentHub` 的时钟、日志和调度器接缝：应用里是系统的那一套，单元测试里换成虚拟时间 |
| `platform/LinkActivity.kt` | 无界面的深链跳板：把 `orcaspatial://` 链接交给已打开的工作台 |
| `core/AttentionPolicy.kt` | 注意力阶梯：何时闪烁、响、弹通知条，何时因看过、已处理、稍后提醒或免打扰而停止 |
| `core/*` | 纯 Kotlin 逻辑（配对链接、导航策略、桥协议、链路健康 `LinkHealth`、界面该怎么称呼链路状态 `LinkStatus`、多主机标签页状态 `HostTabs`、提醒和"打开"发给哪个工作台 `WorkbenchRouting`、文件选择器类型 `FilePickerTypes`、星图规划 `OrbitLayout.layout`、计数与完整列表 `OrbitOverview`、拖动意图和音频交接 `OrbitInteraction`、星球飞行 `OrbitMotion`、松手判定 `DropRules`、清除与撤销 `ClearQueue`、哪些提醒会结束示例预览 `PreviewInterruption`、视觉、提示规则、注意力阶梯），均有单元测试 |
| `.pico/accessibility/contract.json` | 无障碍 contract。`.pico/` 被 pico-cli 管理的 `.gitignore` 区块忽略，区块之后的例外规则只把 `.pico/accessibility/` 加回版本控制 |
| `tools/bridge-tests/`、`tools/orbit_lifecycle_check.sh`、`tools/simulate_agent_hooks.sh` | 桥脚本的 Node 测试、星图生命周期回归、端到端测试用的替身智能体（这一行和上一行的路径相对仓库根目录） |

## 规则

- 2D UI 只能使用 SpatialUI（`com.pico.spatial.ui.*`），并包在 `PicoTheme` 里；禁止使用 Material。
- 不保存配对链接或凭据：`ServerStore` 只保存去掉 `#pairing` 的主页地址。日志、截图和提交里都不能出现配对码或 hook token。
- **配对链接只用一次**：链接里的 offer 带长期有效的 `deviceToken`。桥发出 hello（Orca Web 已配对）后，工作台用 `WorkbenchTarget.withoutPairing()` 只留主页地址，之后的重试、崩溃恢复和刷新都不会再提交它。降级不换 WebView：WebView 按"连接"计数重建，不按 `loadUrl`。不要把配对链接放进 `rememberSaveable`、`PageState`、日志或在窗口之间传递的数据里（"新窗口"只传主页地址）。备份和设备迁移已关闭（WebView 存储里有 Orca Web 的配对凭据），不要重新打开。
- **在工作台中打开**：`AgentHub.open` 只把聚焦请求发给显示着数据源所在 origin 的工作台（规则在 `core/WorkbenchRouting`，有单元测试），没有这样的窗口就改为在星图里选中。`focusWorktree` 返回 false 时，那个工作台弹通知条。星图尚未打开时的选中请求保存在 `AgentHub.pendingSelection`，由星图拿到相符的快照后消费一次。不要改用 `worktree.activate` RPC，它默认作用于主机的桌面端，会改用户电脑上的界面状态。
- **R8**：SDK 用反射创建 ECS 系统（`registerSystem<T>()` 最终调用 `Class.getConstructor().newInstance()`），组件按规范类名登记。`app/proguard-rules.pro` 保留 `com.example.orcaspatial.p56f38d9d` 包下所有 `Component` / `System` 子类的类名和成员；新的组件和系统放在这个包下即可，改包名时同步改这条规则。
- 原生桥只对已配对的**精确 origin** 和主 frame 生效。新增桥能力时只传最小数据（不传提示词和回复）。桥每次成功读取都要发快照（内容变了）或心跳（没变），出错只发错误码；链路是否在线由 `core/LinkHealth` 判断（报错、或数据源超过 90 秒没有消息就是 `Degraded`），界面不另加计时。两个工具栏显示哪种状态由 `core/LinkStatus` 决定：实时数据只在链路是 `Live` 时才叫"实时"，否则说"状态暂不可用"并保留上次的等你数量；界面只把结果映射成文字和颜色，不另加判断。Orca Web 的订阅在连接断开后会静默失效（页面收不到通知）：桥在报错恢复后、或轮询发现没有事件预告的变化时重新订阅（两次至少隔 60 秒，只在收到过事件的页面上），读取进行中到来的事件在这次读取结束后补读；不要改回只在启动时订阅一次。改了桥脚本要跑 `node --test tools/bridge-tests/`。
- **ECS 资源所有权**：`destroy(true)` 会释放实体拥有的资源。多个实体共享的资源要 `toGlobal()`，并在 `OrbitScene.destroy()` 里 `close()`；不要复用已销毁实体上的资源句柄。违反这条会导致整个应用崩溃（工作台也会一起退出）。`OrbitSystem` 在帧之间保留它驱动的实体和组件（不再每帧查询），所以 `OrbitScene` 里新建、销毁或改挂这类实体（星球、核心、转盘、朝向框、连线）的地方都要调用 `OrbitEntities.changed()`；星球的位置也只经 `place()` 改，系统靠 `OrbComponent.shown` 而不是回读 transform。
- **无障碍**：新增的 3D 元素必须设置 `AccessibilityComponent` 和 `setAccessibilityActions`，`semanticId` 只能是字面量或文件内的 `const`，动作要与手势调用同一个业务函数。
- 动态无障碍组件（星球、星球标签）在 contract 里**按源码位置锚定**。如果改动了 `OrbitScene.publishOrbSemantics` 或 `AgentOrbitWindow.syncScene` 中标签调用点**之前**的行，需要重新锚定（见下文"验证"一节）。
- **提醒规则只放在 `core/AttentionPolicy`**：什么时候闪烁、响、弹通知条，什么时候停，都由它决定（时钟由调用方注入，规则有单元测试）。界面和 `AgentHub` 只执行它给出的动作，不要在界面里另加计时或判断。哪些变化算新消息由 `core/AttentionTracker` 判断，包括中间状态没读到、只看得出 `stateSince` 变了的再次请求；所以送进去的 `stateSince` 在同一次等待中不能变（示例数据从预览开始的时间算起）。实时和示例各有一套阶梯；示例开着时，实时那一套产生的哪些动作会结束预览，由 `core/PreviewInterruption` 判断，`AgentHub` 只负责接线。
- **日志**：注意力、拖拽和写回相关的日志只记动作类型、数量、距离和结果，不记标题、pane key 或 worktree id。桥上报的错误只记错误码，不记页面给的文字。
- **写回 Orca**：清除（`agentActivity.clear`）和已读（`agentActivity.setRead`）会改用户的 Orca，只能由明确的用户操作触发（手势、按钮、无障碍动作）。它们经 `AgentHub.commands` 交给数据源所在工作台的 Orca Web 执行；命令只带 pane key，桥回报结果时不带 key。清除使用独立数字回执 `receipt` 区分乱序和超时后的回复，它只在页面与原生侧之间传递，不进主机参数或日志。清除先进 5 秒撤销窗口（规则在 `core/ClearQueue`）：星球立刻消失，星图核心下方的消息面板给出"撤销"按钮（`AgentHub.undoClear`）；窗口内智能体状态变了或开始新一轮就取消，到期由 `AgentHub` 自己的计时器发命令，星图关了也照发。清除后的乐观隐藏只影响显示：`AgentHub.publish` 用完整快照判断新消息，隐藏从命令真正发出时算 15 秒，到期会主动刷新。
- **`AgentHub` 的测试**：`AgentHub` 的时钟、日志和协程调度器都从 `data/HubEnvironment` 取（应用里固定是 `HubEnvironment.device()`），不要在里面直接调用 `SystemClock`、`System.currentTimeMillis()`、`Log` 或 `Dispatchers.Main`；新增的状态要在 `resetForTest` 里复位。星图曝光测试要同时送入 `setOrbitInView` 和 `setOrbitVisibleAgents`，只让真正拿住的等待项累计时长。测试用 `data/AgentHubRule`：每个测试拿到一个新的 hub，跑在虚拟时间上（`advance`），可以记录日志和各个流（`record`）；只断言流的值和发出的命令，不读私有字段。
- **移除星球**：`retireOrb` 先立即去掉无障碍组件、碰撞和点击目标，再淡出。淡出靠每帧系统推进，淡完要等下一次同步或窗口的 15 秒时钟才销毁；星图不在视野里、或实时数据长时间不变时，淡出中的实体可能留一阵，所以不能让它继续出现在无障碍树里或接住捏合。
- **视角**：SDK 6.3.4 只有注册了 `VolumeViewPointListener` 才会更新 `viewpoint` 状态，`AgentOrbitWindow` 里的空监听器不能删。系统的 `Left` 指用户站在体积自己的左侧（场景 +x），对应偏航 +90°。
- **深链**：PICO 的空间 Activity 不能设置 `launchMode`。`orcaspatial://` 链接由无界面的 `platform/LinkActivity` 接收，再交给已打开的工作台弹窗确认；不要把 VIEW intent-filter 加回 `LaunchActivity`，否则一个链接会多开一个工作台。

## 构建与运行

```bash
# 需要 JDK 17+。本机没有系统 JDK，可以使用 PICO 自带的：
export JAVA_HOME=~/.pico/primer-cli/jdk/jdk-21.0.13.1+2/Contents/Home
./gradlew testDebugUnitTest assembleDebug assembleRelease

pico-cli emulator start --avd Pico_Emulator_6_3
pico-cli app install app/build/outputs/apk/debug/app-debug.apk --device emulator-5554
pico-cli app launch io.github.zhjiang22.orcaspatial --device emulator-5554
```

没有电脑可配对时，在连接页点"用示例智能体预览"，即可体验星图。配对后第一份实时数据到达时示例会自动关闭（之后仍可在星图工具栏再打开）；示例开着时，工作台上的状态文字、浮条和通知条都带"示例"标记。连着实时数据再打开示例时，实时数据在后台照常跟踪：真实智能体一旦需要你（新的请求、再次请求、稍后提醒到期，或已经在等的智能体到了弹通知条、补响的时候），示例就自动关闭，再像没开示例时一样提醒；真实智能体的完成和失败不提示，也不关掉示例。自己关掉示例时，实时智能体接着原来的提醒状态，不补发提示。哪些提醒会关掉示例由 `core/PreviewInterruption` 判断。

**手动安装**统一用 `tools/build_apk.sh` 生成的 `dist/OrcaSpatial.apk`。保留星空图标、包名 `io.github.zhjiang22.orcaspatial` 和本机原有签名，方便覆盖升级。签名配置见 README。上面的 Debug APK 仅用于开发测试。

**无头服务器**可能只提供 WS/WSS。手动安装包从本机 Orca 的浏览器资源清单打包客户端，见 `app/build.gradle.kts` 和 `core/BundledWeb`。中转路径可能含密钥，保留在 WebSocket 配对信息里，别拿它拼本地页面、标签或日志。测试时让代理只转发带路径的 WebSocket 升级，普通 HTTP 一律返回 404，核对各个标签连接的运行时。

**Release 构建**开启了 R8（压缩、优化、混淆）和资源压缩，Gradle 产物是未签名的 `app/build/outputs/apk/release/app-release-unsigned.apk`。崩溃堆栈用 `app/build/outputs/mapping/release/mapping.txt` 还原。仅在需要保留模拟器上 Debug 版测试数据时，可临时用同一调试密钥签名验证 Release：

```bash
# apksigner 要用 Java：先按上面的方式导出 JAVA_HOME
BT=~/Library/Android/sdk/build-tools/35.0.0
$BT/zipalign -f -p 4 app/build/outputs/apk/release/app-release-unsigned.apk /tmp/orca-release-aligned.apk
$BT/apksigner sign --ks ~/.android/debug.keystore --ks-pass pass:android --key-pass pass:android \
  --out /tmp/orca-release.apk /tmp/orca-release-aligned.apk
pico-cli app install /tmp/orca-release.apk --device emulator-5554
```

**CI**：`.github/workflows/ci.yml` 在推送到 `main` 和每个 pull request 时运行：用 JDK 17（Temurin）执行 `./gradlew testDebugUnitTest assembleDebug assembleRelease`，再用 Node 22 执行 `node --test tools/bridge-tests/`，失败时上传单元测试报告。工作流只有 `contents: read` 权限，不用任何密钥，也不发布产物；同一分支的新运行会取消旧运行。依赖来自 `settings.gradle.kts` 里声明的公开仓库，Gradle 缓存用 `setup-gradle` 的开源 `basic` 提供方。

## 发布到 VibeLab

- 发布配置是根目录的 `vibelab.yaml`，要提交到仓库。其中的 `app.id` 由 `pico-release-cli-cn add` 首次写入，之后不要改。上传用的图标、海报、详情图和视频放在根目录 `assets/`；`.vibelab/` 是 CLI 的本地状态。这两个目录都被 `.gitignore` 忽略，不进仓库。
- VibeLab 在云端从 GitHub 上的提交构建并签名。要求：Gradle 8.13、AGP 8.13.x、compileSdk 和 targetSdk 为 35 或 36、Java/Kotlin 目标版本不超过 17；只用公开 Maven 仓库，构建时不调用 Node，Release 不配签名。
- `vibelab.yaml` 的 `version.name` 必须和 APK 的 `versionName` 完全一致（首发是 `V1.0.0`）。发新版本时，同时改 `versionCode`、`versionName`，以及 `version.name` 和 `version.notes`。
- 公开仓库的源码路径检查会扫描全部 Git 历史，所以测试数据里不要写像本机用户目录的绝对路径（macOS 或 Linux 的用户主目录），改用 `~/work/...` 这类占位。
- 发布流程走 PICO 的 release-to-vibelab：`pico-release-cli-cn` 的 `add`、`commit`（返回草稿预览链接，在网页上勾选协议）、`push`，用 `state` 查看审核进度。

## 端到端测试（不会影响你真实的 Orca）

1. 启动隔离的测试运行时。之后所有 `orca` 命令都要带上同一个 `ORCA_USER_DATA_PATH`；模拟器通过 `10.0.2.2` 访问宿主机。

   ```bash
   mkdir -m 700 -p /tmp/orca-pico-e2e/userdata
   ORCA_SERVE_RUNTIME=orcad ORCA_USER_DATA_PATH=/tmp/orca-pico-e2e/userdata \
     orca serve --port 6790 --bind 127.0.0.1 --pairing-address 10.0.2.2 --json > /tmp/orca-pico-e2e/serve.out
   ```

   漏带一次，命令就会落到你真实的 Orca 上（从 Orca 自己启动的终端或智能体会话里操作时，环境里还带着真实 Orca 的 `ORCA_USER_DATA_PATH`）。稳妥的做法是用干净环境包一层，并在建仓库和 worktree 之前核对一次 `runtimeId` 是测试运行时的：

   ```bash
   T() { env -i HOME="$HOME" PATH="$PATH" ORCA_USER_DATA_PATH=/tmp/orca-pico-e2e/userdata orca "$@"; }
   T status --json    # runtimeId 应与 serve.out 第一行里的一致
   ```

2. 配对。`serve.out` 第一行 JSON 里的 `pairing.webClientUrl` 就是浏览器链接，**其中含有配对密钥**。可以把它粘贴到连接页，或者发送深链（仅限本地测试）：

   ```bash
   url=$(python3 -I -c 'import json,sys,urllib.parse; u=json.loads(open(sys.argv[1]).readline())["pairing"]["webClientUrl"]; print("orcaspatial://open?url="+urllib.parse.quote(u, safe=""))' /tmp/orca-pico-e2e/serve.out)
   pico-cli shell --device emulator-5554 "am start -a android.intent.action.VIEW -d '$url'"
   # 工作台会先弹窗确认要打开的地址（只显示 origin），点"打开"：
   pico-cli interact act --package io.github.zhjiang22.orcaspatial --device emulator-5554 --text 打开 --action click --format json
   ```

   之后 Orca Web 自己还会显示一次连接确认，点其中的连接按钮。

3. 准备测试数据：用 `orca repo add` / `orca worktree create --setup skip` 建测试仓库和 worktree，再用 `orca terminal create --worktree <selector> --title <名字> --json` 在每个 worktree 里建一个终端，记下返回的 `handle`。然后在终端里启动替身智能体，再把状态变化一行一行发给它：

   ```bash
   # 启动替身。它像真的智能体一样占着这个终端的前台，直到 quit
   orca terminal send --terminal <handle> --enter \
     --text "sh $PWD/tools/simulate_agent_hooks.sh /tmp/orca-pico-e2e/userdata sim-alpha"
   # 每行一个或多个事件：prompt（干活）| permission（等你）| stop（完成）| 秒数（等待）| quit（退出）
   orca terminal send --terminal <handle> --enter --text "prompt"
   orca terminal send --terminal <handle> --enter --text "permission"
   orca terminal send --terminal <handle> --enter --text "permission 2 prompt 2 permission"   # 连发三次，各隔 2 秒
   ```

   - Orca 只在有存活的智能体进程时才把它列出来（终端自己的 shell 不算），所以直接向 hook 端口 POST 会得到 204，但列表里什么都没有。这个脚本自己就是那个进程，事件交给 Orca 自带的 hook 脚本（`~/.orca/agent-hooks/claude-hook.sh`）发送。hook token 留在运行时的 endpoint 文件里，脚本不读也不打印。
   - 脚本只在第一个参数指定的测试运行时的终端里工作，在别的 Orca（包括你真实的那个）的终端里会拒绝运行。
   - `orca terminal send` 每次大约要 1 秒。要让两次状态变化挨得很近（例如测 10 秒冷却），把它们写在同一行。
   - `quit` 之后，智能体在几秒内从列表里消失。

   需要直接读写主机状态时（例如核对已读 / 清除标记，或用 `ui.setWorkspaceNotificationMuted` 静音一个 worktree），可以在 Debug 构建里用 WebView 远程调试：`pico-cli adb forward tcp:9333 localabstract:webview_devtools_remote_<应用 pid> --device emulator-5554`，在 Orca Web 页面里执行 `window.api.runtime.call({method, params})`。只返回需要的字段，不要打印页面 URL 或存储内容。

4. 收尾：
   - 停止 `orca serve`。
   - 用 `orca worktree rm --worktree id:<…> --force` 删除测试 worktree。它们会建在真实的 `~/orca/workspaces/<repo>/` 下面，必须删掉。如果测试运行时已经没了（例如机器重启清空了 `/tmp`，worktree 的 git 元数据也随之丢失），先确认 `~/orca/workspaces/<repo>/` 里只有测试文件，再直接删除这个目录。
   - 删除 `/tmp/orca-pico-e2e`，并移除 `adb forward`（`pico-cli adb forward --remove tcp:9333 --device emulator-5554`）。
   - 停止模拟器（`pico-cli emulator stop --adb-device emulator-5554`）。

## 验证

```bash
./gradlew testDebugUnitTest                                   # 300 个单元测试
node --test tools/bridge-tests/                               # 36 个桥脚本测试（零依赖；CI 用 Node 22）
tools/orbit_lifecycle_check.sh emulator-5554                  # 星图生命周期回归（应用已启动、工作台工具栏可见、示例数据关着）
# 这个脚本属于 pico-cli 托管的 .claude/skills/（被 .gitignore 忽略，不在仓库里）；检出里没有时，先用 PICO 的项目配置流程把托管文件装回来
python3 -I .claude/skills/spatial-sdk-guideline/scripts/check_experimental_api_opt_in.py --target .

pico-cli accessibility project-audit --project . --format json
# 以下场景用简体中文验证本地化的核心转动动作和示例清除动作。
# 运行时审计 1：开启示例数据，并选中 "Update API docs" 星球（semanticId orbit.agent.demo_docs-sweep）
pico-cli accessibility runtime-audit --project . --device emulator-5554 --package io.github.zhjiang22.orcaspatial \
  --scenario sample-agents-selected \
  --components "entity:db20430dddc50fe7,attachment:04317a87e56b0c2b,attachment:af927f0c0e133aad,entity:3b4fc34bbdf13472,attachment:79c7c35ed890db23"
# 运行时审计 2：没有智能体（实时数据为空，或尚未连接），此时星图显示空状态提示
pico-cli accessibility runtime-audit --project . --device emulator-5554 --package io.github.zhjiang22.orcaspatial \
  --scenario no-agents \
  --components "entity:db20430dddc50fe7,attachment:04317a87e56b0c2b,attachment:cc045581b087095f"
# 运行时审计 3：打开示例并点星图工具栏的“全部 8 项”，保持列表打开
pico-cli accessibility runtime-audit --project . --device emulator-5554 --package io.github.zhjiang22.orcaspatial \
  --scenario agent-directory --components "attachment:2d611182cd3d5eae"
```

**重新锚定动态组件**：

1. 运行 `pico-cli accessibility inventory --project . --format json`。
2. 找到两个候选：`symbol` 为 `publishOrbSemantics` 的 entity，以及 `syncScene` 中 `ownerExpression` 为 `label` 的 attachment。最快的办法是找 inventory 里 `candidateId` 还不在 contract 中的那两个。
3. 用它们的 `candidateId`、`semanticAnchor` 和 `source` 替换 contract 中 `orbit.agent.demo_docs-sweep` 和 `orbit.agent.demo_docs-sweep.label` 两个条目，以及 `unresolved` 列表里的对应项。其他五个静态组件的 `source` 行号也要更新。如修改动作，按 inventory 同步 `dynamicActionsDigest`，并核对 `actions`、`actionHandlers` 与实际交互一致。
4. 更新上面运行时审计命令里的组件 ID，再重跑审计。

**在模拟器上测手势**：

- `pico-cli emulator input drag/tap --source eye_hand` 的捏合会落在**上一次注视停留的实体**上，而不是这次起点下的实体。先在目标上做一次极短拖动（相当于点一下，会切换选中），再从同一点开始真正的拖动。
- 拖动距离和屏幕距离不是 1:1，取决于相机到目标的距离。先做一次试拖，从日志里的 `raw drag (m)` 算出比例，再定路径。
- 松手前停顿超过 120 毫秒就不算甩（50 毫秒后开始衰减）。`emulator input drag` 的 `--hold-after-ms` 默认 80 毫秒，速度会打折；要只按距离判定，就把它设到 150 以上。日志 `Let go ...` 里的 `ms after the last move` 就是这段停顿。
- 示例数据 90 秒一循环："Fix checkout rounding bug" 在第 15–70 秒等你，"Refactor session auth" 在第 60–80 秒需要授权，两个同时等你只有第 60–70 秒。无障碍树的状态可能比画面晚十几秒，用 logcat 里的 `Attention: flash` 判断状态切换更准。
- 示例开着时，真实智能体的请求或到期的提醒会关掉示例（日志 `Sample agents off: live agents need you`），所以做示例场景的测试和审计前，要确保没有实时智能体在等：先让替身智能体干活或 `quit`，或者不连实时数据。
- 窗口位置取决于应用启动时相机的位姿：先 `pico-cli camera reset` 再启动。星图的正面视角是原地右转 55°、俯 4.4°，再前进 2.2 m；在此基础上右移 0.9 m、前进 0.9 m、左转 90°，系统会切到"左侧"视角（日志 `Viewed from Left`）。关闭再打开星图后，系统可能把它放到视野外。
- 截图前先确认星图的实际位置。`Agent Orbit in view: true` 只表示窗口有可能被看到，不能证明具体星球在视野里。被工作台挡住时，换个视角或用上面的正面视角。
- 日志标签：`OrcaAgentHub`（注意力动作、写回命令和结果）、`OrcaOrbit`（拿起、松手、视点、窗口尺寸）、`OrcaOrbitScene`（松手时离核心的距离和速度）。

**性能**：`pico-app-performance-check` 只能在真机上采样，模拟器会直接得到 SKIPPED。真机验证请使用 Release 构建。

## 下一步

见设计文档第 9 节：

- 真机验证（FPS、空间音频、手势手感和拖动阈值、提醒节奏、可读性；以及视角转向、拖角缩放、手柄震动）
- 在配对过手机的桌面端 Orca 上，端到端验证已读、清除和"可清除"判定（目前只在无窗口的 `orca serve` 上验证过）
- 专注模式（Full Space）
- 空间锚点，以及在星球上直接批准授权
