const cases = document.querySelector('#scenario');
const descriptions = {
  answered: ['证据齐全', '按以下原文操作。'],
  conflict: ['需确认适用条款', '两份资料给出的期限不同，当前资料无法判断哪条适用。请向财务确认。'],
  partial: ['仅回答有依据的部分', '资料只回答了部分事项。'],
  insufficient: ['资料无答案', '当前资料未给出所问信息，无法确认。'],
  invalid: ['输出格式有误'],
};
const checkNames = {
  verified: '引文和事项均匹配',
  'unknown-source': '引文编号不在本次资料里',
  'quote-mismatch': '原文没有这句话',
  'unsupported-field': '原文有这段文字，但不能作为该事项的完整依据',
};

function node(tag, text, className) {
  const element = document.createElement(tag);
  element.textContent = text;
  if (className) element.className = className;
  return element;
}

function sourceLink(sourceId, title, url) {
  const [documentId, number] = sourceId.split(':');
  const labels = {
    'expense-handbook': `报销操作手册第 ${number} 页`,
    'receipt-policy': '电子发票与付款凭证指引',
    'travel-faq': '差旅预支款常见问题',
    'generation-conflict': '差旅预支款核销补充说明',
  };
  const a = node('a', labels[documentId] || title, 'source');
  a.href = url;
  return a;
}

function render(item) {
  const { result, draftStatus } = item;
  document.querySelector('#question').textContent = item.question;
  document.querySelector('#published').dataset.status = result.status;
  const [status, intro] = descriptions[result.status];
  document.querySelector('#result-status').textContent = status;
  document.querySelector('#result-intro').textContent = intro;
  document.querySelector('#answer-lines').replaceChildren(...result.fields.flatMap(field => {
    if (result.status === 'partial' && field.status === 'missing') {
      return [node('li', `${field.field}暂无依据。`)];
    }
    return field.lines.map(({ citation, origin }) => {
      const row = node('li', '');
      row.append(node('strong', citation.field), document.createTextNode(`　${citation.quote} `),
        sourceLink(citation.sourceId, citation.title, citation.url),
        node('span', origin === 'model-quote' ? '模型引文已核实' : '由原文补齐', 'verdict'));
      return row;
    });
  }));
  document.querySelector('#draft-status').textContent =
    `模型判断为「${descriptions[draftStatus][0]}」。最终状态依据原文核对结果。`;
  document.querySelector('#checks').replaceChildren(...(result.checks.length
    ? result.checks.map(({ claim, outcome }) => {
      const row = node('li', '');
      row.append(node('strong', claim.field), node('span', checkNames[outcome], 'verdict'),
        node('p', `[${claim.sourceId}] ${claim.quote}`, 'source-detail'));
      return row;
    })
    : [node('li', '模型没有给出可供核对的引文。', 'note')]));
  document.querySelector('#context').replaceChildren(...item.context.map(source => {
    const row = node('li', '');
    row.append(sourceLink(source.id, source.title, source.url), node('span', `${source.format} · ${source.id}`, 'verdict'),
      node('p', source.title, 'note'),
      node('p', source.content, 'source-detail'));
    return row;
  }));
  document.querySelector('#plain-output').textContent = item.plainOutput;
  try {
    document.querySelector('#structured-output').textContent = JSON.stringify(JSON.parse(item.structuredOutput), null, 2);
  } catch {
    document.querySelector('#structured-output').textContent = item.structuredOutput;
  }
}

async function load() {
  const status = document.querySelector('#lab-status');
  try {
    const response = await fetch('/api/generation-lab');
    if (!response.ok) throw new Error('实验请求失败');
    const report = await response.json();
    cases.replaceChildren(...report.cases.map(item => {
      const option = node('option', item.label);
      option.value = item.id;
      return option;
    }));
    cases.addEventListener('change', () => render(report.cases[cases.selectedIndex]));
    render(report.cases[0]);
    status.textContent = `本地模型 ${report.model} · 两种提示词使用同一组资料`;
    document.querySelector('#experiment').hidden = false;
  } catch {
    status.textContent = '实验暂未完成。请检查 Ollama 和对话模型是否已启动，再刷新页面。';
  }
}

load();
