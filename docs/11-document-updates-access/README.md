# 第 11 讲　文档更新与访问控制

出差回来后，预支款核销的提交期限从五个工作日改成了三个。把新条文导进去只是第一步。如果旧的五天规定还在索引里，问答就可能给出过期结果。还有一条只给财务看的复核记录。即使员工拿到它的引用地址，服务端也要检查一次权限。

上一讲用固定问题看召回和引用。这次换个角度，给同一套报销知识库发布一版修改，再用不同身份复查候选和出处。

## 实验里改了哪些资料

沿用第 10 讲的 13 个报销片段，再在差旅问答中加入两块教学文本。一块是员工可看的「旧版差旅核销模板」，另一块是财务可见的复核台账说明。第 1 版共有 15 个片段，其中差旅问答占 4 个。

第 2 版把「五个工作日」改成「三个工作日」，删掉旧模板。预支款余额说明和财务复核说明原样复用。最后撤回整份差旅问答，查看其它报销资料能否继续检索。

Datawhale 的《索引构建与检索优化》介绍了按元数据缩小检索范围。本讲用 PostgreSQL 把版本、可见范围和向量一起维护。事务保证发布前后的片段不会混在一起，行锁负责让同一文档的更新按顺序提交。[Datawhale《索引构建与检索优化》](https://github.com/datawhalechina/all-in-rag/blob/main/docs/chapter8/03_index_retrieval.md) · [PostgreSQL 事务隔离](https://www.postgresql.org/docs/18/transaction-iso.html) · [PostgreSQL 显式锁](https://www.postgresql.org/docs/18/explicit-locking.html)

![UML 时序图：维护员提交更新，员工或财务查询受权限过滤的候选并核对出处](images/workflow-uml.png)

[可编辑 Mermaid 时序图](diagrams/workflow.mmd)

## 只重算改动的片段

一个片段用「文档 ID + 稳定的段落键」标识。例如核销期限对应 `travel-faq / settlement-date`。这次只改了句子，段落键沿用。旧模板的键从新版本清单消失，发布时就删掉那行。

发布从锁住差旅问答的文档行开始。校验版本后，应用找出改动和删除的片段，写入新向量，删掉旧模板，最后更新文档版本。这几步在同一个数据库事务里提交。为了让步骤容易追踪，实验在锁定后调用嵌入模型。资料更长时，预先计算向量，再进入短事务校验发布条件，可以减少持锁时间。

下面是对照清单和准备向量的实际代码。[MaintenanceIndex.java](../../src/main/java/site/cxykk/rag/MaintenanceIndex.java)

```java
var keys = next.stream().map(Chunk::key).collect(Collectors.toSet());
var changed = next.stream().filter(chunk -> !chunk.equals(old.get(chunk.key()))).toList();
var removed = old.keySet().stream().filter(key -> !keys.contains(key)).toList();
var vectors = embed(changed);
```

| 操作 | 生成向量 | 删除片段 | 复用片段 |
| --- | ---: | ---: | ---: |
| 发布第 2 版 | 1 | 1 | 2 |
| 同一版本并发重试的另一条请求 | 0 | 0 | 0 |
| 撤回差旅问答 | 0 | 3 | 0 |

并发发送两条「发布第 2 版」请求，先拿到锁的一条应用变更，后一条看到版本已生效，直接返回。跳过第 2 版去撤回，或者撤回后再重放第 2 版，都会收到 HTTP 409。

撤回后留下文档版本记录，同时清掉它的 3 个向量片段。这条标记能让应用识别旧请求。资料库里的报销手册等其它文档可以照常检索。

## 把权限带进检索和引用

教学身份存在服务端 HTTP 会话中。员工只能读公开片段，财务能多读财务片段，维护员还能发布版本。查询接口只收问题和范围。候选由 pgvector 按余弦距离排序，SQL 在取前三条之前限定实验、有效文档和可见范围。

```sql
WHERE c.run_id = ? AND r.created_at > CURRENT_TIMESTAMP - interval '1 day'
  AND NOT d.withdrawn AND (c.audience = 'PUBLIC' OR ?)
```

这里的布尔参数由服务器根据会话身份计算。引用接口复用同一个 SQL 条件，还要核对 URL 中的文档版本。旧版链接失效时，读者重新查询就能得到新版出处。当前身份不可见的片段和不存在的片段均返回 404。

| 在浏览器里做什么 | 实测结果 |
| --- | --- |
| 员工问提交期限 | 第 1 版命中五个工作日。发布第 2 版后，命中三个工作日，结果中没有旧模板。 |
| 员工和财务问复核标记 | 员工只得到公开候选，点财务出处是 404。财务的第一条候选是复核台账说明，出处可以打开。 |
| 撤回后再查 | 员工、财务限查差旅问答时均返回 0 条。第 2 版出处变为 404，取消范围限制仍可检索其它文档。 |

![实操截图：员工在第 1 版查到五个工作日和旧模板](images/employee-before.jpg)

![实操截图：发布第 2 版后只重算一段，员工查到三个工作日](images/employee-updated.jpg)

![实操截图：财务身份可以检索复核说明](images/finance.jpg)

![实操截图：撤回后在差旅问答范围内查不到片段](images/withdrawn.jpg)

这个页面允许在本机主动切换教学身份，便于对照同一个问题。它演示的是应用层的会话绑定、查询过滤和出处重校验。真实系统的身份应来自登录与授权服务，并在索引元数据、应用缓存和原文存储上沿用同一授权范围。实验结果停在检索候选及出处，候选可以直接作为下游上下文观察。

## 在本机复跑

```bash
git clone --branch v0.11.0 https://github.com/LiuGuoJiang/rag-demo.git
cd rag-demo
docker compose up -d db ollama
bash scripts/setup-models.sh
docker compose up -d --build app
python3 scripts/verify-maintenance.py
```

打开 [文档更新实验页](http://127.0.0.1:18474/maintenance.html)，点击「创建教学会话」。先在员工身份下查期限，切到维护员发布第 2 版，再回到员工身份查询。切到财务，选择台账复核问题，打开第一条引用。最后用维护员撤回差旅问答，保持勾选「只查差旅问答」，确认没有候选。再次点击「创建教学会话」，可以从一份独立的第 1 版资料重新做起。

完整实现位于 [v0.11.0](https://github.com/LiuGuoJiang/rag-demo/tree/v0.11.0)，可从[会话与 HTTP 接口](../../src/main/java/site/cxykk/rag/MaintenanceLab.java)、[更新和检索 SQL](../../src/main/java/site/cxykk/rag/MaintenanceIndex.java)、[表结构](../../src/main/resources/schema.sql)和[实跑验证脚本](../../scripts/verify-maintenance.py)读起。[验证记录](evidence/README.md)保留权限、并发、撤回与回滚的检查证据。

[上一讲　建立评测基线](../10-evaluation-baseline/README.md) · [返回课程目录](../README.md)
