# 青简 Android 插件发现与激活修复实现计划

> **面向 AI 代理的工作者：** 必需子技能：使用 subagent-driven-development（推荐）或 executing-plans 逐任务实现此计划。步骤使用复选框（`- [ ]`）语法来跟踪进度。

**目标：** 让青简在 Android 上真正可加载、可列出、可切换，并用实际输入证明模型参与。

**架构：** 对齐 Android 插件描述与 APK 内库名，保留逻辑 ID。按发行包、设备加载、列表与切换、模型四层验收，前一层未过不调整后一层。

**技术栈：** Fcitx 5.1.22、Android ARM64、CMake/Gradle、JNI、Kotlin/JUnit、Rust bridge。

**规格：** 本文“证据与边界”和“验收矩阵”；参照 `docs/qingjian/README.md`。仅供评审，未获实施授权。历史计划对 OnDemand 的归因由本文更正。

## 全局约束

- 本轮只出计划；不改产品、测试、配置、子模块或发布流程。下文均为未来操作。
- 保留应用 ID、语音/AIDL、剪贴板、用户词库、已装模型和输入法顺序。不得要求清数据；不伪造列表、加载状态或模型标记。
- 不把 APK 静态检查、Rust 单测或 CI 通过当作 Android 真机成功。不记录用户输入、前文或完整私人日志。

## 审查重点（Review Focus）

1. 测试须捕获“配置和库都存在，但文件名不匹配”。
2. 定位成功后，动态依赖或工厂初始化仍可能失败。
3. 老用户升级后，旧资产或旧输入法组可能保留；应无损恢复。
4. 没有活动输入框时，不得把写入默认配置当作已切换；手选英文不得被反复覆盖。
5. 状态快照过期、模型切换或未加载时，不得以历史状态判成功。

---

## 证据与边界

- 用户 v0.5.6 Release 日志（文件摘要前缀 b1567334，15、19 行，构建 b22273db1）918–919、1044–1045、1101–1102 三次出现 `Could not locate library qingjian.so for addon qingjian.` → `Could not load addon qingjian`；937、1067、1120 行记录切换入口失败，995、1062、1125 行可见拼音成功。截图一仍是拼音并提示切换失败，截图二已启用与可添加两处均无青简。
- 已只读核对 v0.5.6 APK（SHA-256 `51823610621e5bedf637a013d8b21a69a7cb1af580e045e00e853696ccf42c33`）。`assets/descriptor.json` 中青简和拼音 addon 配置摘要均与包内文件一致。按包内 Library 字段推导：青简 `qingjian` → `qingjian.so` 不存在，实际 `lib/arm64-v8a/libqingjian.so`；对照 `libpinyin` → `libpinyin.so` 存在。青简动态符号表定义了 `fcitx_addon_factory_instance_qingjian`，不等于设备已解析它。
- `app/src/main/cpp/androidaddonloader/androidaddonloader.cpp:30–69` 按 Library 追加 `.so`，不补 `lib`。54 行表示路径集合为空，未进入 60 行加载，更未到 `androidaddonloader.h:36–53` 的工厂解析。不是本次日志证明的权重损坏、推理超时或权限错误。
- 以下路径相对于 `lib/fcitx5/src/main/cpp/fcitx5/src/lib/fcitx/`：`addonmanager.cpp:50–53,203–204,369–378` 将失败插件标为无效并排除；`inputmethodmanager.cpp:44–47,171–194,232–244` 要求静态条目所属插件在有效集合中。故不是单纯未添加。`app/src/main/cpp/native-lib.cpp:173–177` 在修改组前即返回 false。`InputMethodListFragment.initialize()` 只展示 available 减 enabled。
- `instance.cpp:1450–1454` 先加载插件，再枚举输入法。只读静态交叉检查：旧包青简库中名称含 `5fcitx` 的 111 个不同未定义符号在包内有对应定义；这仅缩小排查范围，不证明所有依赖或设备动态加载成功。
- 纠偏：按需加载不等于静态条目不可见。v0.5.6 改了加载时机与默认项，却未改库名。旧测试只查字符串，没按加载器规则验证产物。v0.5.5 日志不能反推出同样的首次失败。
- 选择：优先修 Android 专属配置，不改通用加载器、不改库产物名、不添加兼容副本。保持 `OnDemand=False` 和现有默认项不动以隔离变量；其常驻开销与强制抢回输入法问题单独评估，不用改默认掩盖加载错误。

## 文件职责（拟议）

- `lib/qingjian/src/main/cpp/data/addon/qingjian.conf:6` 唯一生产修复点。`lib/qingjian/src/main/cpp/data/inputmethod/qingjian.conf`、`factory.cpp` 和 `CMakeLists.txt:77–100` 只核对。不要编辑构建生成的 `app/src/main/assets/usr/` 或 Linux 上游配置。
- `app/src/test/java/org/fcitx/fcitx5/android/qingjian/QingjianInputMethodConfigTest.kt` 源配置约束；新增 `scripts/check_qingjian_apk.py` 和 `scripts/test_check_qingjian_apk.py` 验收最终 APK；`.github/workflows/build-arm64.yml`、`.github/workflows/auto-release.yml` 在构建之后、上传或打标签之前调用。
- `docs/qingjian/README.md`、`docs/superpowers/plans/2026-12-21-qingjian-model-pipeline-audit.md` 在后续实施时修订旧结论。余下代码只做观察，除非出现新证据并另行批准。

