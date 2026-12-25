export const roles = { BRANCH: '分公司用户', CITY: '市管理员', ADMIN: '系统管理员' };
const operations = {
  perf_goals: '月度考核 · 目标填报', perf_score: '月度考核 · 分公司分上报',
  perf_facts: '月度考核 · 完成值导入', perf_recalc: '月度考核 · 当期重算',
  goals: '单指标 · 目标录入', facts: '单指标 · 完成值导入', recalc: '单指标 · 当期重算',
};

export const $ = id => document.getElementById(id);
const entities = { '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' };
export const esc = value => String(value ?? '').replace(/[&<>"']/g, char => entities[char]);
const decimals = new Intl.NumberFormat('zh-CN', { minimumFractionDigits: 2, maximumFractionDigits: 2 });
const quantities = new Intl.NumberFormat('zh-CN', { maximumFractionDigits: 6 });
export const fmt = value => value == null ? '—' : decimals.format(value);
export const qty = value => value == null ? '—' : quantities.format(value);
export const yesNo = value => Number(value) ? '是' : '否';
export const tag = (value, tone = '') => `<span class="tag ${tone}">${esc(value)}</span>`;
export const feedback = '<p class="error" role="alert"></p>';

export function button(action, text, index = '', style = '', disabled = false) {
  return `<button type="button" class="${style}" data-action="${action}" data-index="${index}"
    ${disabled ? 'disabled' : ''}>${esc(text)}</button>`;
}

export function panel(title, actions, content) {
  return `<section class="panel"><div class="between panel-head">
    <h2>${esc(title)}</h2><div class="row">${actions}</div></div>${content}</section>`;
}

export function cards(values) {
  return values.map(([name, value, caption]) => `<div class="card"><small>${esc(name)}</small>
    <strong>${esc(value)}</strong><small>${esc(caption)}</small></div>`).join('');
}

// 表头按纯文本处理，单元格由调用方传入已转义的文本或控件。
export function table(headings, rows, empty = '暂无记录') {
  if (!rows.length) return `<div class="empty">${esc(empty)}</div>`;
  return `<div class="wrap" tabindex="0"><table>
    <thead><tr>${headings.map(name => `<th scope="col">${esc(name)}</th>`).join('')}</tr></thead>
    <tbody>${rows.map(cells => `<tr>${cells.map((cell, i) =>
      `<td data-label="${esc(headings[i])}">${cell}</td>`).join('')}</tr>`).join('')}</tbody>
  </table></div>`;
}

export function numberField(name, title, value, min = 0, max = 999999999999, optional = false) {
  return `<label>${esc(title)}<input type="number" name="${esc(name)}" step="0.01" min="${min}"
    max="${max}" value="${esc(value)}" ${optional ? '' : 'required'}></label>`;
}

export function monthField(name, title, value, fixed = false) {
  return `<label>${title}<input type="month" name="${name}" value="${esc(value)}"
    min="1000-01" max="9999-12" required ${fixed ? 'readonly' : ''}></label>`;
}

export function selectField(name, title, options, value) {
  return `<label>${title}<select name="${name}" required>${Object.entries(options).map(([key, label]) =>
    `<option value="${esc(key)}" ${String(value) === key ? 'selected' : ''}>${esc(label)}</option>`
  ).join('')}</select></label>`;
}

export function formActions(title) {
  return `<div class="form-actions">${feedback}<div class="row">
    ${button('close', '取消')}<button class="primary">${title}</button></div></div>`;
}

export function uploadPanel(title, help) {
  return panel(title, button('sample', '下载 Excel 样例'), `
    <p class="muted">${esc(help)}</p>
    <label class="drop" id="drop">
      <input type="file" id="file" accept=".xls,.xlsx" aria-label="选择 Excel 文件">
      <b>选择 Excel 文件或拖至此处</b>
      <small>首张表前十行识别表头 · .xls / .xlsx · 最大 5 MB</small>
    </label>`);
}

export function previewPanel(file, period, mapping, summary, content) {
  const fields = Object.entries(mapping).map(([from, to]) => `<span>${esc(from)} → ${esc(to)}</span>`);
  const actions = button('cancel-preview', '取消预览') + button('commit', '确认导入', '', 'primary');
  return panel('导入预览 · ' + period, actions, `
    <p class="file-summary">${esc(file.name)}　${esc(summary)}</p>
    <details><summary>已识别 ${fields.length} 个字段</summary><div class="mapping">${fields.join('')}</div></details>
    ${feedback}${content}`);
}

export function tabsFor(kind, legacy) {
  const tabs = { results: '测算结果' };
  if (legacy && kind !== 'ADMIN') tabs.input = '数据录入';
  tabs.goals = legacy ? '目标值' : kind === 'BRANCH' ? '目标填报' : '目标明细';
  tabs.facts = !legacy && kind === 'CITY' ? '完成值导入' : '完成值';
  tabs.rules = '规则版本';
  tabs.units = '基础单位';
  if (kind === 'ADMIN') tabs.accounts = '账号权限';
  if (kind !== 'BRANCH') tabs.batches = '处理批次';
  if (kind === 'ADMIN') tabs.logs = '操作日志';
  return tabs;
}

const dateTime = value => esc(new Date(value).toLocaleString('zh-CN', { hour12: false }));
const operation = value => esc(Object.hasOwn(operations, value) ? operations[value] : value);

export function managementView({ tab, tabs, units, list }) {
  let actions = '';
  let content;
  if (tab === 'units') {
    content = table(['单位编码', '单位名称'], units.map(unit => [esc(unit.code), esc(unit.title)]));
  } else if (tab === 'accounts') {
    actions = button('new-account', '新增账号', '', 'primary');
    const titles = new Map(units.map(unit => [unit.code, unit.title]));
    content = table(['账号', '角色', '所属单位', '状态', '操作'], list.map((item, i) => [
      `<b>${esc(item.login)}</b>`, esc(roles[item.kind]), esc(titles.get(item.unit_code) ?? '—'),
      Number(item.enabled) ? tag('启用') : tag('停用', 'warn'), button('account', '编辑', i, 'link'),
    ]));
  } else if (tab === 'batches') {
    content = table(['处理时间', '考核期间', '操作', '操作人', '行数', '批次编号'], list.map(item => [
      dateTime(item.created_at), esc(item.period_key), operation(item.action_type), esc(item.actor),
      qty(item.item_count), esc(item.batch_id),
    ]), '当期暂无处理批次');
  } else if (tab === 'logs') {
    content = table(['序号', '处理时间', '操作人', '事件', '详情'], list.map(item => [
      qty(item.id), dateTime(item.created_at), esc(item.actor), operation(item.event_name),
      `<div class="long-text">${esc(item.detail)}</div>`,
    ]));
  } else {
    return null;
  }
  return panel(tabs[tab] + (tab === 'logs' ? ` · 最近 ${list.length} 条` : ''), actions, content);
}

export function accountForm(units, account) {
  const values = account ?? { kind: 'BRANCH', enabled: 1 };
  const options = Object.fromEntries(units.map(unit => [unit.code, `${unit.title} · ${unit.code}`]));
  return `<form data-form="account">
    <div class="fields two">
      <label>账号<input required name="login" value="${esc(values.login)}" ${account ? 'readonly' : ''}
        pattern="[a-z0-9_]{2,32}" title="2–32 位小写字母、数字或下划线" autocomplete="off"></label>
      ${selectField('kind', '角色', roles, values.kind)}
      ${selectField('unit_code', '所属单位', options, values.unit_code)}
      ${selectField('enabled', '启用', { 1: '是', 0: '否' }, Number(values.enabled))}
    </div>
    <label>密码${account ? '（留空保留原密码）' : '（8–128 位）'}
      <input type="password" name="password" minlength="8" maxlength="128" autocomplete="new-password" ${account ? '' : 'required'}>
    </label>${formActions('保存账号')}</form>`;
}
