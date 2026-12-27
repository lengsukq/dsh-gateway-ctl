# 任务进度与会话通知

这个功能由两部分组成：

- DSH Host 插件只读地观察当前 DSH 进程里的顶层会话，生成紧凑的任务快照与通知事件。
- 网关保存事件并提供 Cookie 鉴权的 SSE 流；`apps/android/` 的原生 WebView App 在后台维持这条流并发出 Android 通知。

Web UI（DSH Web 里的「任务」Tab）和 Android App 读取的是同一份事实；App 的会话界面直接复用 DSH Web，不在原生侧复制一套会话 UI。

## 触发规则

数据来源是 DSH 官方 Host 服务：`agents`、`agent/status`、`session/event`、`sessionController.state()`、`sessionTitle` 和 `workingDirectory`。插件只跟踪顶层普通会话，忽略 `origin=subagent` 与 `origin=side`；不读取 Prompt、工具参数/输出或模型文本。

- `needs_input`：`pendingInput` 从空变为非空时发一次，`approval` / `question` / `other` 会写进 `pendingKinds`。同一待处理期间不重复发；清空后再出现会重新发。
- `session_finished`：Agent 从 `running` 转为 `idle`，且已观察到对应的 `turn/end` 时发一次。`completed`、`error`、`max_tokens`、`blocked`、`interrupted` 会写入 `outcome`；用户主动 `aborted` 不发通知。
- `running` 时只更新任务快照（轮次、步骤、当前工具），不把每条进度都变成系统通知。
- 插件刚启动/热重载时，先记录基线，不补发历史；之后观察到的事件才会通知。
- 每一条事件的 `eventId` 在重试中保持不变。网关按 `eventId` 幂等去重，事件游标 `seq` 由网关分配。
- 未送达的事件会落在 `~/.dsh/gateway/notify-outbox.json`（0600、最多 100 条、最长 1 小时），网关恢复后重试。

## 数据契约

任务快照（`GET /api/gw/activity` 的 `tasks` 和 `/__gw/notify/snapshot` 的 `tasks`）：

```text
sessionId, title, workspace, state(running|needs_input|completed|failed|stopped),
pendingKinds, turn, step, tool, startedAt, updatedAt, outcome, finishedAt,
lastReply  # 最近一条可见 assistant 文本，最多 320 字；没有时为 null
```

任务快照包含当前会话，以及最近 24 小时内的已结束任务（最多 24 个）；这份历史写在网关目录的 `notify-tasks.json`，DSH/插件重启后仍会显示在任务概览中。

通知事件：

```json
{
  "seq": 42,
  "eventId": "ntf_...",
  "kind": "needs_input",
  "pendingKinds": ["approval"],
  "sessionId": "…",
  "sessionTitle": "…",
  "workspace": "…",
  "summary": "等待你批准操作",
  "createdAt": "2026-12-27T09:30:00.000Z"
}
```

`session_finished` 带 `outcome` 和本轮最后一条可见回复 `lastReply`（最多 320 字），没有 `pendingKinds`。`lastReply` 只来自 assistant 的 `text` 块，不包含 reasoning、Prompt、工具参数或工具输出。

## 网关接口

| 请求 | 鉴权 | 说明 |
|---|---|---|
| `POST /__gw/notify/publish` | 回环 + `x-gw-admin`（只给 Host 插件） | 提交任务快照与事件，分配 `seq`，推送在线 SSE |
| `GET /__gw/notify/snapshot` | 有效 `gw_session` / `gw_device` Cookie | `latestSeq`、最近 20 条事件、当前任务快照与新鲜度 |
| `GET /__gw/notify/stream?after=<seq>` | 同上 | `text/event-stream`；先重放游标之后的事件，再实时推送，15 秒心跳 |
| `GET /api/gw/status`、`GET /api/gw/activity` | 设备凭证只读新增；其他 `/api/gw/*` 仍要口令会话 | WebView 里用设备 Cookie 登录时也能看到任务页 |

`after` 省略时从当前 `latestSeq` 开始。事件保留窗口是 500 条/7 天；如果 `after` 早于保留窗口，或大于当前 `latestSeq`（例如事件库被替换/重建），流会发一个 `resync` 事件并关闭，客户端应重新读取 snapshot 的 `latestSeq` 再连接。SSE 的 `id` 是 `seq`。