### 任务 1：建立能复现旧包错误的检查

- [x] 在现有 JVM 测试新增 `androidLibraryMatchesModule()`，解析对应节，断言 `Library == "libqingjian"`、`Addon == "qingjian"`，不以 `OnDemand` 或源码中出现方法名代替它。
- [x] 新增只读 `check_apk(path: Path, abi: str) -> None` 的测试，构造最小 ZIP：`test_wrong_stem` 必须报告期望 qingjian.so、实际 libqingjian.so；`test_good` 通过；`test_wrong_abi`、`test_stale_descriptor`、`test_wrong_addon`、`test_double_suffix` 均拒绝。CLI 参数为 APK 路径和 `--abi arm64-v8a`，不通过返回非零。
- [x] 运行 `./gradlew :app:testDebugUnitTest --tests '*QingjianInputMethodConfigTest*'`，确认旧配置因缺失 lib 前缀红灯。先跑 `python3 -m unittest discover -s scripts -p 'test_check_qingjian_apk.py'` 确认缺少检查器，再实现 ZIP/INI/摘要校验并重跑至绿。
- [x] 用 `python3 scripts/check_qingjian_apk.py /tmp/Fcitx5-0.5.6.apk --abi arm64-v8a` 确认真实旧包因文件名错误失败，不是文件不存在。检查包内两份配置和 descriptor 的 files 映射，精确匹配 `lib/<abi>/<Library>.so`；不自动补 lib。旧包不存在时先按上述摘要核对原始发行资产。

### 任务 2：最小生产修复与构建门禁

- [x] 仅将 Android addon 节 `Library=qingjian` 改为 `Library=libqingjian`，不带 `.so`。逻辑名称、工厂后缀、输入法 Addon、模型目录和 JNI 参数仍为 `qingjian`。
- [x] 重跑任务 1 的 JVM 与脚本测试。运行 `CI=1 ./gradlew :app:assembleDebug -PbuildABI=arm64-v8a`，对本次新生成的唯一目标 APK 执行检查器；另在干净 CI 构建中检查实际 Release 包，禁止复用旧输出。
- [x] 对该包的 ARM64 库核验动态表中工厂符号已定义且可见，依赖能在包内或系统解析；设备实载另验。将检查器接入上述两个工作流的实际产物路径，失败阻断上传、打标签和发布；不修改签名或版本规则。
- [x] 审查仅含测试、配置、检查器及门禁的差异，获授权后本地提交 `fix(qingjian): match Android addon library to packaged module`。先提供非公开、可覆盖安装的同签名候选包，不先发布再验证。

### 任务 3：验收矩阵与停止条件

- [ ] **先覆盖升级**：原设备保留 v0.5.6 的拼音、English 和已下载模型。记录基线失败；同签名安装候选包后冷启动，按本次进程采集日志。要求 `Loaded addon qingjian`，无该插件 locate/load/factory/create 错误。若仍找旧名，查 `DataManager.sync()` 的 descriptor 差异、实际部署文件及覆盖来源；若找新名失败，查 ABI、实际原生库目录与 `FCITX_ADDON_DIRS`；若进入动态加载才失败，按加载器 65–67、80–81、94–97 行分流。任一失败均停止，不调模型。
- [ ] **列表**：启动后重新打开输入法页。`availableIme()` 含唯一 `qingjian`；未启用时在添加列表，已启用时在主列表且不重复。另用独立干净环境验证中文新配置，不清用户数据。动态枚举数量为零不能单独否定静态注册。
- [ ] **切换**：分别在无活动输入框和有输入框时操作，核对组、默认项、真实活动上下文、空格标签及重启后结果；不以 toast 或缓存为准。切换 English、拼音，再换应用/重开键盘，检查是否被强制抢回。现有 `ensureInputMethod` 无活动上下文也可能返回 true，服务三个入口又会重复请求；该风险在代码审查中已确认存在，不能只凭库名修复放行；按下节独立评估，不混入单变量定位。
- [ ] **模型**：先不启用模型，确认青简基本候选可上屏。再分别选知意轻量和通变，输入后重新进入设置，核对新鲜、匹配当前模型的 `choice_loaded` 或 `sentence_loaded && generative`，切换后旧快照不能当成功。知意用“这个苹果很”+ `tian` 比较无模型和启用后的首选；通变用 `jintian` 检查生成候选；记录标记和实际候选。个性化排序不作唯一判据。设备无法确认内部状态时记为未验证。
- [ ] `RUSTUP_TOOLCHAIN=1.100.0 cargo test --manifest-path lib/qingjian/rust/Cargo.toml`；确认词典与两套权重实际在位，再以 `QINGJIAN_TEST_MODEL_ROOT=/tmp/qj-models` 运行同命令追加 `--test models -- --ignored --nocapture --test-threads=1`，要求确有首选变化与生成断言执行，不能接受缺资源提前返回。补跑 `./gradlew :app:testDebugUnitTest --tests '*Qingjian*Test*' --tests '*AndroidFrontendExportsTest*'`。
- [ ] 升级时同时确认 `core/data/DataHierarchy.kt:87–96` 不因旧摘要命中而跳过更新，已部署 addon 配置得到新值。若设备无法直接读取私有目录，用加载器实际解析到的库名或受控测试环境验证，不要求用户 root。
- [ ] 记录版本、ABI、包摘要、升级/新装、启动日志与界面结果，更新上述文档并单独提交。无设备或任一关未过不宣称真机解决；失败时退回已知可用拼音，保留用户数据。合并及发布另需授权，注意 master 自动发布。

