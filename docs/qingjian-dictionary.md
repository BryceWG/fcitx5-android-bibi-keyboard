# 青简词库资产：来源、转换与许可说明

本文记录随包资产
[`qingjian.dict`](../app/src/main/assets/usr/share/fcitx5/pinyin/dictionaries/qingjian.dict)
的来源、词频权重策略、可复现转换步骤、校验结果与许可信息。资产旁的
[`qingjian.LICENSE`](../app/src/main/assets/usr/share/fcitx5/pinyin/dictionaries/qingjian.LICENSE)
是随包署名文件。

## 1. 来源

| 项目 | 值 |
| --- | --- |
| 名称 | 基础词库 |
| 数据版本 | 1.0.1 |
| 生成器 | qingjian-dict-convert 0.1.1 |
| 上游 | <https://github.com/qingjian-team/qingjian-dicts> |
| 许可（上游 metadata） | `MIT AND Unicode-3.0 AND CC-BY-SA-4.0 AND GPL-3.0-or-later` |
| 署名 | 青简、toolsfox、luo jiyin、YIMING LI |
| 源文件 | `lib/qingjian/data/dict.qj`（**不提交**，体积约 15 MB） |
| 源文件 SHA-256 | `34bfe8eba2f40a9ccb338c631c0337105d1392daa626f511e52c8459c831cd7e` |
| 源文件条数 | 344,882 |
| TSV 导出 SHA-256 | `e5364f73f4c7a6f098ea9550e746326fe26021013e4ecd7affeff0d9f72bb4a1` |

`dict.qj` 是 qingjian 的 `.qj` 容器（magic `QINGJIAN`，version 1，kind 1）。
本次环境没有已编译的 qingjian CLI，TSV 由只读解析容器各节（`TEXT`/`KEYS`/
`INDX`/`SLOT`，以及带声调的 `TSPL`/`TONE`）得到，字段与顺序遵循
`qingjian-dictionary` 的 `Dictionary::write_tsv`：每行
`词<TAB>音节 音节<TAB>词频`，开头 5 行 `#` metadata，音节带数字声调。
导出条数与 metadata 的 `entries = 344882` 一致。若从源码重新导出，可用：

```rust
let dict = qingjian_dictionary::Dictionary::from_path(Path::new("dict.qj"))?;
let mut out = BufWriter::new(File::create("dict.tsv")?);
dict.write_tsv(&mut out)?;
```

## 2. 转换规则

脚本：[`scripts/convert_qingjian_tsv.py`](../scripts/convert_qingjian_tsv.py)
（仅依赖 Python 标准库）。

```sh
# 默认 --weight-mode zero（随包资产）
python3 scripts/convert_qingjian_tsv.py dict.tsv qingjian.txt
libime_pinyindict qingjian.txt qingjian.dict
# 仅实验用途：--weight-mode log
```

输出为 libime 文本词典格式 `词 pin'yin weight`，再交给 `libime_pinyindict`
生成二进制资产。转换规则与 v0.4.1 保持一致：

- 忽略空行与 `#` 开头的 metadata 行；每行必须正好 3 个 TAB 字段。
- 去掉每个音节末尾的声调数字（`0`–`5`），音节间用 `'` 连接。
- 合法音节集合来自 libime `getPinyinMapV2()` 的 `PinyinFuzzyFlag::None`
  基础表，加上 `VE_UE` 变体 `lue`、`nue`。仓库内置的 libime 1.1.16 共接受
  450 个音节；本机用于生成二进制的 `libime_pinyindict` 1.1.10 还会拒绝 26 个
  大写单字母和 `bong`/`din`/`wong`，脚本内嵌两者共同的 421 个音节快照，
  避免文本已写入而被生成器静默丢弃。青简 1.0.1 源 TSV 只出现 421 个不同音节
  （不包含被排除的 29 个），因此本次转换不受影响。
  含非法音节的行跳过：1.0.1 源库共 11 条，都是小写单字母音节开头的拉丁词头：
  `B股`、`B站`、`C盘`、`D盘`、`F盘`、`G盘`、`H股`、`T台`、`T恤`、`X光`、`X射线`。
  注意 `A股 a'gu`、`U盘 you'pan` 等合法音节不受影响。
