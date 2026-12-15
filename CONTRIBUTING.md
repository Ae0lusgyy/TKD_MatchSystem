# 开发与贡献指南

本文档面向维护者和二次开发者，说明工程结构、构建方式、编码约定、测试要求和文档更新规则。

---

## 1. 技术栈

| 层级 | 技术 |
| --- | --- |
| 主机端 | Android 原生 Java 11，`minSdk 24` / `targetSdk 34` / `compileSdk 35` |
| 构建工具 | Gradle Wrapper 8.11.1、Android Gradle Plugin 8.10.1 |
| 本地服务 | 自实现 `ServerSocket` HTTP/1.1，无第三方 Web 框架 |
| 边裁端 | 纯 HTML / CSS / JavaScript，随 APK assets 打包 |
| Excel | 自实现 OOXML `.xlsx` 读写（`XlsxCodec`），无 Apache POI 依赖 |
| 数据 | `SharedPreferences` + JSON 持久化 |

---

## 2. 目录结构

```text
TKD_MatchSystem/
├─ README.md                         # 仓库首页与文档导航
├─ CHANGELOG.md                      # 版本更新日志
├─ CONTRIBUTING.md                   # 本文件
├─ SECURITY.md                       # 局域网安全与数据说明
├─ docs/                             # 用户/部署/验收/发布文档
├─ TKD-Poomsae-host.apk              # 可安装主机 APK
└─ TKD-Poomsae/                      # Android 工程
   ├─ README.md                      # 工程、接口、状态机说明
   ├─ app/src/main/java/com/tkd/arena/
   │  ├─ MainActivity.java            # 赛事首页、品势技术台、场次管理、Excel
   │  ├─ SparringHostController.java  # 竞技技术台与计时/回合/胜负
   │  ├─ CompetitionStore.java        # 比赛/名单/记录持久化
   │  ├─ ExcelService.java            # 模板与成绩导入导出
   │  └─ core/
   │     ├─ HostHttpServer.java       # HTTP 服务与两套状态机
   │     ├─ XlsxCodec.java            # XLSX 编解码
   │     └─ Json.java                 # JSON 工具
   ├─ app/src/main/assets/            # 品势/竞技边裁网页
   └─ docs/                           # 引擎截图、模板
```

---

## 3. 构建

环境要求：

- JDK 17 或 21
- Android SDK Platform 35
- Android Studio（支持 AGP 8.10.1）或命令行 Gradle 8.11.1

Windows：

```powershell
cd TKD-Poomsae
$env:JAVA_HOME = "C:\path\to\jdk-21"
$env:ANDROID_HOME = "C:\path\to\Android\Sdk"
.\gradlew.bat clean assembleDebug lintDebug
```

macOS / Linux：

```bash
cd TKD-Poomsae
./gradlew clean assembleDebug lintDebug
```

输出：

```text
TKD-Poomsae/app/build/outputs/apk/debug/app-debug.apk
```

工程不提交 `local.properties`。`gradle.properties` 中的 `android.overridePathCheck=true` 用于支持中文路径构建。

---

## 4. 开发约定

1. **保持核心无 Android 依赖**：`app/src/main/java/com/tkd/arena/core/` 中的 `HostHttpServer`、`Json`、`XlsxCodec` 使用标准 JDK，便于 JVM 集成测试。
2. **不随意引入依赖**：当前项目刻意保持零第三方运行时依赖；新增依赖前需评估离线可用性和 APK 体积。
3. **兼容旧数据**：修改 `Competition`、`ScheduleEntry`、`ContestRecord` 等模型时，`fromJson` 必须兼容缺失字段并使用安全默认值。
4. **UI 横屏与中文**：主机固定横屏；所有面向用户的文案使用简体中文，保持按钮/提示与 README 一致。
5. **状态机集中于服务端**：主机与浏览器只渲染状态，规则判断（裁判上限、双人确认、冷却、提交锁定等）必须由 `HostHttpServer` 统一处理。
6. **音效可合成**：当前提示音由 `ToneGenerator` / `AudioTrack` 合成；如改为音频文件，需处理线程与生命周期释放。
7. **不要破坏场次可追溯性**：已完成场次重开必须恢复原有数据，重置整场必须正确删除记录并恢复待赛。

---

## 5. 行为修改检查清单

每次修改游戏规则或场次逻辑时，至少检查：

- [ ] 品势和竞技是否保持同一套场次编号/归档语义
- [ ] 重置整场是否删除原记录并保留名单场次
- [ ] 重开已结束场次时是否锁定直接开始
- [ ] 自动跳转是否符合“后续未赛 → 前面未赛 → 最后场次”的顺序
- [ ] 裁判在线人数、双人确认、冷却、计时阶段是否正确
- [ ] Excel 模板/导出字段是否与模型同步
- [ ] 是否同步更新了 `README.md`、`TKD-Poomsae/README.md`、`CHANGELOG.md` 和相关 docs
- [ ] 是否更新了 `versionCode` / `versionName` 并重新校验 APK

---

## 6. 测试建议

### 构建检查

```powershell
.\gradlew.bat clean assembleDebug lintDebug
```

### 服务器状态机 JVM 测试

项目维护时的集成测试覆盖：

- 品势核心 38 项（J1–J7、提交锁定、均分、重置、心跳、旧令牌）
- 竞技状态机 21 项（裁判上限、双人确认、冷却、犯规、计时、重置、回合）
- 重开专项 8 项（品势分数恢复、离线卡片、竞技 `0:00`）
- Excel 模板解析与 25 列导出

测试脚本通过标准 JDK 直接连接 `HostHttpServer`，不依赖 Android 框架。

### 模拟器回归重点

1. 创建品势、竞技各一场并导入模板。
2. 手机浏览器加入，验证品势 J1–J7、竞技 J1–J3。
3. 品势提交/展示得分/保存/重置/重开。
4. 竞技开赛保护、犯规阶段、计时、休息、胜负判定、重置整体。
5. 场次管理的任意跳转、删除、空白场次、导出。
6. 自动跳转三种分支：后续未赛、前面回找、全部完赛提示。

---

## 7. 发布流程

1. 确认 `TKD-Poomsae/app/build.gradle` 的 `versionCode` / `versionName`。
2. 更新 `CHANGELOG.md`、README、正式版发布说明和测试验收报告。
3. 执行 `clean assembleDebug lintDebug`。
4. 执行 `apksigner verify`、`zipalign -c 4`。
5. 将 `app-debug.apk` 同步到：
   - 仓库根目录 `TKD-Poomsae-host.apk`
   - `TKD-Poomsae/TKD-Poomsae-host.apk`
6. 校验三个 APK 的 SHA-256 一致。
7. 提交 Git 并创建对应版本标签（由仓库所有者执行）。

---

## 8. 文档同步要求

以下改动必须同时更新文档：

- 新增/更改比赛规则 → `docs/用户操作手册.md`、根 README、工程 README
- 改动 Excel 列或模板 → `docs/templates/README.md`、模板文件、README 预览
- 改动版本 → `CHANGELOG.md`、`docs/正式版发布说明.md`
- 改动网络/语音/兼容性 → `docs/局域网部署与排障.md`、`SECURITY.md`
- 新增真实测试结果 → `docs/测试验收报告.md`