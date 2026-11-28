# 第 2 讲　把 PDF、Markdown 和 HTML 放进同一个知识库

上一讲只有一本手册。只要记住页码，就能找回原文。现在财务又给了两份材料，付款凭证说明写在 Markdown 里，差旅预支款问答放在网页上。比如三个文档都有编号为 1 的片段。只存序号的话，检索到后打开哪份材料？这次把文档标识和出处一起存进去。

本讲使用 [`v0.2.0` 的完整源码](https://github.com/LiuGuoJiang/rag-demo/tree/v0.2.0)。已经完成[入门实操](../00-introduction/README.md)的话，在同一个仓库目录切到新版本。数据库和模型卷可以接着用。

```bash
git fetch --tags
git switch --detach v0.2.0
docker compose up -d --build app
```

第一次运行也可以按[仓库启动步骤](../../README.md#本地启动)直接准备 `v0.2.0`。下面三份文件都是为课程编写的报销样例。

| 资料 | 加载时读什么 | 点出处会打开哪里 |
| --- | --- | --- |
| [报销操作手册](../../src/main/resources/static/expense-handbook.pdf) | PDFBox 逐页提取文字 | PDF 的对应页 |
| [电子发票与付款凭证指引](../../src/main/resources/samples/receipt-policy.md) | CommonMark 解析文档，按二级标题读取段落 | Markdown 原文的浏览器预览，跳到对应小节 |
| [差旅预支款常见问题](../../src/main/resources/static/samples/travel-faq.html) | jsoup 从 `main` 读取正文，使用原网页的小节 ID | 原网页的小节 |

## 装入三份资料

打开 [报销制度知识库](http://127.0.0.1:18474/)，点「导入示例资料」。应用读取随项目提供的三个文件。PDF 分三页，另两份材料各有两个二级标题，所以索引里会有七个片段。点一下左栏的条目，就能直接对照原文。

![真实运行的资料库列出 PDF、Markdown 和 HTML 三份资料及七个片段](images/library.jpg)

![入库 UML 时序图，应用读取三种文件，计算向量后按文档标识与片段序号写入](images/load-library.png)

[可编辑的入库时序图](diagrams/load-library.mmd)

## 代码里怎么认出一个片段

PDF 的位置来自页码。Markdown 的位置来自预览页为二级标题生成的锚点。HTML 沿用作者在原网页设置的 ID。三条路径最终给检索层同一种数据，关键字段在 [SampleLibrary.java](../../src/main/java/site/cxykk/rag/SampleLibrary.java)。

```java
record Section(String documentId, String format, String documentTitle, int sectionNumber,
               String title, String content, String sourceUrl) {
  String passage() {
    return title + "\n" + content;
  }
}
```

打开 [建表 SQL](../../src/main/resources/schema.sql)，可以看到主键是 `(document_id, section_number)`。手册第 1 页与两份说明的第 1 节各占一条记录。重复导入会用相同的键更新原条目。从第 1 讲升级时，应用启动时执行建表 SQL，把旧手册的向量和页码迁进新表。

```bash
curl -fsS -X POST http://127.0.0.1:18474/api/library
curl -fsS http://127.0.0.1:18474/api/library/ask \
  -H 'Content-Type: application/json' \
  -d '{"question":"只有电子发票，缺少付款凭证怎么办？"}'
```

这一步也能看清解析边界。Markdown 里的加粗标记经过解析后，存进索引的是「付款日期、实际支付金额和收款方」这几个词。HTML 只从正文区域取材料，「报销资料示例导航」和页脚留在网页上。PDF 样本是可提取文本的文件，扫描件需要另行识别文字。

## 问三个问题，点开三种出处

| 问法 | 对照位置 | 原文里要找的细节 |
| --- | --- | --- |
| 报销单被退回后怎么重新提交？ | PDF 第 2 页 | 在原单上重新提交，沿用原编号 |
| 只有电子发票，缺少付款凭证怎么办？ | Markdown 第 1 节 | 支付记录截图应显示日期、金额和收款方 |
| 多余的差旅预支款要转到哪里，附言写什么，转账回单上传到哪里？ | HTML 的「归还多余预支款」 | 转回财务账户，附言写原预支单编号，再上传回单 |

![本地模型用 Markdown 中的付款凭证指引回答问题，并给出对应小节出处](images/markdown-answer.jpg)

![浏览器定位并高亮 Markdown 预览中的「缺少付款凭证」](images/markdown-source.jpg)

![本地模型命中 HTML 差旅预支款问答，并给出网页小节出处](images/html-answer.jpg)

![点击 HTML 出处后，浏览器定位并高亮原网页的「归还多余预支款」](images/html-source.jpg)

第一次跑 HTML 那题，检索已经命中「归还多余预支款」，回答却只提到附言和上传回单。漏掉的一句在网页上很清楚。余额要转回公司财务账户。复测时，我们把转账去向写进提示，再把问法拆成去向、附言和回单三个要点。上表列的是最终跑通的问法。日后遇到类似问题，先点出处。候选找错了，就查检索。原文找对了却漏掉条件，就查交给模型的内容和提示。

用 `python3 scripts/verify-library.py` 可以重复跑这三类问答。试着把三份材料的第一个片段都打开。序号都是 1，位置却分别是 PDF 页码、Markdown 预览页的小节和 HTML 原有标题。后面讲文本切分时，这些位置还会跟着片段走。[实跑响应](evidence/live-smoke.json) · [验证说明](evidence/README.md)

解析器参考文档。[CommonMark Java](https://github.com/commonmark/commonmark-java#usage) · [jsoup 文档](https://jsoup.org/cookbook/input/parse-document-from-string)
