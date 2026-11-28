const byId = (id) => document.getElementById(id);
const labels = {
  original: '原始查询', rewrite: '同义改写', split: '子问拆分', route: '拆分 + 意图路由',
};

function node(tag, contents) {
  const el = document.createElement(tag);
  if (contents !== undefined) el.textContent = contents;
  return el;
}

function option(value, text) {
  const item = node('option', text);
  item.value = value;
  return item;
}

function render(report) {
  const passages = new Map(report.passages.map((passage) => [passage.id, passage]));
  const intents = new Map(report.intents.map((intent) => [intent.id, intent.label]));
  const cases = report.cases;
  byId('setup').textContent = report.passages.length + ' 个报销片段 / ' + cases.length
    + ' 道固定题 / 每种策略最终最多返回 ' + report.topK + ' 条';
  byId('metrics').replaceChildren(...Object.entries(labels).map(([id, title]) => {
    const strategies = cases.map(({strategies}) => strategies.find((result) => result.id === id));
    const mean = (key) => strategies.reduce((sum, item) => sum + item.metric[key], 0) / cases.length;
    const complete = strategies.filter((item) => item.missing.length === 0).length;
    const row = node('tr');
    const heading = node('th', title);
    heading.scope = 'row';
    row.append(heading, node('td', (mean('recall') * 100).toFixed(1) + '%'),
      node('td', mean('reciprocalRank').toFixed(3)), node('td', complete + '/' + cases.length));
    return row;
  }));

  const question = byId('case');
  const strategy = byId('strategy');
  question.replaceChildren(...cases.map(({example}, i) => option(i, example.kind + ' · ' + example.question)));
  strategy.replaceChildren(...Object.entries(labels).map(([id, title]) => option(id, title)));
  question.value = cases.findIndex(({example}) => example.id === 'mixed-2');
  strategy.value = 'route';

  function source(id) {
    const passage = passages.get(id);
    const link = node('a', passage.title);
    link.href = passage.url;
    link.target = '_blank';
    link.rel = 'noopener';
    return link;
  }

  function showTrace() {
    const run = cases[Number(question.value)].strategies.find((item) => item.id === strategy.value);
    byId('steps').replaceChildren(...run.steps.map((step, index) => {
      const card = node('div');
      card.className = 'chunk';
      const decision = step.decision;
      card.append(node('h3', '请求 ' + (index + 1) + ' · ' + (decision?.label ?? '全库检索')),
        node('p', step.input));
      if (decision?.code) {
        card.append(node('p', '编号精确匹配 · ' + decision.code.toUpperCase()));
      }
      if (decision?.scores.length) {
        const scores = decision.scores.map(({id, similarity}) => intents.get(id) + ' ' + similarity.toFixed(3));
        const explanation = node('p', scores.join(' · '));
        explanation.className = 'trace';
        card.append(explanation);
      }
      if (step.fused.length) {
        const top = node('p', '该请求首条　');
        top.append(source(step.fused[0].id));
        card.append(top);
      }
      return card;
    }));
  }

  function showQuestion() {
    const {example, strategies} = cases[Number(question.value)];
    byId('expected').textContent = '人工标注的相关条款　'
      + example.expected.map((id) => passages.get(id).title).join('、');
    byId('rankings').replaceChildren(...strategies.map((item) => {
      const panel = node('div');
      panel.className = 'chunk';
      const count = item.metric.found + '/' + example.expected.length;
      panel.append(node('h3', labels[item.id] + ' · ' + count));
      const ranks = node('ol');
      for (const id of item.ranked) {
        const row = node('li');
        row.append(source(id));
        if (example.expected.includes(id)) {
          const match = node('span', ' · 相关');
          match.className = 'evidence';
          row.append(match);
        }
        ranks.append(row);
      }
      panel.append(ranks);
      return panel;
    }));
    showTrace();
  }

  question.addEventListener('change', showQuestion);
  strategy.addEventListener('change', showTrace);
  showQuestion();
  byId('experiment').hidden = false;
  byId('lab-status').textContent = '';
}

try {
  const response = await fetch('/api/query-plan-lab');
  if (!response.ok) throw new Error('Query planning report unavailable');
  render(await response.json());
} catch {
  byId('lab-status').textContent = '查询实验暂时无法运行。检查本地 Ollama 和嵌入模型后刷新页面。';
}
