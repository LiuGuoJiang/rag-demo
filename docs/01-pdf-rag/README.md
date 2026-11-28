# 第 1 讲　用 Spring AI 让知识库回答带上 PDF 引用

报销单被退回后，应该新建一张，还是修改原单？这一讲把一本三页的报销手册接进知识库，跟着一次提问，看看 PDF 怎么变成可检索的片段、哪段文字被送给模型，以及回答的出处怎么跳回原页。

本讲对应 [`v0.1.0` 完整源码](https://github.com/LiuGuoJiang/rag-demo/tree/v0.1.0)。准备 Docker 环境后，按[本地启动](../../README.md#本地启动)启动应用。示例手册由本项目编写，可在[源码中查看](../../src/main/resources/static/expense-handbook.pdf)。

## 1. 按页导入，保留出处

打开 [本地演示](http://127.0.0.1:18474/)，点击「导入示例手册」。手册的三页分别讲首次提交、退回补正和审批进度，每页只有一个主题，适合按页切分。

[PDF 提取代码](../../src/main/java/site/cxykk/rag/HandbookPdf.java)用 PDFBox 逐页提取标题和正文，同时把从 1 开始的页码保存到片段。应用将同一批片段送给本地嵌入模型，再把页码、原文和向量写入数据库。

![导入时序图，应用读取 PDF 页码、计算向量，再将两者存入数据库](images/ingest-uml.png)

[可编辑的入库时序图](diagrams/ingest.mmd)

![本地演示显示已入库三个片段，分别保留第 1、2、3 页](images/indexed.jpg)

图 1　导入完成后，左侧会列出三个片段和各自的 PDF 页码。重复导入仍是三条记录。

本讲只有一份固定手册，所以数据库用页码作主键。导入时以 `ON CONFLICT (page) DO UPDATE` 覆盖原记录。后续支持多份文档时，需要把文档标识加入片段身份，因为每份 PDF 都可能有第 2 页。见[建表 SQL](../../src/main/resources/schema.sql)和[导入代码](../../src/main/java/site/cxykk/rag/RagDemoApplication.java)。

## 2. 提问，先看检索排序

输入「报销单被退回后怎么重新提交？」并点「查询」。Spring AI 调用本地嵌入模型生成问题向量。pgvector 取余弦距离最小的两条，第一条进入生成上下文，两条都保留在界面上供核对。

![问答时序图，应用用问题向量查询 PostgreSQL，取首条片段后请求 Ollama 生成回答](images/answer-uml.png)

[可编辑的问答时序图](diagrams/answer.mmd)

下面是[应用实际执行的查询](../../src/main/java/site/cxykk/rag/RagDemoApplication.java)。两个参数位置都绑定同一个问题向量。

```sql
SELECT page, title, content, 1 - (embedding <=> CAST(? AS vector)) AS similarity
FROM handbook_page
ORDER BY embedding <=> CAST(? AS vector), page
LIMIT 2
```

有终端时也可以直接请求接口。需要先导入手册。

```bash
curl -fsS -X POST http://127.0.0.1:18474/api/index
curl -fsS http://127.0.0.1:18474/api/ask \
  -H 'Content-Type: application/json' \
  -d '{"question":"报销单被退回后怎么重新提交？"}'
```

![本地模型回答如何补正并重新提交，同时列出两条候选和相似度](images/answer.jpg)

图 2　查看候选里的页码、标题和相似度。第 2 页「退回后的补正流程」是本次实跑的首条候选。

有两个地方值得核对。首先，看第 2 页有没有排在第一。如果排错了，模型拿到的就是另一页。其次，再看回答有没有传达原文里的条件。界面分数用于比较候选在这次查询中的相似度。

## 3. 点击出处回到 PDF

点击「查看生成所用原文」。页面用第一条候选的页码构造 `expense-handbook.pdf#page=2`。Spring Boot 提供 PDF 文件，浏览器处理链接中的页码定位。

![浏览器 PDF 查看器打开第二页，正文显示沿用原报销单编号](images/citation.jpg)

图 3　PDF 第 2 页写明打开已退回的原单、按原因补正、在原单上重新提交，并沿用原报销单编号。

这条链接指向本次生成使用的上下文。逐条核对原文可以发现回答是否漏掉条件，也便于区分检索排序问题和模型回答问题。

## 动手改一次问题

可以把问题改成「第一次提交费用，需要准备什么凭证？」。先根据手册目录预测应该命中哪一页，再看返回的候选排名。如果第一条进错了页，先看候选片段本身，再调整提问或切分方式。两次请求都可以直接查看 `hits` 和 `sourcePage` 字段。

## 复现记录

本讲使用 JDK 21、Spring AI 2.0.2、Ollama 和 pgvector。接口集成测试用可控模型返回值检查数据库与 HTTP 行为。本地实操另用 Qwen 模型运行，保留[实际请求结果](evidence/live-smoke.json)。这个实验验证一份三页 PDF 与一道主问题，后续章节再用固定问题集评估召回、排序和无答案行为。
