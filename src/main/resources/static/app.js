import { $, button, esc, managementView, accountForm, roles, tabsFor } from './ui.js';
import { overviewCards, canExport, performanceView, performancePreview, resultsTable, entryDetail,
  goalForm, goalPayload, scoreForm } from './performance.js';
import { rulesView, ruleForm, rulePayload, pointTotal } from './rules.js';
import { legacyCards, legacyView, legacyPreview, legacyRuleForm } from './legacy.js';

let current = null;
let toastTimer;
const validMonth = value => /^[1-9]\d{3}-(0[1-9]|1[0-2])$/.test(value);
const valuesOf = form => Object.fromEntries(new FormData(form));
const endpoint = (page, path) => `${page.legacy ? '' : 'performance/'}${path}?period=${page.period}`;

function toast(message, error = false) {
  clearTimeout(toastTimer);
  $('toast').textContent = message;
  $('toast').classList.toggle('bad', error);
  if (message) toastTimer = setTimeout(() => { $('toast').textContent = ''; }, 5000);
}

async function request(page, path, data, download = false) {
  const headers = page ? { 'X-Bonus': page.token } : {};
  let body = data;
  if (data != null && !(data instanceof FormData)) {
    headers['Content-Type'] = 'application/json';
    body = JSON.stringify(data);
  }
  const response = await fetch('/api/bonus/' + path, {
    method: data == null ? 'GET' : 'POST', headers, body, signal: page?.controller?.signal, cache: 'no-store',
  });
  if (download && response.ok) return response.blob();
  const text = await response.text();
  let result;
  try {
    result = text ? JSON.parse(text) : {};
  } catch {
    throw Error('服务响应异常，请检查本地服务和文件大小');
  }
  if (!response.ok) {
    const message = result.message || '请求失败，请检查输入后重试';
    if (response.status === 401 && page && current?.token === page.token) signOut(message);
    throw Object.assign(Error(message), { status: response.status });
  }
  return result;
}

function errorMessage(error) {
  return error instanceof TypeError && /fetch|network|load failed/i.test(error.message)
    ? '无法连接本地服务，请检查服务状态后重试' : error.message;
}

function closeDialog() {
  $('modal').close();
  $('modal-body').replaceChildren();
  $('modal-title').textContent = '';
}

function signOut(message = '') {
  current?.controller.abort();
  current = null;
  closeDialog();
  toast('');
  $('workspace').hidden = true;
  $('workspace').inert = false;
  $('modal').inert = false;
  for (const id of ['identity', 'page-title', 'subtitle', 'stats', 'nav', 'view']) $(id).replaceChildren();
  $('period').value = '';
  $('login').reset();
  $('login-error').textContent = message;
  $('signin').hidden = false;
}

$('login').addEventListener('click', event => {
  const demo = event.target.dataset.demo;
  if (!demo) return;
  $('login').elements.login.value = demo;
  $('login').elements.password.value = 'Demo@2026';
  $('login-error').textContent = '';
});

$('login').onsubmit = async event => {
  event.preventDefault();
  const form = event.target;
  if (form.inert) return;
  form.inert = true;
  $('login-error').textContent = '';
  try {
    const { token, user, period } = await request(null, 'login', valuesOf(form));
    if (!token || !Object.hasOwn(roles, user?.kind) || !validMonth(period)) throw Error('登录信息无效，请重试');
    form.reset();
    $('signin').hidden = true;
    $('workspace').hidden = false;
    load({ token, user, period, legacy: false, tab: 'results' });
  } catch (error) {
    $('login-error').textContent = errorMessage(error);
  } finally {
    form.inert = false;
  }
};

$('logout').onclick = async () => {
  const { token } = current;
  signOut();
  try {
    await request({ token }, 'logout', {});
  } catch (error) {
    if (!current) $('login-error').textContent = errorMessage(error);
  }
};

function changePeriod(period) {
  if (!validMonth(period)) {
    $('period').value = current.period;
    toast('请选择有效的考核月份（YYYY-MM）', true);
  } else if (period !== current.period) {
    load({ period });
  }
}

function shiftPeriod(delta) {
  const date = new Date(current.period + '-01T00:00:00Z');
  date.setUTCMonth(date.getUTCMonth() + delta);
  changePeriod(date.toISOString().slice(0, 7));
}

