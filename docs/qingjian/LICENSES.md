# 许可证与分发说明

本 fork 原始代码为 LGPL-2.1-or-later（根 `LICENSE` 保留）。本次接入包含 GPL-3.0-or-later 的青简源码与插件适配；**包含青简的 APK/组合分发应按 GPL-3.0-or-later 合规**：随分发提供对应源码、保留版权与许可声明、标注修改，不附加额外限制。若需要闭源分发或使用青简名称/logo，需另行取得授权。

## 组件

| 组件 | 位置 | 许可 |
|---|---|---|
| 青简源码 | `third_party/qingjian/`（固定提交 `e5467ebc`） | GPL-3.0-or-later；见 `third_party/qingjian/LICENSE` |
| Rust bridge / C++ addon | `lib/qingjian/` | GPL-3.0-or-later（源自青简 Linux fcitx5 插件 / Router） |
| fcitx5-android 原有代码 | 其余目录 | 原 LGPL-2.1-or-later，文件头 SPDX 保留 |
| 含章·通变 | 用户下载到 `downloads/models/hanzhang-tongbian/` | GPL-3.0-or-later（模型内附 LICENSE） |
| 知意（feather / flash / pumpkin） | 用户下载到 `downloads/models/zhiyi-*/` | Apache-2.0（模型内附 LICENSE） |
| 词库 / 语言模型 | 由 `tools/fetch-qingjian-data.sh` 提取进 APK | 青简随包数据；来源与许可见青简 `docs/design/landscape.md`（THUOCL MIT、Unihan Unicode License v3、中文维基 CC BY-SA 4.0、LCCC MIT 等） |
| fcitx5 / libime 等 | 原有子模块 | 原许可不变 |

## 名称与商标

青简 README 说明其名称与 logo 不在代码许可内。当前设置项暂用“青简”描述来源；发布前请确认名称使用，或改成中性名称“本地模型”。上游 `assets/icon/qingjian*` 未复制到本 fork。

## 模型文件

APK 不内嵌通变 / 知意模型；用户通过设置页主动下载，模型目录与 `LICENSE` 一并保留。因此 APK 分发不包含 Apache-2.0 模型，但应用内下载的模型仍受各自许可约束。

## 待确认

- 根 `LICENSE` 是否在发布时改为 GPL-3.0-or-later，或保留 LGPL 并附带本说明；请作者确认。
- 词库/语言模型再分发条款需按青简数据来源清单逐项复核（尤其官方字表转录与 CC BY-SA 语料）。
