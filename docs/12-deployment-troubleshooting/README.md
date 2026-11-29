# 第 12 讲　部署与问题排查

浏览器里点了「查询」，返回 HTTP 502。旁边的资料库仍显示「已入库 3 份资料 · 7 个片段」。这时先别重新导入。拿这次请求的 ID 去看日志，确认它走到了哪一步。

这是报销知识库专栏的最后一次综合实操。我们从空数据库和空模型卷启动应用，先做一次正常查询，再配置一个不存在的对话模型。修好后仍问同一道题，顺便验证数据库和模型卷是否继续可用。

## 用独立的 Compose 项目启动

实验由三个服务组成。PostgreSQL 保存文档片段和向量，Ollama 提供嵌入与生成，Spring Boot 读取两者并将报销知识库绑定到本机回环地址。数据库通过健康检查后，Compose 才启动应用。Ollama 容器启动后还要导入模型，以 `ollama list` 和实际请求确认是否可用。[Docker Compose 项目名](https://docs.docker.com/compose/how-tos/project-name/) · [Docker Compose 启动顺序](https://docs.docker.com/compose/how-tos/startup-order/)

![UML 时序图：同一条问答链路先检索，再根据对话模型是否存在返回失败或正常答案](images/workflow-uml.png)

[可编辑 Mermaid 时序图](diagrams/workflow.mmd)

需要 Docker Compose、Python 3.9+、Bash、curl 和 `shasum`。选一个未用过的项目名，以便 Compose 创建独立的网络和数据卷。如果已经有同名实验，换一个新项目名即可重新从空库开始。首次准备模型约需下载 1.76 GB。实跑时用本机已有的 GGUF 安装包，通过 SHA-256 校验后导入新的模型卷。

```bash
git clone --branch v0.12.0 https://github.com/LiuGuoJiang/rag-demo.git
cd rag-demo
export COMPOSE_PROJECT_NAME=rag-demo-lesson12
export RAG_DEMO_PORT=18475

docker compose up -d --wait db ollama
bash scripts/setup-models.sh
RAG_CHAT_MODEL=qwen2.5:1.5b docker compose up -d --build app

base=http://127.0.0.1:18475
curl -fsS --retry 15 --retry-all-errors --retry-delay 2 "$base/api/library"
python3 scripts/verify-deployment.py initial --base-url "$base"
```

第一次 `GET /api/library` 返回 `[]`。验证脚本随后导入 PDF、Markdown、HTML 三份资料，共 7 个片段，并询问「报销单被退回后怎么重新提交？」。这次请求返回 200。首位候选是手册第 2 页，回答说明在原单底部重新提交，沿用原报销单编号。[首次实跑响应](evidence/initial.json)

## 配错模型，抓住失败请求

只改 `app` 的对话模型名称，继续使用同一份索引和同一个嵌入模型。

```bash
RAG_CHAT_MODEL=lesson12-chat-model-missing docker compose up -d --no-deps app
curl -fsS --retry 15 --retry-all-errors --retry-delay 2 "$base/api/library"
python3 scripts/verify-deployment.py fault --base-url "$base"
```

这时再从 [本地报销知识库](http://127.0.0.1:18475/) 问同一个问题，页面显示 502 和请求 ID。脚本也会单独发一次请求，并把它的 ID、HTTP 响应和日志写进 `artifacts/deployment/fault.json`。以下截图来自浏览器的那次请求。

![实操截图：故障时资料仍在库中，查询显示 HTTP 502 和请求 ID](images/failed-query.jpg)

复制页面上的 ID，在应用容器日志里只看这一次请求。下例使用的是截图里的 ID。[Docker Compose 日志命令](https://docs.docker.com/reference/cli/docker/compose/logs/) · [截图对应的应用日志](evidence/browser-fault.log)

```bash
request_id='0bcd6646-6f0a-494b-960a-d695835af81e'
docker compose logs --no-color --no-log-prefix app | grep -F "request_id=$request_id "
docker compose logs --tail 30 ollama
docker compose exec -T app printenv SPRING_AI_OLLAMA_CHAT_OPTIONS_MODEL
docker compose exec -T ollama ollama list
```

| 看到的信号 | 在这次故障中的含义 |
| --- | --- |
| 应用日志 `stage=retrieval outcome=ok candidates=2 first_source=expense-handbook:2` | 查询已经向量化，数据库返回两条候选。首位仍是已知能回答问题的手册第 2 页。 |
| 应用日志 `stage=generation outcome=error model=lesson12-chat-model-missing` | 请求在调用对话模型时失败。 |
| Ollama 的 `POST /api/chat` 返回 404 | 对照容器里的生效配置和模型清单，确定应用请求了一个没安装的模型名。 |

应用的 HTTP 502 和 Ollama 的 404 来自两个服务。应用用同一个 ID 串联检索与生成日志，并把 ID 放入响应头 `X-Request-ID`。Ollama 的访问日志没有这个 ID，本实验在隔离环境用请求的时间窗口和接口对应两份记录。[Ollama API 错误码](https://docs.ollama.com/api/errors) · [脚本采集的 502 和 404](evidence/fault.json)

应用用下面的日志区分阶段。这条检索日志只记录请求 ID、阶段、候选数、首位片段 ID 和耗时。检索阶段还会区分空索引和上游异常。遇到嵌入失败，请求会在调用对话模型前结束。

```java
LOG.info("request_id={} stage=retrieval outcome=ok candidates={} first_source={}:{} elapsed_ms={}",
    requestId, hits.size(), source.documentId(), source.sectionNumber(), retrievalMillis);
String answer = generate(question, source, requestId);
```

## 修正模型名，复跑同一道题

把 `app` 改回清单里存在的 `qwen2.5:1.5b`，以 `up` 重建应用容器。单用 `docker compose restart` 会重启已有容器，已有容器仍使用旧环境变量。[Docker Compose restart 说明](https://docs.docker.com/reference/cli/docker/compose/restart/)

```bash
RAG_CHAT_MODEL=qwen2.5:1.5b docker compose up -d --no-deps app
curl -fsS --retry 15 --retry-all-errors --retry-delay 2 "$base/api/library"
python3 scripts/verify-deployment.py recovered --base-url "$base"
python3 scripts/verify-library.py --base-url "$base"
```

复跑的 HTTP 状态恢复为 200，日志中检索和生成均为 `ok`。首位候选还是手册第 2 页，答案给出原单底部的「重新提交」，并说明沿用原编号。初次、故障和恢复三次记录的索引摘要都相同。数据库与 Ollama 容器沿用，修复过程没有重新导入资料。最后用原有验证脚本复测，PDF 手册、Markdown 指引和 HTML 问答三条引用均通过。[恢复响应](evidence/recovered.json) · [三种格式复测结果](evidence/library-smoke.json)

![实操截图：恢复后问同一道题，正常显示答案、请求 ID 和 PDF 第 2 页出处](images/recovered-query.jpg)

实验结束，`docker compose down` 可以停掉这个项目并保留数据卷。完整源码在 [v0.12.0](https://github.com/LiuGuoJiang/rag-demo/tree/v0.12.0)。从 [Compose 配置](../../compose.yaml)、[请求 ID 入口](../../src/main/java/site/cxykk/rag/QueryTrace.java)、[检索与生成日志](../../src/main/java/site/cxykk/rag/RagDemoApplication.java)和[复跑脚本](../../scripts/verify-deployment.py)可以逐步对照。[完整验证记录](evidence/README.md)

[上一讲　文档更新与访问控制](../11-document-updates-access/README.md) · [返回课程目录](../README.md)
