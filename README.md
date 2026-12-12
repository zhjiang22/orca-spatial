# Orca Spatial

[Orca](https://github.com/stablyai/orca) 的 PICO 空间版客户端，基于 PICO OS 6 和 Spatial SDK 6.3.4（Kotlin、Compose、SpatialUI）。

A spatial client for [Orca](https://github.com/stablyai/orca) on PICO OS 6: the full Orca Web in a workbench window, plus a 3D Agent Orbit that shows which coding agents need you and where. This is a community project, not affiliated with the Orca team.

## 核心功能

- **工作台**：用 WebView 承载完整 Orca Web。每个窗口最多同时连接 8 台主机，配对沿用 Orca 的端到端加密。
- **智能体星图**把等待回复或授权的任务排在前方，默认最多 3 颗。点核心摘要或工具栏的“全部”可以查看所有智能体，包括暂缓项。协调者的 worker 是卫星，失败的星球带红环。
- **直接操作**支持拖入核心打开工作区、甩出等待项暂缓 10 分钟、甩出已完成项清除。5 秒内可以撤销。星图指南提供图例和旋转按钮。
- **注意力阶梯**在刚收到请求时闪烁并发声，45 秒后在工作台弹通知条，3 分钟时补响。点选、打开或在可见且聚焦的星图里持续拿住这颗星 1.5 秒，会停止对应请求的后续通知和补响。支持免打扰与工作区静音。
- **空间感知**：注意力弧和详情面板转向你所在的一侧；星图随窗口缩放。
- **双向同步**支持多台主机。选中已完成但未读的任务可以标为已读。清除只在用户明确操作、同一轮任务仍可清除时提交。提示词和回复不经过原生层。

## 连接多台主机

在 Orca 网页的「设置 → 远程 Orca 服务器 → 添加服务器」粘贴另一台电脑的访问链接，核对 Orca Spatial 弹窗中的地址，再点「添加主机」。也可以用工作台工具栏的「远程主机 → 添加并连接」。

网页设置只列出当前标签的服务器。用工作台顶部的标签切换主机，后台主机会保持连接，星图汇总所有主机的智能体。主机按协议、主机名和端口区分，同一地址重新配对会更新原标签。

**Linux 无头服务器**。手动安装包自带 Orca Web，服务器只需提供 Orca 的 WebSocket 接口。使用该服务器生成的「Another device」访问链接，带路径前缀的 WSS 中转也能连接。SSH 别名只能用于登录服务器，不能填在配对框里。

## 构建与运行

需要 JDK 17+ 和 Android SDK。

```bash
./gradlew testDebugUnitTest assembleDebug assembleRelease
node --test tools/bridge-tests/     # 桥脚本的测试（零依赖；CI 用 Node 22）
```

Release 构建开启了 R8，产物未签名。推送到 `main` 和每个 pull request 时，CI（`.github/workflows/ci.yml`）会跑同样的命令。

**手动安装统一使用 `dist/OrcaSpatial.apk`**（星空图标，包名 `io.github.zhjiang22.orcaspatial`）。运行 `tools/build_apk.sh` 会构建 Release、签名并更新这个文件。需要 Android SDK Build Tools 35.0.0 和本机私有文件 `~/.config/orca-spatial/keystore.env`，其中用 shell 变量设置 `KEYSTORE_PATH`、`KEY_ALIAS`、`STORE_PASS` 和 `KEY_PASS`。请沿用原签名密钥，密钥和配置都放在仓库外。

打包脚本从本机 Orca.app 的 `Contents/Resources/app.asar.unpacked/out/renderer` 读取 `.orca-web-client-files.json`，只复制清单列出的浏览器资源。其他环境把 `ORCA_WEB_DIR` 指向同样的目录。内置客户端随 APK 更新。直接运行 Gradle 且没有这份资源时（包括默认 CI 和 VibeLab 构建），仍需要服务器提供 Orca Web。

白底双窗口图标的旧包使用不同的应用 ID，安装新版后可单独移除。Debug APK 仅用于开发测试。没有电脑可配对时，在连接页点「用示例智能体预览」即可体验星图。

## 文档

- [设计说明](docs/orca-spatial-design.md)：布局、交互、注意力阶梯、架构、安全、测试与已知限制
- [开发说明](AGENTS.md)：项目规则、端到端测试、验证与无障碍审计
- [本轮 MR 修复与验收](docs/mr-fixes-2026-12-12.md) · [模拟器前后对比](docs/evidence/mr-2026-12-12/index.html)
- [前期 MR 交互评审](docs/review-2026-12-08-mr-interactions.md)

## 状态

已在 PICO OS 6.3 模拟器上验证（单元测试、桥脚本测试、端到端测试、无障碍审计，Debug 和 Release 构建）。帧率、空间音频、手势手感和手柄震动还需要真机验证。应用 ID 是 `io.github.zhjiang22.orcaspatial`。

## 许可

[MIT](LICENSE)，与 Orca 相同。
