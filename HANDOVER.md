# EcoSort 交接(2026-08-25)

Roboflow 那批数据的人工审查做完了,类别表已改成 18 类。**下一步是把审查结果变成
`raw/` 里的数据,然后重训。** 这份文档写清楚怎么做。

---

## ⚠️ 五件必须先知道的事

### 1. 类别表已是 18 类,现有模型和 `raw/` 全部作废

`classes.yaml` **0.4.0 → 0.5.0**。id 0–12 未动,新增五个追加在末尾:

| id | 类 | 新框 | 可测? |
|---|---|---|---|
| 13 | `plastic_food_container` | 260 | ✅ |
| 14 | `snack_bag` | 248 | ✅ |
| 15 | `plastic_bottle_cap` | 106 | ❌ |
| 16 | `plastic_cutlery` | 76 | ❌ |
| 17 | `straw` | 64 | ❌ |

后三个**故意不可测**,理由写在 `classes.yaml` 注释里:129 个新瓶子框里 97 个和瓶盖
同框,吸管只有 6% 单独出现。删框会教模型「这些是背景」,丢图会损失 75% 的瓶子。

**`make check` 现在是红的**,因为 `models/0.1.0` 是 13 类训的。这是守卫在正常工作,
它会一直红到重训完成。

### 2. 两个哈希空间,混用会静默失效

```
zoo/ 哈希  →  roboflow_verdicts.txt          fetcher resize 之前读
raw/ 哈希  →  excluded_*.txt / test_manifest.txt / 覆盖指纹    import 之后算
```

混用不会报错,只会让每次查找都 miss,审查白做。

### 3. Roboflow 的图必须在导入时 resize

zip 是 **16.5 GB 未压缩**,单张最大 108 MP(9024×12032)。不 resize 的话
`cache: ram` 会吃掉几十 GB,而 WSL 只有 24 GB。

**最长边限制 1280,等比缩放。标注是归一化的,不用改一个字。**
resize 会改哈希,所以它必须和导入是同一个动作 —— 不能先导入再 resize。

### 4. 加数据会让 `05_carve_heldout.py` 拒绝运行

`excluded_duplicates.txt` 头部有覆盖指纹。库一变大,carve 就报错要求先跑近重复。
**这是有意设计的** —— 之前 6,356 张 Open Images 从没被聚类就进了训练集,就是因为
没有这个检查。

### 5. 别拿新数字和 8-24 之前的比

现在的 0.617 建立在跨界污染为 **0** 的 held-out 上(重划前是 14.3%)。
8-24 之前的任何测量都无法重跑。

---

## 当前模型(13 类,待重训)

`models/0.1.0/`,来自 `yolo26n_320_c13_nodup`。**mAP50 0.617**(九个可测类),
全类 0.514(不要引用)。

| 类 | mAP50 | train | held-out |
|---|---|---|---|
| `aluminum_can` | 0.859 | 267 | 54 |
| `food_can` | 0.763 | 2118 | 253 |
| `paper_sheet` | 0.696 | 370 | 74 |
| `plastic_bottle` | 0.681 | 929 | 181 |
| `glass_bottle` | 0.668 | 967 | 199 |
| `fruit` | 0.526 | 1363 | 259 |
| `food_waste` | 0.519 | 1376 | 250 |
| `plastic_bag` | 0.427 | 799 | 163 |
| **`cardboard_box`** | **0.414** | **3924** | 253 |
| *不可测* | | | |
| `foam_food_container` | *0.516* | 5 | 3 |
| `paper_cup` | *0.510* | 28 | 9 |
| `plastic_cup` | *0.058* | 27 | 7 |
| `beverage_carton` | *0.048* | 15 | 3 |

**`cardboard_box` 是最大的类也是最差的。** 去重只丢了 3% 的训练框就掉了 0.156 ——
它的账面规模大部分是同一批框被数了很多遍。ADR 0002 早说了:先怀疑 `Box` 映射,
**加更多 `Box` 数据只会更差**。

---

# 操作手册

## A. 审查状态在哪

FiftyOne 数据集 **`ecosort-roboflow-probe`**(persistent,不会自己消失)。

工具:**`ai/scripts/roboflow_review.py`**(不是流水线步骤,所以没有编号)

```bash
source ~/ecosort-venv/bin/activate && cd /mnt/d/Documents/EcoSort

python ai/scripts/roboflow_review.py --tags     # 看现在标了什么、队列还剩什么
python ai/scripts/roboflow_review.py --launch   # 开审查界面 localhost:5151
python ai/scripts/roboflow_review.py --export   # 把 tag 变成 roboflow_verdicts.txt
```

### tag 词汇表(全部是 sample 级)

