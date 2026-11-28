package site.cxykk.rag;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import org.commonmark.parser.Parser;
import org.commonmark.renderer.html.HtmlRenderer;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Element;
import org.springframework.core.io.ClassPathResource;

import static java.nio.charset.StandardCharsets.UTF_8;

final class SampleLibrary {
  static final String HANDBOOK_ID = "expense-handbook";
  private static final String MARKDOWN_URL = "/sources/receipt-policy";
  private static final String HTML_URL = "/samples/travel-faq.html";
  private static final Parser MARKDOWN = Parser.builder().build();
  private static final HtmlRenderer RENDERER = HtmlRenderer.builder()
      .escapeHtml(true).sanitizeUrls(true).build();

  private SampleLibrary() {}

  static List<Section> readAll() throws IOException {
    List<Section> sections = new ArrayList<>(readHandbook());
    sections.addAll(readHeadings("receipt-policy", "Markdown", MARKDOWN_URL, markdownBody()));
    Element html = Jsoup.parse(readResource("static" + HTML_URL)).selectFirst("main");
    if (html == null) {
      throw new IOException("示例 HTML 缺少 main 元素");
    }
    html.select("nav, aside, footer, script, style, [hidden]").remove();
    sections.addAll(readHeadings("travel-faq", "HTML", HTML_URL, html));
    return sections;
  }

  static List<Section> readHybridPolicies() throws IOException {
    return readHtmlSample("hybrid-policy");
  }

  static List<Section> readHtmlSample(String id) throws IOException {
    String url = "/samples/" + id + ".html";
    Element main = Jsoup.parse(readResource("static" + url)).selectFirst("main");
    if (main == null) {
      throw new IOException(id + " 缺少 main 元素");
    }
    return readHeadings(id, "HTML", url, main);
  }

  static List<Section> readHandbook() throws IOException {
    return HandbookPdf.read().stream()
        .map(page -> new Section(HANDBOOK_ID, "PDF", "报销操作手册", page.page(), page.title(),
            page.content(), "/expense-handbook.pdf#page=" + page.page()))
        .toList();
  }

  static String markdownPreview() throws IOException {
    return """
        <!doctype html>
        <html lang="zh-CN">
        <head>
          <meta charset="utf-8">
          <meta name="viewport" content="width=device-width, initial-scale=1">
          <title>电子发票与付款凭证指引</title>
          <link rel="stylesheet" href="/pilot.css">
        </head>
        <body>
          <header class="topbar"><div class="shell topbar-inner"><a href="/">返回知识库</a><span>Markdown 原文</span></div></header>
          <main class="shell reading">%s</main>
        </body>
        </html>
        """.formatted(markdownBody().html());
  }

  private static Element markdownBody() throws IOException {
    String raw = readResource("samples/receipt-policy.md");
    Element body = Jsoup.parseBodyFragment(RENDERER.render(MARKDOWN.parse(raw))).body();
    int number = 0;
    for (Element heading : body.select("h2")) {
      heading.id("section-" + ++number);
    }
    return body;
  }

  private static List<Section> readHeadings(String documentId, String format, String url, Element root)
      throws IOException {
    Element title = root.selectFirst("h1");
    if (title == null || title.text().isBlank()) {
      throw new IOException(documentId + " 缺少文档标题");
    }

    List<Section> sections = new ArrayList<>();
    var anchors = new HashSet<String>();
    for (Element heading : root.children()) {
      if (!heading.normalName().equals("h2")) {
        continue;
      }
      String anchor = heading.id();
      if (heading.text().isBlank() || !anchor.matches("[a-z][a-z0-9-]*") || !anchors.add(anchor)) {
        throw new IOException(documentId + " 的二级标题或锚点无效");
      }
      List<String> paragraphs = new ArrayList<>();
      for (Element block = heading.nextElementSibling();
           block != null && !block.normalName().equals("h2");
           block = block.nextElementSibling()) {
        if (!block.text().isBlank()) {
          paragraphs.add(block.text());
        }
      }
      if (paragraphs.isEmpty()) {
        throw new IOException(documentId + " 的章节没有可提取的正文");
      }
      sections.add(new Section(documentId, format, title.text(), sections.size() + 1,
          heading.text(), String.join("\n", paragraphs), url + "#" + anchor));
    }
    if (sections.isEmpty()) {
      throw new IOException(documentId + " 缺少二级标题");
    }
    return sections;
  }

  private static String readResource(String path) throws IOException {
    return new ClassPathResource(path).getContentAsString(UTF_8);
  }

  record Section(String documentId, String format, String documentTitle, int sectionNumber,
                 String title, String content, String sourceUrl) {
    String passage() {
      return title + "\n" + content;
    }
  }
}
