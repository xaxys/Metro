# Metro

[English](README.md) | [中文](README_zh.md)

一款简单、原版友好的 Minecraft Bukkit / Spigot / Paper 矿车地铁插件（支持 **Minecraft 1.11.2 至 26.x**）。

Metro v2.0 坚持低学习成本与原版铁轨体验：在铁轨上方放置一块告示牌即可建站，右键选择目的地并发车，上车即走。它**不是**重型列车模拟器（不包含时刻表、调度中心、自动寻路或多节编组列车）。

## 目录

1. [简介与特性](#1-简介与特性)
2. [快速上手与双向 / 多站台车站指南](#2-快速上手与双向--多站台车站指南)
3. [路由器指南（`[Metro:router]`）](#3-路由器指南metrorouter)
4. [完整命令参考与 Tab 补全](#4-完整命令参考与-tab-补全)
5. [权限参考](#5-权限参考)
6. [存储后端与 Bubbler 集成](#6-存储后端与-bubbler-集成)
7. [旧版数据迁移指南（v1.1.x - v1.4.4）](#7-旧版数据迁移指南v11x---v144)
8. [配置与多语言（i18n）](#8-配置与多语言i18n)
9. [第三方插件联动](#9-第三方插件联动)
10. [可选计费、玻璃屏蔽门（`[Metro:gate]`）与红石信号（`[Metro:signal]`）](#10-可选计费玻璃屏蔽门metrogate与红石信号metrosignal)
11. [从源码构建](#11-从源码构建)

---

## 1. 简介与特性

- **广泛的版本兼容（MC 1.11.2 - 26.x）**：单 JAR **Java 8+ 字节码**（`options.release = 8`）覆盖全版本；1.11.2 - 1.12.x 扁平化前方块元数据（`v1_12`）、1.20+ 告示牌 API（`v1_20`：`SignSide`、打蜡防编辑、悬挂告示牌、`PlayerSignOpenEvent`）、Spigot 1.21.6+ 原生 Dialog（`v1_21_6_spigot`）与 Paper 1.21.7+ 原生 Dialog（纯反射与缓存 `MethodHandle`）均在运行时能力探测通过后按需加载。全面使用按版本适配的命名空间音效键与计分板标签（不依赖 `Sound` 枚举常量，不依赖 `PersistentDataContainer`）。
- **轻量、零 Shade 打包**：插件 JAR 内不打入任何臃肿依赖。默认复用服务端自带的 SQLite JDBC 驱动，或使用纯 Java 实现的 Bitcask WAL 存储引擎。
- **双向与多站台车站**：同时支持经典单轨站点、复线上行（`+`）/ 下行（`-`）双站台、按站名自动挂载多站台、终点站自动「仅限下车」站台，以及**复线双向环线**。
- **按线路隔离的智能路由器**：每个 `[Metro:router]` 告示牌支持 2 条规则、新增开放式末尾范围（如 `9-`）、临近道岔 1-2 格即时切换，并在插入或删除站点时自动平移站点序号。
- **可靠的矿车物理与防破坏保护**：3D 扫掠体素检测（高速不漏站、不漏路由）、只读加速前瞻、空闲矿车超时清理、卡滞与区域边界看门狗，以及针对地铁告示牌、支撑方块和铁轨的防破坏 / 防爆炸 / 防活塞 / 防流体保护。
- **交互式 `/metro` 管理面板**：玩家输入 `/metro` 或 `/metro admin` 即可打开交互式线路浏览与管理面板（`/metro help` 始终打印文本命令帮助）。支持在 MC 1.21.7+ Paper / 1.21.6+ Spigot 上自动使用原生 Dialog 表单与滑块，在 MC 1.11.2 - 1.21.5 或基岩版/Geyser 环境下无缝使用通用箱子 GUI，并逐项做权限校验与移除线路二次确认。
- **线路归属防劫持、协管与全额收益票价**：防止他人随意篡改已有线路的归属保护、可选的建线/建站/建路由费用与数量配额、Residence `metro-admin` 领地委派及内置 `/metro trust` / `/metro untrust` 协管机制，以及可选的按线路独立定价与 100% 创建者车费全额收益（`/metro fare`，零抽成）。
- **按玩家客户端语言动态本地化**：内置 `en_us` 与 `zh_cn`，自动识别每位玩家的 Minecraft 客户端语言，支持管理员自由扩展自定义语言文件（仅本地化提示消息与日志，世界告示牌与实体/物品 NBT 固定保持英文）。
- **丰富的可选第三方联动**：线程安全的 PlaceholderAPI（共 17 个变量）、Residence、WorldGuard 7、GriefPrevention、Towny、Lands、PlotSquared、CoreProtect 与 WorldEdit / FastAsyncWorldEdit。
- **可选轻玩法扩展**：按次或按站距的乘车计费（优先 Vault 经济，自动回退原版实物物品，发车失败自动全额退费）、站台侧 `[Metro:gate]` 大面积滑动玻璃屏蔽门（含防破坏与崩溃自愈）、轨道侧 `[Metro:door]` 手动开关门牌，以及纯原版红石拉杆信号 `[Metro:signal]`。

---

## 2. 快速上手与双向 / 多站台车站指南

### 2.0 各类告示牌写法速查（全部 5 种告示牌）

所有 Metro 告示牌均需使用**墙上告示牌**（MC 1.20+ 且开启 `sign.allow-hanging-signs: true` 时也支持**悬挂告示牌**），并写在告示牌**正面**。第 1 行标识头均不区分大小写。

| 告示牌类型 | 放置位置 | 第 1 行 | 第 2 行 | 第 3 行 | 第 4 行 |
|---|---|---|---|---|---|
| **车站 / 站台牌** | 铁轨正上方 1 格 | `[Metro]` | `<线路名>` | `[序号]<N\|S\|E\|W>[+\|-]` | `<站点名>` |
| **路由器牌** | 道岔普通 `RAIL` 下方 2 格并向来车方向偏 1 格，正面迎向来车 | `[Metro:router]` | `<线路名>` | `<规则 1>`（可选） | `<规则 2>`（可选） |
| **屏蔽门闸机牌**（需开启 `psd.enabled`） | 站台侧门框上（紧邻玻璃门），距 `[Metro]` 牌 `gate-search-radius` 格内 | `[Metro:gate]` | （可选）`<线路名>` | （可选）`<站点名 或 #序号>` | （可选）`+\|-\|P<n>` |
| **屏蔽门手动开关牌**（需开启 `psd.enabled`） | 轨道侧或站台侧门框上（紧邻玻璃门） | `[Metro:door]` | （留空） | （留空） | （留空） |
| **红石信号牌**（需开启 `psd.enabled`） | 贴在红石灯或带拉杆/红石粉/红石火把/中继器的方块上，距 `[Metro]` 牌 `signal-search-radius` 格内 | `[Metro:signal]` | （可选）`<线路名>` | （可选）`<站点名 或 #序号>` | （可选）`+\|-\|P<n>` |

可直接抄写的常见示例：

```text
经典单轨站台：        复线上行站台：         路由器：               自动闸机牌(只写1行)：  手动开关门牌：         自动信号牌(只写1行)：
[Metro]              [Metro]              [Metro:router]       [Metro:gate]         [Metro:door]         [Metro:signal]
1号线                1号线                 1号线
0E                   1E+                  1-3,9-SW
西门                 中央大街              SE
```

> **小提示**：`[Metro:gate]` 与 `[Metro:signal]` 在无歧义时**只需写第 1 行**，第 2-4 行全部留空即可自动绑定搜索半径内最近的站台；仅当附近存在等距站台或需要显式指定某条线路/站点/站台时才需补充第 2-4 行（注意：经典单轨或旧版迁移的 `BOTH` 双向站台，第 4 行请**留空或写 `P1`**，不要写 `+` 或 `-`）。

### 2.1 创建车站与站台（`[Metro]`）

在**铁轨正上方 1 格**放置一块**墙上告示牌**（在 MC 1.20+ 且 `sign.allow-hanging-signs: true` 时也支持**悬挂告示牌**）。在 MC 1.20+ 上请务必编辑告示牌的**正面**；创建成功后，Metro 会自动为告示牌打蜡（当 `sign.wax-signs: true` 时）并阻止对正反两面的直接编辑。

```text
[Metro]
<线路名>
[序号]<N|S|E|W>[+|-]
<站点名>
```

| 告示牌行 | 含义 | 规则说明 |
|---|---|---|
| 第 1 行 | 标识头 | `[Metro]`（不区分大小写）。 |
| 第 2 行 | 线路名 | 1-32 个字符，仅允许字母（含中文/CJK）、数字、`_` 和 `-`，不能包含空格、`.` 或 `*`。按忽略大小写去重。若线路不存在则自动创建，并将创建者记为该线路的 `creator`（用于 `metro.own.*` 权限）。 |
| 第 3 行 | 站台代码 | `[<序号>]<方向>[<运行方向>]`：可选的从 0 开始的站点序号、四个主发车方向之一（`N`、`S`、`E`、`W`，不区分大小写），以及可选运行方向后缀（留空 = 双向 `BOTH`，`+` = 上行 `FORWARD`，`-` = 下行 `BACKWARD`）。 |
| 第 4 行 | 站点名 | 去除首尾空白后 1-32 个非控制字符，允许包含空格（如 `Central Street`）。同一线路内按精确匹配唯一。 |

创建站台告示牌时的行为：

- **线路上尚无同名站点**：
  - 若填写了 `<序号>`，则将新站点插入到 `<序号>` 位置（超出 `[0, n]` 时自动裁剪并提示警告），后续站点序号及该线路全部路由器规则会自动后移。
  - 若省略 `<序号>`（例如只写 `E` 或 `W-`），则将新站点追加到线路末尾。
- **线路上已存在同名站点**：
  - Metro 会**自动将该告示牌挂载为该站点的新站台**（`P2`、`P3` ...），不会改变任何站点序号或路由器规则。（若同时填写了与现有站号不同的序号，会提示保留原序号。）
- **渲染效果**（世界中的告示牌文字固定保持英文格式，不受 `messages/<locale>.yml` 影响）：

```text
[Metro]
Line1 [1+]
> East Park <
Central Street
```

### 2.2 经典单轨线路（`BOTH`）

在经典单轨线路中，第 3 行不加 `+` 或 `-`。方向字母表示驶向**更高序号站点**的方向；在 `NORMAL` 模式下选择更低序号的目的地时，Metro 会自动朝反方向发车。

```text
#0 号站：            #1 号站：            #2 号站：
[Metro]              [Metro]              [Metro]
Line1                Line1                Line1
0E                   1E                   2E
West Gate            Central Street       East Park
```

### 2.3 复线双向 / 多站台车站（`+` 与 `-`）

在贴近真实地铁的复线线路中，只需在上行轨道放置带 `+`（序号递增方向）的站台牌，并在下行轨道使用**相同站点名**放置带 `-`（序号递减方向）的站台牌：

```text
上行轨道 (+, 向东):
  [0E+ West Gate] ---------> [1E+ Central Street] ---------> [2E+ East Park] (仅限下车)

下行轨道 (-, 向西):
  [0W- West Gate] <--------- [1W- Central Street] <--------- [2W- East Park]
  (仅限下车)
```

`Central Street`（`#1` 号站）两侧站台示例：

```text
上行站台 (P1):                         下行站台 (P2):
[Metro]                                [Metro]
Line1                                  Line1
1E+                                    1W-
Central Street                         Central Street
```

（先放置 `1E+` 创建 `Central Street` 后，对侧站台也可以省略序号，直接写 `W-`。）

多站台核心特性：

- **站台独立选站**：每个站台独立保存自己当前选中的目的地。如果因删站或切换线路模式导致原目的地失效，会自动回退到首个有效候选站点。
- **终点站自动「仅限下车」**：当某个单向站台没有前方可选目的地时（例如普通线路的 `2E+` 或 `0W-`），插件会动态计算并在告示牌上固定显示英文 `[Arrival Only]`。点击该站台会以玩家客户端语言提示前往对侧站台乘车。后续若在线路末端继续延展 `#3` 号站，`2E+` 会自动恢复为可乘车站台，无需任何手动配置。
- **目标站任意站台均可停车**：一次行程以目标**站点**为终点，矿车经过该目标站所属的任意站台下方时都会平稳停车。

### 2.4 复线双向环线（`LOOP` + `+`/`-`）

使用 `/metro mode <线路> loop` 将线路切换为环线模式：

- **内环 / 上行轨道（`+`）**：候选目的地按 `i+1..n-1` 再绕回 `0..i-1` 循环，始终朝 `<方向>` 发车。
- **外环 / 下行轨道（`-`）**：候选目的地按 `i-1..0` 再绕回 `n-1..i+1` 循环，始终朝 `<方向>` 发车。
- 两条环形轨道可反方向不间断循环运行，不会出现任何「仅限下车」终点。

### 2.5 目的地顺序与发车方向对照表

设线路共有 `n` 个站点，当前站点序号为 `i`（站台永远不会将自身作为目的地）：

| 线路模式 | 双向 `BOTH`（无后缀） | 上行 `FORWARD`（`+`） | 下行 `BACKWARD`（`-`） |
|---|---|---|---|
| `NORMAL`（普通） | `i+1..n-1`，再 `i-1..0` | `i+1..n-1` | `i-1..0` |
| `ONEWAY`（单向） | `i+1..n-1` | `i+1..n-1` | 无（仅限下车） |
| `LOOP`（环线） | `i+1..n-1`，再 `0..i-1` | `i+1..n-1`，再 `0..i-1` | `i-1..0`，再 `n-1..i+1` |

- **发车方向规则**：
  - `FORWARD (+)` 与 `BACKWARD (-)`：始终沿站台配置的 `<方向>` 发车。
  - `LOOP` 模式下的 `BOTH`：始终沿 `<方向>` 发车。
  - `NORMAL` / `ONEWAY` 模式下的 `BOTH`：当 `目标序号 > 起点序号` 时沿 `<方向>` 发车，否则沿 `<方向>` 的反方向发车。

### 2.6 乘车操作与矿车生命周期

- **向后切换目的地**：**非潜行状态**下**手持任意物品**右键站台告示牌。
- **生成地铁矿车**：**空手**右键站台告示牌，或**潜行状态**下右键站台告示牌（潜行时即使手持物品也会直接发车，兼容 v1.x 习惯）。
- **上车出发**：进入生成的矿车即自动发车（也可在 `config.yml` 中开启 `cart.auto-board: true` 实现发车自动上车）。
- **到站与过站播报**：经过中间站和抵达终点站时各播报一次（可通过 `cart.announce-mode` 设为 `actionbar`、`title` 或 `none`），并播放提示音（`block.note_block.bell`）。
- **自动清理**：下车后立即结束行程并在下一 tick 移除矿车；长时间无人乘坐的等候矿车会在 `cart.idle-timeout-seconds`（默认 15 秒）后自动清理，绝不锁死站台。插件启动和区块加载时会自动清理孤立的 `metro_cart` 标记矿车，绝不干扰玩家原版矿车。
- **破坏与防护**：破坏地铁告示牌（或其附着的墙体方块，或悬挂告示牌正上方的支撑方块）需要 `metro.destroy` 权限并通过区域保护检查。破坏站点的最后一个站台会删除该站点；删除线路的最后一个站点会自动删除空线路并级联清理其全部路由器。爆炸、活塞与水流/岩浆均无法破坏受保护的地铁告示牌、支撑方块及站台/路由铁轨。

---

## 3. 路由器指南（`[Metro:router]`）

路由器会在地铁矿车接近道岔前（提前 1-2 格）即时切换普通 `RAIL`（铁轨）的连接方向，将矿车引导至对应目的地的分支线路。

### 3.1 放置几何位置

将一块**墙上告示牌**（或朝向为正东南西北的悬挂告示牌）放置在**目标道岔铁轨下方 2 格、并向来车方向偏移 1 格**的位置，且告示牌**正面朝向来车方向**。

- 道岔方块 `*` **必须**是普通铁轨 `RAIL`（不能是动力铁轨 `POWERED_RAIL`，因为只有普通铁轨能够拐弯切换）。
- 精确坐标公式：
  - `signPos = railPos + (0, -2, 0) + incomingFacing`
  - `railPos = signPos + (0, +2, 0) + signFacing.opposite()`

侧视图（矿车自左向右、朝**东**行驶，驶向位于 `(x, y, z)` 的道岔铁轨 `*`）：

```text
矿车行驶方向:     -----> (向东)

Y   (铁轨层):     =====*=====
Y-1 (路基层):     #####B#####
Y-2 (路由层):     ####<B#####

'=' = 动力铁轨或普通铁轨        '*' = 位于 (x, y, z) 的普通道岔铁轨 RAIL
'B' = '*' 正下方的实体方块      '<' = 位于 (x-1, y-2, z)、朝西(迎向来车)的墙上告示牌
```

- 只有正面迎向来车方向的路由器才会生效。可以在方块 `(x, y-2, z)` 的东、南、西、北四个侧面分别贴上不同的路由器牌，各自控制不同来车方向的道岔。
- 路由器告示牌朝向必须是正方向（`N`、`S`、`E`、`W`），斜向放置会被拒绝。

### 3.2 路由器告示牌格式

v2.0 路由器**按线路隔离**，最多支持 **2 条规则**：

```text
[Metro:router]
<线路名>
<规则 1>
<规则 2>
```

- **第 1 行**：`[Metro:router]`（不区分大小写）。
- **第 2 行**：`<线路名>`（必须是已存在的线路）。该路由器仅对属于 `<线路名>` 的地铁矿车生效，多条线路共轨通过同一道岔时互不干扰。
- **第 3-4 行**：最多 2 条路由规则（留空表示无规则）。自上而下依次匹配，**首条命中的规则生效**；若均未命中，则不改变铁轨形状。

### 3.3 规则语法与开放式末尾范围

每条非空规则的语法为：

```text
[目标列表]<方向>
```

- **`目标列表`**（可选，以英文逗号 `,` 分隔的从 0 开始站点序号）：
  - **精确序号**：`5`（匹配 `#5` 号站，`k >= 0`）。
  - **闭合区间**：`1-3`（匹配 `#1`、`#2`、`#3`，需满足 `0 <= a < b`）。
  - **开放式末尾范围（v2.0 新增）**：`9-`（匹配所有序号 `>= 9` 的站点）。**仅允许作为目标列表的最后一项**，例如 `1-3,5,7,9-SW`。
  - **通配 / 全部匹配**：省略目标列表（例如直接写 `SE`），表示匹配该线路的任意站点。告示牌上会渲染为 `[*]SE`（输入 `[*]SE` 同样被接受）。
- **`方向`**（不区分大小写，共支持 16 种代码）：

| 类别 | 代码 | 切换后的铁轨形状 |
|---|---|---|
| 直线 | `N`, `S` | `NORTH_SOUTH` |
| 直线 | `E`, `W` | `EAST_WEST` |
| 弯道 | `NE`, `NW`, `SE`, `SW` | `NORTH_EAST`, `NORTH_WEST`, `SOUTH_EAST`, `SOUTH_WEST` |
| 上坡 | `AN`, `AS`, `AE`, `AW` | `ASCENDING_NORTH`, `ASCENDING_SOUTH`, `ASCENDING_EAST`, `ASCENDING_WEST` |
| 下坡 | `DN`, `DS`, `DE`, `DW` | 自动映射为相反方向的上坡铁轨（例如 `DE` -> `ASCENDING_WEST`，`DN` -> `ASCENDING_SOUTH`） |

示例：

```text
[Metro:router]
Line1
1-3,5,7,9-SW
SE
```

- `Line1` 上前往 `#1`、`#2`、`#3`、`#5`、`#7` 以及 `#9` 及以上站点的矿车，会将道岔切换为 `SW`。
- `Line1` 上其余所有矿车，会将道岔切换为 `SE`（告示牌显示为 `[*]SE`）。

### 3.4 站点增删自动平移与安全前瞻

- **在 `k` 号位插入站点**：精确目标 `>= k` 自动 `+1`；闭合区间 `[a, b]` 在 `a >= k` 时平移为 `[a+1, b+1]`，在 `a < k <= b` 时扩展为 `[a, b+1]`；开放区间 `a-` 在 `k <= a` 时平移为 `(a+1)-`。
- **删除 `k` 号位站点**：移除精确目标 `k` 并将 `> k` 的目标 `-1`；闭合区间自动收缩或平移（宽度为 1 时折叠为精确值）；开放区间 `a-` 在 `k < a` 时平移为 `(a-1)-`。若一条带目标的规则所有目标都被删空，该行会变为**空规则**（绝不会误变为全匹配）。
- 受影响的路由器告示牌会自动刷新显示。
- **临近切换与只读加速前瞻**：道岔只在矿车距离 1-2 格时即时切换，不会提前十几格干扰其他列车；速度前瞻完全只读，在弯道、坡道、预测的路由转向、未充能动力铁轨（刹车轨）、未加载区块及终点站前会自动提前减速。

---

## 4. 完整命令参考与 Tab 补全

玩家输入 `/metro` 会打开交互式管理面板（在 `gui.enabled: true` 时）；控制台执行 `/metro`，或任何发送者输入 `/metro help`，都会打印本地化的文本命令帮助。

### 4.1 交互式管理面板（`/metro`、`/metro admin`）

- **`/metro`**：
  - 能够管理至少一条线路的玩家或拥有 `metro.admin` 的管理员会打开**可管理线路**面板（拥有 `metro.info` 时可一键切换至**全部线路**）。
  - 仅拥有 `metro.info` 的玩家会打开只读的**全部线路**浏览面板。
  - 控制台（或配置 `gui.enabled: false` 时）直接打印文本帮助。
- **`/metro admin`**：仅限玩家的快捷入口，直接打开管理面板（需可管理至少一条线路或拥有 `metro.admin`）。
- **`/metro help`**：无论玩家还是控制台，始终打印文本命令帮助。
- **渲染模式（`gui.mode`）**：
  - `auto`（默认）：在 MC `1.21.7+` Paper 优先使用原生 Dialog（纯反射与缓存 `MethodHandle`），在 MC `1.21.6+` Spigot 使用原生 Dialog（`v1_21_6_spigot`），在 MC `1.11.2 - 1.21.5`、基岩版/Geyser 或任意链接失败时无缝回退至通用箱子 GUI。
  - `chest`：在所有版本上强制使用通用箱子 GUI。
  - `dialog`：优先尝试原生 Dialog，不可用时自动回退箱子 GUI。
- **界面与安全保障**：
  - **线路列表**：分页展示模式、速度、生效票价、站点/站台/路由器数及 `[自有]`/`[协管]` 标识，支持在「可管理」与「全部线路」之间切换；拥有 `metro.config` 权限时还会显示**插件全局设置**入口。
  - **线路详情**：按 `PermissionService` 逐项控制交互权限，包括模式切换（循环或原生单选）、速度调整（`-0.1`/`+0.1` 或原生数值滑块）、票价配置（`-1`/`+1`/`恢复默认` 或原生文本框）、转移创建者（OP 可一键转为服务器公共线路）、刷新告示牌、分页站点详情、协管管理（点击移除 + 在线玩家快捷添加或原生文本框添加），以及移除线路 -> 二次确认界面。
  - **插件全局设置**（仅对持有 `metro.config` 权限的玩家显示并可修改）：内置**计费设置**、**矿车与通用**、**屏蔽门与创建**三分页，实时显示 Vault 可用状态与当前生效支付方式；保存后立即生效并保留注释同步写回 `config.yml`，无需重载插件。
  - 每次点击与提交都会重新校验权限；原生 Dialog 附带每玩家随机加密会话 Nonce 防伪造包，箱子 GUI 全量拦截点击与拖拽事件杜绝刷物品。可通过 `/metro debug compat` 查看当前激活的 GUI 后端。

### 4.2 命令列表

| 命令 | 说明 | 所需权限 |
|---|---|---|
| `/metro` | 打开交互式管理面板（或只读浏览面板）；控制台或关闭 GUI 时输出帮助。 | 可管理 >= 1 条线路、`metro.admin` 或 `metro.info` |
| `/metro admin` | 玩家快捷入口，直接打开管理面板。 | 可管理 >= 1 条线路或 `metro.admin` |
| `/metro help` | 始终打印本地化命令帮助列表。 | 任意发送者 |
| `/metro list [own]` | 列出全部线路（加 `own` 仅列出你可管理的线路），并标注 `[自有]`/`[协管]`、模式、速度与数量统计。 | `metro.info`（`own` 可仅凭线路管理权使用） |
| `/metro info <线路> [verbose]` | 查看线路的站点、站台（`P1`、`P2` ...）及当前目的地。加 `verbose` 可查看各站台坐标与全部路由器（`R1`、`R2` ...）及规则。 | `metro.info`（加 `verbose` 另需 `metro.info.verbose`） |
| `/metro mode <线路> [normal\|loop\|oneway]` | 查看线路当前模式，或修改模式并自动刷新受影响的站台牌。 | 查看：`metro.info` 或对应 `mode` 权限；修改：`metro.mode` / `metro.mode.<线路>` / `metro.edit.<线路>` / `metro.own.mode`（线路归属方） |
| `/metro speed <线路> [速度]` | 查看线路当前速度，或修改巡航速度（范围 `0.1` .. `cart.max-speed`）。 | 查看：`metro.info` 或对应 `speed` 权限；修改：`metro.speed` / `metro.speed.<线路>` / `metro.edit.<线路>` / `metro.own.speed`（线路归属方） |
| `/metro fare <线路> [票价\|default]` | 查看或设置线路自定义票价（普通非负小数，最多 4 位小数）或恢复 `default` 默认票价。 | 查看：`metro.info` 或 `fare` 权限；改价：`metro.fare` / `metro.fare.<线路>` / `metro.edit.<线路>` / 归属方持 `metro.own.fare` 或开启 `fare.allow-owner-pricing`。 |
| `/metro owner <线路> [玩家\|server]` | 查看线路当前创建者，将 `creator` 转移给指定玩家（在线、曾登录过的离线玩家或 UUID），或由 OP 转移为 `server`（无创建者即公共线路，车费始终归服务器），同时保持现有协管与管理员权限不变。 | 查看：`metro.info` 或 `owner` 权限；玩家互转：`metro.owner` / `metro.owner.<线路>` / `metro.edit.<线路>` / 当前创建者持 `metro.own.owner`；转给 `server` 或从 `server` 转出仅限 `metro.owner` / `metro.owner.<线路>` / `metro.edit.<线路>`。 |
| `/metro trust <线路> <玩家>` | 将在线玩家、曾登录过的离线玩家或 UUID 添加为该线路协管。 | `metro.trust` / `metro.trust.<线路>` / `metro.edit.<线路>` / 创建者或 Residence 委派管理员持 `metro.own.trust` |
| `/metro untrust <线路> <玩家>` | 从该线路移除指定协管玩家。 | 同 `/metro trust` |
| `/metro update [线路] [verbose]` | 非破坏性地校验并刷新告示牌。省略 `<线路>` 更新全部线路；`/metro update verbose` 更新全部线路并输出明细（除非存在名为 `verbose` 的线路）。 | 全部线路：`metro.update`；单条线路：`metro.update` / `metro.update.<线路>` / `metro.edit.<线路>` / `metro.own.update` |
| `/metro remove line <线路> [verbose]` | 移除整条线路及其全部站点、站台和路由器。 | `metro.remove` / `metro.remove.<线路>` / `metro.edit.<线路>` / `metro.own.remove` |
| `/metro remove station <线路> <站点> [站台] [verbose]` | 移除站点（及其全部站台），或附加 `<站台>`（`P<n>`）快捷移除单个站台。移除线路最后一个站点时会自动删除空线路及全部路由器。 | `metro.remove` / `metro.remove.<线路>` / `metro.edit.<线路>` / `metro.own.remove` |
| `/metro remove platform <线路> <站点> <站台> [verbose]` | 移除指定站台（`P<n>`）。若该站台是站点最后一个站台，命令会拒绝执行并提示改用 `remove station`。 | `metro.remove` / `metro.remove.<线路>` / `metro.edit.<线路>` / `metro.own.remove` |
| `/metro remove router <线路> <路由器> [verbose]` | 移除指定路由器（`R<n>`）。 | `metro.remove` / `metro.remove.<线路>` / `metro.edit.<线路>` / `metro.own.remove` |
| `/metro config [list [分类]\|get <键>\|set <键> <值>]` | 游戏内实时查看或修改全局运行配置（计费模式、Vault/实物开关、矿车、屏蔽门、创建费用等），即时生效并保留注释同步写回 `config.yml`，无需重载。 | `metro.config` |
| `/metro reload` | 重载 `config.yml` 和 `plugins/Metro/messages/*.yml`（不覆盖管理员文件）、同步第三方联动并热切换 GUI 模式。 | `metro.reload` |
| `/metro debug [on\|off\|compat\|storage]` | 查看或开关实时调试日志（`on`/`off`），查看服务端兼容适配器与当前 GUI 后端诊断（`compat`），或查看当前存储后端与实体统计（`storage`）。 | `metro.reload` |

### 4.3 参数语法与智能 Tab 补全

- **无 `--` 前缀，无 `force` 参数**：`verbose` 始终作为普通末尾单词使用（如 `/metro info Line1 verbose`，不接受 `--verbose`）。
- **站点选择器（`<站点>`）**：
  - 含空格的多词站名请使用双引号或单引号包裹：`/metro remove station Line1 "Central Street"`
  - 也支持用 `#<序号>` 按 0 基序号直接选中：`/metro remove station Line1 #1`
- **站台与路由器编号**：
  - 站台编号格式为 `P1`、`P2` ...（从 1 开始，自动复用最小空闲编号）。
  - 路由器编号格式为 `R1`、`R2` ...（从 1 开始，自动复用最小空闲编号）。
- **非破坏性操作**：管理员命令（`update`、`mode`、`remove`）允许按需加载区块以更新或清空告示牌，绝不凭空重建已缺失的方块；移除实体时仅清空告示牌文字并取消打蜡，保留原告示牌方块。
- **Tab 补全**：严格按权限与前缀过滤，仅替换当前正在输入的 token；多词带引号站名补全不会重复拼接已输入单词，同时提供 `#<序号>`、模式名、速度预设、`P<n>`、`R<n>` 与 `verbose` 提示。

---

## 5. 权限参考

| 权限节点 | 默认值 | 说明 |
|---|---|---|
| `metro.use` | `true` | 选择目的地、发车、乘车及使用闸机。 |
| `metro.info` | `true` | 使用 `/metro list`、`/metro info`，以及查看线路模式与速度。 |
| `metro.info.verbose` | `op` | 在 `/metro info <线路> verbose` 中查看坐标与路由器详情。 |
| `metro.create` | `op` | 创建 `[Metro]`、`[Metro:router]`、`[Metro:gate]`、`[Metro:door]` 与 `[Metro:signal]` 告示牌。 |
| `metro.create.free` | `op` | 免除可选建线/建站/建路由费用并绕过线路与站点数量配额（`creation.*`）。 |
| `metro.destroy` | `op` | 物理破坏地铁告示牌（以及绕过 `integration.worldedit.protect: true` 限制）。 |
| `metro.line.edit.any` | `op` | 无视线路归属关系，允许物理编辑或破坏任意已有线路的告示牌。 |
| `metro.edit.<线路名>` | `false` | 指定 `<线路名>` 的统一编辑与管理权限（动态节点，不区分大小写）。 |
| `metro.remove` | `op` | 使用 `/metro remove` 移除任意线路、站点、站台或路由器。 |
| `metro.speed` | `op` | 修改任意线路的速度。 |
| `metro.mode` | `op` | 修改任意线路的模式。 |
| `metro.fare` | `op` | 配置任意线路的自定义票价（不受 `fare.min-price`/`max-price` 限制）。 |
| `metro.trust` | `op` | 通过 `/metro trust` / `/metro untrust` 管理任意线路的协管列表。 |
| `metro.owner` | `op` | 通过 `/metro owner` 或 GUI 面板转移任意线路的创建者（可转给玩家或 `server` 服务器公共线路，现有协管与管理员保持不变）。 |
| `metro.update` | `op` | 校验并刷新任意线路（或全部线路）。 |
| `metro.speed.<线路名>` | `false` | 仅修改指定 `<线路名>` 的速度（动态节点，不区分大小写）。 |
| `metro.mode.<线路名>` | `false` | 仅修改指定 `<线路名>` 的模式（动态节点，不区分大小写）。 |
| `metro.fare.<线路名>` | `false` | 仅配置指定 `<线路名>` 的票价（显式排除保留名 `free`，杜绝与 `metro.fare.free` 冲突）。 |
| `metro.trust.<线路名>` | `false` | 仅管理指定 `<线路名>` 的协管列表（动态节点，不区分大小写）。 |
| `metro.update.<线路名>` | `false` | 仅校验并刷新指定 `<线路名>`（动态节点，不区分大小写）。 |
| `metro.remove.<线路名>` | `false` | 仅移除指定 `<线路名>` 或其下属站点/站台/路由器（动态节点，不区分大小写）。 |
| `metro.own.speed` | `false` | 修改自己创建、协管或获 Residence `metro-admin` 委派线路的速度。 |
| `metro.own.mode` | `false` | 修改自己创建、协管或获 Residence 委派线路的模式。 |
| `metro.own.fare` | `false` | 配置自己创建、协管或获 Residence 委派线路的票价（也可通过 `fare.allow-owner-pricing: true` 全局开放）。 |
| `metro.own.trust` | `false` | 添加或移除自己创建或获 Residence 委派线路的协管玩家。 |
| `metro.own.owner` | `true` | 将自己创建的线路的创建者转移给其他玩家（协管无法转移所有权）。 |
| `metro.own.update` | `false` | 校验并刷新自己创建、协管或获 Residence 委派的线路。 |
| `metro.own.remove` | `false` | 移除自己创建、协管或获 Residence 委派线路及其站点、站台和路由器。 |
| `metro.fare.free` | `false` | 乘车免票（启用计费模块时生效）。 |
| `metro.config` | `op` | 允许通过 `/metro config` 与 GUI 插件全局设置实时查看并修改全局配置。 |
| `metro.reload` | `op` | 使用 `/metro reload` 与 `/metro debug`。 |
| `metro.admin` | `op` | 管理员父权限，自动包含以上全部权限节点。 |

### 防冲突权限判定顺序与线路归属防劫持

- **物理编辑防劫持**：向**已有线路**新增站点、站台、路由器、闸机牌或信号牌（或破坏其告示牌），除 `metro.create`/`metro.destroy` 外，还必须具备该线路的编辑权：`metro.admin`、`metro.line.edit.any`、`metro.edit.<线路名>`、线路创建者、`/metro trust` 协管，或在 0 号站所在领地拥有 Residence `metro-admin` 委派。
- **按线路生效的管理操作（`speed`、`mode`、`update`、`remove`、`fare`、`trust`）**：

```text
metro.admin  或  metro.<操作>  或  metro.<操作>.<线路名>  或  metro.edit.<线路名>  或  (线路归属方 且 metro.own.<操作>)
```

由于线路名禁止包含 `.`、`*` 和空格，`metro.<操作>.<线路名>` 始终是 3 段节点（且 `metro.fare.<线路名>` 显式排除 `free`，避免与免票节点 `metro.fare.free` 冲突）。此外，协管玩家不能执行 `trust`/`untrust` 提权，也不能执行 `owner` 转移创建者。

---

## 6. 存储后端与 Bubbler 集成

Metro v2.0 以**实体 / 行级粒度**执行原子持久化（不再每次改动都整库重写），所有写入经单线程 FIFO `PersistenceExecutor` 顺序落盘，并在插件关闭时完整刷盘退出。

### 6.1 SQLite WAL（默认）

- 配置：`storage.backend: sqlite`，数据文件位于 `plugins/Metro/metro.db`。
- 复用**服务端自带的 `org.sqlite.JDBC` 驱动**（JAR 零内嵌驱动体积）。
- 启用 `PRAGMA journal_mode=WAL`、`PRAGMA synchronous=NORMAL`（可选 `FULL`）、`PRAGMA foreign_keys=ON`、`PRAGMA busy_timeout=5000`，使用兼容 SQLite 3.18+ 的基础 SQL 语法。
- 数据表：`schema_meta`、`metro_lines`、`metro_stations`、`metro_platforms`、`metro_routers`、`metro_open_doors`。
- 若服务端环境中缺少 SQLite JDBC 驱动或原生库，Metro 会打印警告并**自动回退至 Bitcask WAL**。

### 6.2 纯 Java Bitcask WAL

- 配置：`storage.backend: bitcask`，数据文件位于 `plugins/Metro/metro.wal`。
- 100% 纯 Java 实现，不依赖任何外部驱动或原生库，适用于任意架构与系统。
- 追加写事务日志格式（8 字节 `MWAL` 文件头，记录帧含 `magic`、`type` [`PUT`/`DEL`/`TX_BEGIN`/`TX_COMMIT`]、`CRC32`、键与值），结合 **组提交（Group-Commit）** 批量合并与 **64 KB 缓冲 I/O**，每批提交后执行 `FileChannel.force(true)` 刷盘，并通过独占文件锁 `metro.wal.lock` 防止多实例误写。
- 崩溃恢复时会重放已提交事务并截断未提交或半截尾部（遇到魔数或 CRC 损坏时会先保存 `.corrupt-*` 备份以便排查）。
- 当文件达到 `compact-min-bytes`（默认 `262144` 字节 / 256 KB）且失效记录比例达到 `compact-dead-ratio`（默认 `0.5`）时，自动将存活数据压缩至 `metro.wal.compact` 并原子替换。
- 键前缀空间：`L:<uuid>`、`S:<uuid>`、`P:<uuid>`、`R:<uuid>`、`D:<worldUuid>:<x>:<y>:<z>`、`M:<name>`。

### 6.3 编解码器与 Bubbler 固定头 TLV 演进（`src/main/bubbler/metro.bb`）

Bitcask 中每条记录的值均带有 2 字节前缀头：`codecId(1) | schemaVersion(1)`。解码器按 `codecId` 自动分派，因此同一个 WAL 文件可无缝混读或切换编解码器。

- `storage.bitcask.codec: builtin`（默认，`codecId = 1`）：基于 Java `DataOutputStream` / `DataInputStream` 的带版本号大端二进制编解码器（`BuiltinBinaryCodec`）。
- `storage.bitcask.codec: bubbler`（`codecId = 2`）：基于 [xaxys/bubbler](https://github.com/xaxys/bubbler) v3.2.0+ 从 `src/main/bubbler/metro.bb` 生成的高性能紧凑结构体编解码器（`BubblerRecordCodec`）。
- **前后向兼容 TLV 帧结构**：Schema v2+ 的 Bubbler 记录采用 **12 字节 `BbRecordHeader`**（`schemaVersion`、`flags`、`baseSize`、`extCount`、`extBytes`）包裹定长基础结构体，后接 **6 字节 `BbExtHeader`** TLV 扩展段（`tag`、`length`、负载）。未来新增的未知扩展标签可按长度安全跳过，同时完整兼容旧版 schema v1 记录读取。

修改 `src/main/bubbler/metro.bb` 后，可使用 Bubbler v3.2.0+ 重新生成 Java 源码：

```bash
bubbler -t java -memcpy -o src/main/java src/main/bubbler/metro.bb
```

### 6.4 跨存储后端自动导入

如需在 `sqlite` 与 `bitcask` 之间切换，只需修改 `config.yml` 中的 `storage.backend` 并重启服务器：若目标后端为空而另一后端文件存在数据，Metro 会在启动时自动执行一次性原子导入并记录日志。

---

## 7. 旧版数据迁移指南（v1.1.x - v1.4.4）

Metro v2.0 内置零依赖旧版迁移器（`LegacyDbMigrator`），可将 **v1.1.x 至 v1.4.4** 生成的 `plugins/Metro/db.bin`（V0 / V1 Java 序列化格式）自动迁移至 v2.0 存储。

> **注意**：暂不支持自动迁移 v1.5.x 使用 MapDB 生成的 `db_v2.bin`。

### 自动迁移流程与安全保证

启动时，若存在 `plugins/Metro/db.bin`、配置 `migration.enabled: true`（默认）且当前 v2.0 存储为空：

1. **SHA-256 校验备份**：先将 `db.bin` 复制为 `db.bin.bak-<时间戳>` 并校验 SHA-256 摘要，随后仅从校验通过的备份文件读取数据。
2. **白名单安全反序列化**：兼容无显式 `serialVersionUID` 的 V0 与带 SUID 的 V1 格式，通过严格类白名单拒绝任意未授权类及动态代理。
3. **字段转换与修复**：
   - `isLoop` 映射为 `LOOP` 模式，否则为 `NORMAL`。
   - 缺失、非法或 `<= 0` 的速度自动修正为 `0.4`；超出 `[0.1, cart.max-speed]` 的速度会裁剪并记入日志。
   - `IncDire` 按 1:1 映射为 `launchDirection`（`NORTH -> N`、`SOUTH -> S`、`EAST -> E`、`WEST -> W`，修复旧迁移器方向反转问题）。
   - 每个有效旧站点转换为一个 `MetroStation` 加一个双向 `BOTH` 站台（`P1`）；告示牌朝向在对应区块首次加载时惰性解析补全。
   - 损坏或重复的单个条目会被跳过并打印警告，不会导致整库迁移失败。
4. **原子提交与重命名**：所有迁移数据连同备份 SHA-256 元数据在同一原子批次中提交；仅在提交成功后才将 `db.bin` 重命名为 `db.bin.migrated-<时间戳>`。非空的 v2.0 存储绝不会被覆盖。

### 关于 v1.4.x 旧版路由器告示牌

v1.4.4 的 `[Metro:router]` 仅存在于世界告示牌中，**并未保存在 `db.bin` 内**。升级后有两种处理方式：

1. **推荐**：按 v2.0 新格式重新放置路由器告示牌（第 2 行填写 `<线路名>`，第 3-4 行填写最多 2 条规则）。
2. **惰性自动接管**：在 `config.yml` 中开启 `migration.adopt-legacy-routers: true`。当矿车首次经过未注册的旧版路由器告示牌时，Metro 会自动将其接管注册到当前矿车所属线路（支持 1-2 条规则的 v1.4.4 牌及带线路名的 v1.5.x 牌）、持久化并重新渲染。注意：原 v1.4.4 中写满 3 行规则的路由器无法直接放入 v2.0 的 2 行规则格式，需要手动重建。

---

## 8. 配置与多语言（i18n）

### 8.1 多语言文件（`messages/<locale>.yml`）

- 插件自带 `en_us.yml` 与 `zh_cn.yml`，首次启动时释放至 `plugins/Metro/messages/` 且永不覆盖管理员修改。
- **自动识别玩家客户端语言**：开启 `locale.use-client-locale: true`（默认）后，通过 `Player#getLocale()` 与 `PlayerLocaleChangeEvent` 为每位玩家显示其客户端对应的语言。
- **回退顺序**：完整语言代码（`xx_yy`，如 `zh_tw`）-> 语言前缀（`xx`，如 `zh`）-> `locale.default` -> `en_us`。
- **本地化范围与控制台日志**：`messages/<locale>.yml` 仅本地化玩家与控制台提示消息、命令输出和控制台日志（控制台日志使用 `locale.default`）。持久化到世界中的告示牌文字（站台牌、路由牌、闸机牌、信号牌）以及实体/物品 NBT（矿车自定义名称、计分板标签、闸机牌实物票价标签等）始终固定保持英文，避免修改语言或配置导致告示牌不一致或各类问题。
- **添加自定义语言**：复制 `en_us.yml` 为 `plugins/Metro/messages/<语言代码>.yml`（例如 `ja_jp.yml`、`zh_tw.yml`，UTF-8 编码），使用 `&` 颜色代码和带序号占位符（`%1$s`、`%2$d`）翻译后执行 `/metro reload` 即可生效。
  - 缺失的键会在运行时自动从插件默认文件补全。
  - 将任意消息设为 `''` 即可静默该提示。
  - 模板格式错误绝不会导致插件报错崩溃，会自动回退到 `en_us` 并提示一次警告。

### 8.2 `config.yml` 核心配置项一览

配置文件中的非法值会自动回退到默认值并输出警告日志。

| 配置项 | 默认值 | 说明 |
|---|---|---|
| `debug` | `false` | 调试日志开关（也可通过 `/metro debug on\|off` 实时切换）。 |
| `locale.default` | `en_us` | 控制台日志及玩家默认回退语言（世界告示牌与 NBT 固定保持英文）。 |
| `locale.use-client-locale` | `true` | 是否按每位玩家的 Minecraft 客户端语言发送提示消息。 |
| `gui.enabled` | `true` | 是否为玩家开启交互式 `/metro` 与 `/metro admin` 管理面板。 |
| `gui.mode` | `auto` | 面板渲染模式：`auto`（Paper Dialog 1.21.7+ / Spigot Dialog 1.21.6+ / 箱子 GUI）、`chest` 或 `dialog`。 |
| `storage.backend` | `sqlite` | 存储引擎：`sqlite`（默认，复用服务端 SQLite WAL）或 `bitcask`（纯 Java WAL）。 |
| `storage.sqlite.file` | `metro.db` | SQLite 数据库文件名（位于 `plugins/Metro/` 下）。 |
| `storage.sqlite.synchronous` | `NORMAL` | SQLite 同步级别：`NORMAL`（高效且 WAL 安全）或 `FULL`。 |
| `storage.sqlite.busy-timeout-ms` | `5000` | SQLite 锁等待超时（毫秒，`0..60000`）。 |
| `storage.bitcask.file` | `metro.wal` | Bitcask WAL 文件名。 |
| `storage.bitcask.codec` | `builtin` | Bitcask 记录编解码器：`builtin` 或 `bubbler`。 |
| `storage.bitcask.compact-min-bytes` | `262144` | 触发自动压缩所需的最小 WAL 文件大小（字节）。 |
| `storage.bitcask.compact-dead-ratio` | `0.5` | 触发自动压缩所需的失效记录比例（`0.05..0.95`）。 |
| `cart.default-speed` | `0.4` | 新建线路的默认速度（`0.1 .. max-speed`）。 |
| `cart.max-speed` | `2.0` | 允许设置的线路最大速度（`0.1 .. 10.0`）。 |
| `cart.ascending-max-speed` | `0.6` | 上坡铁轨最大速度限制（`0.1 .. 10.0`）。 |
| `cart.descending-max-speed` | `1.2` | 下坡铁轨最大速度限制（`0.1 .. 10.0`）。 |
| `cart.adjust-length` | `12` | 弯道与坡道前用于平滑减速的前瞻格数（`0..64`）。 |
| `cart.buffer-length` | `3` | 到达终点站前的缓冲减速格数（`0..32`）。 |
| `cart.idle-timeout-seconds` | `15` | 站台空矿车无人乘坐时的自动清理秒数（`1..3600`）。 |
| `cart.stall-timeout-ticks` | `40` | 矿车在非站点位置卡滞多少 tick 后由看门狗终止行程（`10..1200`）。 |
| `cart.auto-board` | `false` | 发车时是否自动将玩家坐入矿车。 |
| `cart.announce-mode` | `actionbar` | 过站与到站提示方式：`actionbar`、`title` 或 `none`。 |
| `sign.allow-hanging-signs` | `true` | 在 MC 1.20+ 上除墙上告示牌外是否允许使用悬挂告示牌。 |
| `sign.wax-signs` | `true` | 在 MC 1.20+ 上是否自动为地铁告示牌打蜡防误编辑。 |
| `disabled-worlds` | `[]` | 禁用地铁创建、破坏与乘车功能的世界名称列表。 |
| `migration.enabled` | `true` | 当存储为空时是否自动迁移旧版 V0/V1 `db.bin`。 |
| `migration.adopt-legacy-routers` | `false` | 矿车经过时是否惰性接管旧版世界中的路由器告示牌。 |
| `integration.*` | （见第 9 节） | 各第三方插件联动的启用开关与细分选项。 |
| `fare.enabled` | `false` | 是否启用可选乘车计费功能（见第 10.1 节）。 |
| `fare.mode` | `fixed` | 计费模式：`fixed`（按次一口价）或 `per-station`（按经过站数计费）。 |
| `fare.default-price` | `0.0` | 全局默认票价（`0.0` 表示免费）。 |
| `fare.line-prices` | `{}` | 按线路覆盖票价（例如 `Line1: 5.0`、`Shuttle: 0.0`）。 |
| `fare.use-vault` | `true` | 启用 Vault 经济支付（与 `fare.use-item` 同时为 `true` 时优先使用 Vault）。 |
| `fare.use-item` | `false` | 启用实物物品支付（关闭 `fare.use-vault` 时使用实物，或 Vault 不可用时作为回退）；设为 `false` 且无 Vault 时**不会**回退扣除实物。 |
| `fare.revenue-mode` | `server` | Vault 车费收益去向：`server`（默认归服务器）或 `creator`（私人线路 100% 全额支付给创建者，零抽成）。 |
| `fare.allow-owner-pricing` | `false` | 是否允许线路创建者与协管在无 `metro.fare` 时通过 `/metro fare` 或面板自助定价。 |
| `fare.min-price` | `0.0` | 非管理员自定义线路票价的最低下限。 |
| `fare.max-price` | `0.0` | 非管理员自定义线路票价的最高上限（`0.0` 表示不限制）。 |
| `fare.item.material` | `EMERALD` | 实物支付生效时扣除的原版 Bukkit 物品材质名。 |
| `fare.item.amount` | `1` | 每单位票价对应的物品数量（`1..2304`）。 |
| `creation.enabled` | `false` | 是否启用可选建线/建站/建路由费用与数量配额（`creation.*`）。 |
| `creation.use-vault` | `true` | 启用 Vault 经济收取建造费用（与 `creation.use-item` 同时开启时 Vault 优先）。 |
| `creation.use-item` | `false` | 启用实物物品收取建造费用（`creation.item.*`）；设为 `false` 且无 Vault 时不会回退扣除实物。 |
| `creation.cost.line` / `station` / `router` | `0.0` | 新建线路、新增站点或放置路由器时的 Vault 费用（`0.0` 为免费）。 |
| `creation.item.material` / `*-amount` | `EMERALD` / `0` | 建造费用实物回退的物品材质及数量（`0` 为免费）。 |
| `creation.limits.max-lines-per-player` | `0` | 非管理员单人最多可拥有的线路数（`0` 为不限）。 |
| `creation.limits.max-stations-per-line` | `0` | 非管理员单条线路最多可创建的站点数（`0` 为不限）。 |
| `psd.enabled` | `false` | 是否启用 `[Metro:gate]` 屏蔽门与 `[Metro:signal]` 信号牌（见第 10.2-10.3 节）。 |
| `psd.gate-search-radius` | `8` | `[Metro:gate]` 自动或指定绑定站台的最大距离（格，`1..32`）。 |
| `psd.signal-search-radius` | `8` | `[Metro:signal]` 绑定站台的最大距离（格，`1..32`）。 |
| `psd.max-door-blocks` | `24` | 单扇滑动玻璃屏蔽门允许扫描的最大连通方块数（`1..128`）。 |
| `psd.open-step-ticks` | `2` | 屏蔽门开关动画每列波次之间的 tick 间隔（`1..20`）。 |
| `psd.close-delay-ticks` | `50` | 矿车离站或清理后等待关门与熄灭信号的 tick 数（`0..1200`）。 |
| `psd.open-timeout-seconds` | `15` | 由闸机牌打开的屏蔽门最长安全开启秒数，超时自动关闭（`1..300`）。 |
| `psd.manual-door-close-seconds` | `5` | 通过 `[Metro:door]` 手动打开屏蔽门后的自动关门秒数（`1..300`）。 |
| `psd.door-materials` | `GLASS`、`GLASS_PANE`、`*_STAINED_GLASS`、`*_STAINED_GLASS_PANE`、`TINTED_GLASS`、`IRON_BARS` | 屏蔽门连通扫描允许的材质通配符白名单。 |

---

## 9. 第三方插件联动

所有第三方插件均为可选依赖（`softdepend`），仅在目标插件已启用时按需动态绑定；单个联动发生异常时仅禁用该联动本身，不影响 Metro 核心功能。可在 `config.yml` 的 `integration.<名称>.enabled` 中分别开关。

### 9.1 PlaceholderAPI

- 配置：`integration.placeholderapi.enabled: true`
- 标识符：`metro`（`persist() = true`）。
- 全部变量严格读取自线程安全的 `RegistrySnapshot`（**100% 异步线程安全**，不会在异步线程调用 Bukkit 世界或实体 API）。

| 变量 | 作用域 | 说明 |
|---|---|---|
| `%metro_in_metro%` | 玩家 | 玩家当前正在乘坐地铁时返回 `true`，否则返回 `false`。 |
| `%metro_line%` | 玩家 | 玩家当前乘坐的线路名（未乘车时为空字符串）。 |
| `%metro_origin%` | 玩家 | 当前行程的始发站名称（未乘车时为空）。 |
| `%metro_destination%` | 玩家 | 当前行程的终点站名称（未乘车时为空）。 |
| `%metro_current_station%` | 玩家 | 最近经过 / 当前所在站点名称（无或未乘车时为空）。 |
| `%metro_next_station%` | 玩家 | 当前行程的下一站名称（无或未乘车时为空）。 |
| `%metro_direction%` | 玩家 | 当前行驶方向简码（`N`、`S`、`E`、`W`、`NE`、`AE` 等；未乘车时为空）。 |
| `%metro_speed%` | 玩家 | 当前线路速度，保留两位小数，如 `0.40`（未乘车时为空）。 |
| `%metro_line_mode%` | 玩家 | 当前线路模式：`normal`、`loop` 或 `oneway`（未乘车时为空）。 |
| `%metro_lines_count%` | 全局 | 服务器中已注册的地铁线路总数。 |
| `%metro_stations_count%` | 全局 | 服务器中已注册的站点总数。 |
| `%metro_platforms_count%` | 全局 | 服务器中已注册的站台总数。 |
| `%metro_routers_count%` | 全局 | 服务器中已注册的路由器总数。 |
| `%metro_active_carts%` | 全局 | 当前正在运行或等候的地铁矿车数量。 |
| `%metro_line_<name>_stations%` | 线路 | 指定线路 `<name>` 的站点数量（忽略大小写；线路不存在时为空）。 |
| `%metro_line_<name>_speed%` | 线路 | 指定线路 `<name>` 的速度，保留两位小数（线路不存在时为空）。 |
| `%metro_line_<name>_mode%` | 线路 | 指定线路 `<name>` 的模式（`normal` / `loop` / `oneway`；线路不存在时为空）。 |

### 9.2 领地与区域保护插件

Metro 会在 `CREATE`（创建地铁告示牌）、`DESTROY`（破坏地铁告示牌及支撑方块）、`USE`（选站与发车）和 `ENTER_REGION`（行车跨区检查，及开启 `integration.protection.check-destination-move: true` 时的发车前目的地权限预检）时检查区域保护。

- **Residence**（同时支持 v4 与 v5/v6，基于缓存 `MethodHandle` 自动适配）：
  - 自动注册自定义权限标志 `metro-use`、`metro-build` 与 `metro-admin`（标志名可在 `integration.residence.flags` 中自定义）。
  - 开启 `integration.residence.delegate-line-management: true`（默认）时，线路 0 号站所在领地的主人及拥有 `metro-admin`（或 Residence `admin`）标志的玩家可直接协同编辑和管理该线路，无需逐个 `/metro trust`。
  - 当自定义标志未显式设置且 `fallback-native: true` 时，自动回退检查 Residence 原生 `use`、`destroy`、`build` 标志。
  - 完整支持领地所有权、**世界级（荒野）全局标志**，以及 `resadmin` 管理员绕过（`resadmin-bypass: true`）。
  - **`move: false` 矿车看门狗**：Metro 永不取消 `VehicleExitEvent`；若矿车遇到禁止进入（`move: false`）的领地或被 Residence 弹出，跨区检查与卡滞看门狗会立即停止加速、提示玩家一次、结束行程并安全清理矿车。
- **WorldGuard 7**：
  - 在 `onLoad()` 阶段自动注册自定义 `StateFlag`：`metro-use`（默认允许）与 `metro-build`（默认未设置，回退到 WorldGuard 原生建筑检查）。
  - 支持 `SessionManager#hasBypass` 与 `Flags.ENTRY`。
  - **`entry: deny` 矿车看门狗**：若矿车撞上或被 `entry: deny` 区域边界弹回，跨区检查与位移感知卡滞看门狗会停止加速、提示玩家一次并清理矿车，彻底杜绝边界死循环抖动。
- **GriefPrevention**：自动适配 `>= 16.18`（`Claim#checkPermission`）与 `< 16.18`（`allowBuild` / `allowAccess`）。
- **Towny**：通过 `PlayerCacheUtil` 将 `CREATE` / `DESTROY` / `USE` 映射至 Towny 的 `BUILD` / `DESTROY` / `SWITCH`。
- **Lands**：在 `onLoad()` 阶段注册自定义 `RoleFlag`（`metro_use`、`metro_build`），并通过 `Area#hasRoleFlag` 校验创建、破坏、使用与进入权限。
- **PlotSquared**（v6 / v7）：校验地皮归属、信任成员、黑名单玩家及 `plots.admin.*` 管理权限。
- **通用回退探测**（`integration.protection.generic-event-probe: false`）：为未专门适配的保护插件提供的可选模拟 `BlockBreakEvent` 探测。默认关闭，以免触发第三方方块日志或反作弊误报（Metro 自身的破坏监听器会自动忽略该模拟事件）。

### 9.3 CoreProtect

- 配置：`integration.coreprotect.enabled: true`，`actor-name: '#metro'`。
- 在 CoreProtect 已启用、API 已开启且 `APIVersion() >= 6` 时自动激活。
- 优先使用 `BlockState` 重载接口，确保执行 `/co rollback` 时可完整恢复告示牌文字（旧版 API v6+ 自动回退）。
- 告示牌修改与清空会记录 `logRemoval(旧状态)` + `logPlacement(新状态)`，归属到对应玩家，控制台或自动刷新归属到 `#metro`。
- 发车操作通过 `logInteraction(玩家, 告示牌位置)` 记录交互日志。
- 破坏拦截运行在 `EventPriority.HIGH`（早于 CoreProtect 的 `MONITOR`），被拦截的破坏不会污染审计日志。

### 9.4 WorldEdit 与 FastAsyncWorldEdit（FAWE）

- 配置：`integration.worldedit.enabled: true`，`protect: false`。
- 通过轻量级 `AbstractDelegateExtent` 挂载 `EditSessionEvent`（`BEFORE_CHANGE`），对非地铁坐标执行 O(1) 零分配的压缩坐标查询。
- **自动同步模式（`protect: false`，默认）**：允许 WorldEdit / FAWE 正常编辑，并在提交后调度主线程校验任务，自动清理被清除的地铁告示牌记录、刷新受影响的站台与路由器牌并记录汇总日志（完整兼容同步 WorldEdit 与多 tick / 异步 FAWE 会话）。
- **保护模式（`protect: true`）**：阻止无 `metro.destroy` 权限的操作者通过 WorldEdit / FAWE 修改已注册的地铁告示牌，并在每次编辑会话中提醒一次。

---

## 10. 可选计费、玻璃屏蔽门（`[Metro:gate]`）与红石信号（`[Metro:signal]`）

本节所有功能均**默认关闭**（`fare.enabled: false`、`psd.enabled: false`），关闭时几乎零开销，且**绝不改变**原有轨道上方 `[Metro]` 站台牌的核心逻辑。

### 10.1 乘车计费（`fare.*`）

在 `config.yml` 中设置 `fare.enabled: true` 后，玩家通过 `[Metro]` 站台牌或 `[Metro:gate]` 闸机牌发车时会按配置自动扣费：

- **计费模式**：
  - `fare.mode: fixed`：按次收取线路一口价。
  - `fare.mode: per-station`：按 `单价 * 经过站数` 计费；在 `LOOP` 环线模式下，站数严格按对应站台方向（`+` / `BOTH` 顺向，`-` 逆向）的实际绕行站距计算。
- **全局与分线票价**：通过 `fare.default-price` 设置全局票价、在 `fare.line-prices` 配置静态覆盖，或通过 `/metro fare <线路> <票价|default>`（及 `/metro` 面板）实时设置按线路独立票价。
- **创建者全额车费收益（零抽成）**：设置 `fare.revenue-mode: creator` 后，有创建者的玩家线路的 Vault 车费将 **100%** 支付给当前创建者（创建者本人乘坐自有线路免票）；归属服务器/无创建者的线路（控制台创建，或由 OP 通过 `/metro owner <线路> server` 转移）即为公共线路，车费收益始终归服务器所有。配合 `fare.allow-owner-pricing: true` 与 `fare.min-price` / `fare.max-price` 可安全开放线路自主定价。
- **可选建造费用与配额（`creation.*`）**：设置 `creation.enabled: true` 可为新建线路、新增站点与放置路由器配置 Vault 货币或原版物品费用，并限制单人线路数（`max-lines-per-player`）与单线站点数（`max-stations-per-line`）。放置失败时自动全额退费；持有 `metro.create.free` 或 `metro.admin` 自动免除。
- **独立支付方式开关（`fare.use-vault` 与 `fare.use-item`）**：
  1. 当 `fare.use-vault: true` 且服务端启用了 **Vault** 与经济插件时，默认优先通过 Vault 校验余额并扣费（即使同时开启了 `fare.use-item: true`）。
  2. 当 `fare.use-item: true` 且关闭了 Vault（`fare.use-vault: false`，即使服务端装了 Vault 也可强制走实物）或服务端未安装/经济不可用时，扣除玩家背包中的纯原版 `fare.item.material` 物品（默认 `EMERALD`），数量为 `ceil(总票价 * fare.item.amount)`，支持跨格多组扣除；带自定义命名、附魔或 Meta 的物品绝不会被误扣。
  3. 当 `fare.use-item: false`（默认）且无可用 Vault 经济时，**绝不会**自动回退为扣除实物，而是打印一次提示日志并免费放行。
  4. 以上所有开关及计费模式、票价、矿车、屏蔽门等配置均可在游戏内通过 `/metro config` 命令或 `/metro` 面板的**插件全局设置**实时修改（需 `metro.config` 权限），立即生效并同步写回 `config.yml`。
- **自动退费与免票权限**：
  - 若因区域保护拦截乘车（如 `cart.auto-board: true` 上车受阻）或刷车异常导致发车失败，插件自动原额退回 Vault 余额或原版物品（背包已满时自动掉落在玩家脚下）。
  - 拥有 `metro.fare.free` 权限的玩家可免票通行。

### 10.2 站台大面积滑动玻璃屏蔽门（`[Metro:gate]`）与手动开关门牌（`[Metro:door]`）

在 `config.yml` 中设置 `psd.enabled: true`，即可在不改动原有轨上 `[Metro]` 牌的前提下，为车站加装现代化滑动玻璃屏蔽门：

```text
  [站台乘客区]                  [大面积玻璃屏蔽门墙]             [轨道区]
                            +------------------------------+
   乘客 -> [Metro:gate]     | 玻璃 | 玻璃 | 玻璃 | 玻璃 |    [Metro:door] (可选应急开关)
           (站台侧门框柱)    | 玻璃 | 玻璃 | 玻璃 | 玻璃 |        [Metro] 牌
                            | 玻璃 | 玻璃 | 玻璃 | 玻璃 |        === 铁轨 ===
                            +------------------------------+     (矿车生成处)
```

1. 轨道正上方照常放置标准 `[Metro]` 站台告示牌。
2. 在站台与轨道之间建造一面 1 格厚的平面玻璃或铁栏杆门墙，外围用非玻璃实体方块围出门框。
3. 在站台侧门框上（距离对应 `[Metro]` 牌不超过 `psd.gate-search-radius`，默认 `8` 格）放置墙上告示牌（MC 1.20+ 也支持悬挂告示牌）：

**极简零配置写法（推荐，自动就近绑定）：**

```text
[Metro:gate]
```

只需在第 1 行写 `[Metro:gate]`、第 2-4 行全部留空即可！插件会自动绑定 `psd.gate-search-radius` 范围内**唯一最近**的站台（同时依然校验线路归属权限）。若搜索范围内还存在其他非等距可选站台，插件会在绑定成功后附带提示（如与预期不符可补充第 2-4 行消歧）；若恰好有两个候选站台距离完全相等，则会报错提示补充第 2-4 行。

**可选精确绑定写法（用于附近多线换乘或等距双站台消歧）：**

```text
[Metro:gate]
<线路名>                 （可选）
<站点名 或 #序号>        （可选）
[+ | - | P<n>]          （可选；经典单轨或旧版迁移的 BOTH 站台请留空或写 P1）
```

- **平面连通扫描**：从闸机牌旁按 `psd.door-materials` 白名单在单个 1 格厚垂直平面内进行连通扫描（受实体门框截断，上限 `psd.max-door-blocks`，默认 `24` 格），并始终排除闸机牌自身及其支撑方块，绝不会导致告示牌脱落。
- **操作与滑动动画**：
  - **手持物品且非潜行右键**：切换所绑定站台的目的地，并同步刷新 `[Metro]` 牌与 `[Metro:gate]` 牌（开启计费时自动在闸机牌显示对应票价）。
  - **空手右键或潜行右键**：校验票价并在玻璃后方的 `[Metro]` 铁轨处生成矿车，同时**将玻璃门从中央列向两侧平滑滑开**（播放 `block.iron_door.open` 轻柔音效，不掉落方块、不触发连锁更新、不污染 CoreProtect）。
  - **自动开关门**：列车停靠到站时自动开门；发车或矿车清理后等待 `psd.close-delay-ticks`（默认 `50` tick / 2.5 秒）从两侧向中央合拢，并配有 `psd.open-timeout-seconds` 超时自动关门兜底。直通过站车绝不误开门。
- **手动 / 应急开关门牌（`[Metro:door]`）**：
  - 为避免玩家未及时撤离轨道被屏蔽门关在里面，可在轨道侧门框（或紧邻玻璃门 / 与 `[Metro:gate]` 共用门柱的背面）放置一块告示牌，只需写入 1 行：

```text
[Metro:door]
```

  - 任意拥有 `metro.use` 权限的玩家右键 `[Metro:door]` 即可手动**打开**已关闭的玻璃屏蔽门（按 `psd.manual-door-close-seconds` 配置自动合拢，默认 `5` 秒），也可在开门期间再次右键**立即关门**。
  - 与同一扇门上的 `[Metro:gate]` 状态完全协同：若手动开门期间正好有列车进站或发车，屏蔽门会保持开启直到列车驶离后再按正常延迟关闭。
- **崩溃自愈与防作弊**：
  - 每次开门移除玻璃方块**之前**，都会先将精确的 `BlockData` 写入存储（`OpenDoorRecord`）。即使开门瞬间服务器突发 `SIGKILL` 崩溃，下次开服也会自动 100% 复原所有玻璃门方块（即便后续关闭了 `psd.enabled` 仍会执行复原）。
  - 门开启及开关动画期间自动拦截门洞内的方块放置、挖掘刷物、活塞推动、爆炸与流体侵入；破坏 `[Metro:gate]`、`[Metro:door]` 牌或其支撑方块需 `metro.destroy` 权限与区域保护 `DESTROY` 许可。

### 10.3 纯原版红石信号（`[Metro:signal]`）

适合习惯用原版粘性活塞自建屏蔽门、进站提示灯或音符盒播报的建筑师。在 `[Metro]` 站台牌 `psd.signal-search-radius`（默认 `8` 格）内放置 `[Metro:signal]` 墙上告示牌（MC 1.20+ 也支持吊顶悬挂告示牌）：

```text
[Metro:signal]
<线路名>                 （可选；第 2-4 行全留空时自动绑定最近站台）
<站点名 或 #序号>        （可选）
[+ | - | P<n>]          （可选）
```

- 当所绑定站台存在**等候上车**或**到站停靠**的地铁矿车时，插件不会替换墙体材质，而是全面模拟“支撑方块被强充能”的效果，通过 `BlockRedstoneEvent` 无损驱动周围原版红石元件：
  - **原版拉杆**：将紧邻告示牌或其支撑方块的拉杆拨至 `ON` 并触发原版红石更新。
  - **红石灯与铜灯（1.21+）**：直接点亮作为支撑方块或 6 面相邻的红石灯（侦测器可感应亮灭），并在上升沿按原版 T 触发器规则翻转铜灯。
  - **红石粉**：将支撑方块上方或相邻的红石粉直接充能至 15 级并向后方电路传导。
  - **红石火把**：将插在支撑方块顶部或侧面的红石火把反相熄灭 `lit=false`（信号结束时复亮，并触发上方方块更新以支持火把塔）。
  - **红石中继器与比较器**：直接激活从支撑方块向外引出的未锁存中继器与红石比较器（含比较器满格 15 级输出与前向更新）。
  - **动力铁轨与激活铁轨**：激活支撑方块相邻的动力铁轨与激活铁轨。
  - **门、活板门、栅栏门与漏斗**：信号期间自动开启相邻的门（双格联动）、活板门与栅栏门，并锁定相邻漏斗。
  - **音符盒、钟（1.14+）、发射器与投掷器**：在列车候车或到站上升沿单次触发演奏音符、敲钟或发射/投掷。
- 矿车发车或清理后经过 `psd.close-delay-ticks` 延迟，自动将拉杆与所有模拟红石元件无损恢复为初始状态（且不会误熄灭由外部红石源供电的元件）。
- **直通过站矿车绝不误触发** `[Metro:signal]`。
- 开服或区块加载时会自动将崩溃残留的拉杆与模拟红石输出重置；移除绑定的线路、站点或站台时会自动级联清理并清空失效的 `[Metro:gate]` 与 `[Metro:signal]` 告示牌。

---

## 11. 从源码构建

Metro 使用 Gradle（内置 Gradle Wrapper 8.5）构建，输出目标为 **Java 8 字节码**（`options.release = 8`）。请使用 JDK 8 或更新版本构建（推荐使用 JDK 17/18+ 以运行完整测试套件并读取 WorldGuard 7 仅编译期依赖元数据）。

```bash
# Linux / macOS
./gradlew clean build

# Windows
gradlew.bat clean build
```

构建产物输出路径：

```text
build/libs/Metro-2.0.2.jar
```

`build` 任务会自动执行：

- `compileJava`（针对 Spigot 1.13.2 API，`--release 8`）、`compileV1_12Java`（针对 Spigot 1.12.2 API，`--release 8`）、`compileV1_20Java`（针对 Spigot 1.20.1 API，`--release 8`）与 `compileV1_21_6_spigotJava`（针对 Spigot 1.21.6 API，`--release 8`）。
- `test`（完整 JUnit 5 测试套件，包含 `SourceScanTest`、`MessageCatalogIntegrityTest` 与 `Pre113BytecodeLinkageTest`）与 `testV1_12`（面向 Spigot 1.12.2 API 的扁平化前运行时链接测试）。
- `verifyJar`（校验 JAR 中全部 `.class` 均为 Java 8 字节码 `major <= 52` 且不包含任何 Shade 进来的第三方类）。
