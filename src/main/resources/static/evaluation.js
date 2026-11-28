const labels = { DENSE: '纯向量', HYBRID: '混合检索', RERANK: '混合加重排' };
const metricNames = {
  recall: 'Recall@3', reciprocalRank: '首个正确结果排名', citationPrecision: '引用准确率',
  citationCoverage: '引用覆盖率', abstained: '无答案处理',
};
const outcomes = {
  supported: '支持所问事项', 'off-target': '原文存在，未支持所问事项',
  'outside-context': '来源不在候选中', 'quote-mismatch': '与原文不符', unlocatable: '出处无法定位',
};
const picker = document.querySelector('#case');
const status = document.querySelector('#report-status');
const percent = value => value == null ? '—' : `${(100 * value).toFixed(1)}%`;
const milliseconds = value => value < 10 ? value.toFixed(2) : value.toFixed(0);

function node(tag, text = '', className) {
  const el = document.createElement(tag);
  el.textContent = text;
  if (className) el.className = className;
  return el;
}

function sourceLink(label, url) {
  if (typeof url !== 'string' || !/^\/(expense-handbook\.pdf|sources\/receipt-policy|samples\/(travel-faq|hybrid-policy)\.html)#[\w=-]+$/.test(url)) {
    return node('span', label);
  }
  const a = node('a', label);
  a.href = url;
  return a;
}

function drawQuestion(report, id) {
  const test = report.cases.find(item => item.id === id);
  const sources = new Map(report.setup.passages.map(p => [p.id, p]));
  const expected = new Set(test.facts.map(item => item.sourceId));
  const gold = test.facts.map(fact => {
    const li = node('li');
    li.append(node('strong', fact.label), document.createTextNode(`　${fact.span}　`),
      sourceLink(fact.sourceId, fact.url));
    return li;
  });
  document.querySelector('#gold').replaceChildren(...(gold.length ? gold : [node('li', '资料中没有到账天数。')]));

  const cards = Object.entries(labels).map(([strategy, name]) => {
    const route = test.routes[strategy];
    const run = report.runs[id][strategy][0].response;
    const m = route.metrics;
    const card = node('article', '', 'route');
    const note = m.recall == null
      ? (m.abstained ? '明确无答案' : '未正确说明无答案')
      : `召回 ${percent(m.recall)} · 首个正确结果 ${m.firstRank ?? '未命中'} · 引用覆盖 ${percent(m.citationCoverage)}`;
    card.append(node('h3', name), node('p', note, 'note'), node('h4', '送入模型的前 3 个片段'));
    const ranking = node('ol');
    for (const key of run.top) {
      const p = sources.get(key);
      const row = node('li', '', expected.has(key) ? 'hit' : '');
      const judged = run.judged.find(item => item.id === key);
      row.append(sourceLink(p.title, p.url));
      if (expected.has(key)) row.append('（正确片段）');
      if (judged) row.append(` · ${judged.judgeScore} 分`);
      ranking.append(row);
    }
    card.append(ranking, node('h4', '模型引用核对'));
    if (!m.citations.length) card.append(node('p', '模型未提供可核对引文。', 'note'));
    for (const cite of m.citations) {
      const row = node('div', '', 'quote');
      row.dataset.outcome = cite.outcome;
      row.append(node('p', cite.quote),
        node('p', outcomes[cite.outcome], 'note'), sourceLink(cite.sourceId, cite.url));
      card.append(row);
    }
    const raw = node('details');
    raw.append(node('summary', '模型原始输出'), node('pre', run.answer));
    card.append(raw);
    return card;
  });
  document.querySelector('#routes').replaceChildren(...cards);
}

function show(report) {
  const total = document.querySelector('#totals');
  total.replaceChildren(...report.summary.map(s => {
    const row = node('tr');
    const name = node('th', labels[s.strategy]);
    name.scope = 'row';
    row.append(name, node('td', percent(s.recall)), node('td', s.mrr.toFixed(3)));
    for (const [value, numerator, denominator] of [
      [s.citationPrecision, s.supportedCitations, s.emittedCitations],
      [s.citationCoverage, s.coveredFacts, s.goldFacts],
    ]) {
      const cell = node('td', percent(value));
      cell.append(node('small', `(${numerator}/${denominator})`));
      row.append(cell);
    }
    for (const time of [s.retrievalMs, s.httpMs]) {
      row.append(node('td', `${milliseconds(time.p50)} / ${milliseconds(time.p95)} ms`));
    }
    return row;
  }));
  document.querySelector('#protocol').textContent =
    `${report.cases.length} 题 · 每方案 ${report.summary[0].timingSamples} 个计时样本 · 召回和 MRR 按有答案题平均`;
  picker.replaceChildren(...report.cases.map(item => {
    const option = node('option', `${item.id}　${item.question}`);
    option.value = item.id;
    return option;
  }));
  picker.onchange = () => drawQuestion(report, picker.value);

  const declines = report.regressions.map(item => {
    const li = node('li');
    const button = node('button', item.caseId, 'case-link');
    button.type = 'button';
    button.onclick = () => {
      picker.value = item.caseId;
      drawQuestion(report, picker.value);
      document.querySelector('#case-heading').focus();
    };
    li.append(button, `　${labels[item.from]} → ${labels[item.to]}：${item.metrics.map(key => metricNames[key]).join('、')}`);
    return li;
  });
  document.querySelector('#declines').replaceChildren(...(declines.length ? declines : [node('li', '本次未观察到下降。')]));
  picker.value = report.regressions[0]?.caseId ?? report.cases[0].id;
  drawQuestion(report, picker.value);
  document.querySelector('#experiment').hidden = false;
  status.textContent = `${report.datasetVersion}，${report.repetitions} 轮实跑。`;
}

async function loadBaseline() {
  try {
    const response = await fetch('/samples/evaluation-baseline.json');
    if (!response.ok) throw new Error('Baseline request failed');
    show(await response.json());
  } catch {
    status.textContent = '无法读取实跑基线。请刷新页面，或下载 JSON 查看。';
  }
}

loadBaseline();