$('period').onchange = event => changePeriod(event.target.value);
$('prev').onclick = () => shiftPeriod(-1);
$('next').onclick = () => shiftPeriod(1);
$('refresh').onclick = () => load();
$('switch-mode').onclick = () => load({ tab: 'results', legacy: !current.legacy });
$('nav').onclick = event => {
  if (event.target.dataset.tab) load({ tab: event.target.dataset.tab });
};

function renderHeader(page) {
  const { user, legacy, period, tabs, tab } = page;
  $('switch-mode').textContent = legacy ? '返回新版月度考核' : '切换旧版单指标';
  $('identity').textContent = `${user.login} · ${roles[user.kind]}`;
  $('page-title').textContent = legacy ? '旧版单指标计提' : '月度绩效考核';
  $('subtitle').textContent = '';
  $('period').value = period;
  $('prev').disabled = period === '1000-01';
  $('next').disabled = period === '9999-12';
  $('stats').replaceChildren();
  $('nav').innerHTML = Object.entries(tabs).map(([id, name]) =>
    `<button data-tab="${id}" ${id === tab ? 'aria-current="page"' : ''}>${name}</button>`).join('');
  $('view').innerHTML = '<p class="empty" role="status">正在读取…</p>';
}

async function loadData(page) {
  const get = type => request(page, `data/${type}?period=${page.period}`);
  const list = ['accounts', 'logs', 'batches'].includes(page.tab) ? get(page.tab) : null;
  const rules = page.legacy ? get('rules') : page.tab === 'rules' ? request(page, 'performance/rules') : null;
  const business = page.legacy ? Promise.all([get('goals'), get('facts'), get('results')])
    : request(page, 'performance?period=' + page.period);
  const [units, data, records, versions] = await Promise.all([get('units'), business, list, rules]);
  const branch = page.user.kind === 'BRANCH';
  page.units = branch ? units.filter(unit => unit.code === page.user.unit) : units;
  page.list = records ?? versions;
  if (branch && !page.units.length) throw Error('未找到当前账号所属单位，请重新登录');
  if (page.legacy) {
    const [goals, facts, results] = data;
    if (data.some(rows => rows.some(row => row.period_key !== page.period || (branch && row.unit_code !== page.user.unit)))) {
      throw Error('数据期间或所属单位不匹配，请刷新后重试');
    }
    const rule = versions.find(item => item.since_month <= page.period && item.until_month >= page.period);
    page.legacyData = { goals, facts, results, rule, stale: results.some(row => row.stale === true) };
  } else {
    if (data.period !== page.period || (branch && data.entries.some(entry =>
      entry.goal.unit !== page.user.unit || (entry.facts && entry.facts.unit !== page.user.unit)))) {
      throw Error('数据期间或所属单位不匹配，请刷新后重试');
    }
    page.overview = data;
  }
}

// 切换账号、月份、版本或标签页时，原请求和预览文件都随原页面失效。
async function load({ token = current.token, user = current.user, period = current.period,
  legacy = current.legacy, tab = current.tab } = {}) {
  const tabs = tabsFor(user.kind, legacy);
  if (current?.saving || !Object.hasOwn(tabs, tab)) return;
  current?.controller.abort();
  closeDialog();
  toast('');
  const page = { token, user, period, legacy, tab, tabs, controller: new AbortController() };
  current = page;
  renderHeader(page);
  try {
    await loadData(page);
    if (current !== page) return;
    const branch = user.kind === 'BRANCH';
    const scope = branch ? page.units[0].title : '全市';
    $('page-title').textContent = scope + ' · ' + (legacy ? '旧版单指标计提' : '月度绩效考核');
    $('subtitle').textContent = legacy ? `沿用账号 ${user.login} 和考核期间 ${period}，旧版单独保存数据与阶梯参数。` : {
      BRANCH: '按乡镇填报目标和分公司分，完成值由市管理员导入',
      CITY: '按办理工号归集完成值，核对全市各乡镇测算结果',
      ADMIN: '维护考核规则和账号权限，核对计提结果与处理记录',
    }[user.kind];
    $('stats').innerHTML = legacy ? legacyCards(page) : overviewCards(page.overview);
    const common = managementView(page);
    $('view').innerHTML = common ?? (legacy ? legacyView(page) : tab === 'rules' ? rulesView(page) : performanceView(page));
    if ($('file')) bindUpload(page);
    if ($('search')) {
      const filter = () => { $('entry-table').innerHTML = resultsTable(page, $('search').value, $('status').value); };
      $('search').oninput = filter;
      $('status').onchange = filter;
    }
  } catch (error) {
    if (current !== page) return;
    $('view').innerHTML = `<div class="panel empty"><p class="error">${esc(errorMessage(error))}</p>${button('retry', '重新加载')}</div>`;
  }
}

