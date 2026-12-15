<div align="center">

# TKD Match System

**面向校园、社区与中小型跆拳道赛事的轻量级局域网竞赛系统**

一台 Android 主机 + 1–7 台边裁手机浏览器，完成赛事创建、名单导入、现场评分、场次管理与 Excel 成绩导出。

`品势板块完整可用` · `1–7 位边裁` · `无外网依赖` · `Android 7.0+` · `v1.2.0`

</div>

![TKD Match System 赛事流程总览](TKD-Poomsae/docs/screenshots/workflow-overview.png)

> 流程图、局域网架构图为功能示意；**主机端截图来自 v1.2.0 APK 在 Pixel 6 模拟器（Android 16 / API 36）中的真实运行画面**；边裁端截图来自 Chromium 实际渲染，Excel 图片来自实际导出文件在 Microsoft Excel 中的预览。

---

## 项目简介

传统校园或社区跆拳道比赛常依赖纸质记分、人工汇总和昂贵的专用评分设备。TKD Match System 的目标，是用一台 Android 平板/手机作为**技术台主机**，让边裁直接使用自己的手机浏览器加入评分，在完全脱离外网的局域网环境中完成整场比赛。

当前 **v1.2.0** 已完整实现**品势**板块，包括赛事创建、Excel 名单导入、场次管理、边裁评分、展示得分即保存、最终成绩导出与记录删除；**竞技**板块可以创建比赛并进入占位页，正式计分将在后续版本接入。

---

## 核心功能

| 模块 | 能力 |
| --- | --- |
| 赛事首页 | 创建比赛（名称、品势/竞技、日期、地点）、查看比赛列表、进入比赛 |
| 场次管理 | 右上角入口；选择比赛后直接进入；管理名单、待赛场次、已完成成绩与删除 |
| Excel 名单 | `.xlsx` 导入、空白模板导出；每行按顺序生成 `场次 001、002…` |
| 现场加场 | 在“场次管理”点击 `＋空白场次`，生成姓名/单位/项目为空的现场场次 |
| 主机评分 | 横屏技术台、倒计时、J1–J7 在线卡片、开始/暂停、重置、下一局、展示得分 |
| 边裁端 | 无需安装 App；手机浏览器输入主机地址加入；蓝/红三键评分与提交锁定 |
| 保存规则 | 点击 `展示得分` 即保存/更新当前场次；`下一局` 只负责加载下一场 |
| 成绩导出 | 导出最终成绩 `.xlsx`：两项均分、最终得分、用时、J1–J7 分项明细 |
| 数据存储 | 比赛、名单、场次与成绩全部保存在主机本机，无需云端账号 |
| 网络通信 | Java `ServerSocket` 内置 HTTP 服务；局域网内轮询同步、心跳、自动重连 |

---

## 赛事流程

1. **创建比赛**：填写比赛名称、类型、日期和地点。
2. **导入名单 / 添加场次**：在“场次管理”中导入 Excel 名单，或添加空白现场场次。
3. **现场评分**：主机加载下一位选手，边裁在手机浏览器调整并提交分数。
4. **展示得分 = 保存**：全部在线边裁提交后点击“展示得分”，成绩立即保存并进入黑底大屏展示。
5. **进入下一场**：仅当当前场次已保存且名单存在下一场时，显示“下一局”。
6. **导出成绩**：在“场次管理”导出当前比赛的最终成绩 `.xlsx`。

---

## 局域网架构

![TKD Match System 局域网架构](TKD-Poomsae/docs/screenshots/network-topology.png)

- **主机端**：Android 原生 Java 应用，内置 HTTP 服务，默认监听 `8080`，被占用时自动尝试 `8081–8090`。
- **边裁端**：连接主机热点后，在浏览器访问主机顶部显示的地址，例如 `http://192.168.43.1:8080`。
- **自动编号**：前 7 台手机依次分配 `J1–J7`；第 8 台提示席位已满，有空位后自动重试。
- **状态同步**：边裁端约每 `350 ms` 同步一次状态；离线判定约 `2.8 s`，支持断线重连和主机重启后恢复默认分。
- **局域网独立运行**：不依赖互联网、云服务或外部数据库。