已撤销/过期的会话或设备会被主动断开：每次撤销、口令修改或密钥轮换后立即复核，流本身也每 30 秒复核一次。`/__gw/notify/*` 不新增长期 Bearer token，`x-gw-admin` 仍只限回环使用。

## Android App

`apps/android/` 是原生 Kotlin/AndroidX 工程，最低 Android 8（API 26），目标 SDK 36，编译 SDK 37.2。应用只做三件事：提供 WebView 壳、配对/登录、维持后台通知连接。

构建（本机已经配置好 JDK 17、Android SDK 与外部盘 Gradle 缓存）：

```bash
cd apps/android
./gradlew :app:testDebugUnitTest :app:assembleDebug
# APK: apps/android/app/build/outputs/apk/debug/app-debug.apk

./gradlew :app:assembleRelease
# APK: apps/android/app/build/outputs/apk/release/app-release.apk
```

Release 构建读取未入库的 `apps/android/keystore.properties`（`storeFile`、`storePassword`、`keyAlias`、`keyPassword`）；仓库不保存私钥和口令。缺少该文件时 Debug 仍可构建，但 Release 不会自动签名。

使用：

1. 在电脑端网关面板生成二维码；APP 首屏点「扫描配对二维码」，或者把完整的 `https://<gateway>/__gw/pair?t=...` 链接粘贴到地址框并点「打开网关登录页」。
2. 配对完成后 App 自动读取 WebView 的 `gw_session` / `gw_device` Cookie（只保存这两个网关凭证，Android Keystore AES-GCM 加密）。
3. 菜单 →「开启后台通知」→ 允许系统通知权限。服务启动后会先取 snapshot 的 `latestSeq` 作为基线，再从 SSE 接收新事件。
4. 通知会带 `sessionId`。App 已打开且 WebView 已就绪时调用 `window.__dshGatewayOpenSession(sessionId)`；冷启动或页面未就绪时先记下 `pendingSessionId`，页面加载完成后同样调用，`?dsh_session=<id>` 作为兜底。

实现约束：

- 通知连接使用 Android `specialUse` 前台服务 + OkHttp SSE，不依赖 WebView 的页面定时器，也不使用 FCM。持续通知会显示在系统通知栏。
- 前台服务在用户手动开启后运行；设备重启、强制停止或系统/厂商清理后不会自动恢复，重新打开 App 或点「重试通知连接」后会从保存的游标补收。
- 收到 401/403 会停止服务并在 App 内提示重新登录；404 表示网关插件过旧。`resync` 会重新取 snapshot。
- 通知锁屏文案只显示通用提醒；解锁后才显示会话标题、状态和 `lastReply` 回复摘要。没有回复摘要时，正文仍使用状态摘要。
- 通知大图标使用鲸鱼娘 logo；展开态用 `BigTextStyle` 展示状态、完整回复摘要、工作区和“打开会话/打开并处理”按钮。Android 的长按菜单由系统控制，应用无法自定义；完整信息通过下拉展开通知查看。
- `http://` 与 `https://` 网关地址都支持；公网 HTTP 会明文传输登录 Cookie，App 会给出非阻断提示并推荐 HTTPS。跨站链接交给系统浏览器。
- `POST_NOTIFICATIONS` 被拒绝时 WebView 仍可使用，只是系统通知不可见；可以在系统通知设置里补授权后重试。

鲸鱼娘品牌图源文件在 `apps/android/design/whale-girl.svg`；APK 图标、连接页、DSH Web 网关入口/任务概览和网关口令登录页共用这一形象（Android 图标是它的 VectorDrawable 版本）。

## 深链与会话 UI

DSH Web 的客户端服务 `uiWorkspace.openSession(sessionId)` 会选中会话并把主面板切到会话界面。`lib/client.js`：

- 加载时消费 `?dsh_session=<id>` 并清理 URL；
- 暴露 `window.__dshGatewayOpenSession(sessionId)` 给 WebView；
- 任务列表和最近通知行点击都走同一个入口。

## 不在首版范围

- 没有 iOS/桌面客户端。iOS 需要另做 WKWebView 壳，并单独设计 APNs/后台刷新，不能把 Android 的前台服务方案直接搬过去。
- 没有浏览器系统通知；Web UI 只做任务/通知列表和徽标。
- 不覆盖 ACP/Codex 等外部工作区事件，只覆盖 DSH 原生顶层会话。
- 不把通知发送到第三方云或 FCM；数据只经过你自己的网关。
