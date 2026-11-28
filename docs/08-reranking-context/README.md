# 第 8 讲　重排与选择上下文

第 6 讲那道 `CW-042` 混合题，RRF 把「退回后的补正流程」排到了第 4，前三条凑不齐证据。让模型再读一遍问题和候选正文，能不能把它提上来？真提上来了，还得给它在上下文里留个位置。

这一讲对照 Datawhale《检索进阶》，先比较重排前后的名次，再看压缩阶段的去重和预算。沿用第 6 讲的报销库、三道复合题和人工证据标注。[Datawhale《检索进阶》](https://github.com/datawhalechina/all-in-rag/blob/main/docs/chapter4/15_advanced_retrieval_techniques.md) · [v0.8.0 完整源码](https://github.com/LiuGuoJiang/rag-demo/tree/v0.8.0)

## 一、在同一批 RRF 候选上重排

RRF 按各路名次融合结果。第 6 讲每路取前三，合并后按 RRF 分数排序。这里沿用同样的窗口，把每题合并后的完整名单交给模型打分。重排前后都只用前三条来核对证据，两组候选的范围相同。

Datawhale 还介绍了 LLM 重排、Cross-Encoder 和 ColBERT。Cross-Encoder 联合读取问题与候选来打相关性分。ColBERT 分别编码问题和候选，再在词元表示之间计算匹配。这里选 LLM 逐条打分，直接用项目已有的本地 `qwen2.5:1.5b`。模型每次看到原问题、一个标题和一段正文，给出 0 到 3 的整数。2 分在提示词里表示至少有一个子问得到了明确证据，3 分表示覆盖整题。打分过程中只提供问题与候选，人工证据标注用于评测。[打分提示词与 Ollama 调用](../../src/main/java/site/cxykk/rag/OllamaRelevanceJudge.java) · [Ollama 结构化输出](https://docs.ollama.com/capabilities/structured-outputs)

```java
List<Candidate> reranked = candidates.stream().sorted(
    Comparator.comparingInt(Candidate::judgeScore).reversed()
        .thenComparingInt(Candidate::rrfRank)
).toList();
```

同分时沿用 RRF 名次。这样模型分数拉不开差距时，原来的顺序还能保留。[重排与评测实现](../../src/main/java/site/cxykk/rag/RerankLab.java)

![UML 时序图，从完整 RRF 候选到逐条打分、去重及预算对照](images/workflow-uml.png)

[可编辑的 Mermaid UML](diagrams/workflow.mmd)

### 第 4 名回到第 2，另有一题全打了 0 分

| 复合题 | RRF 前三证据 | 重排前三证据 |
| --- | ---: | ---: |
| BX-017 补寄与预支款归还 | 2/2 | 2/2 |
| CW-042 金额核对与重新提交 | 1/2 | 2/2 |
| CL-106 遗失登记与付款截图 | 2/2 | 2/2 |

`CW-042` 那道题，模型给金额核对条款 2 分，给补正流程 1 分，其他三个片段都是 0 分。补正流程因此从第 4 到了第 2，前三条由一条证据变成两条。手册明明写了在原单底部点「重新提交」，按打分规则它有一条明确证据。这次模型低估了它。

`BX-017` 那道题，模型给三个候选都打了 0 分，包括两条人工标注的证据。最终沿用 RRF 顺序。这次共有 12 个候选打分，重排让三题的前三证据总数从 5/6 到 6/6。三题的首个相关结果始终排第 1，所以 MRR@3 都是 1.000。模型分数反映模型的判断，证据覆盖仍要按原文核对。

![实际重排截图，CW-042 的补正流程从第 4 升到第 2](images/rerank.jpg)

## 二、把排好的片段装进上下文

重排回答的是「哪些该靠前」。Datawhale 的压缩部分还区分了整块过滤和片段内证据提取。本讲保留完整片段，把实验集中在两件可以逐字核对的事上。

- 对重排结果插入一份模拟副本。它紧跟第一名，正文和出处相同，ID 加 `mirror:`。RRF 已按真实片段 ID 合并过候选，实验在它之后加入不同 ID 的副本，模拟重复导入。
- 按排名逐条装入。去重时用正文的 Unicode 归一化和连续空白归并结果作键，保留已装入的第一份。预算按最终拼接文本的 Unicode 码点计算，包含 ID、标题、正文、出处和换行。一条装不下就跳过，再看后面有没有更短的完整片段。

```java
var withCopies = ContextPacking.pack(items, 280, false, expected);
var deduplicated = ContextPacking.pack(items, 280, true, expected);
```

这个预算单位便于逐字符复算。接入真正的生成请求时，还要用对应模型的 tokenizer 计算完整消息，留出系统提示、问题和输出空间。[上下文选择实现](../../src/main/java/site/cxykk/rag/ContextPacking.java)

### 180、280 和 420 码点各能装下什么

| 预算（码点） | 保留副本时证据齐全 | 正文去重后证据齐全 |
| ---: | ---: | ---: |
| 180 | 0/3 | 0/3 |
| 280 | 0/3 | 2/3 |
| 420 | 2/3 | 3/3 |

在 `CW-042` 这题，原条款和副本分别占 120、127 码点。预算为 280 时，两份一起用掉 247，剩 33，装不下 146 码点的补正流程。去重后保留原条款和补正流程，共用 266 码点，两问都有出处。

![280 码点实操截图，相同预算下比较保留副本与按正文去重](images/budget-280.jpg)

`BX-017` 在 280 码点下去掉副本后，排第二的现场补交条款先装进去，预支款归还证据还是没位置。加到 420 码点，去重组才装齐两条所需证据。去重只跳过副本，其余片段仍按原来的顺序争用剩余预算。

![420 码点实操截图，BX-017 去重后装入预支款归还条款](images/budget-420.jpg)

## 三、本地复现

首次运行按[项目启动说明](../../README.md#本地启动)准备嵌入模型和聊天模型。以前跑过报销问答，可以沿用 Docker 模型卷。

```bash
git fetch --tags
git switch --detach v0.8.0
docker compose up -d --build app
python3 scripts/verify-rerank-context.py
```

打开[本地重排与上下文实验](http://127.0.0.1:18474/rerank-context.html)。切换复合题和预算，再展开「查看实际拼接文本」。首个请求会逐条打分，应用进程会缓存报告。脚本核对第 6 讲候选、重排规则、预算计算和原文入口。实验记录的是检索证据与实际拼接文本，覆盖这三道固定题。[复现与验证记录](evidence/README.md) · [完整实跑 JSON](evidence/live-smoke.json)