### Review 结论与交付前置项（未实施）

两次独立只读审查均支持库名不匹配的判断。审查指出旧提交没有 APK 检查器和门禁，这正是任务 1、2 的未来交付物，不是本轮已完成项。另有两个会在插件可加载后暴露的风险，作为交付阻断项单独处理，建议先完成任务 3 的基线观察，再经确认执行以下方案：

- [ ] 在 `app/src/test/java/org/fcitx/fcitx5/android/qingjian/QingjianActivationTest.kt` 增加 `manualChoiceSurvivesReopen`、`noContextIsNotActive`、`missingEntryDoesNotChangeGroup`、`repeatedRequestIsIdempotent`。先验证持续选中模型会重复发起切换、无输入框也会返回成功的旧行为；必须在 Android 设备上补验 JNI 结果，不能只测策略。
- [ ] 建议仅在用户明确选用模型或点切换时产生一次请求，重启后在普通输入框获取焦点时消费一次；手动切换或取消选择时撤销，不因已装模型长期强制选择。`FcitxInputMethodService.kt:241,273,810,846` 不再以缓存或模型存在作为持续切换依据；`QingjianSettingsFragment.kt` 和 `QingjianDownloadService.kt` 分别处理显式选择与下载完成，保留手动选择优先。此项涉及交互策略，需另行确认。
- [ ] `native-lib.cpp` 的 `ensureInputMethod` 先检查条目、组成员和加载结果，再按需写组并回读，实际切换后核对活动上下文。JNI 与 `core/Fcitx.kt`、`core/FcitxAPI.kt` 同步区分 `FAILED / ENABLED_ONLY / ACTIVE`，不从缓存推断 ACTIVE。`QingjianSettingsFragment.kt:433–457` 仅 ACTIVE 提示已切换，其他状态分别提示失败或已启用待切换；走双语资源。按任务 3 复验并独立提交。

**当前决策：** 可确认 v0.5.6 的首个阻断点；不批准仅凭静态检查发布。没有执行以上任务。


## 执行记录（2026-12-22，本地）

- 任务 1：`QingjianInputMethodConfigTest` 先按旧配置红灯；`scripts/test_check_qingjian_apk.py` 7 项通过；旧 v0.5.6 APK 检查器非零退出并报告 `qingjian.so` 缺失、实际存在 `libqingjian.so`。
- 任务 2：`lib/qingjian/src/main/cpp/data/addon/qingjian.conf` 已改为 `Library=libqingjian`；`assembleDebug -PbuildABI=arm64-v8a` 成功，候选 APK 检查器通过，包内 `OnDemand=False`、`default/zh_CN 0=qingjian`。CI/release 工作流已增加检查门禁，尚未推送/发布。
- 任务 3：JVM Qingjian 套件 + `AndroidFrontendExportsTest` 共 31 通过；Python 检查器 7 通过；真机升级/列表/切换/模型验收**未执行**，无设备可用。
- Review 阻断项的本地处理：新增 `QingjianInputMethodPolicy`，只从 `pinyin` 迁移到青简，不覆盖用户手选的 English/其他输入法；服务使用 `currentIme()` 而不是可能尚未回填的 `inputMethodEntryCached`；`ensureInputMethod` 改为三态 `FAILED/ENABLED_ONLY/ACTIVE`，原生区分“无活动上下文”和“有上下文但切换未确认”，设置页仅在 ACTIVE 提示“已切换”，ENABLED_ONLY 提示“已启用，仍未确认切换”。这是一次性迁移的安全收敛；持久 pending 队列未引入。
- Ruling: 采用“仅从拼音迁移”的收敛策略，避免覆盖显式输入法选择；代价是用户若在模型仍选中时手动切回拼音，下次聚焦仍会迁移到青简。后续如需完全保留手选拼音，应引入显式一次性激活状态并在用户手动切换时撤销。
- Ruling: 未在有设备验收前推送 master、合并或发布；当前只保留本地实现和候选 APK，符合计划“合并及发布另需授权”。