- 词文本转义严格对应 libime `stringutils::escapeForValue`：包含空格、`"`、
  `\` 或控制空白（`\f \r \t \v \n`）时加双引号，并转义这些字符。
- 重复的 `(词, 去声调拼音)` 合并为一条，保留词频最高者；词频相同保留首次出现；
  输出位置按首次出现顺序。1.0.1 去声调后重复数为 0。
- 非法行（缺字段、空词/空拼音、词频不是非负整数）直接报错并带行号，不静默丢弃。

## 3. 词频权重

默认权重模式：zero。实验模式：log（仅通过 `--weight-mode log` 开启，不随包）。

| 模式 | 公式 | 用途 |
| --- | --- | --- |
| `zero`（默认，随包资产使用） | 所有条目 `0.0` | v0.4.1 基线 |
| `log`（实验，`--weight-mode log`） | `-ln(freq + 1)`，保留 6 位小数；`freq = 0` 写 `0.0` | A/B 实验，不随包 |

固定集 A/B 结论：早期 typo 构建中，typo+zero 为 53/57/0.8283、typo+log 为
53/56/0.8232；最终 typo 构建（zero 资产）为 55/58/0.8535。全量
`-ln(freq + 1)` 权重会使 Top-5/MRR 退化，因此默认保持 `zero`，`log` 只做
实验模式，详见 `docs/research/2026-12-23-pinyin-fixed-input-set.md`。

权重是 libime 词典匹配产生的字典 cost，解码器把它与语言模型分数相加
（`lib/libime/.../core/decoder.cpp` 的 `singleWordScore(...) + cost()`）。
因此词频越高，`-ln(freq + 1)` 越小（越负），候选排序越靠前。`log` 模式不
做额外归一化或截断，6 位小数输出保证确定性。`zero` 模式直接沿用 v0.4.1
的 `0.0` 权重，不引入额外排序变化。

## 4. 条目核算与校验

| 指标 | 值 |
| --- | --- |
| 源条目 | 344,882 |
| 非法音节跳过 | 11 |
| 重复合并 | 0 |
| 写入文本 / 二进制条目 | 344,871 |
| 随包资产（`zero` 默认）二进制 SHA-256 | `21d33ad09cfe156965c482b70d82578fe2e383f3583c52ffd88061844d31f712`（与 v0.4.1 资产完全一致） |
| 实验 `log` 模式二进制 SHA-256（不随包） | `a889aa9b8ab0c8ee2989c4c04b21ffaa3a527f7dbe90f7bbe0514028785bf553` |

验证记录（2026-12-23）：

- 随包资产已切回 `zero` 版本：由 `--weight-mode zero` 生成的文本经
  `libime_pinyindict` 转换后，与 v0.4.1 `qingjian.dict` 的 SHA-256 完全一致，
  证明跳过、去声调、转义与排序规则未变。
- 随包资产由系统包 `libime_pinyindict` 1.1.10 生成，能被其正常加载；
  `libime_pinyindict -d` 回读为 344,871 行，条目集合与 v0.4.1 完全一致。
  新旧资产二进制头部的魔数与版本一致（`0x000fc613` / `0x2`），仓库内置
  libime 1.1.16 沿用同一二进制格式。
- 实验 `log` 模式输出重跑两次文本与二进制均逐字节一致；回读权重与
  `-ln(freq + 1)` 的最大误差约 `9.65e-7`（libime 内部以 float32 存储权重）。
- `python3 scripts/test_convert_qingjian_tsv.py`、`python3 scripts/test_pinyin_assets.py`
  与 `python3 scripts/check_android_permissions.py` 均以退出码 0 通过。

## 5. 许可与完整文本

随包 `qingjian.LICENSE` 保留名称、版本、许可表达式与署名。完整许可文本位置：

- 上游项目与数据许可说明：<https://github.com/qingjian-team/qingjian>，
  GPL-3.0-or-later 全文：<https://github.com/qingjian-team/qingjian/blob/main/LICENSE>
- GPL-3.0-or-later：<https://www.gnu.org/licenses/gpl-3.0.txt>
- Unicode License v3：<https://www.unicode.org/license.txt>
- CC-BY-SA-4.0：<https://creativecommons.org/licenses/by-sa/4.0/legalcode>
- MIT：<https://opensource.org/license/mit>

源 `.qj` 文件不纳入版本控制；仓库只提交转换后的 `qingjian.dict`、许可说明和
转换脚本/测试。`.gitignore` 中对
`app/src/main/assets/usr/share/fcitx5/pinyin/dictionaries/` 做了逐级例外，
避免该目录因 `/app/src/main/assets/usr/` 的安装数据规则被重新忽略。