---

## 界面预览

> 以下主机端图片均来自 v1.2.0 APK 的真实运行截图：Pixel 6 AVD，Android 16 / API 36，横屏 `2400×1080`，仅裁去左侧模拟器显示挖孔留黑区域。

### 主机端（真实运行截图）

#### 赛事首页

![主机端赛事首页](TKD-Poomsae/docs/screenshots/host-home.png)

#### 场次管理

选择比赛、直接进入比赛，导入名单、导出模板、添加空白场次、导出成绩和选择性删除都在此完成。

![主机端场次管理](TKD-Poomsae/docs/screenshots/host-match-management.png)

#### 品势技术台

主机自动加载下一场待赛名单，显示倒计时、主机 IP、连接数量和在线边裁卡片；边裁未提交时分数显示 `--`。

![主机端品势技术台](TKD-Poomsae/docs/screenshots/host-poomsae-waiting.png)

#### 展示得分 = 保存

全部在线边裁提交后点击“展示得分”，当前场次立即保存，并进入黑底大屏展示。实测 3 位边裁均分 `3.70 + 5.80 = 9.50`，记录已写入场次 004。

![主机端展示得分](TKD-Poomsae/docs/screenshots/host-score-overlay.png)

#### 保存后按条件出现“下一局”

只有当前场次已保存且名单存在下一场时，`下一局` 才会出现。

![主机端下一局按钮](TKD-Poomsae/docs/screenshots/host-poomsae-next-visible.png)

<details>
<summary>查看更多主机端真实截图（创建比赛、全部提交、名单与成绩详情、空首页）</summary>

##### 创建比赛

![主机端创建比赛](TKD-Poomsae/docs/screenshots/host-create-competition.png)

##### 全部在线边裁已提交

![主机端全部提交](TKD-Poomsae/docs/screenshots/host-poomsae-all-submitted.png)

##### 场次管理与边裁给分明细

![主机端场次详情](TKD-Poomsae/docs/screenshots/host-match-management-details.png)

##### 空赛事首页

![主机端空首页](TKD-Poomsae/docs/screenshots/host-home-empty.png)

</details>

### 边裁端（真实浏览器截图）

| 手机横屏评分 | 提交后锁定 |
| --- | --- |
| ![手机横屏评分](TKD-Poomsae/docs/screenshots/referee-phone.png) | ![提交后锁定](TKD-Poomsae/docs/screenshots/referee-submitted.png) |

#### 桌面/平板横屏

![桌面横屏评分](TKD-Poomsae/docs/screenshots/referee-landscape.png)

<details>
<summary>查看竖屏旋转提示截图</summary>

![竖屏提示](TKD-Poomsae/docs/screenshots/referee-portrait-gate.png)

</details>

> 边裁端中央统一显示 `场次 001`、`场次 002` 等编号，不再显示英文 `ROUND`。

---

## Excel 名单导入与成绩导出

### 比赛名单导入模板

![比赛名单导入模板预览](TKD-Poomsae/docs/screenshots/excel-roster-preview.png)

- 模板位置：[`TKD-Poomsae/docs/templates/比赛名单导入模板.xlsx`](TKD-Poomsae/docs/templates/比赛名单导入模板.xlsx)
- 填写说明：[`TKD-Poomsae/docs/templates/README.md`](TKD-Poomsae/docs/templates/README.md)
- 模板工作表：`比赛名单`、`填写说明`
- 模板列：`序号 | 姓名 | 参赛单位 | 竞赛项目`
- **姓名**为必填项；参赛单位和竞赛项目可按实际填写，之后仍可在主机修改。
- 每个有姓名的行按顺序生成一个待比赛场次，例如前 8 位选手对应 `场次 001–008`。
- 已有待赛名单时，导入时可选择：
  - `替换待赛名单`：保留已完成成绩，替换尚未比赛的名单；
  - `追加到末尾`：保留旧名单，把新名单接在后面。
- 主机内也可点击 `导出模板` 直接另存空白 `.xlsx` 模板。

### 最终成绩导出预览

