# Orca Spatial

[Orca](https://github.com/stablyai/orca) 的 PICO 空间版客户端，基于 PICO OS 6 和 Spatial SDK 6.3.4（Kotlin、Compose、SpatialUI）。

A spatial client for [Orca](https://github.com/stablyai/orca) on PICO OS 6: the full Orca Web in a workbench window, plus a 3D Agent Orbit that shows which coding agents need you and where. This is a community project, not affiliated with the Orca team.

## 核心功能

- **工作台**：用 WebView 承载配对运行时提供的完整 Orca Web，功能与桌面端对等，可以多开。配对沿用 Orca 的端到端加密。
- **智能体星图**：每个智能体是一颗星球。需要你回复或授权的停在注意力弧上并标出等了多久；核心是环境光，有人等你时变成琥珀色。协调者的 worker 作为卫星绕着它转，失败的星球带红环。
- **直接操作**：把星球拖进核心就在工作台里打开它；甩出去是"10 分钟后再提醒"，已完成的则从 Orca 列表清除。每个手势都有等价的按钮和无障碍动作。
- **注意力阶梯**：刚出现时闪烁并从星球方位发声，45 秒后在你正在看的工作台弹通知条，3 分钟时再响一次；看过、处理过、稍后提醒或免打扰时停止，也尊重 Orca 里按工作区设置的静音。
- **空间感知**：注意力弧和详情面板转向你所在的一侧；星图随窗口缩放。
- **双向同步**：选中即在 Orca 里标为已读，清除会同步到 Orca。写回只由用户操作触发，只传 pane key；提示词和回复不经过原生层。

## 构建与运行

需要 JDK 17+ 和 Android SDK。

```bash
./gradlew testDebugUnitTest assembleDebug assembleRelease
node --test tools/bridge-tests/     # 桥脚本的测试（零依赖；CI 用 Node 22）
```

Release 构建开启了 R8，产物未签名。推送到 `main` 和每个 pull request 时，CI（`.github/workflows/ci.yml`）会跑同样的命令。

用 PICO 模拟器或头显安装 `app/build/outputs/apk/debug/app-debug.apk`。没有电脑可配对时，在连接页点"用示例智能体预览"即可体验星图。

## 文档

- [设计说明](docs/orca-spatial-design.md)：布局、交互、注意力阶梯、架构、安全、测试与已知限制
- [开发说明](AGENTS.md)：项目规则、端到端测试、验证与无障碍审计
- [MR 交互 review](docs/review-2026-12-08-mr-interactions.md)

## 状态

已在 PICO OS 6.3 模拟器上验证（单元测试、桥脚本测试、端到端测试、无障碍审计，Debug 和 Release 构建）。帧率、空间音频、手势手感和手柄震动还需要真机验证。包名仍是临时的 `com.example.orcaspatial.p56f38d9d`。

## 许可

[MIT](LICENSE)，与 Orca 相同。
