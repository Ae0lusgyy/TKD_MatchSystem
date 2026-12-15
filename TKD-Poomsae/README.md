# TKD 跆拳道竞赛系统 · v1.3.0

一个可离线运行的局域网跆拳道竞赛系统：**Android 原生 Java 技术台主机 + 手机浏览器边裁端**。主机内置 HTTP 服务，不依赖外网、云服务、Web 框架或第三方 Excel 库。

当前 v1.3.0 同时实现：

- **品势**：1–7 位边裁，标准度 4.0 / 表现力 6.0，提交锁定，展示得分即保存。
- **竞技（无击头 / 总分制）**：2–3 位边裁，+1/+2/+4 双人 0.5 秒确认，回合与休息计时，犯规上限，技术分比较与优势判定，自动保存。
- **统一赛事管理**：首页创建比赛；场次管理按比赛筛选；点击任意已完成/待赛场次直接跳转；品势和竞技各自支持 Excel 模板导入与成绩导出。

---

## 1. 交付物

| 交付物 | 位置 | 说明 |
| --- | --- | --- |
| 可安装主机 APK | 仓库根目录 `../TKD-Poomsae-host.apk` / 项目根目录 `TKD-Poomsae-host.apk` | Android 7.0+，v1.3.0 / versionCode 4 |
| Android 源码 | `app/src/main/java/com/tkd/arena/` | Java 11、原生 View、内置 HTTP 服务 |
| 品势边裁网页 | `app/src/main/assets/referee.*` | 随 APK 内置，`/` 或 `/referee.html` 访问 |
| 竞技边裁网页 | `app/src/main/assets/sparring.*` | 随 APK 内置，`/sparring` 访问 |
| 截图 | `docs/screenshots/` | 真实 APK 模拟器截图与浏览器截图 |
| Excel 模板 | `docs/templates/` | 品势名单模板、竞技对阵模板与填写说明 |
| 工程说明 | `README.md`（本文件） | 操作、规则、接口、数据与测试记录 |

---

## 2. 主机端快速开始

1. 在 Android 平板/手机上安装 `TKD-Poomsae-host.apk`（Android 7.0+）。
2. 打开系统个人热点（建议 2.4 GHz 兼容模式）；应用不会自动修改系统热点设置。
3. 启动应用，进入横屏赛事首页，点击 `＋ 创建比赛`，填写名称、类型（品势/竞技）、日期、地点。
4. 创建后进入对应技术台：
   - **品势**：顶部显示主机 IP、`已连接 n/7`、场次管理、倒计时、J1–J7 在线卡片。
   - **竞技**：红左青右分屏，顶部显示主机 IP、`裁判 n/3`、场次管理、竞赛设置、公斤级/阶段。
5. 边裁手机连接主机热点，在浏览器输入主机显示的地址，例如 `http://192.168.43.1:8080`。
6. 主机进入竞技后，手机浏览器自动进入 `/sparring`；竞技只允许 `J1–J3` 计分，且至少 2 位在线才启用按键。

> 端口默认 `8080`，占用时自动尝试 `8081–8090`。主机 IP 变化后会刷新显示。

---

## 3. 场次与 Excel 管理

### 3.1 导入名单

1. 在 `场次管理` 选择目标比赛。
2. 点击 `导入Excel`，选择对应模板填写后的 `.xlsx`：
   - 品势模板：`序号 | 姓名 | 参赛单位 | 竞赛项目`
   - 竞技模板：`序号 | 红方姓名 | 红方单位 | 青方姓名 | 青方单位 | 公斤级 | 阶段`
3. 若已有待赛场次，可选择：
   - `替换待赛名单`：保留已完成成绩，仅替换未完成名单，从已完成最大场次后重新编号；
   - `追加到末尾`：保留现有名单，把新名单接在最后。
4. 点击 `＋空白场次` 可在末尾添加现场场次，其中品势姓名/单位/项目为空；竞技红青信息、公斤级与阶段为空。

### 3.2 任意场次跳转

- 场次管理里**每一行均可点击**，无论已完成还是待赛，都会直接跳到该场次。
- 品势重开已完成场次时载入原姓名、单位、项目、时长与裁判分，可调整后再次点击 `展示得分` 覆盖原记录。
- 竞技重开已完成场次时恢复双方总分、犯规、技术得分、历史回合与**末回合累计数据**，因此 `重置当回合` 能正确扣除最后一回合的误判分数；改判后终止比赛会覆盖保存。
- 单场删除后，该场次回到待赛状态；`清空成绩` 保留比赛与名单；`删除比赛` 删除比赛及全部关联数据。
- `展示得分` / 竞技结束自动保存是写入成绩的入口；“下一局”只负责加载下一场，不再清空/复制上一位选手信息。

