# 第 9 讲　生成、引用与无答案处理

报销单被退回，改完去哪儿重新提交？原来的单号还能用吗？手册第 2 页把两件事都写清楚了。实跑时，本地模型在普通回答里只说了单号可以沿用，漏掉了「在原单底部点击重新提交」。同一页已经送进模型，问题出在拿到资料之后。

上一讲确定哪些片段值得放进上下文。这一讲从这些片段交接给模型的地方开始，逐条检查什么能回答、出处点到哪里，以及什么时候该请人确认。

## 先把生成环节拆开

Datawhale 的《生成集成》把问题路由、查询改写、混合检索及按场景生成连成一条链。我们沿着这条链往后走，固定检索交给生成的片段，观察模型写完草稿后还需要哪些检查。候选排序和上下文取舍留在[第 8 讲](../08-reranking-context/README.md)。[Datawhale《生成集成与系统整合》](https://github.com/datawhalechina/all-in-rag/blob/main/docs/chapter8/04_generation_sys.md)

格式化生成给模型和应用之间约定了一份可读的结构。本项目把状态、事项、来源 ID 和引文交给 JSON Schema 约束，再由 Java 逐条验原文。即使草稿里写着 `answered`，应用也会检查事项是否覆盖齐全。证据不足时则明确告知读者。[Datawhale《格式化生成》](https://github.com/datawhalechina/all-in-rag/blob/main/docs/chapter5/16_formatted_generation.md) · [Datawhale《快速构建 RAG》](https://github.com/datawhalechina/all-in-rag/blob/main/docs/chapter1/03_get_start_rag.md) · [Ollama 结构化输出](https://docs.ollama.com/capabilities/structured-outputs)

![UML 时序图：固定报销资料交给 Ollama 生成，核验器逐条回查原文后返回回答](images/workflow-uml.png)

[可编辑 Mermaid 时序图](diagrams/workflow.mmd)

## 固定三组资料，每题问两次

仍用前几讲的 PDF 手册、Markdown 凭证指引和 HTML 差旅问答。冲突题额外加载一份教学用 HTML，在同样适用条件下写入「十个工作日」。它只进入本讲的对照实验，原问答和索引使用的资料保持原样。

| 问题 | 本次送入模型的片段 | 核对事项 |
| --- | --- | --- |
| 报销单被退回后，改好在哪里重新提交？原报销单编号还能用吗？ | 报销操作手册第 2 页 | 提交位置、报销单编号 |
| 出差结束后几个工作日之内提交差旅预支款核销材料？ | 差旅问答的核销期限、教学补充说明的核销期限 | 两条规定的取值和适用范围 |
| 报销单获批后，款项几天内到账？ | 手册第 3 页、凭证指引第 1 节 | 到账天数 |

每题固定问题、待核对事项和输入片段，用同一个本地模型 `qwen2.5:1.5b` 跑两次。普通组要求简短回答，资料没有答案时说明。结构化组另外要求逐条摘录并给出状态，由 Ollama 按 JSON Schema 约束输出。两组同时存在提示词和输出格式的差别，这里只比较它们的实际表现。第 9 讲的接口第一次访问生成本次运行快照，刷新页面会读取同一份结果。

## 三组回答逐条核对

### 有证据：漏掉一个子问，答案就少了一半

普通回答是「重新提交沿用原报销单编号。」这句话有原文支持，但它只答了单号。结构化草稿给出 `answered`，引文数组却为空。程序查到第 2 页的两句原文，把缺失的提交位置和单号说明一起补齐。

| 最终回答的事项 | 核对到的原句 | 定位 |
| --- | --- | --- |
| 提交位置 | 检查修改后的内容，在原单底部点击「重新提交」。 | 报销操作手册第 2 页 |
| 报销单编号 | 重新提交沿用原报销单编号。 | 报销操作手册第 2 页 |

![实操截图：最终回答列出原单底部重新提交和沿用原编号，模型没有提供可核对引文](images/supported.jpg)

### 证据冲突：把两条规定都给读者看

普通回答只给「五个工作日」。另一份资料却写着「十个工作日」。两条规定的适用条件相同，资料里也没有注明生效日期或优先级。结构化草稿识别为 `conflict`，却也只交回五天那一条。

| 输出里的期限 | 对应原文 | 最终如何呈现 |
| --- | --- | --- |
| 五个工作日 | 出差结束后，在五个工作日内提交差旅预支款核销材料。 | 保留模型的已核实引文，链接到差旅问答的核销期限 |
| 十个工作日 | 出差结束后，在十个工作日内提交差旅预支款核销材料。 | 从教学补充说明补齐原句，链接到其核销期限 |

实验页并列呈现两条，提醒读者向财务确认适用条款。少一句时，只看 `conflict` 这个标签很难发现遗漏。

![实操截图：最终回答并列五天和十天，各自链接到不同 HTML 条款](images/conflict.jpg)

### 资料无答案：付款进度和到账时限是两回事

手册第 3 页写的是「审批通过后，在单据详情中查看付款进度。」Markdown 指引解释用哪些资料证明已经付款。两份原文都没有承诺报销款在几天内到账。普通输出复述审批和付款进度，没有编出具体天数，也没直接告诉读者资料缺少时限。结构化草稿返回 `insufficient` 和空引文。最终回答明确说明「当前资料未给出所问信息，无法确认」，答案区留空引用，免得把付款进度误当成到账承诺。送入模型的片段仍列在实验区，方便复查。

![实操截图：应用明确显示资料无答案，旁边保留审批进度和付款凭证资料供核对](images/insufficient.jpg)

另有一个**单元测试**专门传入编造的「审批通过后三到五个工作日到账。」草稿。即使它引用了真实的 PDF 片段 ID，核验器仍判为原文无此句。测试也传入另一句确实存在的原文，将其错误归到「到账天数」，核验器判为事项不匹配。两条都没有进入最终回答。这次实际模型输出里没有出现「三到五个工作日」。

## Java 怎样把草稿变成可核对的回答

发送给模型的是片段 ID 和正文。网页引用则从服务端解析出的来源表里拿 URL，比如 `expense-handbook:2` 对应 `/expense-handbook.pdf#page=2`。模型负责提出引文，程序负责找原文和生成链接。

下面是运行时的核心调用，普通输出留作对照，结构化草稿交给核验器。

```java
String plain = chat.complete(PLAIN_PROMPT, input, Map.of(), MAX_TOKENS);
String structured = chat.complete(STRUCTURED_PROMPT, input, SCHEMA, MAX_TOKENS);
Draft draft = parse(structured);
return new CaseResult(example.id(), example.label(), example.question(), context, plain, structured,
    draft.status(), GroundedAnswer.verify(example.fields(), context, draft));
```

核验器先确认来源 ID 在本次输入里，再查引文是否出现在正文，最后确认这句话能完整支撑对应事项。第三步用的是为三道固定题人工核过的事项和完整原句。例如「原单底部」对应提交位置，「沿用原报销单编号」对应单号。删掉原文里的一句时，备用规则也找不到完整原句，最终只发布仍有依据的部分。

```java
var match = facts.stream().filter(fact -> fact.field().equals(claim.field()))
    .filter(fact -> fact.sourceId().equals(claim.sourceId()) && fact.quote().equals(quote)).findFirst();
checks.add(new Check(claim, match.isPresent() ? "verified" : "unsupported-field"));
match.ifPresent(matched::add);
```

两条原文只要给出同一事项的不同取值，就标明冲突。模型漏摘时，应用也可以从本次输入的已核实原句补齐，并标记来源。一共发布了 4 条原文引句，其中 1 条由模型正确摘录，另外 3 条由程序从原文补齐。

这套规则只覆盖本讲的固定问题。接入任意问题前，要另外解决事项识别、改写后的语义核对，以及资料版本、适用范围和优先级。线上出现无答案还可能是没检索到，排查时先对照原始文档，再看送给模型的上下文。

## 在本机复跑

```bash
git clone --branch v0.9.0 https://github.com/LiuGuoJiang/rag-demo.git
cd rag-demo
docker compose up -d db ollama
bash scripts/setup-models.sh
docker compose up -d --build app
python3 scripts/verify-generation.py
```

打开 [生成与引用实验页](http://127.0.0.1:18474/generation-lab.html)，切换三种场景。在有证据的题目中点击答案里的手册链接，用支持页码跳转的 PDF 查看器打开第 2 页。在冲突题中分别点开两条链接，确认看到的分别是五天和十天。用「查看同题的两份模型原始输出」对照草稿。想拿到一次新的模型输出时，先运行 `docker compose restart app`，再访问实验页。

完整源码见 [v0.9.0](https://github.com/LiuGuoJiang/rag-demo/tree/v0.9.0)。可从 [GenerationLab](../../src/main/java/site/cxykk/rag/GenerationLab.java)、[GroundedAnswer](../../src/main/java/site/cxykk/rag/GroundedAnswer.java)、[Ollama 调用](../../src/main/java/site/cxykk/rag/LocalOllamaChat.java)和[实验验证脚本](../../scripts/verify-generation.py)入手。两种原始回答、核对结果和环境记录见[实跑证据](evidence/README.md)。

[上一讲　重排与选择上下文](../08-reranking-context/README.md) · [返回课程目录](../README.md)