![最终成绩导出预览](TKD-Poomsae/docs/screenshots/excel-results-preview.png)

> 上图展示导出表前 9 个主要列；实际导出文件共 25 列，并包含“比赛信息”工作表。

导出字段包括：场次、姓名、参赛单位、竞赛项目、标准度均分、表现力均分、最终得分、比赛用时、设置时长、J1–J7 各自标准度/表现力、已提交裁判数、记录时间。

---

## 比赛、名单与场次规则

### 名单如何推进

1. 导入 Excel 后，每个有效名单行生成一个待比赛场次，编号从当前可用编号开始。
2. 进入比赛时，主机优先加载名单中编号最小的待赛选手，自动填入姓名、单位、项目。
3. 当前场次点击 `展示得分` 保存后，如果还有下一场：
   - `下一局` 按钮出现；
   - 点击后加载下一位名单并带入对应信息；
   - 边裁手机同步切到新的场次编号。
4. 不会在“下一局”时自动清空姓名和单位；名单信息和空白场次都由各自场次独立提供。

### 空白现场场次

1. 在右上角 `场次管理` 中选择比赛。
2. 点击 `＋空白场次`，系统在名单末尾添加一个新场次。
3. 该场次的**姓名、参赛单位、竞赛项目均为空**，可在技术台现场填写。
4. 当前已是最后一场且没有新增空白场次时，**不显示“下一局”**。
5. 添加空白场次后，如果当前场次已通过“展示得分”保存，`下一局` 会自动出现。

### 保存与删除

- `展示得分` 是保存成绩的入口；点击时自动保存或更新当前场次，随后进入黑底展示。
- `下一局` 不再保存成绩，只负责进入下一场。
- 当前场次未通过“展示得分”保存时，不会出现可用的“下一局”。
- 删除单个已完成成绩后，对应名单场次会回到“待比赛”状态。
- `清空成绩` 会删除该比赛已保存成绩，但保留比赛、名单、空白场次及编号进度。
- `删除比赛` 会同时删除该比赛、名单、场次和全部成绩，操作前有二次确认。
- 每场比赛未删除的成绩最多保留最近 500 场。

---

## 评分规则

1. 标准度满分 `4.0`，表现力满分 `6.0`。
2. 边裁每次只能以 `0.1` 为步进调整分数；达到 `0.0` 或上限后，越界按键自动禁用。
3. 标准度、表现力分别对已提交裁判取平均；未提交裁判不参与计算，也不在主机展示分数。
4. 两项均分和最终得分保留两位小数；为避免显示误差，先将两项均分四舍五入到两位小数，再相加得到最终得分。

   ```text
   标准度均分 3.63 + 表现力均分 5.43 = 最终得分 9.06
   ```

5. 只有至少 1 位边裁在线且**全部在线边裁均已提交**时，“展示得分”才可点击。
6. 边裁提交后本轮分数锁定；主机点击 `重置` 或 `下一局` 后解锁。

---

## 快速开始

### 1. 安装主机端

下载并安装仓库根目录 APK：[`TKD-Poomsae-host.apk`](TKD-Poomsae-host.apk)。

系统要求：Android 7.0 及以上（`minSdk 24`），建议使用横屏平板或大屏手机作为主机。

### 2. 创建比赛

1. 打开 **TKD 竞赛系统**，进入赛事首页。
2. 点击 `＋ 创建比赛`，填写比赛名称、类型、日期和地点。
3. 点击 `创建并进入比赛`。

### 3. 导入名单或添加空白场次

1. 点击右上角 `场次管理`，选择比赛。
2. 点击 `导入Excel`，选择按模板填写的 `.xlsx` 文件。
3. 现场临时加人时，点击 `＋空白场次`。
4. 需要马上切换比赛时，点击 `进入比赛` 直接跳转到对应技术台。

### 4. 开启热点并让边裁加入

1. 主机打开系统个人热点（建议 2.4 GHz 兼容模式）。
2. 边裁手机连接该热点。
3. 主机顶部会显示类似 `http://192.168.43.1:8080` 的地址，可点击复制。
4. 边裁在手机浏览器输入该地址，自动加入并获得 `J1–J7` 编号。

