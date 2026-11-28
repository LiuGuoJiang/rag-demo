const element = (id) => document.getElementById(id);
const readScore = (match) => match.comparison.similarity;
const fixed = (value, digits = 3) => value.toFixed(digits);

function node(tag, text) {
  const child = document.createElement(tag);
  if (text !== undefined) child.textContent = text;
  return child;
}

function showDetails(report, result) {
  const first = result.matches[0];
  const chunk = report.documents.find((doc) => doc.chunk.number === first.chunk).chunk;
  const comparison = first.comparison;
  const expected = result.example.expectedChunk;
  const verdict = expected === null
    ? '人工标注显示，手册里没有支持这道题的条款。排序仍返回首条结果。'
    : expected === first.chunk ? '首条结果与人工标注一致。' : '首条结果与人工标注不同。';
  element('verdict').textContent = verdict;
  element('dimension').textContent = '问题向量 · ' + result.vector.length + ' 维';
  element('preview').textContent = '[' + result.vector.slice(0, 6).map((value) => fixed(value, 5)).join(', ') + ', …]';
  element('calculation').textContent = fixed(comparison.dot, 6) + ' ÷ ('
    + fixed(comparison.queryNorm, 6) + ' × ' + fixed(comparison.documentNorm, 6)
    + ') ≈ ' + fixed(readScore(first), 6);
  element('source-heading').textContent = '首条原文 · ' + chunk.origins[0].heading;
  element('source-text').textContent = chunk.text;
  const pages = new Map(chunk.origins.map((origin) => [origin.page, origin.url]));
  element('source-links').replaceChildren(...Array.from(pages, ([page, url]) => {
    const link = node('a', 'PDF 第 ' + page + ' 页');
    link.href = url;
    link.target = '_blank';
    link.rel = 'noopener';
    return link;
  }));
}

function render(report) {
  const heading = node('tr');
  for (const title of ['问题', ...report.documents.map(({chunk}) => chunk.origins[0].heading)]) {
    const col = node('th', title);
    col.scope = 'col';
    heading.append(col);
  }
  element('columns').replaceChildren(heading);

  const rows = report.queries.map((result) => {
    const row = node('tr');
    const label = node('th');
    label.scope = 'row';
    const button = node('button');
    button.type = 'button';
    const kind = node('span', result.example.kind);
    kind.className = 'kind';
    button.append(kind, node('span', result.example.question));
    label.append(button);
    row.append(label);
    for (const {chunk} of report.documents) {
      const match = result.matches.find((item) => item.chunk === chunk.number);
      const cell = node('td', fixed(readScore(match)));
      if (match === result.matches[0]) cell.dataset.first = 'true';
      row.append(cell);
    }
    return {row, button, result};
  });

  function select(entry) {
    for (const {row, button} of rows) {
      const selected = entry.row === row;
      row.dataset.selected = String(selected);
      button.setAttribute('aria-pressed', String(selected));
    }
    showDetails(report, entry.result);
  }

  for (const entry of rows) entry.button.addEventListener('click', () => select(entry));
  element('scores').replaceChildren(...rows.map(({row}) => row));
  element('model').textContent = report.model + ' · ' + report.dimensions + ' 维 · '
    + report.documents.length + ' 个文本块 · 按余弦相似度降序';
  select(rows[0]);
  element('experiment').hidden = false;
  element('lab-status').textContent = '';
}

try {
  const response = await fetch('/api/embedding-lab');
  if (!response.ok) throw new Error('Embedding report unavailable');
  render(await response.json());
} catch {
  element('lab-status').textContent = '向量实验暂时无法运行。检查本地 Ollama 和嵌入模型，随后刷新页面。';
}
