package site.cxykk.rag;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.text.PDFTextStripper;
import org.springframework.core.io.ClassPathResource;

final class HandbookPdf {
  private static final String HANDBOOK = "expense-handbook.pdf";

  private HandbookPdf() {}

  static List<Page> read() throws IOException {
    List<Page> pages = new ArrayList<>();
    try (var input = new ClassPathResource("static/" + HANDBOOK).getInputStream();
         var pdf = Loader.loadPDF(input.readAllBytes())) {
      var stripper = new PDFTextStripper();
      for (int number = 1; number <= pdf.getNumberOfPages(); number++) {
        stripper.setStartPage(number);
        stripper.setEndPage(number);
        List<String> lines = stripper.getText(pdf).lines().map(String::strip)
            .filter(line -> !line.isEmpty() && !line.equals("报销操作手册"))
            .filter(line -> !line.equals("课程演示资料") && !line.startsWith("课程演示资料 ")
                && !line.matches("第\\s*\\d+\\s*页"))
            .toList();
        if (lines.size() < 2) {
          throw new IOException("第 " + number + " 页缺少标题或可提取文本");
        }
        pages.add(new Page(number, lines.getFirst(), String.join("\n", lines.subList(1, lines.size()))));
      }
    }
    return pages;
  }

  record Page(int page, String title, String content) {
    String passage() {
      return title + "\n" + content;
    }
  }
}
