package site.cxykk.rag.chunking;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.text.PDFTextStripper;
import org.springframework.core.io.ClassPathResource;

record ChunkCorpus(String text, List<Paragraph> paragraphs) {
  static final String PDF = "/samples/chunking-policy.pdf";
  private static final Pattern PARAGRAPH = Pattern.compile("^(P\\d{2})\\s+(.+)$");

  static ChunkCorpus read() throws IOException {
    var paragraphs = new ArrayList<Paragraph>();
    var text = new StringBuilder();
    String heading = null;
    int offset = 0;

    try (var stream = new ClassPathResource("static" + PDF).getInputStream();
         var document = Loader.loadPDF(stream.readAllBytes())) {
      var stripper = new PDFTextStripper();
      for (int page = 1; page <= document.getNumberOfPages(); page++) {
        stripper.setStartPage(page);
        stripper.setEndPage(page);
        var lines = stripper.getText(document).lines().map(String::strip)
            .filter(line -> !line.isEmpty() && !line.equals("报销制度｜文本切分实验")
                && !line.startsWith("课程模拟资料") && !line.matches("第\\s*\\d+\\s*页"))
            .toList();
        for (int i = 0; i < lines.size(); ) {
          String line = lines.get(i++);
          if (line.startsWith("章节 ")) {
            heading = line.substring("章节 ".length()).strip();
            continue;
          }
          var match = PARAGRAPH.matcher(line);
          if (!match.matches() || heading == null) {
            throw new IOException("Cannot map PDF page " + page + " to a paragraph and heading");
          }
          String id = match.group(1);
          String expectedId = "P%02d".formatted(paragraphs.size() + 1);
          if (!id.equals(expectedId)) {
            throw new IOException("Expected paragraph " + expectedId + ", found " + id);
          }
          var body = new StringBuilder(match.group(2));
          while (i < lines.size() && !lines.get(i).startsWith("章节 ")
              && !PARAGRAPH.matcher(lines.get(i)).matches()) {
            body.append(lines.get(i++));
          }
          if (!paragraphs.isEmpty()) {
            text.append('\n');
            offset++;
          }
          int length = body.codePointCount(0, body.length());
          paragraphs.add(new Paragraph(id, page, heading, offset, offset + length));
          text.append(body);
          offset += length;
        }
      }
    }
    if (paragraphs.isEmpty()) {
      throw new IOException("The sample PDF contains no marked paragraphs");
    }
    return new ChunkCorpus(text.toString(), List.copyOf(paragraphs));
  }

  record Paragraph(String id, int page, String heading, int start, int end) {}
}
