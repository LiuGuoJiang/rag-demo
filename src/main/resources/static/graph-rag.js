const picker = document.querySelector('#sample');
const status = document.querySelector('#status');
const verdicts = {
  supported: '原文与所问事项匹配',
  'outside-context': '编号不属于本次候选',
  unlocatable: '出处无法定位',
  'quote-mismatch': '原文中找不到这段引文',
  'off-target': '原文存在，但未支持所问事项',
};

function element(tag, text = '', className) {
  const node = document.createElement(tag);
  node.textContent = text;
  if (className) node.className = className;
  return node;
}

function sourceLink(source, label = source.title) {
  const a = element('a', label);
  a.href = source.url;
  a.target = '_blank';
  a.rel = 'noopener';
  return a;
}

function render(report, index) {
  const sample = report.cases[index];
  const run = report.runs[index];
  const sources = new Map(report.setup.passages.map(p => [p.id, p]));
  const required = new Set(sample.facts.map(fact => fact.sourceId));
  const gold = sample.facts.map(fact => {
    const row = element('li', fact.label + '　');
    row.append(sourceLink(sources.get(fact.sourceId), fact.span));
    return row;
  });
  document.querySelector('#gold').replaceChildren(...gold);

  const panels = Object.entries({vector: '普通向量检索', graph: '图查询'}).map(([key, title]) => {
    const metrics = sample.routes[key];
    const card = element('section', '', 'lab-panel route');
    card.append(element('h2', title), element('p',
      `证据 ${metrics.hits}/${required.size} · 有效引用 ${metrics.supportedCitations}/${metrics.citations.length} · 引用覆盖 ${metrics.coveredFacts}/${sample.facts.length}`,
      'note'), element('h3', '送入模型的候选'));
    const list = element('ol');
    for (const [position, id] of run[key].candidates.entries()) {
      const row = element('li');
      row.append(sourceLink(sources.get(id), `［${position + 1}］${sources.get(id).title}`));
      if (required.has(id)) row.append(element('span', '　正确片段', 'hit'));
      if (key === 'graph') {
        const via = run.graphPaths[position];
        const description = via.origin === 'seed' ? '向量首位作为起点'
          : via.origin === 'vector-fill' ? '没有更多可达节点，按向量排序补齐'
            : `${via.path.length} 跳 · ${via.path.map(edge => edge.relation).join(' → ')}`;
        row.append(element('span', description, 'path'));
      }
      list.append(row);
    }
    card.append(list, element('h3', '模型引用核对'));
    for (const cite of metrics.citations) {
      const quote = element('div', '', 'quote');
      quote.dataset.outcome = cite.outcome;
      quote.append(element('p', cite.quote), element('p', `［${cite.alias}］${verdicts[cite.outcome]}`, 'note'));
      if (cite.url) quote.append(sourceLink(sources.get(cite.sourceId), '核对出处'));
      card.append(quote);
    }
    if (!metrics.citations.length) card.append(element('p', '模型没有给出可核对引文。', 'note'));
    const details = element('details');
    details.append(element('summary', '模型原始输出'), element('pre', run[key].rawDraft));
    card.append(details);
    return card;
  });
  document.querySelector('#routes').replaceChildren(...panels);
}

async function load() {
  try {
    const response = await fetch('/samples/graph-rag-evidence.json');
    if (!response.ok) throw new Error('Report unavailable');
    const report = await response.json();
    picker.replaceChildren(...report.cases.map(sample => element('option', sample.question)));
    picker.addEventListener('change', () => render(report, picker.selectedIndex));
    render(report, 0);
    status.textContent = `${report.setup.passages.length} 个片段，${report.setup.edges.length} 条有向关系，${report.cases.length} 道实跑题。`;
    document.querySelector('#experiment').hidden = false;
  } catch {
    status.textContent = '无法读取实跑结果。请刷新页面或下载 JSON 查看。';
  }
}

load();
