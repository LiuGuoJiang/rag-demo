package site.cxykk.rag;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

final class IndexBenchmark {
  static final int TOP_K = 10;
  private static final int REPEATS = 9;
  private static final int WARMUPS = 2;
  private static final String HNSW = "index_lab_hnsw";
  private static final String BTREE = "index_lab_batch";
  private static final String EXPLAIN = "EXPLAIN (ANALYZE, BUFFERS, TIMING OFF, FORMAT JSON) ";
  private static final List<Scope> SCOPES = List.of(
      new Scope("all", "全部", ""), new Scope("quarterly", "季度归档", "quarterly"), new Scope("audit", "专项审计", "audit"));
  private static final List<Profile> PROFILES = List.of(
      new Profile("exact", "精确顺扫", null, false, null),
      new Profile("hnsw40", "HNSW · ef 40", 40, false, HNSW),
      new Profile("hnsw160", "HNSW · ef 160", 160, false, HNSW),
      new Profile("hnswIterative", "HNSW · ef 40 + 迭代", 40, true, HNSW),
      new Profile("btree", "B-tree 过滤后精确排序", null, false, BTREE));

  private final JdbcTemplate jdbc;
  private final ObjectMapper json = new ObjectMapper();

  IndexBenchmark(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  void createTable() {
    jdbc.execute("""
        CREATE TEMP TABLE index_lab_passage (
          id integer NOT NULL,
          archive_batch text NOT NULL,
          embedding vector(1024) NOT NULL
        ) ON COMMIT DROP
        """);
  }

  void add(List<Object[]> rows) {
    jdbc.batchUpdate("INSERT INTO index_lab_passage VALUES (?, ?, CAST(? AS vector))", rows);
  }

  Report run(String model, List<SampleLibrary.Section> seeds, List<SearchQuery> questions) {
    jdbc.execute("SET LOCAL jit = off");
    jdbc.execute("SET LOCAL max_parallel_workers_per_gather = 0");
    jdbc.execute("SET LOCAL statement_timeout = '120s'");
    jdbc.execute("ANALYZE index_lab_passage");
    var hnsw = build(HNSW, "CREATE INDEX index_lab_hnsw ON index_lab_passage USING hnsw "
        + "(embedding vector_cosine_ops) WITH (m = 16, ef_construction = 64)");
    Map<Scope, List<List<Hit>>> references = new HashMap<>();
    var reports = new ArrayList<Measurement>();
    var scopes = new ArrayList<Population>();

    for (Scope scope : SCOPES) {
      long eligible = jdbc.queryForObject("SELECT count(*) FROM index_lab_passage" + where(scope),
          Long.class, filterArgs(scope));
      scopes.add(new Population(scope.id(), scope.label(), eligible));
      configure(PROFILES.getFirst());
      String sql = sql(scope, PROFILES.getFirst());
      var exact = new ArrayList<List<Hit>>();
      for (SearchQuery question : questions) {
        var args = args(scope, question, TOP_K + 1);
        var ranked = hits(sql, args);
        if (ranked.size() != TOP_K + 1
            || ranked.get(TOP_K - 1).distance() == ranked.get(TOP_K).distance()) {
          throw new IllegalStateException("Exact Top-K boundary is ambiguous for " + scope.id());
        }
        exact.add(List.copyOf(ranked.subList(0, TOP_K)));
      }
      references.put(scope, List.copyOf(exact));
      for (Profile profile : PROFILES.subList(0, 4)) {
        reports.add(measure(scope, profile, questions, exact));
      }
    }

    var btree = build(BTREE, "CREATE INDEX index_lab_batch ON index_lab_passage (archive_batch)");
    for (Scope scope : SCOPES.subList(1, 3)) {
      reports.add(measure(scope, PROFILES.getLast(), questions, references.get(scope)));
    }
    String server = jdbc.queryForObject("SHOW server_version", String.class);
    String vector = jdbc.queryForObject("SELECT extversion FROM pg_extension WHERE extname = 'vector'", String.class);
    var sources = seeds.stream().map(s -> new Source(s.title(), s.format(), s.sourceUrl())).toList();
    return new Report(server, vector, model, IndexLab.DIMENSIONS, IndexLab.COPIES, IndexLab.SEED, TOP_K, WARMUPS, REPEATS,
        sources, List.copyOf(scopes), List.of(hnsw, btree), List.copyOf(reports));
  }

  private IndexSize build(String name, String ddl) {
    long start = System.nanoTime();
    jdbc.execute(ddl);
    double buildMs = (System.nanoTime() - start) / 1_000_000.0;
    long bytes = jdbc.queryForObject("SELECT pg_relation_size(CAST(? AS regclass))", Long.class, name);
    return new IndexSize(name, bytes, buildMs);
  }

  private void configure(Profile profile) {
    jdbc.execute("SET LOCAL enable_seqscan = " + (profile.index() == null ? "on" : "off"));
    jdbc.execute("SET LOCAL enable_indexscan = " + (profile.index() == null ? "off" : "on"));
    jdbc.execute("SET LOCAL enable_bitmapscan = " + (BTREE.equals(profile.index()) ? "on" : "off"));
    jdbc.execute("SET LOCAL hnsw.ef_search = " + (profile.ef() == null ? 40 : profile.ef()));
    jdbc.execute("SET LOCAL hnsw.iterative_scan = " + (profile.iterative() ? "strict_order" : "off"));
  }

  private Measurement measure(Scope scope, Profile profile, List<SearchQuery> queries, List<List<Hit>> exact) {
    configure(profile);
    String sql = sql(scope, profile);
    var results = new ArrayList<QuestionResult>();
    var durations = new ArrayList<Double>();
    JsonNode examplePlan = null;
    int totalMatches = 0;
    int shortResults = 0;

    for (int q = 0; q < queries.size(); q++) {
      SearchQuery query = queries.get(q);
      Object[] args = args(scope, query, TOP_K);
      for (int warmup = 0; warmup < WARMUPS; warmup++) {
        hits(sql, args);
      }
      List<Hit> result = hits(sql, args);
      var times = new ArrayList<Double>();
      for (int repeat = 0; repeat < REPEATS; repeat++) {
        JsonNode plan = json.readTree(jdbc.queryForObject(EXPLAIN + sql, String.class, args)).get(0);
        verifyPlan(plan.path("Plan"), profile);
        if (examplePlan == null) {
          examplePlan = plan;
        }
        times.add(plan.path("Execution Time").asDouble());
      }
      int matches = overlap(exact.get(q), result);
      totalMatches += matches;
      if (result.size() < TOP_K) {
        shortResults++;
      }
      durations.addAll(times);
      results.add(new QuestionResult(query.text(), result, matches, List.copyOf(times)));
    }

    return new Measurement(scope.id(), profile.id(), profile.label(), profile.ef(), profile.iterative(),
        (double) totalMatches / (queries.size() * TOP_K), shortResults, percentile(durations, 0.5),
        percentile(durations, 0.95), examplePlan, List.copyOf(results));
  }

  private static void verifyPlan(JsonNode plan, Profile profile) {
    String field = profile.index() == null ? "Node Type" : "Index Name";
    String expected = profile.index() == null ? "Seq Scan" : profile.index();
    if (plan.findValues(field).stream().noneMatch(value -> expected.equals(value.asString()))) {
      throw new IllegalStateException("Unexpected plan for " + profile.id() + ": " + plan);
    }
  }

  private List<Hit> hits(String sql, Object[] parameters) {
    return jdbc.query(sql, (row, unused) -> new Hit(row.getInt("id"), row.getDouble("distance")), parameters);
  }

  private static String sql(Scope scope, Profile profile) {
    String candidates = "SELECT id, (embedding <=> CAST(? AS vector)) AS distance FROM index_lab_passage"
        + where(scope);
    return profile.ef() == null
        ? "SELECT id, distance FROM (" + candidates + ") AS candidates ORDER BY distance + 0, id LIMIT ?"
        : candidates + " ORDER BY distance LIMIT ?";
  }

  private static String where(Scope scope) {
    return scope.filter().isEmpty() ? "" : " WHERE archive_batch = ?";
  }

  private static Object[] filterArgs(Scope scope) {
    return scope.filter().isEmpty() ? new Object[] {} : new Object[] {scope.filter()};
  }

  private static Object[] args(Scope scope, SearchQuery query, int limit) {
    return scope.filter().isEmpty()
        ? new Object[] {query.vector(), limit} : new Object[] {query.vector(), scope.filter(), limit};
  }

  static int overlap(List<Hit> exact, List<Hit> actual) {
    var ids = exact.stream().map(Hit::id).toList();
    return (int) actual.stream().map(Hit::id).distinct().filter(ids::contains).count();
  }

  static double percentile(List<Double> values, double percentile) {
    var sorted = values.stream().sorted().toList();
    return sorted.get((int) Math.ceil(sorted.size() * percentile) - 1);
  }

  record SearchQuery(String text, String vector) {}
  record Scope(String id, String label, String filter) {}
  record Profile(String id, String label, Integer ef, boolean iterative, String index) {}
  record Source(String title, String format, String url) {}
  record Population(String id, String label, long eligible) {}
  record IndexSize(String name, long bytes, double buildMs) {}
  record Hit(int id, double distance) {}
  record QuestionResult(String query, List<Hit> hits, int matches, List<Double> timesMs) {}
  record Measurement(String scope, String profile, String label, Integer ef, boolean iterative, double recall,
                     int shortResults, double p50Ms, double p95Ms, JsonNode plan, List<QuestionResult> questions) {}
  record Report(String postgres, String pgvector, String model, int dimensions, int copies, long seed, int topK,
                int warmups, int repeats, List<Source> sources, List<Population> scopes, List<IndexSize> indexes,
                List<Measurement> measurements) {}
}
