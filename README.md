# 鲸鲸桌宠（Android 悬浮窗）

一只浮在所有 App 上面的鲸鲸，盯着 **DSH Go** 的对话状态：干活时想事情，干完冒气泡＋通知，等你点确认时翻肚皮，闲着自己游。

![姿态预览](docs/preview.png)

- 包名 `com.dsh.whalepet`　最低 API 23　targetSdk 29　当前版本 **6.7**（versionCode 53）
- 下载：[![最新 APK](https://img.shields.io/github/v/release/dingo1980626-dot/whale-pet-android?label=APK)](https://github.com/dingo1980626-dot/whale-pet-android/releases/latest)
- 纯 Java + 原生 View，**零第三方依赖**，APK 约 1.4 MB，不联网（只访问 `127.0.0.1`）

## 姿态

| 场景 | 姿态 | 行为 |
|---|---|---|
| 空闲 | 游动 | 左右边交替巡游，游两趟趴 14–26 秒 |
| DSH Go 在跑对话 | 思考 | 退到最近的边守着，不打扰内容 |
| 等你点确认 | 翻肚皮 | 原地翻过去，表示卡在审批 |
| 输入法弹出 | 翻肚皮躺平 | 位置和帧完全静止（**仍可拖动**，见下） |
| 出错 | 睡觉 | 冒 `Zzz` |
| 干完一轮 | —— | 气泡 + 通知（22:00–08:00 只冒泡不响） |

## 安装与权限

下载 APK 直接覆盖安装。首次打开是引导页，逐项授权：

| 引导项 | 作用 | 不给会怎样 |
|---|---|---|
| ① 悬浮显示 | 「显示在其他应用上层」 | 看不见它 |
| ② 通知提醒 | 完工 / 出错响一声（可选） | 只能靠气泡 |
| ③ 键盘识别 | 无障碍服务，判断输入法是否弹出（可选） | 键盘挡住时不会翻肚皮 |

三项都**随时可点**——已经「已就绪」也照样能点进去复核或撤销，不会锁死。

## 交互

| 手势 | 平时 | 键盘弹出（翻肚皮） |
|---|---|---|
| 单击 | 冒气泡报当前状态 + 打开 DSH Go | 只冒气泡「我躺平着呢，别戳」，不跳 App |
| 双击 | 换大小（80 / 96 / 120 / 144 dp） | 同样能换 |
| 拖动 | 抓起、挣扎、惯性滑行、记住落点 | **能拖**，松手就地翻回肚皮朝天躺好，不滑行 |
| 长按 0.7 s | 菜单：打开 DSH Go / 大小滑杆 / 只在有事时出现 / 复位 / 收起 | 同样能弹，复位照常可用 |

菜单顶部一行显示今天跑了几轮、最长一轮多久、出错几次。
贴边时自动降到 45% 透明度，不挡阅读。

## 控制台设置

- **大小**：滑杆 1–144 dp 精调（双击只是在这四档之间循环）
- **只在有事时出现**：闲着隐身，干活/完工/出错才冒头
- **完工提醒**：通知栏声音＋震动
- **键盘弹出时不移动**：关掉后键盘弹出也不会翻肚皮

## 状态来源

引擎里的 `local-whale-state` 插件（`~/.dsh/dsh-go/plugins/local-whale-state`）把当前对话状态开成 HTTP，App 每 700 ms 拉一次：

```json
{"v":3,"phase":"working","title":"会话标题","detail":"跑命令","at":1795666896,
 "turnMs":61000,"today":{"runs":7,"errors":1,"longestMs":740000},
 "served":42,"lastClientAt":1795666896123}
```

`turnMs` 是这一轮已经跑了多久（不在跑时是上一轮时长），`today` 是当天轮数 / 出错数 / 最长一轮。

**判定规则**（以对话日志为准，不看 API 用量）：

- 最后一条事件是 `turn/end` → 20 秒内 `done`（`error` / `aborted` 收尾则是 `error`），之后回 `idle`
- 否则：5 秒内有写入 → `working`；这一轮没结束但暂时没写（长思考）→ **仍然是 `working`，绝不误报完工**
- 连续 15 分钟没有任何事件（引擎大概崩了）→ 回 `idle`
- `approval/asked` → `waiting`，`approval/decided` → 回到 `working`

端口：插件用 **8777**；`state-server.mjs` 那个临时守护进程用 **8778**。App 两个都问，取 `"v"` 更大的响应（同版本优先 8777）。都拿不到时退回本地 `whale-state.json`。

## 构建

不需要 Gradle：

```bash
bash build.sh
# aapt 生成 R.java + 打资源 → javac --release 8 → r8/D8 出 dex
# → 塞进 APK → zipalign → apksigner（whale.keystore 首次自动生成）
```

依赖：`/usr/lib/android-sdk`（build-tools 29.0.3 + platforms/android-29.jar）、`/tmp/r8.jar`。

## 目录

| 文件 | 作用 |
|---|---|
| `MainActivity.java` | 引导页 + 控制台：权限三件套、放出来/收起来、大小、三个开关、出处页 |
| `PetService.java` | 前台服务：悬浮窗、姿态状态机、巡游、拖动、气泡、通知、菜单 |
| `PetView.java` | 逐帧绘制；换动作时 150 ms 交叉淡入 |
| `PetState.java` | 状态模型 `idle` / `working` / `waiting` / `done` / `error` |
| `StateClient.java` | 拉 8777 / 8778，取版本高的；退回本地文件 |
| `ImeWatcher.java` | 键盘信号：IME 窗口、可编辑焦点、窗口高度被挤压 |
| `WhaleAccessibilityService.java` | 无障碍服务，提供上面那三路信号 |
| `BootReceiver.java` | 开机自恢复 |
| `Diag.java` | 每 5 秒把最近 60 次轮询写进 `Download/DSH-Go/whale-diag.txt` |
| `assets/{idle,walk,thinking,sleep}/` | 24 / 36 / 24 / 20 帧，从网页版 3D 鲸鱼离线软件光栅而来，100 ms/帧 |

## 排障

姿势卡住、该动不动、该躺不躺，先看 `Download/DSH-Go/whale-diag.txt`：里面每次轮询都记了 `phase`、当前 `anim`、`pose`（0 空闲 / 2 躺平 / 3 被抓 / 1 游动）、键盘信号和坐标。`pose=2` 时坐标本来就不该变。

实在卡住：长按 → **复位**。

## 已知限制

- 只有 Android；没有 iOS 版本
- 状态粒度到「这一轮在不在跑」，不到「第几步」
- 与输入法窗口重叠的那块屏幕触摸归输入法，鲸鲸在下面拖不到
- 通知只能跳回 App 首页，没有会话级深链
- 悬浮窗被系统或用户收起后，要回桌面点图标重新放出来

## 出处与作者

- DSH Go 仓库：[ccch1mneyyy/dsh-Go](https://github.com/ccch1mneyyy/dsh-Go)
- DSH Go 作者 ccch1mneyyy：https://space.bilibili.com/39041753
- 模型作者 猫伊cat：https://space.bilibili.com/167311
- 原网页插件作者 稽子awa：https://space.bilibili.com/199839784
- APP 作者：不要迷恋哥，哥只是一个传说

版本历史见 [CHANGELOG.md](CHANGELOG.md)。
