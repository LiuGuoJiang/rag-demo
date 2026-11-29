const root = '/api/maintenance-lab';
const start = document.querySelector('#start');
const status = document.querySelector('#status');
const persona = document.querySelector('#persona');
const publish = document.querySelector('#publish');
const question = document.querySelector('#question');
const scope = document.querySelector('#scope');
const results = document.querySelector('#results');
const summary = document.querySelector('#hit-summary');
const identities = { EMPLOYEE: '员工', FINANCE: '财务', MAINTAINER: '维护员' };
let currentPersona = 'EMPLOYEE';
let revision = 1;

async function post(path, body) {
  const reply = await fetch(root + path, {
    method: 'POST',
    headers: body ? { 'Content-Type': 'application/json' } : undefined,
    body: body ? JSON.stringify(body) : undefined,
  });
  if (!reply.ok) throw new Error('实验请求失败');
  return reply.json();
}

function node(tag, text, className) {
  const el = document.createElement(tag);
  el.textContent = text;
  if (className) el.className = className;
  return el;
}

function updateControls() {
  document.querySelector('#revision').textContent = revision === 3 ? '已撤回' : `第 ${revision} 版`;
  publish.hidden = currentPersona !== 'MAINTAINER' || revision === 3;
  publish.textContent = revision === 1 ? '发布第 2 版' : '撤回差旅问答';
}

function clearHits(text) {
  results.replaceChildren();
  summary.textContent = text;
}

async function search() {
  clearHits('正在查询可访问的片段。');
  const hits = await post('/search', { question: question.value, onlyTravel: scope.checked });
  summary.textContent = hits.length
    ? `${identities[currentPersona]}可检索的候选 · 本次返回 ${hits.length} 条`
    : `${identities[currentPersona]}在当前范围内没有可用片段。`;

  results.replaceChildren(...hits.map(({ source }) => {
    const { chunk, revision: sourceRevision, url } = source;
    const row = node('li', '');
    const label = chunk.audience === 'FINANCE' ? '财务可见' : '公开';
    const link = node('a', '核对当前版本出处');
    link.href = url;
    link.target = '_blank';
    link.rel = 'noopener';
    row.append(node('strong', chunk.title), node('span', `${label} · 第 ${sourceRevision} 版`, 'label'),
      node('p', chunk.content), link);
    return row;
  }));
}

async function perform(action) {
  const controls = [start, persona, publish, question, scope];
  controls.forEach(control => { control.disabled = true; });
  try {
    await action();
  } catch {
    status.textContent = '操作未完成。请检查本地服务，必要时重新创建教学会话。';
    clearHits('');
  } finally {
    controls.forEach(control => { control.disabled = false; });
  }
}

start.onclick = () => perform(async () => {
  status.textContent = '正在导入教学资料。';
  clearHits('');
  currentPersona = await post('/start');
  persona.value = currentPersona;
  revision = 1;
  question.selectedIndex = 0;
  scope.checked = true;
  document.querySelector('#experiment').hidden = false;
  document.querySelector('#change').textContent = '第 1 版已导入。';
  status.textContent = '教学会话已创建。';
  updateControls();
  await search();
});

persona.onchange = () => perform(async () => {
  clearHits('正在切换教学身份。');
  try {
    currentPersona = await post('/persona/' + persona.value);
  } finally {
    persona.value = currentPersona;
  }
  updateControls();
  await search();
});

publish.onclick = () => perform(async () => {
  clearHits('正在提交文档变更。');
  const change = await post('/revision/' + (revision + 1));
  revision = change.revision;
  document.querySelector('#change').textContent =
    `生成向量 ${change.embedded} 条，删除 ${change.removed} 条，复用 ${change.reused} 条。`;
  updateControls();
  await search();
});

question.onchange = scope.onchange = () => perform(search);
