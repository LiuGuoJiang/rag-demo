const element = (id) => document.getElementById(id);
const formatInteger = new Intl.NumberFormat('zh-CN');
const count = (value) => formatInteger.format(value);
const ids = (hits) => hits.length ? hits.map(({id}) => id).join(' · ') : '0 条';

function node(tag, text) {
  const el = document.createElement(tag);
  if (text !== undefined) el.textContent = text;
  return el;
}

function option(value, text) {
  const el = node('option', text);
  el.value = value;
  return el;
}

function render(report) {
  const scope = element('scope');
  const profile = element('profile');
  const query = element('query');
  const fullSize = report.scopes[0].eligible;
  element('environment').textContent = 'PostgreSQL ' + report.postgres.split(' ')[0] + ' / pgvector '
    + report.pgvector + ' / ' + count(fullSize) + ' 行（' + report.sources.length + ' 个报销样本扩展）/ '
    + report.measurements[0].questions.length * report.repeats + ' 次计时每组';
  scope.replaceChildren(...report.scopes.map(({id, label, eligible}) =>
    option(id, label + ' · ' + count(eligible) + ' 行 · ' + (100 * eligible / fullSize).toFixed(1) + '%')));
  query.replaceChildren(...report.measurements[0].questions.map(({query: text}, i) => option(i, text)));

  function activeRows() {
    return report.measurements.filter((row) => row.scope === scope.value);
  }

  function selectDetails() {
    const rows = activeRows();
    const row = rows.find((item) => item.profile === profile.value);
    if (!row) return;
    const current = row.questions[Number(query.value)];
    const exact = rows[0].questions[Number(query.value)];
    for (const tableRow of element('comparison').rows) {
      tableRow.dataset.selected = String(tableRow.dataset.profile === row.profile);
    }
    element('match-summary').textContent = '返回 ' + current.hits.length + ' 条，其中 '
      + current.matches + ' 条进入同筛选的精确前 ' + report.topK + ' 条。';
    element('actual').textContent = ids(current.hits);
    element('expected').textContent = ids(exact.hits);
    element('plan').textContent = JSON.stringify(row.plan.Plan, null, 2)
      .replace(/'\[[\d.eE,+ -]+\]'::vector/g, "'<" + report.dimensions + " 维向量>'::vector");
  }

  function selectScope() {
    const rows = activeRows();
    const selected = profile.value || 'hnsw40';
    const tableRows = rows.map((row) => {
      const tr = node('tr');
      tr.dataset.profile = row.profile;
      const title = node('th', row.label);
      title.scope = 'row';
      tr.append(title);
      for (const value of [(100 * row.recall).toFixed(1) + '%', row.shortResults + '/' + row.questions.length,
        row.p50Ms.toFixed(3), row.p95Ms.toFixed(3)]) {
        tr.append(node('td', value));
      }
      return tr;
    });
    element('comparison').replaceChildren(...tableRows);
    profile.replaceChildren(...rows.map((row) => option(row.profile, row.label)));
    profile.value = rows.some((row) => row.profile === selected) ? selected : 'hnsw40';
    selectDetails();
  }

  scope.addEventListener('change', selectScope);
  profile.addEventListener('change', selectDetails);
  query.addEventListener('change', selectDetails);
  selectScope();
  element('experiment').hidden = false;
  element('lab-status').textContent = '';
}

try {
  const response = await fetch('/api/index-lab');
  if (!response.ok) throw new Error('Index report unavailable');
  render(await response.json());
} catch {
  element('lab-status').textContent = '索引实验暂时无法运行。检查本地数据库和 Ollama 后刷新页面。';
}
