# 拓展篇　Graph RAG

报销金额对不上时，CW-042 告诉你要补银行交易明细。如果财务把单据退回，怎么重新提交？提交后又到哪里看审批？三件事分别写在不同条款里。直接用整句话做向量检索，本次找到了前两条，第三个位置却给了另一条编号相近的制度。

这一讲把「这条规定读完，接下来该查哪一条」标成有向边。查询沿边往下找，再看找回的条款有没有真正进入引用。

## 对照 Datawhale 的章节

Datawhale《基于知识图谱的 RAG 技术》介绍了知识驱动、索引驱动和混合用法，并把上下文召回与引用归因分开评估。本讲保留向量检索作为入口，再查一个 Java 内存里的小型条款图，返回路径及其对应原文。这套实现只用到了有向边、广度优先搜索和原文定位。[Datawhale《基于知识图谱的 RAG 技术》](https://github.com/datawhalechina/all-in-rag/blob/main/docs/chapter7/20_kg_rag.md)

## 给条款连边，也标上原文

语料沿用第 10 讲的 13 个片段。节点就是原文片段，有稳定 ID、标题和出处。图中有 7 条关系，每条边存起点、终点、关系名称和两端原文。加载图时，程序逐条到正文中查引文，找不到就拒绝使用这张图。

以 `CW-042 → 手册第 2 页` 为例。CW-042 写着「财务核对后退回原单，申请人按反馈修正金额」。手册第 2 页说明在原单底部点击「重新提交」。这条边可以用来补查退回后的操作。再沿一条边走到第 3 页，就能看到查看审批节点的入口。

![条款关系图：退回与审批、预支款核销、发票与付款凭证之间的七条有向关系](images/clause-graph.png)

[七条边和两端引文](../../src/main/resources/samples/clause-graph.json) · [可编辑关系图](diagrams/clauses.mmd)

边表示可联读的资料关系，有些还带条件。例如「缺付款凭证时可用支付记录截图」只适用于凭证指引写出的情形。由核销条款走到凭证指引，只能找到这段说明。回答时仍需保留原文条件。

## 两种方案都只拿三条

同一道题只生成一次查询向量，在相同的 13 个片段上按余弦相似度排名。普通向量检索直接取前三。图查询以向量第 1 名为起点，按标注顺序遍历出边，最多走两跳，三条候选占满就停。节点只入选一次，有余量时按原来的向量排名补齐。

两种方案把同一道题和各自选出的三段正文交给同一个模型，使用同一份提示词。模型看到的出处编号是 `1`、`2`、`3`，脚本把它们映射回各自候选的片段 ID。评测的标注、图路径和标准出处都留在生成输入之外。

![UML 时序图：一次向量排名分成两路，分别生成引用后统一核对](images/workflow-uml.png)

[可编辑 UML](diagrams/workflow.mmd)

下面是两种候选构造方法共用一次向量排序的代码。[GraphRagLab.java](../../src/main/java/site/cxykk/rag/GraphRagLab.java)

```java
var dense = current.search().dense(vector);
var ranked = dense.stream().map(HybridRanking.Hit::id).toList();
var plain = ranked.stream().limit(TOP_K).toList();
var expanded = current.graph().expand(ranked, TOP_K, MAX_HOPS);
var grouped = expanded.stream().map(Selection::id).toList();
```

## 五道题的实际结果

[固定问题与标注](questions.json)包含 13 个待核对事项。标注在实跑前定稿。候选覆盖和引用覆盖分开算。候选覆盖只看前三有没有所需片段。引用覆盖还要求模型给出正确编号、原文可定位，并摘到能支持对应事项的原句。准确率用有效引文数除以总引文数，同一事项重复引用只记一次覆盖。这里沿用[第 10 讲](../10-evaluation-baseline/README.md)的引文核对规则。

| 问题 | 向量证据 | 图查询证据 | 向量引用覆盖 | 图查询引用覆盖 |
| --- | ---: | ---: | ---: | ---: |
| CW-042 补交材料、重提和查看进度 | 2/3 | 3/3 | 2/3 | 3/3 |
| 差旅余额、核销期限和付款凭证 | 2/3 | 3/3 | 2/3 | 3/3 |
| 首次报销入口、发票命名和付款凭证 | 3/3 | 3/3 | 2/3 | 3/3 |
| CW-042 与缺付款凭证的并列问法 | 2/2 | 1/2 | 2/2 | 1/2 |
| BX-017 补寄与 CL-106 票据遗失 | 2/2 | 2/2 | 2/2 | 2/2 |

五题平均 Recall@3 从 **86.7% 升到 90.0%**，引用覆盖从 **10/13 升到 12/13**。有效引文分别为 **10/23** 和 **12/27**。两种方案都引用了一些存在于原文、却没回答问题的句子。也有草稿把状态标为 `insufficient`，同时提交了有效引文。本表独立评分每一条引文，原始状态和原文都保存在报告里。

### 真正补到了哪一条

CW-042 复合题里，普通向量的第三条是 CW-024。图查询从 CW-042 走到「原单重新提交」，再走到「查看审批节点」。模型也引用了第 3 页的原句 `进入「我的报销」，选择单据查看当前审批节点。`

差旅题也走了两跳。先从「归还多余预支款」回查核销期限，再找付款凭证指引。两种方案都找到了退回账户和五个工作日的期限，这次补上的是可核对的支付记录截图。

![实操截图：CW-042 从向量首位沿两条边补到手册第 3 页](images/approval-chain.jpg)

### 有关系，也会找错方向

只问「CW-042 要补什么」和「没付款凭证用什么补」时，向量检索原本把两个片段排在前两位。图查询仍从 CW-042 沿退回流程走满两跳，占掉付款凭证的名额。两段证据降为一段，引用覆盖也掉到 1/2。两道题从同一个条款出发，图查询给了同样的后续路径。并列题需要的凭证说明在那条路径以外。

另一题的起点是 BX-017，图里没有从它出发的边。其余位置都由向量补齐，两路候选顺序一致。「首次报销」题则相反，两路找到同样三段，图查询把付款凭证提到第 2 名，本轮模型多引用了这一项。这是一次顺序变化下的观察，证据集合仍相同。

![实操截图：两个并列问题中，图查询挤掉了付款凭证片段](images/independent.jpg)

这个实验适合先验证**哪些关系值得沿着走**。五道固定题、人工连边和单个向量起点决定了结果的适用范围。拿到别的资料时，先看起点是否找对，再检查关系会不会把流程之外的子问挤出候选。

## 在本机复跑

```bash
git clone --branch v0.13.0 https://github.com/LiuGuoJiang/rag-demo.git
cd rag-demo
docker compose up -d db ollama
bash scripts/setup-models.sh
docker compose up -d --build app
python3 scripts/verify-graph-rag.py
```

打开 [本地图查询对照页](http://127.0.0.1:18474/graph-rag.html)可以切换问题、查看候选路径、点到实际原文。页面展示归档的实跑结果。脚本会另跑一遍并把新结果保存到 `artifacts/graph-rag.json`。只想检查路径、排名和引文计分时，也可离线重放。

```bash
python3 scripts/verify-graph-rag.py --replay src/main/resources/static/samples/graph-rag-evidence.json
```

[完整源码](https://github.com/LiuGuoJiang/rag-demo/tree/v0.13.0) · [有向图查询实现](../../src/main/java/site/cxykk/rag/ClauseGraph.java) · [复跑与验证脚本](../../scripts/verify-graph-rag.py) · [验证记录](evidence/README.md)

[上一讲　部署与问题排查](../12-deployment-troubleshooting/README.md) · [返回课程目录](../README.md)