### 5. 完成一场并保存

1. 主机核对/填写姓名、单位、项目，点击 `开始计时`。
2. 边裁调整标准度和表现力，点击 `提交`。
3. 全部在线边裁提交后，主机点击 `展示得分`，成绩立即保存并显示大屏得分。
4. 点击黑屏任意位置关闭展示；如果还有下一场，点击 `下一局` 继续。
5. 比赛结束后，在 `场次管理` 点击 `导出成绩` 保存 `.xlsx`。

---

## 项目结构

```text
TKD_MatchSystem/
├─ README.md                         # 项目主页
├─ TKD-Poomsae-host.apk              # 可直接安装的主机 APK
└─ TKD-Poomsae/                      # Android 工程
   ├─ README.md                      # 品势版详细说明
   ├─ app/src/main/
   │  ├─ assets/
   │  │  ├─ referee.html             # 边裁单页
   │  │  ├─ referee.css              # 横屏响应式样式
   │  │  └─ referee.js               # 同步、计分、提交、重连
   │  ├─ java/com/tkd/arena/
   │  │  ├─ MainActivity.java        # 赛事首页、技术台、场次管理
   │  │  ├─ CompetitionStore.java    # 比赛、名单、场次、成绩持久化
   │  │  ├─ ExcelService.java        # 名单模板/解析、成绩导出
   │  │  ├─ TimerGaugeView.java      # 倒计时进度条
   │  │  └─ core/
   │  │     ├─ HostHttpServer.java   # 内嵌 HTTP 服务与评分状态机
   │  │     ├─ XlsxCodec.java        # 无依赖 XLSX 读写
   │  │     └─ Json.java             # JSON 工具
   │  └─ res/                        # 图标、主题与基础资源
   ├─ docs/screenshots/              # 实际截图与说明图
   ├─ docs/templates/                # Excel 导入模板与说明
   ├─ gradle/wrapper/                # Gradle 8.11.1 Wrapper
   ├─ build.gradle / settings.gradle
   └─ gradlew / gradlew.bat
```

---

## 技术实现

| 层级 | 技术 |
| --- | --- |
| 主机端 | Android 原生 Java，`minSdk 24` / `targetSdk 34` / `compileSdk 35` |
| 主机 UI | 原生 View 布局、横屏沉浸式、自定义进度条与弹窗 |
| 局域网服务 | Java `ServerSocket` 自实现 HTTP/1.1，无 Web 框架 |
| 边裁端 | HTML5 + CSS3 + 原生 JavaScript，无构建步骤 |
| 状态同步 | `fetch` 轮询 + 心跳超时 + 服务端 `roundId` 防旧提交 |
| 数据存储 | `SharedPreferences` + JSON，比赛/名单/场次/成绩分层归档 |
| Excel | 自实现 OOXML `.xlsx` 读写，无 Apache POI 等第三方库 |
| 构建 | Gradle 8.11.1、Android Gradle Plugin 8.10.1 |

### 本地接口

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| `GET` | `/`、`/referee.html` | 边裁评分页面 |
| `GET` | `/assets/referee.css`、`/assets/referee.js` | 页面静态资源 |
| `POST` | `/api/join` | 设备令牌加入/恢复裁判席位 |
| `GET` | `/api/state?token=...` | 同步参赛信息、`matchNumber` 场次与自身锁定状态 |
| `POST` | `/api/submit` | 提交本轮分数，服务端校验 `roundId`、范围和重复提交 |

更详细的实现说明见 [`TKD-Poomsae/README.md`](TKD-Poomsae/README.md)。

---

## 从源码构建

环境要求：JDK 17/21、Android SDK Platform 35、支持 AGP 8.10.1 的 Android Studio 或 Gradle 8.11.1。

```powershell
cd TKD-Poomsae

# Windows
.\gradlew.bat assembleDebug

# macOS / Linux
./gradlew assembleDebug
```

构建产物：

```text
TKD-Poomsae/app/build/outputs/apk/debug/app-debug.apk
```

也可以直接用 Android Studio 打开 `TKD-Poomsae/` 后点击 Run。