async function save(page, path, data, trigger, destination = 'results') {
  if (page !== current || page.saving) return;
  const errorBox = trigger.closest('form, #preview')?.querySelector('.error');
  if (errorBox) errorBox.textContent = '';
  page.saving = true;
  const label = trigger.textContent;
  trigger.textContent = '正在处理…';
  $('workspace').inert = true;
  $('modal').inert = true;
  let result;
  try {
    result = await request(page, path, data);
  } catch (error) {
    if (page !== current) return;
    if (errorBox) errorBox.textContent = errorMessage(error);
    else toast(errorMessage(error), true);
    return;
  } finally {
    if (page === current) {
      page.saving = false;
      $('workspace').inert = false;
      $('modal').inert = false;
      trigger.textContent = label;
    }
  }
  if (page !== current) return;
  if (path === 'account' && page.user.login === data.login) {
    signOut('账号已更新，请重新登录');
    return;
  }
  load({ tab: destination });
  toast(result.message || (path === 'account' ? '账号已保存' : '保存成功'));
}

function uploadType(page) {
  return page.user.kind === 'BRANCH' ? 'goals' : 'facts';
}

async function download(page, results, trigger) {
  if (results && (page.legacy ? page.legacyData.stale : !canExport(page.overview))) return;
  const type = results ? 'results' : uploadType(page);
  trigger.disabled = true;
  try {
    const blob = await request(page, endpoint(page, 'excel/' + type), null, true);
    if (page !== current) return;
    const link = document.createElement('a');
    link.href = URL.createObjectURL(blob);
    const name = { goals: '目标样例', facts: '完成值样例', results: '测算结果' }[type];
    const unit = page.user.kind === 'BRANCH' ? page.user.unit : '全市';
    link.download = `${page.period}-${unit}-${page.legacy ? '单指标' : '月度考核'}-${name}.xlsx`;
    document.body.append(link);
    link.click();
    link.remove();
    setTimeout(() => URL.revokeObjectURL(link.href), 2000);
  } catch (error) {
    if (page !== current) return;
    if (error.status === 409) load();
    toast(errorMessage(error), true);
  } finally {
    trigger.disabled = false;
  }
}

function bindUpload(page) {
  const file = $('file');
  const drop = $('drop');
  file.onchange = () => {
    preview(page, file.files[0]);
    file.value = '';
  };
  if (!drop) return;
  drop.ondragover = event => {
    event.preventDefault();
    drop.classList.add('over');
  };
  drop.ondragleave = () => drop.classList.remove('over');
  drop.ondrop = event => {
    event.preventDefault();
    drop.classList.remove('over');
    preview(page, event.dataTransfer.files[0]);
  };
}

async function preview(page, file) {
  if (!file || current !== page || page.saving) return;
  const form = new FormData();
  form.append('file', file);
  const upload = { form, path: endpoint(page, 'import/' + uploadType(page)), ready: false };
  page.upload = upload;
  const box = $('preview');
  box.innerHTML = '<p class="hint">正在校验文件…</p>';
  try {
    const data = await request(page, upload.path + '&preview=true', form);
    if (page !== current || page.upload !== upload) return;
    if (page.user.kind === 'BRANCH' && data.items.some(item => (page.legacy ? item.code : item.unit) !== page.user.unit)) {
      throw Error('文件中的单位与当前账号不匹配');
    }
    box.innerHTML = page.legacy ? legacyPreview(page, file, data) : performancePreview(page, file, data);
    upload.ready = true;
  } catch (error) {
    if (page !== current || page.upload !== upload) return;
    box.innerHTML = `<p role="alert" class="error panel">${esc(errorMessage(error))}</p>`;
  }
  box.scrollIntoView({ block: 'nearest' });
}

function openDialog(title, content, size = '') {
  $('modal-title').textContent = title;
  $('modal-body').innerHTML = content;
  $('modal').className = size;
  $('modal').showModal();
  $('modal').scrollTop = 0;
}

$('close').onclick = closeDialog;
$('modal').oncancel = event => {
  event.preventDefault();
  if (!current?.saving) closeDialog();
};

