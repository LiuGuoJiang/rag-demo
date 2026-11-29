package site.cxykk.rag;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import site.cxykk.rag.MaintenanceIndex.Chunk;

final class MaintenanceFixtures {
  static final String TRAVEL = "travel-faq";
  static final String OLD_DEADLINE = "出差结束后，在五个工作日内提交差旅预支款核销材料。";
  static final String NEW_DEADLINE = "出差结束后，在三个工作日内提交差旅预支款核销材料。";

  private MaintenanceFixtures() {}

  static List<Chunk> initial() throws IOException {
    var sections = new ArrayList<>(SampleLibrary.readAll());
    sections.addAll(SampleLibrary.readHybridPolicies());
    var chunks = new ArrayList<>(sections.stream().map(section -> {
      String key = section.sourceUrl().split("#", 2)[1].replace("page=", "page-");
      return new Chunk(section.documentId(), key, section.title(), section.content(), "PUBLIC");
    }).toList());
    chunks.add(new Chunk(TRAVEL, "legacy-form", "旧版差旅核销模板",
        "旧版差旅核销使用 A 表，随支出凭证一起上传。", "PUBLIC"));
    chunks.add(new Chunk(TRAVEL, "finance-review", "差旅核销财务复核",
        "财务复核差旅预支款核销时，在台账中记录复核标记 FNC-231。此片段仅用于教学。", "FINANCE"));
    return List.copyOf(chunks);
  }

  static List<Chunk> revisionTwo() throws IOException {
    return initial().stream().filter(chunk -> chunk.documentId().equals(TRAVEL))
        .filter(chunk -> !chunk.key().equals("legacy-form"))
        .map(chunk -> chunk.key().equals("settlement-date")
            ? new Chunk(TRAVEL, chunk.key(), chunk.title(), chunk.content().replace(OLD_DEADLINE, NEW_DEADLINE), chunk.audience())
            : chunk)
        .toList();
  }
}