> 项目不提交 `local.properties`；Android Studio 会自动生成，命令行构建可通过 `ANDROID_HOME` 指定 SDK。`gradle.properties` 已启用 `android.overridePathCheck=true`，支持中文路径构建。

---

## 验证情况

- **Gradle**：`clean assembleDebug` 构建成功，APK 已同步到仓库根目录和工程目录。
- **APK**：`apksigner verify` 通过（v2 签名），`zipalign` 对齐校验通过；v1.2.0（versionCode 3）。
- **Android Lint**：0 errors，非阻断警告主要涉及中文文案硬编码、绘制期对象分配与 targetSdk 提示。
- **服务端集成测试**：38 项断言通过，涵盖席位上限、分数隐藏、提交锁定、均分、重置、心跳超时、旧令牌失效等。
- **场次状态测试**：`idle / poomsae / sparring`、`resetRound(n)`、`matchNumber` 输出与递增测试通过。
- **Excel 兼容性**：模板与成绩导出文件已在 Microsoft Excel 中实际打开；可解析 Microsoft Excel 原生保存的 `.xlsx` 名单。
- **浏览器联调**：桌面 `1280×720`、手机 `844×390`、竖屏 `390×844` 下完成评分、提交锁定、`场次 007 → 008`、模式切换、等待与重连测试。
- **主机端真实运行验证**：在 Pixel 6 模拟器（Android 16 / API 36，x86_64）成功安装并启动 v1.2.0 APK，实际验证了赛事首页、创建比赛弹窗、场次管理、选择比赛后进入、名单自动带入、3 位边裁在线卡片、提交后分数展示、“展示得分”保存成绩、保存后出现“下一局”，以及点击“下一局”加载 `场次 005 · 陈晨`。
- **截图来源说明**：主机端截图全部抓取自上述真实运行 emulator；赛事流程总览和局域网架构图仅作功能示意；实体平板上的厂商热点网卡 IP 选择仍需现场验收。

---

## 版本进展

### v1.2.0（当前）

- [x] 赛事首页、创建比赛与比赛列表
- [x] 场次管理中选择比赛并直接进入
- [x] Excel 比赛名单导入、空白模板导出
- [x] 名单按行生成 `场次 001、002…`
- [x] `＋空白场次` 与现场手动录入
- [x] `展示得分` 即保存当前场次
- [x] 最后一场未新增场次时不显示“下一局”
- [x] 最终成绩导出 Excel（25 列，含 J1–J7 分项）
- [x] 单场删除、待赛场次移除、清空成绩、删除比赛
- [x] 边裁端显示“场次”而非 `ROUND`

### 后续计划

- [ ] 竞技板块：回合、计时、警告/扣分、犯规与胜负判定
- [ ] 裁判名单、项目预设与抽签导入
- [ ] 成绩单打印、PDF 导出
- [ ] 主机二维码加入裁判、裁判身份绑定
- [ ] 外接大屏独立展示端与多主机热备

---

## 已知限制

- 当前只有**品势**可完整计分；竞技比赛可创建但只显示占位页。
- 主机需手动开启系统热点，应用不会修改系统热点设置。
- Excel 仅支持 `.xlsx`，不支持旧版 `.xls`。
- 所有数据保存在主机本机，卸载应用会清空；尚未提供云同步。
- 当前定位为可信局域网赛事原型，未加入账号、PIN、TLS 与防作弊签名。
- 主机切到后台时计时器会暂停，避免后台时间继续流逝。

---

## 文档与资源

- [v1.2.0 主机 APK](TKD-Poomsae-host.apk)
- [品势版详细说明](TKD-Poomsae/README.md)
- [比赛名单导入模板.xlsx](TKD-Poomsae/docs/templates/比赛名单导入模板.xlsx)
- [导入模板填写说明](TKD-Poomsae/docs/templates/README.md)
- [截图与示意图目录](TKD-Poomsae/docs/screenshots/)
- [工程目录](TKD-Poomsae/)

---

## License

本仓库暂未添加开源许可证。如需公开发布、分发或商用，请先补充合适的 `LICENSE` 文件并取得相关作者许可。
