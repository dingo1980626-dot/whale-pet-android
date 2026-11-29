# 鲸鲸桌宠（Android 悬浮窗）

一只浮在所有 App 上面的鲸鲸，盯着 DSH Go 的对话状态：干活时想事情，干完冒气泡 + 通知，闲着自己游。

- 包名：`com.dsh.whalepet`　最低 API 23　targetSdk 29
- 产物：`鲸鲸桌宠-<版本>.apk`（放在 `/sdcard/Download/DSH-Go/`）
- 直接下载：[![最新版](https://img.shields.io/github/v/release/dingo1980626-dot/whale-pet-android?label=APK)](https://github.com/dingo1980626-dot/whale-pet-android/releases/latest)
- 构建：`bash build.sh`（javac → r8/d8 → aapt → zipalign → apksigner，keystore 首次自动生成）

## 结构

| 文件 | 作用 |
|---|---|
| `MainActivity.java` | 控制台：悬浮权限、放出来/收起来、大小（小/标准/大/更大）、完工提醒开关、当前状态 |
| `PetService.java` | 前台服务：悬浮窗、巡游、抓取/拖动、状态轮询、气泡与通知 |
| `PetView.java` | 画帧；换动作时 150 ms 交叉淡入 |
| `PetState.java` | 状态模型（`idle` / `working` / `waiting` / `done` / `error`） |
| `StateClient.java` | 轮询 `127.0.0.1:8778/state`，退回 `8777`，再退回本地文件 |
| `Diag.java` | 每 5 秒把最近 60 次轮询写到 `Download/DSH-Go/whale-diag.txt` |
| `assets/{idle,walk,thinking,sleep}/` | 从网页版 3D 鲸鱼离线软件光栅出来的逐帧（100 ms/帧） |

## 状态协议

引擎里的 `local-whale-state` 插件（`~/.dsh/dsh-go/plugins/local-whale-state`）把当前对话状态暴露成 HTTP：

```json
{"v":3,"phase":"working","title":"会话标题","detail":"跑命令","at":1795666896,
 "turnMs":61000,"today":{"runs":7,"errors":1,"longestMs":740000},"served":42,"lastClientAt":1795666896123}
```

`turnMs` 是这一轮已跑多久（不在跑时为上一轮时长），`today` 是当天轮数/出错数/最长一轮。
App 会向 8777 和 8778 都发请求，取 `v` 更大的那个（同版本优先 8777）。

阶段判定（以对话日志为准，不看 API 用量）：

- 最后一条事件是 `turn/end` → 安静 20 秒内 `done`（原因 error/aborted 则是 `error`），之后 `idle`
- 否则：5 秒内有写入 → `working`；这一轮还没结束但暂时没写（长思考）→ 仍 `working`，**绝不报完工**
- 连续 6 分钟没有任何切换 → App 强制回 `idle`

端口：插件用 `8777`；临时守护进程用 `8778`（`WHALE_STATE_PORT` 可改）。App 先连 8778 再退回 8777。
引擎重启后插件自身就会带新逻辑跑在 8777，那时守护进程可以停掉。

## 运动模型

- 位置用浮点 + smoothstep 时间插值，弧线按可用空间收幅（不硬夹边界）
- 游泳强度 `intensity` 指数衰减，起伏/侧倾/帧率都跟着淡出，到站不硬停
- 到站留 280 ms 余速滑行，松手有惯性与 420 ms 回弹
- 抓起来：整只转 180°（翻肚皮）+ 8.5 Hz 挣扎抖动，拖动带 0.6 滞后
- 帧推进是 40 ms 固定定时器 + 只增不减的帧时钟，帧间隔开播时定死
- 上下起伏只走窗口位置一层，`translationY` 恒为 0（两层叠加会垂直抽动）
- 巡游：左右边交替，游两趟趴 14–26 秒；干活退到最近的边守着；等确认凑到输入框上方
- 贴边时自动降到 45% 透明度，不挡内容
- 22:00–08:00 免打扰：只冒气泡，不发通知

## 交互

| 手势 | 行为 |
|---|---|
| 点击 | 冒气泡报当前状态 + 打开 DSH Go |
| 双击 | 换大小（80/96/120/144 dp） |
| 拖动 | 抓起（翻肚皮、挣扎）、惯性滑动、回弹、记住落点 |
| 长按 0.7 s | 拉出菜单：打开 DSH Go / 换大小 / 只在有事时出现 / 收起（顶部一行显示今天轮数、最长一轮、出错次数） |

## 已知限制

- 只在 Android 上；没有 iOS 版本
- 状态粒度到「这一轮在不在跑」，不到「第几步」
- 悬浮窗需要「显示在其他应用上层」权限；隐藏后要回桌面点图标

## 出处与作者

用途：**安卓设备上的 DSH Go 联动桌宠**——读 DSH Go 引擎的会话状态，以悬浮桌宠的形式陪跑。

- DSH Go 仓库：[ccch1mneyyy/dsh-Go](https://github.com/ccch1mneyyy/dsh-Go)
- DSH Go 作者 ccch1mneyyy：https://space.bilibili.com/139041753
- 模型作者 猫伊cat：https://space.bilibili.com/167311
- 原插件作者 稽子awa：https://space.bilibili.com/199839784
- APP 作者：不要迷恋哥，哥只是一个传说
