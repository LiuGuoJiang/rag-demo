# 第 3 讲　文本切分与出处保留

「退回的报销单还用原编号吗？改好之后又该点哪里？」实验手册把原编号写在第 1 页，把提交按钮写在第 2 页。只取一页，答案就少一半。整页都送进上下文，下一节的票据规定也会跟进来。

这一讲沿用 Datawhale 从分块动机讲到切分策略、再看框架做法的顺序。样例、实验代码、题目和图都来自本项目。[Datawhale《文本分块》](https://github.com/datawhalechina/all-in-rag/blob/main/docs/chapter2/05_text_chunking.md) · [v0.3.0 完整源码](https://github.com/LiuGuoJiang/rag-demo/tree/v0.3.0)

## 一、分块是在决定什么

第 2 讲把 PDF 和网页里的文字读出来，也留住了来源。接着要决定哪几句文字一起参加检索。这个单位叫**块**。同一块里的正文会一起交给嵌入模型，检索命中时也会一起返回。一个块可以只收一段，也可以收一个跨页小节。出处要跟着原文的范围走。

## 二、块太长或太短会怎样

嵌入模型有单次输入上限。生成模型另有自己的上下文预算，问题、提示和召回的材料都要占空间。这里用 Unicode 字符数控制实验边界，换成真实语料后还要用所选模型的 tokenizer 检查 token 数。

块太长时，一个向量可能同时表示好几条互不相干的规定。生成时也有另一个问题。Liu 等人在长上下文任务里发现，相关信息放在输入的中间时，模型表现可能变差。本讲的实测集中在检索阶段，检查需要的原文能否找齐。[Liu 等人的长上下文实验](https://aclanthology.org/2024.tacl-1.9/)

切得太短也会丢掉联系。比如 `沿用原报销单编号` 和 `在原单底部点击「重新提交」` 分在两页。按页或按段落切分时，这道题要召回至少两块。

## 三、用同一份报销制度比较切法

准备环境和模型后，在仓库中切换版本。升级时沿用现有模型卷。首次运行可照[仓库启动步骤](../../README.md#本地启动)准备。

```bash
git fetch --tags
git switch --detach v0.3.0
docker compose up -d --build app
python3 scripts/verify-chunking.py
```

打开[本地切分实验](http://127.0.0.1:18474/chunking.html)。第一次访问会对候选块和问题实际计算嵌入。样本是[三页报销制度 PDF](../../src/main/resources/static/samples/chunking-policy.pdf)，共 12 段、四个小节。解析时去掉页眉、页脚与段落编号，保留 514 个正文字符，其中包含段落之间的换行。

![切分实验时序图，逐页读取 PDF，映射出处后生成各套切分并分别检索](images/compare-uml.png)

[可编辑的时序图](diagrams/compare.mmd)

### 先固定问题，再换切法

每道题先标两条必要证据。补正题查原编号和重新提交按钮，票据题查补交期限和二号窗口，预支款题查收款账户和回单位置。七组实验共用同一个 Qwen3 嵌入模型、同样的问法和余弦排序。

表里的「证据齐全」按题计数。前两块可以各提供一条证据，但每条标注短语都要完整出现在某一块中。表中的分数只对应这三道题。

| 切法 | 块数 | 最长块（字符） | 重复字符 | 首块证据齐全 | 前两块证据齐全 |
| --- | ---: | ---: | ---: | ---: | ---: |
| 按页 | 3 | 226 | 0 | 1/3 | 3/3 |
| 按段落 | 12 | 49 | 0 | 1/3 | 2/3 |
| 按标题 | 4 | 168 | 0 | 3/3 | 3/3 |
| 固定 64，重叠 0 | 9 | 64 | 0 | 2/3 | 3/3 |
| 固定 112，重叠 0 | 5 | 112 | 0 | 2/3 | 3/3 |
| 固定 176，重叠 0 | 3 | 176 | 0 | 2/3 | 3/3 |
| 固定 112，重叠 24 | 6 | 112 | 120 | 3/3 | 3/3 |

![真实实验对照表，展示三种结构切法和四种固定窗口的块数与证据覆盖](images/comparison.jpg)

按页时，补正题的两处证据分开。按段落时，排在第二的是另一段补正规则，真正描述提交按钮的 P04 没进前两名。按标题时，「退回补正」从第 1 页延续到第 2 页，两处证据留在同一块里。点击出处可以分别回到 P03 和 P04 所在的页。

![按标题切出的首个候选带有 PDF 第 1 页和第 2 页的原文入口](images/cross-page.jpg)

### 只放大窗口，再单独试重叠

零重叠时，从 64 放大到 176 字符，块数从 9 降到 3，首块证据齐全的题数都为 2，但命中的题目换了。176 字符时补正题两处同块，预支款题的回单提示却落进另一个块。

再把块长固定为 112。重叠从 0 改成 24 后，第 2 块提前到偏移 88 开始，把原编号和重新提交按钮都收进来，也排到了补正题的第一名。块数从 5 增到 6，多出 120 个重复字符。两组用前两块都能找齐三题的证据，重叠在这里让补正题只取首块也够用。

![固定 112 字符、重叠 24 字符后的真实补正题检索结果](images/overlap.jpg)

### 切开正文，保留原文地址

先拼接 PDF 正文，给每个段落记下页码、标题和字符区间。切出 `[start, end)` 后，只保存这个区间与原段落重合的部分。比如第一块跨过了第 1、2 页，就同时带上 `P03` 和 `P04` 的页码。链接负责打开对应页，段落编号用于页内定位。偏移从提取后的正文开头按 Unicode 码点计算。

```java
.filter(paragraph -> paragraph.start() < end && paragraph.end() > start)
.map(paragraph -> new Origin(paragraph.id(), paragraph.page(), paragraph.heading(),
    Math.max(start, paragraph.start()), Math.min(end, paragraph.end()),
    ChunkCorpus.PDF + "#page=" + paragraph.page()))
```

[PDF 加载与偏移记录](../../src/main/java/site/cxykk/rag/chunking/ChunkCorpus.java) · [切分源码](../../src/main/java/site/cxykk/rag/chunking/ChunkPlan.java) · [实际排序与证据检查](../../src/main/java/site/cxykk/rag/chunking/ChunkingLab.java)

## 四、遇到更复杂的材料怎么办

结构规整的制度可以先按标题分组。一个小节如果很长，就在小节内先尝试按段、再按句细分，这就是递归拆分的思路。如果原文缺少可靠标题，也可以比较相邻句子的向量，在话题变化明显的位置试切，这属于语义切分。两种做法都需要像本讲一样保留来源区间，才看得出切点影响了哪条证据。本次数据来自上表七组实验，递归和语义切分留作阅读对照。

框架也能从结构入手。Unstructured 先识别段落、标题等文档元素，再拼成块。LlamaIndex 的节点解析器可按文档结构或句子处理。选型时可以拿一份跨页制度试跑，看看候选块是否保留足够的上下文，也检查是否还带着原页出处。[Unstructured 分块文档](https://docs.unstructured.io/open-source/core-functionality/chunking) · [LlamaIndex 节点解析文档](https://developers.llamaindex.ai/python/framework/module_guides/loading/node_parsers/modules/)

[实跑数据与复现说明](evidence/README.md) · [完整 JSON](evidence/live-smoke.json)
