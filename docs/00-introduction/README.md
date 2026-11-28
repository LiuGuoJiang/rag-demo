# 入门导读　先把一次 RAG 问答跑起来

报销单被退回了，应该新建一张还是改原单？一个知道报销制度的同事会先翻手册。我们要做的应用也照这个顺序办。它先找资料，再让模型读拿到的片段，最后把出处交还给提问的人。

RAG 是检索增强生成。这里的「检索」负责从现有资料里找相关段落，「生成」负责把段落整理成回答。点开出处，才知道它有没有看对手册、有没有漏掉条件。这里用的是课程编写的三页报销手册。

## 准备本地环境

需要 Docker 与 Compose、`bash`、`curl` 和 `shasum`。Java 和 Maven 在构建容器里运行。本讲用 Ollama 在本地计算向量和生成回答。首次准备两份模型约需下载 1.76 GB。

```bash
git clone --branch v0.1.0 https://github.com/LiuGuoJiang/rag-demo.git
cd rag-demo
docker compose up -d db ollama
bash scripts/setup-models.sh
docker compose up -d --build app
docker compose ps
```

网页请求先到 Spring Boot。问到哪段制度，要去 PostgreSQL 里找。计算向量和生成回答由 Ollama 负责。浏览器访问 `127.0.0.1:18474`，后两项服务走 Compose 内部网络。[Compose 配置](../../compose.yaml)

![本地 RAG 运行流程，先入库，再检索片段并生成带出处的回答](images/local-flow.png)

[可编辑 UML 源文件](diagrams/local-flow.mmd) · [入门实验的完整源码](https://github.com/LiuGuoJiang/rag-demo/tree/v0.1.0)

## 在网页先问一次

打开 [本地演示](http://127.0.0.1:18474/)，点「导入示例手册」。看到资料库列出三页，再提问「报销单被退回后怎么重新提交？」。

![在 v0.1.0 实操中，知识库返回退回补正流程和 PDF 第 2 页引用](../01-pdf-rag/images/answer.jpg)

回答出来后，先扫一眼「向量检索结果」里的首条候选。这个问题期望命中《报销操作手册》第 2 页。再点回答下方的引用，核对三处文字：「已退回」的原单、底部的「重新提交」按钮、沿用原单编号。手册每页都有用途相近的词，只有第 2 页把这三处操作串在一起。

终端也能读取当前索引。返回的数据包括页码、标题和提取后的文字。

```bash
curl -fsS http://127.0.0.1:18474/api/index
```

## 页面没出现时怎么找原因

先跑 `docker compose ps`。应用启动失败时，`docker compose logs --tail 50 app` 可以看到构建后的进程报错。服务都在运行、查询仍报错时，用 `docker compose exec ollama ollama list` 核对模型是否导入。如果本地端口被占用，设置 `RAG_DEMO_PORT` 后再启动应用。

练完可以运行 `docker compose down`。下次启动时，Compose 会接着使用原有的数据库和模型卷。

[第 1 讲](https://github.com/LiuGuoJiang/rag-demo/blob/v0.1.0/docs/01-pdf-rag/README.md)用一份 PDF 展开最小问答代码。[第 2 讲](../02-document-loading/README.md)再加入 Markdown 与 HTML，观察同一个索引里如何区分三种出处。