function handleAction(event) {
  const trigger = event.target.closest('button[data-action]');
  if (!trigger || trigger.disabled || !current || current.saving) return;
  const page = current;
  const { action, index } = trigger.dataset;
  const entry = page.overview?.entries[index];
  const item = page.list?.[index];
  const admin = page.user.kind === 'ADMIN';
  const branch = page.user.kind === 'BRANCH';
  switch (action) {
    case 'retry': return load();
    case 'close': return closeDialog();
    case 'goals': case 'input': return load({ tab: action });
    case 'import': return $('file').click();
    case 'detail': return openDialog(`${entry.goal.town} · 测算明细`, entryDetail(page, entry), 'wide');
    case 'edit-goal':
      if (branch) openDialog(`${page.period} · 编辑目标`, goalForm(page, entry.goal));
      break;
    case 'score':
      if (!branch) return;
      openDialog(`${page.period} · ${entry.goal.branchScore == null ? '上报' : '更正'}分公司分`, scoreForm(entry.goal), 'small');
      $('modal-body').querySelector('form').dataset.index = index;
      break;
    case 'new-rule': case 'edit-rule': case 'view-rule': {
      const readOnly = action === 'view-rule';
      if (!readOnly && !admin) return;
      const title = item ? `${readOnly ? '查看' : '编辑'}规则 V${item.version ?? item.ver}` : '新增规则版本';
      const content = page.legacy ? legacyRuleForm(page, item) : ruleForm(page, item, readOnly);
      openDialog(title, content, 'wide');
      break;
    }
    case 'new-account': case 'account':
      if (!admin) return;
      openDialog(item ? '编辑账号' : '新增账号', accountForm(page.units, item));
      updateUnitField($('modal-body').querySelector('form'));
      break;
    case 'sample': case 'export': return download(page, action === 'export', trigger);
    case 'recalc':
      if (!branch && confirm(`按当前有效规则重算 ${page.period} 全市${page.legacy ? '单指标' : '月度考核'}结果？`)) {
        return save(page, endpoint(page, 'recalculate'), {}, trigger);
      }
      break;
    case 'commit':
      if (page.upload?.ready) return save(page, page.upload.path + '&preview=false', page.upload.form, trigger);
      break;
    case 'cancel-preview':
      page.upload = null;
      $('preview').replaceChildren();
      break;
  }
}

function updateUnitField(form) {
  form.elements.unit_code.disabled = form.elements.kind.value !== 'BRANCH';
}

$('modal-body').onchange = event => {
  if (event.target.name === 'kind') updateUnitField(event.target.form);
};
$('modal-body').oninput = event => {
  if (!event.target.name?.startsWith('points-')) return;
  const total = pointTotal(current.overview.metrics, valuesOf(event.target.form));
  $('point-sum').textContent = `合计 ${total} / 65 分`;
  $('point-sum').classList.toggle('warn', total !== 65);
};

function handleSubmit(event) {
  event.preventDefault();
  const page = current;
  const form = event.target;
  const trigger = event.submitter ?? form.querySelector('button.primary');
  if (!trigger || !page || page.saving) return;
  const values = valuesOf(form);
  try {
    switch (form.dataset.form) {
      case 'goal': {
        const goal = goalPayload(page, values);
        if (!goal.town || !goal.manager) throw Error('请填写乡镇和负责人');
        if (!form.elements.town.readOnly && page.overview.entries.some(e => e.goal.town === goal.town)
          && !confirm(`确认覆盖 ${page.period} ${goal.town} 的目标？`)) return;
        return save(page, endpoint(page, 'goals'), goal, trigger);
      }
      case 'score': {
        const { unit, town } = page.overview.entries[form.dataset.index].goal;
        return save(page, endpoint(page, 'branch-score'), { unit, town, branchScore: Number(values.branchScore) }, trigger);
      }
      case 'rule': {
        const rule = rulePayload(page, Number(form.dataset.version), values);
        return save(page, 'performance/rules', rule, trigger, 'rules');
      }
      case 'account':
        if (!form.elements.login.readOnly && page.list.some(account => account.login === values.login)) {
          throw Error('该账号已存在，请编辑已有账号');
        }
        return save(page, 'account', values, trigger, 'accounts');
      case 'legacy-goal': return save(page, 'goal', { period: page.period, amount: values.amount }, trigger);
      case 'legacy-rule': return save(page, 'rule', values, trigger, 'rules');
    }
  } catch (error) {
    form.querySelector('.error').textContent = errorMessage(error);
  }
}

for (const container of [$('view'), $('modal-body')]) {
  container.addEventListener('click', handleAction);
  container.addEventListener('submit', handleSubmit);
}
