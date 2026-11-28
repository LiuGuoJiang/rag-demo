# 第 3 讲实跑记录

2026-11-28，本地 Compose 环境使用 Ollama 的 `qwen3-embedding:0.6b` 运行。实验逐页读取仓库提供的[报销制度 PDF](../../../src/main/resources/static/samples/chunking-policy.pdf)，用同一组问题在各切分结果上分别做余弦排序。报告记录 PDF 的 SHA-256、每块正文、区间、逐段出处、排序和缺失证据。

```bash
python3 scripts/verify-chunking.py
```

脚本读取本地实验接口和实际提供的 PDF，核对七组切法、Unicode 码点区间、原文链接、重叠和证据覆盖。结果默认写入 `artifacts/chunking-smoke.json`。[这次发布采用的实跑结果](live-smoke.json)

- 真实模型实验只覆盖固定的三页资料和三道题，不调用聊天模型生成答案。
- 自动化测试验证 PDF 段落提取、按页和按标题切分、重叠区间以及排序报告的证据计算。报告单元测试使用可控向量，真实模型结果由上面的脚本核验。
- 浏览器实操检查了方案与题目切换、跨页原文链接和 PDF 定位。教程截图取自该页面。
