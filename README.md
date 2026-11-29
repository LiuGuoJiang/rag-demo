# RAG 知识库工程

用 Java 和 Spring AI 做一套可以在本机复现的报销制度知识库。项目随专栏逐讲迭代，每讲链接对应的 Git 版本、完整源码、原创示例、UML 和实操截图。

| 版本 | 已交付内容 |
| --- | --- |
| `v0.13.0` | [Graph RAG 拓展篇](docs/extension-graph-rag/README.md)，用有向条款图与普通向量检索对照五道跨条款问题。 |
| `v0.12.0` | [第 12 讲](docs/12-deployment-troubleshooting/README.md)，从干净的 Compose 环境启动，通过请求日志定位并修复生成故障。 |
| `v0.11.0` | [第 11 讲](docs/11-document-updates-access/README.md)，实测增量更新、文档撤回和按身份检索。 |
| `v0.10.0` | [第 10 讲](docs/10-evaluation-baseline/README.md)，对照三种检索方案的召回、排名、引用和延迟。 |
| `v0.9.0` | [第 9 讲](docs/09-grounded-generation/README.md)，实测生成、逐条引用、证据冲突和资料无答案。 |
| `v0.8.0` | [第 8 讲](docs/08-reranking-context/README.md)，实测 RRF 候选重排、去重和上下文预算。 |
| `v0.7.0` | [第 7 讲](docs/07-query-planning/README.md)，对照原始查询、改写、拆分和意图路由。 |
| `v0.6.0` | [第 6 讲](docs/06-hybrid-retrieval/README.md)，比较报销案例的 BM25、向量与 RRF。 |
| `v0.5.0` | [第 5 讲](docs/05-vector-index/README.md)，对照 pgvector 精确检索、HNSW 和元数据过滤。 |
| `v0.4.0` | [第 4 讲](docs/04-text-embeddings/README.md)，用 1024 维嵌入比较原词、同义改写和无答案问题。 |
| `v0.3.0` | [第 3 讲](docs/03-text-chunking/README.md)，比较切分边界、块大小和重叠，保留原文出处。 |
| `v0.2.0` | [入门导读](docs/00-introduction/README.md)和[第 2 讲](docs/02-document-loading/README.md)，支持 PDF、Markdown 与 HTML 同库检索。 |
| `v0.1.0` | [第 1 讲](https://github.com/LiuGuoJiang/rag-demo/blob/v0.1.0/docs/01-pdf-rag/README.md)，三页 PDF 入库、向量问答和页码引用。 |

[专栏路线](docs/README.md)沿用同一案例，依次讲基础问答与数据准备、向量与索引、检索优化、生成与评测、工程化实战。当前版本的功能和限制见 [CHANGELOG](CHANGELOG.md)。

## 本地启动

需要 Docker 和 Compose、`curl`、`bash` 及 SHA-256 校验工具 `shasum`。Docker 提供 JDK 21、Maven、PostgreSQL 与 Ollama。第一次准备模型需下载约 1.76 GB，并占用额外空间用于本地缓存和模型卷。

```bash
git clone --branch v0.13.0 https://github.com/LiuGuoJiang/rag-demo.git
cd rag-demo
docker compose up -d db ollama
bash scripts/setup-models.sh
docker compose up -d --build app
```

打开 [本地演示](http://127.0.0.1:18474/)，点「导入示例资料」，再点「查询」。默认问题是「报销单被退回后怎么重新提交？」。点回答下方的出处，可在支持页码定位的 PDF 查看器跳到第 2 页。

如端口已被占用，在最后一条启动命令前设置 `RAG_DEMO_PORT`。应用绑定本机回环地址，数据库和 Ollama 使用 Compose 内部网络。关停使用 `docker compose down`，数据库和模型卷保留以便再次启动。

## 验证

- `mvn verify` 验证编译和 PDF 文本提取。GitHub CI 另接入临时 pgvector 数据库，执行 HTTP、重复导入及查询测试，模型输入输出由测试替身提供。
- 完整环境启动后，用 Python 3 运行 `python3 scripts/verify-library.py` 验证三种格式的真实模型问答与出处。调整端口时传入 `--base-url`。输出示例见[第 2 讲的实跑记录](docs/02-document-loading/evidence/live-smoke.json)。
- `python3 scripts/verify-chunking.py` 核对切分实验的七组方案、证据覆盖和 PDF 页码映射。[第 3 讲实跑记录](docs/03-text-chunking/evidence/README.md)
- `python3 scripts/verify-embeddings.py` 从真实模型向量独立重算六题的全部余弦分数。[第 4 讲实跑记录](docs/04-text-embeddings/evidence/README.md)
- `python3 scripts/verify-vector-index.py` 核对 pgvector 近邻召回、执行计划和数据库延迟。[第 5 讲实跑记录](docs/05-vector-index/evidence/README.md)
- `python3 scripts/verify-hybrid-search.py` 重算 BM25、RRF 和九题的召回与排名指标。[第 6 讲实跑记录](docs/06-hybrid-retrieval/evidence/README.md)
- `python3 scripts/verify-query-plan.py` 核对实际子问、路由和合并后的证据覆盖。[第 7 讲实跑记录](docs/07-query-planning/evidence/README.md)
- `python3 scripts/verify-rerank-context.py` 核对重排名次、拼接文本和证据覆盖。[第 8 讲实跑记录](docs/08-reranking-context/evidence/README.md)
- `python3 scripts/verify-generation.py` 核对三种回答、引文原句、出处定位和两份模型草稿。[第 9 讲实跑记录](docs/09-grounded-generation/evidence/README.md)
- `python3 scripts/verify-evaluation.py` 实跑三种检索方案并对照人工标注，可用 `--replay` 重算指标。[第 10 讲实跑记录](docs/10-evaluation-baseline/evidence/README.md)
- `python3 scripts/verify-maintenance.py` 核对文档新版、撤回、并发发布、会话权限与出处。[第 11 讲实跑记录](docs/11-document-updates-access/evidence/README.md)
- [第 12 讲复跑脚本](scripts/verify-deployment.py)记录首次问答、生成故障和恢复阶段的响应与日志。使用方式见[第 12 讲](docs/12-deployment-troubleshooting/README.md)。
- `python3 scripts/verify-graph-rag.py` 实跑图查询与向量检索并核对路径、证据和引用。[拓展篇验证记录](docs/extension-graph-rag/evidence/README.md)
- 打开 PDF 引用是否定位到指定页，在浏览器中核验。各讲提供实操截图。

## 目录

| 位置 | 用途 |
| --- | --- |
| [src/main](src/main) | Java 应用、内置演示页面、示例 PDF、Markdown 与 HTML |
| [src/test](src/test) | PDF 单元测试和 HTTP / pgvector 集成测试 |
| [docs](docs/README.md) | 课程目录、讲义、Mermaid UML、截图和验证记录 |
| [scripts](scripts) | 模型准备、样本生成和本地实跑检查 |

改进建议或复现问题可以通过 [GitHub Issues](https://github.com/LiuGuoJiang/rag-demo/issues) 提交。项目采用 [Apache-2.0](LICENSE)，第三方素材见[说明](THIRD_PARTY_NOTICES.md)。