| tag | 含义 |
|---|---|
| `+food` | 这张图的 `can` 框是 **food_can** |
| (有 `can` 但没 `+food`) | 是 **aluminum_can**,默认值 |
| `plastic_food_container` | 这张图的 `plastic_box` 框是**外卖盒** |
| `+plastic_food_container` | 同上,后一轮打的 |
| `+cup` | 是**塑料杯** |
| `+plastic_cultery` | 是**塑料餐具**(注意末尾有空格,脚本会 strip) |
| (以上都没有) | **丢弃** |
| `new_candidate` | 聚类判定为真新数据。**所有逐类统计都基于它,不要删** |
| `reviewed` | 已决。队列 = `new_candidate` 减去 `reviewed` |

⚠️ **FiftyOne 的 tag 编辑可能是覆盖而不是追加。** 有一轮把 170 张图的
`roboflow` / `new_candidate` 一起冲掉了。每轮结束后跑 `--tags` 检查一下。

### 继续审查的流程

1. `--launch` 开界面,队列视图默认只显示未决的
2. 打 tag(新 tag 要先加进 `roboflow_review.py` 的 `IMAGE_VERDICTS`,否则 `--export`
   会忽略它 —— `--tags` 会提示有未知 tag)
3. `--export` 重新生成 `ai/data/roboflow_verdicts.txt`
4. **提交那个文件**。不提交的话每个 clone 都会导入原始的 25 类

## B. 还没写的:`label_map.yaml` 的 roboflow 段

**这是下一步第一件事。** 草稿如下(用户自己决定要不要改):

```yaml
  roboflow:
    enabled: true
    map:
      aluminum_can: aluminum_can
      cardboard_box: cardboard_box
      "1 Glass": glass_bottle
      reuseable_paper: paper_sheet
      plastic_bag: plastic_bag
      chemical_plastic_bottle: plastic_bottle
      plastic_bottle: plastic_bottle
      plastic_bottle_cap: plastic_bottle_cap
      plastic_cup: plastic_cup
      plastic_cup_lid: plastic_cup
      plastic_cultery: plastic_cutlery      # 源端拼写错误,目标端用正确的
      snack_bag: snack_bag
      straw: straw
      # `can` 和 `plastic_box` 不在这里 —— 它们逐图判定,见
      # ai/data/roboflow_verdicts.txt:
      #   can -> food_can            75 图 /  84 框
      #   can -> aluminum_can       210 图 / 286 框
      #   plastic_box -> plastic_food_container  201 图 / 260 框
      #   plastic_box -> plastic_cup              28 图 /  46 框
      #   plastic_box -> plastic_cutlery          10 图 /  10 框
      #   plastic_box -> (无判定,丢弃)           81 图 / 131 框
      # 整类丢弃:
      #   scrap_paper  chemical_spray_can  chemical_plastic_gallon
      #   light_bulb  battery  scrap_plastic  stick  paint_bucket
      #   cardboard_bowl  "2 HDPE"
```

丢弃规则:**整图只含丢弃类 → 丢图;含保留类 → 删那些框、保留图**。实测只有 30 张
需要删框、共 61 个框,影响有限。

⚠️ `label_map.yaml` 的 `version` 也要跟着 bump(现在 0.5.0)。

## C. 还没写的:fetch 脚本

新建 `ai/scripts/05_fetch_roboflow.py`,**并把 05–10 全部重编号**(记忆里有:
「加一步意味着重编号,不是加字母后缀」)。或者放在 04 之后。

脚本必须按这个顺序做:

```python
for 每张 zoo/roboflow/<split>/images/*.jpg:
    digest = sha256_of(原图)                       # ← zoo 哈希空间
    verdict = read_verdicts().get(digest, {})      # ecosort.integrity

    for 每个框 in 对应的 labels/*.txt:
        src = roboflow 的 25 类类名
        if src in verdict:        target = verdict[src]      # 逐图判定优先
        elif src in label_map:    target = label_map[src]
        else:                     continue                    # 丢弃这个框

    if 没有任何框留下:  continue                   # 整图丢弃
    resize 到最长边 1280(等比,只在超过时缩)
    写 raw/roboflow/train/{images,labels}/         # ← 之后是 raw 哈希空间
    labels 用 EcoSort 的 18 类 id
```

要点:

- **标注是归一化的**(`class cx cy w h`,全部 0–1),等比 resize 不用改数值
- 文件名(stem)不能重复,`collect_pairs()` 会 raise
- 写 `dataset.yaml`,`names` 从 `load_classes()` 来,不要手写
- 参考 `04_fetch_drinking_waste.py`,它也是「手动下载的压缩包 → raw/」这个模式

## D. 之后的完整重跑顺序