### 3.3 成绩导出

- 品势导出 25 列，包含标准度/表现力均分、最终得分、用时及 J1–J7 分项。
- 竞技导出 25 列，包含双方总分、犯规、+1/+2/+4 数量、胜方、结束原因、规则参数和各回合小分。
- 两类成绩导出均带“比赛信息”工作表；全部通过 Android 系统文件选择器保存。

---

## 4. 操作与评分规则

### 4.1 品势

- 主机：姓名、单位、项目可手改；单局时长默认 `1:30`，支持 `0:01–99:59`。
- `开始/暂停` 控制单调时钟；`重置` 恢复当前设置时长、清空本轮评分并解锁边裁。
- 边裁左蓝为标准度（4.0）、右红为表现力（6.0）；六键为 −0.3 / −0.1 / +0.1。
- 边裁只看到自己的分数；提交后本轮锁定，主机重置或切场后解锁。
- 主机只展示已提交裁判的分数；未提交显示 `--`。
- 全部在线边裁均已提交后，主机可点击 `展示得分`：先保存/更新记录，再黑底显示姓名/单位/项目、最终得分及两项均分。
- 两项均分分别四舍五入到两位小数后再相加为最终得分。

### 4.2 竞技（无击头 / 总分制）

#### 设置

- 单回合时长（默认 `2:00`，`0:01–99:59`）
- 总回合数（默认 `3`，`1–15`）
- 回合间休息（默认 `1:00`，允许 `0`）
- 犯规上限 `n`（默认 `10`，`1–99`）
- 目前仅总分制、无击头模式可用；局胜制、WT 模式为禁用占位。

#### 得分与犯规

- 边裁左侧红方三键、右侧青方三键，从上到下为 `+4 / +2 / +1`。
- 至少 2 位裁判在 `0.5 s` 内按下同一方同一分值键才得分；单人按键只等待确认，不加分。
- 每位裁判、每方、每分值有独立 `0.5 s` 冷却。
- 只有 `running` 阶段可得分；`ready / paused / rest / ended` 全部锁定。
- 主机每次记红/青犯规：该方犯规 `+1`、对方总分 `+1`；对手因犯规所得 `+1` 只计入总分，不计入本方拳头 `+1` 技术分数量。
- 一方总犯规达到 `n` 时立即结束，判对方胜，保存当前回合小分。

#### 计时与回合

1. 主机 `开始/暂停` 控制计时。
2. 剩余 `10.0–0.0 s` 时主机时间显示为 `X.X秒`，每 `0.5 s` 黄白交替。
3. 回合时间归零：播放提示音，结算当前回合小分；若还有下一回合，立即切黑底白字局间休息，手机锁定。
4. 休息剩余 10 秒播放提示音；休息归零后主机端 `ROUND +1`、状态变为 `ready`，**等待手动点击开始**。
5. 最后一回合结束按下述顺序自动判定；若所有条件相同，弹出优势判定供主机选红/青方。

#### 胜负与保存

1. 比较总分。
2. 总分相同 → 比较 `+4` 数量。
3. 再相同 → 比较 `+2` 数量。
4. 再相同 → 比较 `+1` 数量。
5. 全部相同 → 优势判定弹窗选择红方或青方。
6. 获胜方颜色铺满屏幕，白字显示公斤级/阶段、姓名、单位，黄色显示 `winner！`。
7. 每场结束自动保存：双方总分、犯规、+1/+2/+4 数量、最终回合、胜方、结束原因及每回合小分明细。

#### 重置与终止

- `重置`：先选 `当回合 / 整体`，再二次确认。
  - 当回合：恢复回合时长，从总分中扣除本回合得分/犯规/技术分并清空本回合累计。
  - 整体：清空全部比分、犯规、技术分、回合记录并回到 ROUND 1。
- `终止比赛`：选择 `红方胜 / 青方胜`，再二次确认；立即结束并保存，结束原因 `manual`。

---

## 5. 界面预览

### 主机端

| 赛事首页 | 场次管理 |
| --- | --- |
| ![赛事首页](docs/screenshots/host-home.png) | ![场次管理](docs/screenshots/host-match-management.png) |

| 品势技术台 | 品势展示得分 |
| --- | --- |
| ![品势技术台](docs/screenshots/host-poomsae-waiting.png) | ![品势展示得分](docs/screenshots/host-score-overlay.png) |

| 竞技技术台 | 竞技进行中 |
| --- | --- |
| ![竞技技术台](docs/screenshots/host-sparring-desk.png) | ![竞技进行中](docs/screenshots/host-sparring-running.png) |

