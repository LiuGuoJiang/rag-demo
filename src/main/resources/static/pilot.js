const byId = (id) => document.getElementById(id);
const indexStatus = byId('index-status');
const queryStatus = byId('query-status');
const requestId = byId('request-id');
const importButton = byId('import');
const submitButton = byId('submit');
const questionInput = byId('question');
const libraryUrl = '/api/library';

function locationLabel({format, sectionNumber}) {
  return format === 'PDF' ? '第 ' + sectionNumber + ' 页' : '第 ' + sectionNumber + ' 节';
}

async function request(path, options, onResponse) {
  const response = await fetch(path, options);
  onResponse?.(response);
  if (!response.ok) throw new Error('请求返回 ' + response.status);
  return response.json();
}

function showIndex(sections) {
  const documents = new Map();
  for (const section of sections) {
    const entries = documents.get(section.documentId) ?? [];
    entries.push(section);
    documents.set(section.documentId, entries);
  }
  indexStatus.textContent = sections.length
    ? '已入库 ' + documents.size + ' 份资料 · ' + sections.length + ' 个片段'
    : '待导入示例资料';
  submitButton.disabled = sections.length === 0;
  byId('documents').replaceChildren(...Array.from(documents.values(), (entries) => {
    const firstSection = entries[0];
    const item = document.createElement('li');
    const heading = document.createElement('strong');
    heading.textContent = firstSection.documentTitle;
    const format = document.createElement('span');
    format.className = 'document-format';
    format.textContent = firstSection.format;
    const links = document.createElement('ul');
    links.className = 'sections';
    for (const section of entries) {
      const row = document.createElement('li');
      const link = document.createElement('a');
      link.href = section.sourceUrl;
      link.target = '_blank';
      link.rel = 'noopener';
      link.textContent = section.title + ' · ' + locationLabel(section);
      row.append(link);
      links.append(row);
    }
    item.append(heading, format, links);
    return item;
  }));
}

function showAnswer(result) {
  byId('answer').textContent = result.answer;
  const sourceLink = byId('source');
  const source = result.source;
  sourceLink.href = source.sourceUrl;
  sourceLink.textContent = '查看出处 · ' + source.format + ' · ' + locationLabel(source);
  byId('hits').replaceChildren(...result.hits.map(({section, similarity}, index) => {
    const item = document.createElement('li');
    const score = document.createElement('span');
    score.className = 'score';
    score.textContent = similarity.toFixed(3);
    const heading = document.createElement('strong');
    heading.textContent = (index + 1) + '. ' + section.title + ' · ' + section.format + ' ' + locationLabel(section);
    const snippet = document.createElement('p');
    snippet.textContent = section.content.split('\n')[0];
    item.append(score, heading, snippet);
    return item;
  }));
  byId('result').hidden = false;
}

document.querySelectorAll('[data-question]').forEach((button) => {
  button.addEventListener('click', () => {
    questionInput.value = button.dataset.question;
    questionInput.focus();
  });
});

byId('ask').addEventListener('submit', async (event) => {
  event.preventDefault();
  const question = questionInput.value.trim();
  if (!question) return;
  submitButton.disabled = true;
  importButton.disabled = true;
  byId('result').hidden = true;
  queryStatus.textContent = '正在检索资料并生成回答…';
  requestId.textContent = '';
  try {
    showAnswer(await request(libraryUrl + '/ask', {
      method: 'POST',
      headers: {'Content-Type': 'application/json'},
      body: JSON.stringify({question})
    }, (response) => {
      const id = response.headers.get('X-Request-ID');
      if (id) requestId.textContent = '请求 ID ' + id;
    }));
    queryStatus.textContent = '';
  } catch (error) {
    queryStatus.textContent = '查询失败，可以重试。' + error.message;
  } finally {
    submitButton.disabled = false;
    importButton.disabled = false;
  }
});

importButton.addEventListener('click', async () => {
  const couldQuery = !submitButton.disabled;
  submitButton.disabled = true;
  importButton.disabled = true;
  indexStatus.textContent = '正在解析三份资料并计算向量…';
  try {
    showIndex(await request(libraryUrl, {method: 'POST'}));
  } catch (error) {
    indexStatus.textContent = '导入失败，可以重试。' + error.message;
    submitButton.disabled = !couldQuery;
  } finally {
    importButton.disabled = false;
  }
});

importButton.disabled = true;
try {
  showIndex(await request(libraryUrl));
} catch (error) {
  indexStatus.textContent = '索引读取失败。' + error.message;
} finally {
  importButton.disabled = false;
}
