const byId = (id) => document.getElementById(id);
const indexStatus = byId('index-status');
const queryStatus = byId('query-status');
const importButton = byId('import');
const submitButton = byId('submit');

const pdfPage = (page) => '/expense-handbook.pdf#page=' + page;

async function request(path, options) {
  const response = await fetch(path, options);
  if (!response.ok) throw new Error('请求返回 ' + response.status);
  return response.json();
}

function showIndex(pages) {
  indexStatus.textContent = pages.length ? '已入库 ' + pages.length + ' 页 · 每页一个片段' : '待导入示例手册';
  submitButton.disabled = pages.length === 0;
  byId('pages').replaceChildren(...pages.map(({page, title}) => {
    const entry = document.createElement('li');
    const heading = document.createElement('strong');
    heading.textContent = title;
    const label = document.createElement('span');
    label.textContent = 'PDF 第 ' + page + ' 页';
    entry.append(heading, label);
    return entry;
  }));
}

function showAnswer(result) {
  byId('answer').textContent = result.answer;
  const source = byId('source');
  source.href = pdfPage(result.sourcePage);
  source.textContent = '查看生成所用原文 · PDF 第 ' + result.sourcePage + ' 页';
  byId('hits').replaceChildren(...result.hits.map(({page, title, content, similarity}, index) => {
    const item = document.createElement('li');
    const score = document.createElement('span');
    score.className = 'score';
    score.textContent = similarity.toFixed(3);
    const heading = document.createElement('strong');
    heading.textContent = (index + 1) + '. ' + title + ' · 第 ' + page + ' 页';
    const snippet = document.createElement('p');
    snippet.textContent = content.split('\n')[0];
    item.append(score, heading, snippet);
    return item;
  }));
  byId('result').hidden = false;
}

byId('ask').addEventListener('submit', async (event) => {
  event.preventDefault();
  const question = byId('question').value.trim();
  if (!question) return;
  submitButton.disabled = true;
  byId('result').hidden = true;
  queryStatus.textContent = '正在检索资料并生成回答…';
  try {
    showAnswer(await request('/api/ask', {
      method: 'POST',
      headers: {'Content-Type': 'application/json'},
      body: JSON.stringify({question})
    }));
    queryStatus.textContent = '';
  } catch (error) {
    queryStatus.textContent = '查询失败，可以重试。' + error.message;
  } finally {
    submitButton.disabled = false;
  }
});

importButton.addEventListener('click', async () => {
  importButton.disabled = true;
  indexStatus.textContent = '正在提取 PDF 文本并计算向量…';
  try {
    showIndex(await request('/api/index', {method: 'POST'}));
  } catch (error) {
    indexStatus.textContent = '导入失败，可以重试。' + error.message;
  } finally {
    importButton.disabled = false;
  }
});

submitButton.disabled = true;
try {
  showIndex(await request('/api/index'));
} catch (error) {
  indexStatus.textContent = '索引读取失败。' + error.message;
}
