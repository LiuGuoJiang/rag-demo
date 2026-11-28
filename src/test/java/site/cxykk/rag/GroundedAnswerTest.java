package site.cxykk.rag;

import java.util.List;
import org.junit.jupiter.api.Test;
import site.cxykk.rag.GroundedAnswer.Claim;
import site.cxykk.rag.GroundedAnswer.Draft;
import site.cxykk.rag.HybridSearch.Passage;

import static org.assertj.core.api.Assertions.assertThat;

class GroundedAnswerTest {
  private final Passage pdf = new Passage("expense-handbook:2", "PDF", "退回后的补正流程",
      "检查修改后的内容，在原单底部点击「重新提交」。\n重新提交沿用原报销单编号。", "/expense-handbook.pdf#page=2");

  @Test
  void acceptsOnlyAnExactSourceSentenceThatSupportsTheNamedField() {
    var fields = GenerationLab.EXAMPLES.getFirst().fields();
    var draft = new Draft("answered", List.of(
        new Claim("提交位置", pdf.id(), "检查修改后的内容，在原单底部点击「重新提交」。"),
        new Claim("报销单编号", pdf.id(), "重新提交需要新编号。"),
        new Claim("报销单编号", "other:1", "重新提交沿用原报销单编号。"),
        new Claim("报销单编号", pdf.id(), "检查修改后的内容，在原单底部点击「重新提交」。"),
        new Claim("报销单编号", pdf.id(), "原报销单编号")));
    var result = GroundedAnswer.verify(fields, List.of(pdf), draft);
    assertThat(result.status()).isEqualTo("answered");
    assertThat(result.checks()).extracting(GroundedAnswer.Check::outcome)
        .containsExactly("verified", "quote-mismatch", "unknown-source", "unsupported-field", "unsupported-field");
    assertThat(result.fields().getFirst().lines().getFirst().origin()).isEqualTo("model-quote");
    var fallback = result.fields().get(1).lines().getFirst();
    assertThat(fallback.origin()).isEqualTo("source-fallback");
    assertThat(fallback.citation().url()).isEqualTo("/expense-handbook.pdf#page=2");
    assertThat(fallback.citation().quote()).isEqualTo("重新提交沿用原报销单编号。");
  }

  @Test
  void reportsBothValuesEvenWhenTheModelChoosesOne() throws Exception {
    var example = GenerationLab.EXAMPLES.get(1);
    var faq = Passage.from(SampleLibrary.readAll().getLast());
    var conflicting = Passage.from(SampleLibrary.readHtmlSample("generation-conflict").getFirst());
    var draft = new Draft("answered", List.of(new Claim("核销材料期限", faq.id(), faq.content().lines().findFirst().orElseThrow())));
    var result = GroundedAnswer.verify(example.fields(), List.of(faq, conflicting), draft);
    assertThat(result.status()).isEqualTo("conflict");
    assertThat(result.fields().getFirst().lines()).extracting(line -> line.citation().value())
        .containsExactly("五个工作日", "十个工作日");
    assertThat(result.fields().getFirst().lines()).extracting(GroundedAnswer.AnswerLine::origin)
        .containsExactly("model-quote", "source-fallback");
  }

  @Test
  void rejectsAnInventedDeadlineAndARelatedButNonAnsweringQuote() throws Exception {
    var example = GenerationLab.EXAMPLES.getLast();
    var payment = Passage.from(SampleLibrary.readHandbook().getLast());
    var draft = new Draft("answered", List.of(
        new Claim("到账天数", payment.id(), "审批通过后三到五个工作日到账。"),
        new Claim("到账天数", payment.id(), "审批通过后，在单据详情中查看付款进度。")));
    var result = GroundedAnswer.verify(example.fields(), List.of(payment), draft);
    assertThat(result.status()).isEqualTo("insufficient");
    assertThat(result.fields().getFirst().lines()).isEmpty();
    assertThat(result.checks()).extracting(GroundedAnswer.Check::outcome)
        .containsExactly("quote-mismatch", "unsupported-field");
  }

  @Test
  void onlyPublishesTheSupportedPartWhenOneOriginalSentenceIsMissing() {
    var fields = GenerationLab.EXAMPLES.getFirst().fields();
    var shortened = new Passage(pdf.id(), pdf.format(), pdf.title(),
        pdf.content().lines().findFirst().orElseThrow(), pdf.url());
    var result = GroundedAnswer.verify(fields, List.of(shortened), new Draft("insufficient", List.of()));
    assertThat(result.status()).isEqualTo("partial");
    assertThat(result.fields()).extracting(GroundedAnswer.FieldResult::status)
        .containsExactly("supported", "missing");
  }
}
