const byId = id => document.getElementById(id);
const planSelect = byId('plan');
const questionSelect = byId('question');

function makeElement(tag, text, className) {
  const element = document.createElement(tag);
  if (text) element.textContent = text;
  if (className) element.className = className;
  return element;
}

function chunkCard(chunk, label) {
  const box = makeElement('div', '', 'chunk');
  box.append(
    makeElement('strong', label + ' · [' + chunk.start + ', ' + chunk.end + ')'),
    makeElement('p', chunk.text, 'chunk-text'),
  );
  const origins = makeElement('div', '', 'chunk-origins');
  for (const origin of chunk.origins) {
    const link = makeElement('a', '第 ' + origin.page + ' 页 · ' + origin.heading + ' · ' + origin.paragraph);
    link.href = origin.url;
    link.target = '_blank';
    link.rel = 'noopener';
    origins.append(link);
  }
  box.append(origins);
  return box;
}

function showReport(report) {
  const outcomes = report.outcomes;
  const questionCount = outcomes[0].questions.length;
  byId('model').textContent = report.model + ' · ' + report.corpusLength + ' 个正文字符 · '
    + report.paragraphCount + ' 段 · ' + questionCount + ' 个问题';
  for (const [index, outcome] of outcomes.entries()) {
    planSelect.append(new Option(outcome.plan.label, index));
    const row = document.createElement('tr');
    const name = makeElement('th', outcome.plan.label);
    name.scope = 'row';
    row.append(name);
    const topOne = outcome.questions.filter(question => question.missingTopOne.length === 0).length;
    const topTwo = outcome.questions.filter(question => question.missingTopTwo.length === 0).length;
    for (const value of [outcome.plan.chunks.length, outcome.maxLength, outcome.repeatedChars,
      topOne + '/' + questionCount, topTwo + '/' + questionCount]) {
      row.append(makeElement('td', String(value)));
    }
    byId('comparison').append(row);
  }

  for (const [index, question] of outcomes[0].questions.entries()) {
    questionSelect.append(new Option(question.question, index));
  }

  function showSelection() {
    const outcome = outcomes[planSelect.selectedIndex];
    const result = outcome.questions[questionSelect.selectedIndex];
    const chunks = outcome.plan.chunks;
    for (const row of byId('comparison').rows) {
      row.dataset.selected = String(row.sectionRowIndex === planSelect.selectedIndex);
    }
    const coverage = ['标注证据 ' + result.evidence.join('、')];
    coverage.push(result.missingTopTwo.length ? '前两块缺 ' + result.missingTopTwo.join('、') : '前两块已找齐');
    coverage.push(result.oneChunkCanCover ? '有单块含全部证据' : '没有单块含全部证据');
    byId('coverage').textContent = coverage.join(' · ');
    byId('chunks').replaceChildren(...result.hits.map((hit, index) =>
      chunkCard(chunks[hit.chunk - 1], '第 ' + (index + 1) + ' 条 · 相似度 ' + hit.similarity.toFixed(3))));
    byId('all-chunks').replaceChildren(...chunks.map(chunk => chunkCard(chunk, '块 ' + chunk.number)));
  }

  planSelect.value = '2';
  planSelect.addEventListener('change', showSelection);
  questionSelect.addEventListener('change', showSelection);
  showSelection();
  byId('experiment').hidden = false;
}

try {
  const response = await fetch('/api/chunking');
  if (!response.ok) throw new Error('HTTP ' + response.status);
  showReport(await response.json());
  byId('lab-status').textContent = '';
} catch (error) {
  byId('lab-status').textContent = '实验未完成。请检查本地嵌入模型，再刷新页面。' + error.message;
}
