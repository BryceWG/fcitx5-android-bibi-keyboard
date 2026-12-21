# 青简模型加载/调用/首候选重排全链路审计与修复

日期：2026-12-21
基线：`702c1a3d0`（v0.5.4）→ 修复目标版本 v0.5.5（patch）

## 审计范围

app 下载/选择（`QingjianModelStore`、`QingjianDownloadService`、`QingjianModelDownloader`）→ `model.json` →
C++ `Connection` → Rust `Bridge` → `third_party/qingjian` 的 Loader/Router/Engine/Choice/Sentence →
服务端 Frame → C++ addon 的 `✦模型` 标记与同 revision 补画。

## 主要发现与修复

| 级别 | 问题 | 修复 |
|---|---|---|
| Critical | `Connection::preloaded_` future 与 `handle_` 双重持有同一裸指针，析构/close 后重连存在 double free / UAF；预加载失败永不重试 | `open()` 先 move future 再 get；`close()`/析构先消费并清空 future，失败可重试 |
| Critical | 通变生成超过 2 秒后停止轮询，晚到结果永久丢弃，长句完全没有模型参与/标记 | Linux server 不再因超时 `stop()` 轮询；继续等待，用户上屏/清空时统一收尾 |
| Critical | `model.json` 取消下载竞态可覆盖 CANCELLED 为 SUCCEEDED 并写选择/重启；取消断连被当失败 | 取消递增 generation、状态带 attempt、读循环在 disconnect 返回 EOF 时也识别取消、唯一临时目录、重启期间取消时恢复旧选择 |
| Important | 旧 `model_rescored` 是跨请求全局状态：翻页/翻译/空帧/无 query 的 Key 会误标，C++ `modelMarked` 提前置位会丢标记 | 标记改为 `Frame.model_rescored`，由产生该帧的 query 写入（仅第 0 页）；C++ 只在真正画出 ✦ 后置位，render 前清位，清零时复位 |
| Important | 知意 `char_table` 字分布已影响整句但 `last_model_used` 未置位（假阴性） | `char_table` 命中缓存并参与路径打分时置位；新增 core 回归断言 |
| Important | 设置页“模型状态”只检查文件存在，Rust `model_status` 是未接线死代码 | Bridge 写真实 `model-status.json`（enabled/name/model/tier/loaded 标志，5 秒心跳），Kotlin 读取并校验选择匹配与新鲜度（60 秒）；未确认加载不再显示“当前使用” |
| Important | 下载完成/切换后 fcitx 重启可能因 STARTING/STOPPING 保护静默 no-op，异常被吞 | 新增后台 `restartFcitxBlocking()`，等待瞬态后 stop/start；设置页重启失败 toast；下载服务重启失败标记失败 |
| Important | C++ 路径与 StandardPaths 缓存可能分叉 | native 启动显式设置 `QINGJIAN_USER_DIR=<extData>/data/qingjian` |
| Important | `model.json`/`settings.json` 并发读改写丢更新；固定 `.part` 临时文件 | 写入函数串行化 + 唯一临时文件 + 失败清理 |
| Important | 损坏 `.qjm`/空模型文件被当作已安装 | `.qjm` 校验 `QINGJIAN` magic 与最小长度；zhiyi 四文件非空 |
| Important | 下载取消在单源/最后源被映射为失败；同模型重试临时目录竞争 | 见上，控制对象取消优先；唯一 work dir；part 字节数校验 |
| Important | 设置页文案/文档与实现漂移；CI 未跑 v0.5.1 导出回归 | 同步 README/ARCHITECTURE/UPSTREAM；CI 增加 `AndroidFrontendExportsTest` |
| Minor | 死字段 `opening`/`fd()`/`watcher`、未用字符串、`summary`/part bytes 未使用、`setCandidatePagingMode` 空指针 | 删除死字段；使用 summary/part bytes；补充空指针保护；清理未用字符串；`TarGz` 注释与实现一致 |

## 验证

- Rust bridge：`cargo test --manifest-path lib/qingjian/rust/Cargo.toml` → unit 2 + ffi 1 + protocol 8 全通过。
- 模型 smoke（真实 `/tmp/qj-models` fixture，debug）：知意/通变均加载成功并达到 `model_rescored=true`；通变输出 Generated 候选。
- qingjian-core choice 测试：19 通过；`char_table` 测试新增 `last_model_used` 断言。
- JVM：Qingjian 套件 + `AndroidFrontendExportsTest` 共 27 测试通过（下载断连取消、attempt、runtime status 等新增）。
- 构建：`./gradlew :app:assembleDebug -PbuildABI=arm64-v8a` 成功。

## 待真机验证

- v0.5.5 真机输入 `wo xiang ni`（知意短句）、长句（通变 6+ 音节/长拼音）观察 `✦模型` 与首候选变化。
- 设置页“模型工作状态”是否显示“模型已在 fcitx 中加载”。
- 模型加载失败/文件缺失时状态是否为未确认/缺失，不再显示“当前使用”。
- 取消下载后不自动切换模型；下载期间切换“不使用本地模型”不受影响（当前仍需确认该交互）。
