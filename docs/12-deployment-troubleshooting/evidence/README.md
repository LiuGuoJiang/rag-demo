# 第 12 讲实跑记录

2026-11-29 使用 Docker Engine 29.9.2、Compose 5.6.1。在首次启动前列出 `rag-demo-lesson12` 的容器和卷，两项均为空。启动时新建项目网络和 `rag-demo-lesson12_database`、`rag-demo-lesson12_models` 两个卷。首次模型清单只有表头，首次 `GET /api/library` 返回空数组。模型安装复用了已校验的本机 GGUF 文件。

应用使用 Temurin JDK 21.0.13，运行 PostgreSQL 18.7、pgvector 0.8.7、Ollama 0.40.16。模型清单包含 `qwen3-embedding:0.6b`（ID 前缀 `f9681dc7d76d`）和 `qwen2.5:1.5b`（`982436432b45`）。

| 阶段 | 请求结果 | 应用阶段日志 | Ollama |
| --- | --- | --- | --- |
| [首次启动](initial.json) | HTTP 200，资料从 0 个片段变为 7 个 | 检索成功，`expense-handbook:2` 排第一，生成成功 | `POST /api/chat` 200 |
| [配置故障](fault.json) | HTTP 502 | 两条候选，首位出处仍为 `expense-handbook:2`，生成报 `NonTransientAiException` | `POST /api/chat` 404 |
| [修复复跑](recovered.json) | HTTP 200，返回 PDF 第 2 页出处 | 检索、生成均成功 | `POST /api/chat` 200 |

三阶段的请求 ID 独立，每次请求都能找到同一 ID 下的两条应用日志。索引响应的 SHA-256 为 `738bf6d78cb8640428d9aade586189ee4716e02e5cbd57464da67dee3db0523b`，三个阶段一致。以 `docker compose ps -q db ollama` 核对，故障和修复期间依赖容器保持相同。应用容器实际读取的对话模型名先是 `lesson12-chat-model-missing`，修复后为 `qwen2.5:1.5b`。

## 复测

- [三种格式问答和出处](library-smoke.json)均通过，重复导入仍为 7 个片段。Markdown 和 HTML 出处有相应标题锚点，PDF 响应带有正确文件格式，引用链接包含 `#page=2`。
- 独立测试库的 `mvn -o -B -ntp verify` 运行 28 项，0 失败、0 跳过。嵌入异常和生成异常回归使用模型替身，检查 502、不同请求 ID、已入库资料保留，以及嵌入异常时未调用生成模型。
- 截图来自浏览器发出的独立请求。用键盘触发查询，核对页面 ID 和后台日志。在 360、768、1440 像素宽度检查恢复后的页面和请求 ID，页面无横向溢出。[故障截图](../images/failed-query.jpg) · [对应日志](browser-fault.log) · [恢复截图](../images/recovered-query.jpg) · [对应日志](browser-recovered.log)

真实故障演练针对对话模型名配置错误，检索链路按两条候选、首位出处及实际回答核对。