| 局间休息 | 竞赛设置 |
| --- | --- |
| ![局间休息](docs/screenshots/host-sparring-rest.png) | ![竞赛设置](docs/screenshots/host-sparring-settings.png) |

| 优势判定 | 获胜大屏 |
| --- | --- |
| ![优势判定](docs/screenshots/host-sparring-advantage.png) | ![获胜大屏](docs/screenshots/host-sparring-winner.png) |

![竞技场次管理](docs/screenshots/host-sparring-management.png)

### 边裁端

| 品势计分 | 品势提交锁定 |
| --- | --- |
| ![品势计分](docs/screenshots/referee-phone.png) | ![品势提交锁定](docs/screenshots/referee-submitted.png) |

| 竞技计分 | 竞技休息锁定 |
| --- | --- |
| ![竞技计分](docs/screenshots/sparring-referee-phone.png) | ![竞技休息锁定](docs/screenshots/sparring-referee-rest.png) |

### Excel 模板与导出预览

| 品势模板 | 品势成绩 |
| --- | --- |
| ![品势模板](docs/screenshots/excel-roster-preview.png) | ![品势成绩](docs/screenshots/excel-results-preview.png) |

| 竞技模板 | 竞技成绩 |
| --- | --- |
| ![竞技模板](docs/screenshots/excel-sparring-template-preview.png) | ![竞技成绩](docs/screenshots/excel-sparring-results-preview.png) |

模板文件：

- [`docs/templates/比赛名单导入模板.xlsx`](docs/templates/比赛名单导入模板.xlsx)
- [`docs/templates/竞技对阵导入模板.xlsx`](docs/templates/竞技对阵导入模板.xlsx)
- 填写说明：[`docs/templates/README.md`](docs/templates/README.md)

---

## 6. 技术实现

### 6.1 运行架构

![局域网架构示意](docs/screenshots/network-topology.png)

- 主机 Activity 首次启动时构建 `Map<String, Resource>`，把 APK `assets/` 中的品势/竞技 HTML、CSS、JS 交给 `HostHttpServer`。
- `HostHttpServer` 基于 `ServerSocket` 自实现 HTTP/1.1，主机 IP/端口在顶部显示；支持端口冲突自动换端口。
- 所有状态由服务端内存状态机维护，监听器回到主线程刷新原生 View；边裁端只做轻量轮询和渲染，不保存真实状态。
- 数据以 `SharedPreferences` JSON 持久化，旧 v1.2 比赛 JSON 缺少竞技字段时按默认值补全。

### 6.2 关键状态

**品势状态机**

```text
roundId / 已提交裁判 / 评分 / 展示状态
主机：开始/暂停 → 重置 → 下一局 → 展示得分并保存
边裁：本地调整 → 提交 → 等待主机刷新/切场
```

**竞技状态机**

```text
ready ──开始──▶ running ──暂停──▶ paused ──开始──▶ running
  │                 │
  │                 └─回合时间归零─▶ round_end
  │                                 │
  │            有下一回合且休息>0 ──▶ rest ──倒计时结束──▶ ready (ROUND+1)
  │            最后一回合/休息=0 ──▶ decision / advantage
  │
  ├─犯规达到上限──────────────────▶ ended (foul_limit，判对方胜)
  └─主机终止比赛──────────────────▶ ended (manual，按选择保存)

任意回合结束/提前结束都会自动持久化 SparringMatchRecord 及回合小分
```

**竞技计分窗口**

- 服务端维护 `pendingPresses[side][points]`，记录 `judgeId` 与单调时钟时间戳。
- 收到按键时先校验模式/阶段/裁判资格，再检查该裁判该键 `500 ms` 冷却。
- 保留窗口内其他裁判的按键；同一裁判重复按键不会叠加，有效不同裁判累计到 2 即计分并清空窗口。
- 计分后更新双方总分、本回合分以及 `+1/+2/+4` 技术得分计数；暂停、休息、结束时窗口清空。

### 6.3 本地接口

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| `GET` | `/`、`/referee.html` | 品势边裁页面 |
| `GET` | `/sparring`、`/sparring.html` | 竞技边裁页面 |
| `GET` | `/assets/referee.css`、`/assets/referee.js` | 品势静态资源 |
| `GET` | `/assets/sparring.css`、`/assets/sparring.js` | 竞技静态资源 |
| `POST` | `/api/join` | 传入设备 `token`，分配/恢复裁判席位；竞技超过 3 人返回 `FULL` |
| `GET` | `/api/state?token=...` | 返回模式、场次、参赛信息、品势分或竞技 `sparring` 状态 |
| `POST` | `/api/submit` | 品势提交 `roundId`、`standardTenths`、`presentationTenths` |
| `POST` | `/api/sparring/press` | 竞技按键 `token`、`side`（red/blue）、`points`（1/2/4）；返回 `accepted/awarded` 与最新状态 |