```bash
# 1. 类 id 变了,四个现有源全部要重导
make data          # 01 02 03 04 (+ 新的 roboflow) → 06

# 2. 库变了,覆盖指纹失效
python ai/scripts/review.py --near-duplicates

# 3. 现在 carve 才肯跑(它会检查覆盖指纹)
make carve

# 4. 重新合并(带新的 held-out)
python ai/scripts/06_merge_split.py

# 5. 重训 + 重导出
make train
make export WEIGHTS=~/ecosort-runs/<新run>/weights/best.pt VERSION=0.1.0
make eval   WEIGHTS=~/ecosort-runs/<新run>/weights/best.pt VERSION=0.1.0
```

⚠️ 第 1 步之后 `raw.frozen-2026-08-24` 备份就变成「13 类时代」的快照,只能对照
不能还原。`excluded_duplicates.txt` 那 5,362 个哈希同理会全部失效。

按用户的决定:**`models/0.1.0` 直接覆盖,不做版本管理**,等 finetune 阶段再说。

---

## Roboflow 这批数据的实况

`goeys-workspace/ai-smart-recycling-assitant`,CC BY 4.0,用户自己的 workspace。

**14,466 张里只有 1,992 张是新的(13.8%)**:

```
exact_duplicate      4,718  和 Drinking Waste 逐字节相同
internal_duplicate   7,552  Roboflow 自己的增强副本
shared_with_library    204
new_candidate        1,992  ← 真新
```

最终保留 **2,201 个框**,丢弃 1,136 个。加进去之后:

| 类 | 现有 | +新增 | 合计 |
|---|---|---|---|
| **`plastic_cup`** | 27 | 262 | **289** ← 首次可测 |
| `aluminum_can` | 267 | 288 | 555 |
| `paper_sheet` | 370 | 208 | 578 |
| `plastic_bottle` | 929 | 158 | 1087 |
| `plastic_bag` | 799 | 149 | 948 |
| `cardboard_box` | 3924 | 286 | 4210 |
| `food_can` | 2118 | 84 | 2202 |
| `glass_bottle` | 967 | 12 | 979 |

---

## Android 侧

**完整跑通了**:CameraX 预览 + 分析流 → `LiteRtWasteDetector` → 框叠加层。
两帧一检测,600ms 框保持。

### Gradle 在这台机器上能跑

```bash
JAVA_TOOL_OPTIONS="-Djdk.net.unixdomain.tmpdir=C:\nonexistent" \
  ./android/gradlew.bat -p android --offline :app:assembleDebug :app:testDebugUnitTest
```

`assembleDebug` / `testDebugUnitTest` / `lintDebug` 都验证过。只有真机相关的需要用户。

### Android 待办

- **`WasteCategory` 要加五个新类的映射** —— 类别表改成 18 类之后
  `WasteCategoryTest` 会红(它对着构建实际打包的 `labels.txt` 校验)。
  建议:`plastic_food_container`/`snack_bag`/`plastic_bottle_cap`/`plastic_cutlery`/
  `straw` 都是 `PLASTIC`
- **`connectedDebugAndroidTest`** —— `output.format` 真机确认 + **Pixel 10 延迟
  (唯一还没有任何数据的项)**
- `beverage_carton` → `PAPER` 有争议:材料对,投放建议错(马来西亚纸厂拒收利乐包)

---

## 未解决的判断题

1. **`paper_cup` + `plastic_cup` 要不要合成 `disposable_cup`** —— README 标着「未定」。
   原本理由是两个都太小,但 `plastic_cup` 现在有 289 框,自己站得住。合并理由只剩
   「本地投放去向相同」,而那条**只有交接笔记一个来源,未核实**。
2. **`snack_bag` 和 `plastic_bag` 的回收差异未核实** —— 分开是按外观和材料构成定的,
   `classes.yaml` 注释明确写了不要据此写投放建议。
3. **147 张「整簇被排除」的图** —— 旧 `excluded.txt` 里有 147 张的整个近重复簇都被
   排除,物体从数据集消失。新机制结构上不会再产生这种情况,但那 147 张没捞回。

---

## 环境备忘

- 训练 `~/ecosort-venv`,导出 `~/ecosort-venv-export`(依赖冲突,必须分开)
- 导出必须 `CUDA_VISIBLE_DEVICES=""`
- `batch: 128 / workers: 4`,不要加 `compile`
- FiftyOne app 用 `session.wait(-1)`,否则关标签页就退出
- 备份:`test.bak`(8-23 的 1062 张)、`test.bak.2026-08-22`、
  `raw.frozen-2026-08-24`(5 GB,13 类时代)
- Roboflow 原始 zip 在 `~/ecosort-data/zoo/roboflow/`(16.5 GB,别删,唯一原件)
