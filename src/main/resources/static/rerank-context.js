const byId = (id) => document.getElementById(id);
const decisions = {included: '保留', duplicate: '正文重复', budget: '超出剩余预算'};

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
  const question = byId('question');
  const budget = byId('budget');
  byId('model-info').textContent = report.embeddingModel + ' 检索 / ' + report.judgeModel
    + ' 逐条打 0–3 分 / 比较前 ' + report.topK + ' 条的证据';
  question.replaceChildren(...report.cases.map(({example}, i) => option(i, example.question)));
  budget.replaceChildren(...report.budgets.map((limit) => option(limit, limit + ' 码点')));
  question.value = '1';
  budget.value = '280';

  function showBudget() {
    const current = report.cases[Number(question.value)];
    const items = new Map(current.contextCandidates.map((item) => [item.id, item]));
    const packs = current.packed.filter((entry) => entry.limit === Number(budget.value));
    byId('packed').replaceChildren(...packs.map((pack) => {
      const card = node('div');
      card.className = 'chunk';
      const total = current.example.expected.length;
      card.append(node('h3', (pack.dedup ? '按正文去重' : '保留副本') + ' · 证据 ' + (total - pack.missing.length) + '/' + total),
        node('p', '已用 ' + pack.used + ' / ' + pack.limit + ' 码点'));
      if (pack.missing.length) {
        card.append(node('p', '缺少　' + pack.missing.map((id) => passages.get(id).title).join('、')));
      }
      const list = node('ul');
      for (const entry of pack.decisions) {
        const item = items.get(entry.id);
        const row = node('li');
        row.append(node('span', item.title + (item.id !== item.originalId ? '（副本）' : '')),
          node('span', decisions[entry.outcome] + ' · ' + entry.codePoints));
        list.append(row);
      }
      const details = node('details');
      details.append(node('summary', '查看实际拼接文本'),
        node('pre', pack.context || '预算内没有完整片段。'));
      card.append(list, details);
      return card;
    }));
  }

  function showQuestion() {
    const current = report.cases[Number(question.value)];
    const expected = current.example.expected;
    byId('ranking-summary').textContent = '前三条证据　' + current.before.found + '/' + expected.length
      + ' → ' + current.after.found + '/' + expected.length;
    byId('rankings').replaceChildren(...current.candidates.map((hit) => {
      const passage = passages.get(hit.id);
      const row = node('tr');
      const heading = node('th');
      heading.scope = 'row';
      const link = node('a', passage.title);
      link.href = passage.url;
      link.target = '_blank';
      link.rel = 'noopener';
      heading.append(link);
      if (expected.includes(hit.id)) {
        const mark = node('span', ' · 相关');
        mark.className = 'relevant';
        heading.append(mark);
      }
      row.append(heading, node('td', hit.rrfRank), node('td', hit.judgeScore),
        node('td', current.reranked.indexOf(hit.id) + 1));
      return row;
    }));
    showBudget();
  }

  question.addEventListener('change', showQuestion);
  budget.addEventListener('change', showBudget);
  showQuestion();
  byId('experiment').hidden = false;
  byId('lab-status').textContent = '';
}

try {
  const response = await fetch('/api/rerank-lab');
  if (!response.ok) throw new Error('Reranking report unavailable');
  render(await response.json());
} catch {
  byId('lab-status').textContent = '实验暂时无法运行。检查本地 Ollama 的嵌入和聊天模型后刷新页面。';
}
