package site.cxykk.rag;

import static org.assertj.core.api.Assertions.assertThat;

import org.jsoup.Jsoup;
import org.junit.jupiter.api.Test;
import site.cxykk.rag.SampleLibrary.Section;

class SampleLibraryTest {
  @Test
  void loadsEachFormatAndKeepsSeparateSourceIdentities() throws Exception {
    var sections = SampleLibrary.readAll();
    assertThat(sections).extracting(Section::format)
        .containsExactly("PDF", "PDF", "PDF", "Markdown", "Markdown", "HTML", "HTML");
    assertThat(sections).filteredOn(section -> section.sectionNumber() == 1)
        .extracting(Section::documentId)
        .containsExactly("expense-handbook", "receipt-policy", "travel-faq");
    assertThat(sections).extracting(Section::sourceUrl).contains(
        "/expense-handbook.pdf#page=2", "/sources/receipt-policy#section-1",
        "/samples/travel-faq.html#return-balance");
    assertThat(sections.get(3).content()).contains("付款日期、实际支付金额和收款方")
        .doesNotContain("**");
    assertThat(sections.get(5).content()).contains("转回公司财务账户")
        .doesNotContain("报销资料示例导航", "站点导航页脚");
  }

  @Test
  void exposesMarkdownHeadingsAtTheIndexedAnchors() throws Exception {
    var preview = Jsoup.parse(SampleLibrary.markdownPreview());
    assertThat(preview.select("main h2").eachAttr("id")).containsExactly("section-1", "section-2");
    assertThat(preview.selectFirst("#section-1").text()).isEqualTo("缺少付款凭证");
    assertThat(preview.selectFirst("main strong").text()).isEqualTo("付款日期、实际支付金额和收款方");
  }
}