所有响应使用 UTF-8，禁止缓存。无效令牌返回 `NOT_JOINED`；错误模式、非进行阶段、冷却、席位已满分别返回明确错误码。

### 6.4 目录结构

```text
app/src/main/java/com/tkd/arena/
├─ MainActivity.java                  # 首页、场次管理、品势技术台、文件选择器
├─ CompetitionStore.java              # 比赛/名单/品势记录/竞技记录持久化
├─ ExcelService.java                  # 两类模板生成、解析、成绩导出
├─ SparringHostController.java        # 竞技主机 View 与计时/回合/胜负控制
├─ SparringIconView.java              # 拳头/躯干/旋转线框图标
├─ TimerGaugeView.java                # 品势进度条
└─ core/
   ├─ HostHttpServer.java             # HTTP 服务、两套状态机
   ├─ XlsxCodec.java                  # 最小 OOXML 读写
   └─ Json.java                       # 轻量 JSON 解析/序列化
app/src/main/assets/
├─ referee.html / referee.css / referee.js
└─ sparring.html / sparring.css / sparring.js
```

---

## 7. 构建与测试

### 7.1 构建

环境：JDK 17/21、Android SDK Platform 35、Gradle Wrapper 8.11.1、Android Gradle Plugin 8.10.1。

```powershell
$env:JAVA_HOME = "C:\path\to\jdk-21"
$env:ANDROID_HOME = "C:\path\to\Android\Sdk"
cd TKD-Poomsae
.\gradlew.bat assembleDebug
# 输出：app/build/outputs/apk/debug/app-debug.apk
```

工程 `gradle.properties` 已启用 `android.overridePathCheck=true`，支持中文路径。APK 同时复制到仓库根目录与工程根目录的 `TKD-Poomsae-host.apk`。

### 7.2 已执行验证

- **品势服务端集成**：38 项断言通过（J1–J7、FULL、未提交隐藏、提交锁定、均分、重置旧轮次拒绝、心跳超时、席位回收、监听通知）。
- **竞技服务端状态机**：19 项断言通过（J1–J3 上限、第 4 人拒绝、非 running 锁定、双人 0.5 秒确认、按键冷却、第三人等待、犯规加分、犯规上限判负、当回合/整体重置、回合结算、下一回合、重开末回合修正）。
- **Excel 单元测试**：品势与竞技模板可解析；竞技模板 65 行×7 列；竞技成绩 25 列且正确回读；原生 Android SAF 导入与导出已实际验证。
- **APK 校验**：`apksigner verify` 通过（v2 签名），`zipalign -c 4` 对齐通过，版本 `1.3.0 (4)`。
- **Android Lint**：`lintDebug` 通过，0 errors、34 个非阻断警告（文案硬编码、绘制期对象分配、targetSdk 提示等）。
- **模拟器真实运行**：Pixel 6 AVD（API 36）实际验证：
  - 品势评分、提交、展示得分与保存；
  - 竞技 3 位边裁加入、红方 +2 双人确认、犯规加分；
  - 10 秒内时间 `X.X秒` 读秒、回合结束、黑底休息、自动 ROUND+1 等待手动开始；
  - 平局后优势判定、红/青获胜页、自动保存回合小分；
  - 犯规上限自动结束、终止比赛双确认；
  - 已完成与待赛场次直接跳转、重开末回合后按当回合重置；
  - 系统文件选择器导出模板/成绩、导入竞技名单并替换待赛。
- **浏览器真实渲染**：竞技边裁红/青三键、双人确认提示、冷却、局间休息遮罩与横屏布局已验证。

### 7.3 已知边界

- 当前竞技只开放总分制与无击头模式，局胜制、WT 模式为预留禁用项。
- 竞技至少 2 位在线裁判才能得分；少于 2 位时按键锁定。
- 主机需手动开启系统热点；部分厂商系统可能限制读取热点网卡地址，此时可将主机 Wi-Fi 与手机接入同一局域网。
- 所有数据保存在主机本机（SharedPreferences JSON），卸载会清空；未实现云同步。
- Excel 仅支持 `.xlsx`，不支持 `.xls`。
- 主机退到后台会暂停倒计时；手机浏览器自动横屏受浏览器安全策略限制，会显示竖屏提示与横屏入口。
- 当前为可信局域网原型，未做账号、PIN、TLS 与防作弊签名；正式赛事应补充这些能力。

---

## 8. 后续计划

1. 竞技局胜制与 WT 模式。
2. 裁判名单绑定、二维码加入、抽签导入。
3. 成绩单打印与 PDF 导出。
4. 独立大屏展示端、多主机热备与操作审计。