package site.cxykk.rag.chunking;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import site.cxykk.rag.chunking.ChunkCorpus.Paragraph;

record ChunkPlan(String id, String label, Integer size, int overlap, List<Chunk> chunks) {
  static List<ChunkPlan> compare(ChunkCorpus corpus) {
    int[] points = corpus.text().codePoints().toArray();
    return List.of(
        grouped("page", "按页", corpus, points, Paragraph::page),
        grouped("paragraph", "按段落", corpus, points, Paragraph::id),
        heading(corpus, points),
        fixed(corpus, points, 64, 0),
        fixed(corpus, points, 112, 0),
        fixed(corpus, points, 176, 0),
        fixed(corpus, points, 112, 24));
  }

  static ChunkPlan heading(ChunkCorpus corpus) {
    return heading(corpus, corpus.text().codePoints().toArray());
  }

  private static ChunkPlan heading(ChunkCorpus corpus, int[] points) {
    return grouped("heading", "按标题", corpus, points, Paragraph::heading);
  }

  private static ChunkPlan grouped(String id, String label, ChunkCorpus corpus, int[] points,
                                   Function<Paragraph, ?> key) {
    List<Chunk> chunks = new ArrayList<>();
    List<Paragraph> paragraphs = corpus.paragraphs();
    for (int start = 0; start < paragraphs.size(); ) {
      int end = start + 1;
      Object boundary = key.apply(paragraphs.get(start));
      while (end < paragraphs.size() && boundary.equals(key.apply(paragraphs.get(end)))) {
        end++;
      }
      chunks.add(chunk(corpus, points, chunks.size() + 1,
          paragraphs.get(start).start(), paragraphs.get(end - 1).end()));
      start = end;
    }
    return new ChunkPlan(id, label, null, 0, List.copyOf(chunks));
  }

  private static ChunkPlan fixed(ChunkCorpus corpus, int[] points, int size, int overlap) {
    if (size <= 0 || overlap < 0 || overlap >= size) {
      throw new IllegalArgumentException("Require 0 <= overlap < size");
    }
    List<Chunk> chunks = new ArrayList<>();
    for (int start = 0; start < points.length; start += size - overlap) {
      int end = Math.min(points.length, start + size);
      chunks.add(chunk(corpus, points, chunks.size() + 1, start, end));
      if (end == points.length) {
        break;
      }
    }
    return new ChunkPlan("fixed-" + size + "-" + overlap, "固定 " + size + " / " + overlap,
        size, overlap, List.copyOf(chunks));
  }

  private static Chunk chunk(ChunkCorpus corpus, int[] points, int number, int start, int end) {
    List<Origin> origins = corpus.paragraphs().stream()
        .filter(paragraph -> paragraph.start() < end && paragraph.end() > start)
        .map(paragraph -> new Origin(paragraph.id(), paragraph.page(), paragraph.heading(),
            Math.max(start, paragraph.start()), Math.min(end, paragraph.end()),
            ChunkCorpus.PDF + "#page=" + paragraph.page()))
        .toList();
    return new Chunk(number, start, end, new String(points, start, end - start), origins);
  }

  record Chunk(int number, int start, int end, String text, List<Origin> origins) {
    int length() {
      return end - start;
    }
  }

  record Origin(String paragraph, int page, String heading, int start, int end, String url) {}
}
