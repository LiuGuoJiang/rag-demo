# 第 5 讲　向量库与索引权衡

假设报销主管只想查专项审计归档，问「退回后怎么重新提交」。库里有 71 条专项记录，查询写了 `LIMIT 10`，用 HNSW 却只返回 1 条。归档条件究竟在哪一步筛掉了候选？

本讲从向量库的存储与搜索讲起，再接到索引优化里的上下文扩展和元数据过滤。Datawhale 用 FAISS 演示本地向量存储，这里用 PostgreSQL 和 pgvector，把向量、元数据与 SQL 执行计划放在同一个实验里。[Datawhale《向量数据库》](https://github.com/datawhalechina/all-in-rag/blob/main/docs/chapter3/08_vector_db.md) · [Datawhale《索引优化》](https://github.com/datawhalechina/all-in-rag/blob/main/docs/chapter3/10_index_optimization.md)

## 一、把向量和原文标识存到一起

第 4 讲在 Java 内存里逐一计算余弦相似度。入库后，一行可以存向量和归档批次，应用也可以保留文档标识、章节与原文链接。本项目已有的资料表就是这样设计的，向量维度沿用 `vector(1024)`。检索结果带回候选块的标识，应用才能找到对应的政策条款。[资料库表结构](../../src/main/resources/schema.sql)

本次比较两种近邻搜索。精确检索计算所有符合条件的行到查询向量的距离，再取前 10 条。HNSW 预先把近邻组织成多层图，先在上层找落点，再到底层沿图搜索。它通常只访问部分候选，省下的计算对应着漏掉某些精确近邻的可能。IVF 可以把向量分到若干簇，搜索时探查其中一部分。这里用 HNSW 做图索引实验。[HNSW 原论文](https://arxiv.org/abs/1603.09320) · [pgvector 索引文档](https://github.com/pgvector/pgvector#indexing)

在 pgvector 里，`<=>` 返回余弦距离，也就是 `1 − 余弦相似度`。距离越小，越靠前。HNSW 用 `vector_cosine_ops` 匹配这个运算符，查询按运算符结果升序排列并限条。下面的两个 `?` 是 JDBC 参数，第一个传查询向量，第二个传归档批次。

```sql
CREATE INDEX index_lab_hnsw ON index_lab_passage
  USING hnsw (embedding vector_cosine_ops)
  WITH (m = 16, ef_construction = 64);

SELECT id, embedding <=> CAST(? AS vector) AS distance
FROM index_lab_passage
WHERE archive_batch = ?
ORDER BY distance
LIMIT 10;
```

`m` 控制图的连接规模，`ef_construction` 控制建图时考虑的候选数。`ef_search` 在查询阶段生效，调大它会让搜索多保留一些候选。查询计划里看到 HNSW 的索引名，才能确认数据库走了这条路径。[完整 SQL 和计时代码](../../src/main/java/site/cxykk/rag/IndexBenchmark.java) · [pgvector HNSW 参数](https://github.com/pgvector/pgvector#hnsw)

## 二、同一批报销向量，换索引与归档条件

第 2 讲的 PDF、Markdown、HTML 一共有 7 个原始课程片段。用本地 Qwen3 模型编码这 7 个片段和 6 道固定问题。每个片段保留原向量，再生成 1,023 条带小幅扰动的向量，总计 7,168 行。归档批次按行 ID 分配，其中季度归档有 1,800 行，专项审计有 71 行。这些扩展行模拟索引规模和过滤比例，业务文本仍然只有 7 个片段。[数据和问题生成源码](../../src/main/java/site/cxykk/rag/IndexLab.java)

![索引实验 UML 时序图，从嵌入报销样本到精确基准、HNSW 和 B-tree 对照](images/benchmark-uml.png)

[可编辑的 Mermaid UML](diagrams/benchmark.mmd)

每种筛选都先跑精确 SQL，给每道题留一份前 10 条的名单。HNSW 返回的行 ID 每和名单重合一个，就记一次命中。六道题最多命中 60 条，所以分母固定为 60。这个 Recall@10 衡量近邻集合的重合率。再单独统计「不足 10 条」的题数，就能看出哪些问题连十个候选也没拿到。

同一组包含 6 道题。每题先预热 2 次，单独取一次候选，再重复计时 9 次。把 54 个 PostgreSQL `Execution Time` 排序，取第 27 和第 52 个数作为 P50 和 P95。这里量的是数据库执行查询的时间，嵌入、建索引、SQL 规划和 HTTP 往返各有自己的耗时。实验按固定顺序串行跑，并逐条核对查询走过的计划。[运行口径与原始样本](evidence/README.md)

### 实际结果

| 范围 | 检索路径 | Recall@10 | 不足 10 条 | P50（ms） | P95（ms） |
| --- | --- | ---: | ---: | ---: | ---: |
| 全部（7,168 行） | 精确顺扫 | 100.0% | 0/6 | 16.832 | 17.437 |
| 全部（7,168 行） | HNSW · ef 40 | 73.3% | 0/6 | 0.191 | 0.210 |
| 全部（7,168 行） | HNSW · ef 160 | 93.3% | 0/6 | 0.330 | 0.354 |
| 全部（7,168 行） | HNSW · ef 40 + 迭代 | 73.3% | 0/6 | 0.193 | 0.214 |
| 季度归档（1,800 行） | 精确顺扫 | 100.0% | 0/6 | 4.256 | 4.364 |
| 季度归档（1,800 行） | HNSW · ef 40 | 73.3% | 1/6 | 0.188 | 0.202 |
| 季度归档（1,800 行） | HNSW · ef 160 | 91.7% | 0/6 | 0.328 | 0.350 |
| 季度归档（1,800 行） | HNSW · ef 40 + 迭代 | 73.3% | 0/6 | 0.196 | 0.263 |
| 季度归档（1,800 行） | B-tree 过滤后精确排序 | 100.0% | 0/6 | 4.138 | 4.230 |
| 专项审计（71 行） | 精确顺扫 | 100.0% | 0/6 | 0.265 | 0.391 |
| 专项审计（71 行） | HNSW · ef 40 | 5.0% | 6/6 | 0.184 | 0.210 |
| 专项审计（71 行） | HNSW · ef 160 | 16.7% | 6/6 | 0.330 | 0.351 |
| 专项审计（71 行） | HNSW · ef 40 + 迭代 | 96.7% | 0/6 | 1.799 | 5.805 |
| 专项审计（71 行） | B-tree 过滤后精确排序 | 100.0% | 0/6 | 0.136 | 0.143 |

![全库检索实操截图，比较精确顺扫和三种 HNSW 设置](images/all-rows.jpg)

全库检索时，`ef_search=40` 给六道题都返回了 10 条，实际只有 44 条落在各自的精确前十里。把搜索宽度加到 160，找回了 56 条，P50 随之从 0.191 ms 增到 0.330 ms。顺扫的 P50 是 16.832 ms。这组耗时来自单机临时表，数据分布来自少量种子扩展。

## 三、筛掉 99% 数据，查询计划会改变什么

同一个 `WHERE` 可以落在不同的计划上。在全局 HNSW 路径里，pgvector 先从图上找候选，然后对候选应用归档条件。专项审计首题的计划里，默认搜索宽度下有 39 条因归档条件被丢掉，最后只剩 1 条。六道题全部没凑齐十条，Recall@10 只有 5.0%。把 `ef_search` 调到 160 后，六道题仍有缺额。

开启 `hnsw.iterative_scan = strict_order` 后，结果不足时能继续扫描。专项里六道题都凑齐了，Recall@10 升到 96.7%，P95 到了 5.805 ms。这里的 `strict_order` 保证返回结果按距离排序。图搜索仍是近似的，所以两条精确近邻没找回来。[pgvector 过滤与迭代扫描](https://github.com/pgvector/pgvector#filtering)

B-tree 走了另一条路。计划先通过归档批次拿到符合条件的 71 行，再精确计算距离并排序。这组查询的 Recall@10 为 100%，P50 是 0.136 ms。换成约 25% 的季度归档后，B-tree 要计算 1,800 个距离，它的 P50 升到 4.138 ms。同一条索引建议，得先问过滤之后还剩多少行。

![专项审计实操截图，HNSW 首题只有一条候选，B-tree 先筛后排可以取齐](images/audit-filter.jpg)

### 把 Datawhale 的优化放回检索链路

元数据能缩小搜索范围，例如先把报销条款限定在一个归档批次。Datawhale 的结构化索引还会用文档摘要或章节信息路由到对应来源。上下文扩展处理的是下一步的问题：可以用短句命中，再带回附近的句子或完整条款。如果「重新提交」刚好在下一页，就按第 3 讲记录的段落和页码补回上下文。本讲固定分块，只测更换数据库路径时的候选集合和执行时间。[Datawhale《索引优化》](https://github.com/datawhalechina/all-in-rag/blob/main/docs/chapter3/10_index_optimization.md) · [第 3 讲的原文区间与页码记录](../03-text-chunking/README.md)

两类索引的维护成本也不同。这轮 HNSW 在 7,168 行上约用 1.15 秒建好，占 56.01 MiB。归档列的 B-tree 用约 1.28 ms，占 72 KiB。排查线上查询时，先看实际 `EXPLAIN` 和筛选后的行数，再决定是从标量索引出发，还是给 HNSW 更大的搜索预算。稳定且种类少的归档条件还可以考虑部分 HNSW 索引。实验的计划设置只作用于当次临时事务。[pgvector 过滤方案](https://github.com/pgvector/pgvector#filtering)

## 四、本地复现

新环境先按[本地启动](../../README.md#本地启动)准备模型。已跑过前几讲可以沿用 Docker 模型卷。

```bash
git fetch --tags
git switch --detach v0.5.0
docker compose up -d --build app
python3 scripts/verify-vector-index.py
```

打开[本地索引实验](http://127.0.0.1:18474/vector-index.html)，切换「归档筛选」和「检索路径」，比较同题返回的 ID，再展开执行计划。第一次请求会建临时表和索引，提交后这些对象自动清理。应用进程缓存该次报告，重新跑一轮时重启 app 容器，再执行脚本。HNSW 重建后的候选和执行时间会有波动，讲义和截图对应同一轮实测。[v0.5.0 完整源码](https://github.com/LiuGuoJiang/rag-demo/tree/v0.5.0) · [完整实跑数据](evidence/live-smoke.json)
