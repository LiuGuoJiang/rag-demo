package site.cxykk.rag;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class HandbookPdfTest {
  @Test
  void retainsSourcePageAndExtractsChineseText() throws Exception {
    var pages = HandbookPdf.read();
    assertThat(pages).extracting(HandbookPdf.Page::page).containsExactly(1, 2, 3);
    assertThat(pages.get(1).title()).isEqualTo("退回后的补正流程");
    assertThat(pages.get(1).content())
        .contains("原单底部点击「重新提交」", "重新提交沿用原报销单编号")
        .doesNotContain("课程演示资料");
  }
}
