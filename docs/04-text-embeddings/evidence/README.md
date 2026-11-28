# 第 4 讲实跑记录

2026-11-28，使用本地 Compose 中的 Ollama 0.40.16 和 `qwen3-embedding:0.6b`。嵌入模型来自仓库[准备脚本](../../../scripts/setup-models.sh)中固定的 Q8_0 GGUF 文件，Ollama 中显示的本地模型 ID 为 `f9681dc7d76d`。样本沿用第 3 讲报销制度 PDF 的四个标题块，人工标注两组可答问题和两个无证据问题。

```bash
python3 scripts/verify-embeddings.py
```

脚本请求 `/api/embedding-lab`，核对应用实际提供的 PDF 哈希、四个块及出处，再用 Python 从 API 返回的十个 1024 维向量重算 24 个点积和余弦分数，逐题核对排序。脚本默认保存 `artifacts/embedding-smoke.json`，其中包含每个问题的前六维和全部排序结果。需要完整向量时可直接读取上述实验接口。[本次发布的实跑记录](live-smoke.json)

Maven 全套 12 项自动化测试通过。第 4 讲的测试使用可控向量，覆盖非单位向量、维度不匹配、零向量、排序及出处。本次真实模型记录覆盖六道固定问题的候选排序。浏览器复查了键盘选题、PDF 第 3 页跳转，以及 360、768、1440 像素宽度下的表格与详情。
