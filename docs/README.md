# 专栏路线

专栏的学习顺序参考 [Datawhale《All-in-RAG》内容大纲](https://github.com/datawhalechina/all-in-rag#%E5%86%85%E5%AE%B9%E5%A4%A7%E7%BA%B2)。用同一个报销制度知识库练习，把各阶段的原理落实到 Java、Spring AI 和可复现的实验中。

## 一、跑通基础流程

| 章节 | 学习内容 | 实操作业 |
| --- | --- | --- |
| [入门导读](00-introduction/README.md) | RAG 原理、方案选型、四步入门和长上下文 | 启动本地实验，核对一次回答与 PDF 出处 |
| [第 1 讲　PDF 问答和页码引用](https://github.com/LiuGuoJiang/rag-demo/blob/v0.1.0/docs/01-pdf-rag/README.md) | 从固定手册的数据准备走完整条问答链路 | 导入三页手册、查看命中结果、点击引用回到原页 |
| [第 2 讲　加载多份文档](02-document-loading/README.md) | PDF、Markdown 和 HTML 的解析，记录文档标识、标题和位置 | 查看不同格式的提取结果，验证三份文档的位置编号可以各自引用 |
| [第 3 讲　文本切分与出处保留](03-text-chunking/README.md) | 比较按页、按段落、按标题和固定窗口，理解块大小与重叠 | 对照实验查找跨页条款，并点击出处核对两页 |

第 1 讲是入门环节的最小实操，对应 Datawhale 的[快速构建示例](https://github.com/datawhalechina/all-in-rag/blob/main/docs/chapter1/03_get_start_rag.md)。源码版本为 [`v0.1.0`](https://github.com/LiuGuoJiang/rag-demo/tree/v0.1.0)。

## 二、理解向量与索引

| 章节 | 学习内容 | 实操作业 |
| --- | --- | --- |
| [第 4 讲　从文本到向量](04-text-embeddings/README.md) | 看懂嵌入维度、余弦相似度及模型选型 | 固定四个文本块，用原词、改写和无答案题核对排序 |
| [第 5 讲　向量库与索引权衡](05-vector-index/README.md) | pgvector 精确搜索、HNSW、元数据过滤 | 用同一批报销向量核对召回、延迟和执行计划 |
| 拓展　图文向量与 Milvus（规划） | 图文检索、向量库的接口差异 | 用包含图片的独立样本实验 |

## 三、改善候选质量

| 章节 | 学习内容 | 实操作业 |
| --- | --- | --- |
| [第 6 讲　关键词与向量一起检索](06-hybrid-retrieval/README.md) | BM25、向量余弦和 RRF 融合 | 比较编号、同义改写和混合问法的前三条 |
| [第 7 讲　查询改写、分解和路由](07-query-planning/README.md) | 对照原始查询、同义改写、子问拆分和意图路由 | 核对复合问题的证据覆盖与路由后的名次 |
| [第 8 讲　重排与选择上下文](08-reranking-context/README.md) | RRF 候选重排、正文去重和预算 | 用三道复合题核对名次变化与最终证据 |
| 拓展　用自然语言查询结构化数据（规划） | Text2SQL 的适用场景与只读查询约束 | 用独立的演示报销表比较 SQL 查询与文档检索 |

## 四、让回答可核对

| 章节 | 学习内容 | 实操作业 |
| --- | --- | --- |
| [第 9 讲　生成、引用与无答案处理](09-grounded-generation/README.md) | 用结构化草稿、原文核对和引用链接组织回答 | 对照有证据、证据冲突和资料无答案，逐条复核回答和出处 |
| [第 10 讲　建立评测基线](10-evaluation-baseline/README.md) | 标注正确片段与出处，评估召回、首个正确结果的位置、引用质量和延迟 | 用同一套问题对照纯向量、混合和加重排，逐题查看退步原因 |

## 五、把知识库当应用维护

| 章节 | 学习内容 | 实操作业 |
| --- | --- | --- |
| [第 11 讲　文档更新与访问控制](11-document-updates-access/README.md) | 增量索引、文档撤回、按身份过滤候选和核对出处 | 发布新版并回查旧链接，对照员工、财务和维护员操作 |
| [第 12 讲　部署与问题排查](12-deployment-troubleshooting/README.md) | 用 Compose 独立部署，按请求 ID 区分检索与生成故障 | 从空库启动，复现一次模型配置错误，修复后复测 |
| [拓展　Graph RAG](extension-graph-rag/README.md) | 从向量命中出发，沿有向条款关系扩展并回查原文 | 同题比较普通向量检索和图查询的证据、出处和引用 |

各讲发布时提供可运行代码、示例数据、可编辑图、实际截图和验证记录。
