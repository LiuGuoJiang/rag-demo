const byId = (id) => document.getElementById(id);
const routes = [
  {key: 'keyword', label: '关键词 BM25', digits: 3},
  {key: 'dense', label: '向量余弦', digits: 3},
  {key: 'fused', label: 'RRF 融合', digits: 5},
];

function node(tag, contents) {
  const el = document.createElement(tag);
  if (contents !== undefined) el.textContent = contents;
  return el;
}

function render(report) {
  const questions = report.queries;
  const passages = new Map(report.passages.map((passage) => [passage.id, passage]));
  byId('setup').textContent = report.passages.length + ' 个报销片段 / ' + questions.length
    + ' 道题 / 两路各取前 ' + report.candidateDepth + ' 条 / RRF 常数 ' + report.rankConstant;

  const groups = [...new Set(questions.map(({example}) => example.kind))];
  const rows = [...groups.map((kind) => [kind, questions.filter(({example}) => example.kind === kind)]),
    ['全部', questions]];
  byId('metrics').replaceChildren(...rows.map(([kind, examples]) => {
    const row = node('tr');
    const label = node('th', kind);
    label.scope = 'row';
    row.append(label);
    for (const {key} of routes) {
      const recall = examples.reduce((total, item) => total + item.scores[key].recall, 0) / examples.length;
      const mrr = examples.reduce((total, item) => total + item.scores[key].reciprocalRank, 0) / examples.length;
      row.append(node('td', (recall * 100).toFixed(1) + '% / ' + mrr.toFixed(3)));
    }
    return row;
  }));

  const query = byId('query');
  query.replaceChildren(...questions.map(({example}, i) => {
    const item = node('option', example.kind + ' · ' + example.question);
    item.value = i;
    return item;
  }));

  function showQuestion() {
    const result = questions[Number(query.value)];
    const expected = result.example.expected;
    byId('expected').textContent = '人工标注的相关条款　' + expected.map((id) => passages.get(id).title).join('、');
    byId('tokens').textContent = result.terms.join(' · ');
    byId('rankings').replaceChildren(...routes.map(({key, label, digits}) => {
      const container = node('div');
      container.className = 'chunk';
      const hits = result[key].slice(0, report.topK);
      const metric = result.scores[key];
      container.append(node('h3', label + ' · 命中 ' + metric.found + '/' + expected.length));
      if (!hits.length) {
        container.append(node('p', '没有词面命中。'));
        return container;
      }
      const list = node('ol');
      for (const hit of hits) {
        const passage = passages.get(hit.id);
        const row = node('li');
        const source = node('a', passage.title);
        source.href = passage.url;
        source.target = '_blank';
        source.rel = 'noopener';
        row.append(source);
        if (expected.includes(hit.id)) {
          const badge = node('span', ' · 相关');
          badge.className = 'relevant';
          row.append(badge);
        }
        let explanation = hit.score.toFixed(digits);
        if (key === 'fused') {
          const keyword = hit.keywordRank == null ? '缺席' : '第 ' + hit.keywordRank;
          const dense = hit.denseRank == null ? '缺席' : '第 ' + hit.denseRank;
          explanation += ' · 关键词' + keyword + ' · 向量' + dense;
        }
        row.append(node('p', explanation));
        list.append(row);
      }
      container.append(list);
      return container;
    }));
  }

  query.value = questions.findIndex(({example}) => example.id === 'mixed-1');
  query.addEventListener('change', showQuestion);
  showQuestion();
  byId('experiment').hidden = false;
  byId('lab-status').textContent = '';
}

try {
  const response = await fetch('/api/hybrid-lab');
  if (!response.ok) throw new Error('Hybrid search report unavailable');
  render(await response.json());
} catch {
  byId('lab-status').textContent = '混合检索暂时无法运行。检查 Ollama 和嵌入模型后刷新页面。';
}
