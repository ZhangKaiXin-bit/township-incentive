import { button, cards, esc, feedback, fmt, formActions, numberField, panel, previewPanel,
  qty, table, tag, uploadPanel, yesNo } from './ui.js';

export function canExport({ entries, pending, amount }) {
  return !pending && amount != null && entries.length > 0 && entries.every(entry => entry.status === '已测算');
}

export function overviewCards(overview) {
  const { entries, amount, rule } = overview;
  const count = entries.length;
  const facts = entries.filter(entry => entry.facts).length;
  const scored = entries.filter(entry => entry.goal.branchScore != null).length;
  const done = entries.filter(entry => entry.status === '已测算').length;
  return cards([
    ['计提合计（元）', canExport(overview) ? fmt(amount) : '—', `当期规则 V${rule.version} · 满分 ${qty(rule.settings.fullAmount)} 元`],
    ['已报目标（乡镇）', qty(count), `已导入完成值 ${facts} / ${count}`],
    ['分公司分已报（乡镇）', `${scored} / ${count}`, `待上报 ${count - scored} 个乡镇`],
    ['已测算（乡镇）', `${done} / ${count}`, `待处理 ${count - done} 个乡镇`],
  ]);
}

function pendingNotice({ overview, user }) {
  const { entries } = overview;
  if (!entries.length || canExport(overview)) return '';
  const missing = entries.filter(entry => !entry.facts).length;
  const scores = entries.filter(entry => entry.goal.branchScore == null).length;
  const stale = entries.filter(entry => entry.status === '待重算').length;
  const steps = [];
  if (missing) steps.push(`${missing} 个乡镇待市管理员导入完成值`);
  if (scores) steps.push(`${scores} 个乡镇待上报分公司分`);
  if (stale) steps.push(`${stale} 个乡镇待${user.kind === 'BRANCH' ? '管理员' : ''}当期重算`);
  return `<p class="notice">${steps.join('，')}${steps.length ? '。' : ''}全部测算后显示合计并开放导出。</p>`;
}

function statusTag(status) {
  const tone = status === '待重算' ? 'danger' : status === '已测算' ? '' : 'warn';
  return tag(status, tone);
}

function townCell({ title, goal }) {
  return `<b>${esc(goal.town)}</b><small class="sub">${esc(title)} · ${esc(goal.unit)}</small>`;
}

function scoreAction(goal, index) {
  return button('score', goal.branchScore == null ? '上报分公司分' : '更正分公司分', index, 'link');
}

export function resultsTable({ user, overview }, keyword = '', status = '') {
  const term = keyword.trim().toLowerCase();
  const rows = [];
  overview.entries.forEach((entry, i) => {
    const { title, goal } = entry;
    if (status && entry.status !== status) return;
    if (term && ![title, goal.unit, goal.town, goal.manager].some(value => value.toLowerCase().includes(term))) return;
    const result = entry.status === '待重算' ? null : entry.result;
    const reason = result?.breakdown.reason;
    const adjustment = ['否决', '封顶', '保底'].includes(reason) ? tag(reason === '否决' ? '整笔否决' : reason, 'warn') : '';
    const actions = button('detail', '详情', i, 'link') + (user.kind === 'BRANCH' ? scoreAction(goal, i) : '');
    rows.push([townCell(entry), esc(goal.manager), fmt(result?.uniformScore), fmt(goal.branchScore),
      `<b>${fmt(result?.totalScore)}</b>`, `<strong>${fmt(result?.payout)}</strong> ${adjustment}`,
      statusTag(entry.status), actions]);
  });
  return table(['乡镇 / 分公司', '负责人', '统一分 / 70', '分公司分 / 30', '总分 / 100', '计提金额（元）', '状态', '操作'],
    rows, '没有匹配的乡镇，请调整搜索条件');
}

function resultsView(page) {
  const { user, overview } = page;
  const { entries } = overview;
  const branch = user.kind === 'BRANCH';
  let actions = '';
  let upload = '';
  if (branch || user.kind === 'CITY') {
    const type = branch ? '目标' : '完成值';
    actions += button('import', `Excel 导入${type}`, '', 'primary') + button('sample', `下载${type}样例`);
    if (branch) actions += button('goals', '手工填报目标');
    upload = `<input type="file" hidden id="file" accept=".xls,.xlsx" aria-label="选择${type} Excel 文件">
      <div id="preview" aria-live="polite"></div>`;
  }
  if (!branch) actions += button('recalc', '当期重算', '', user.kind === 'ADMIN' ? 'primary' : '', !entries.some(e => e.facts));
  actions += button('export', '导出结果 Excel', '', '', !canExport(overview));
  const empty = branch ? '本月暂无目标。下载本单位样例后可预览并导入 1 个乡镇，八项目标各 10，分公司分 30。' : '本月暂无目标，请先由分公司填报各乡镇目标。';
  const filters = `<div class="row filters">
    <input type="search" id="search" placeholder="搜索乡镇、负责人或分公司" aria-label="搜索乡镇、负责人或分公司">
    <select id="status" aria-label="测算状态"><option value="">全部状态</option>
      ${['待导入完成值', '待上报分公司分', '待重算', '已测算'].map(item => `<option>${item}</option>`).join('')}
    </select></div>`;
  return panel('测算结果 · ' + entries.length + ' 个乡镇', actions, upload + (entries.length
    ? `${pendingNotice(page)}${filters}<div id="entry-table">${resultsTable(page)}</div>`
    : `<div class="empty">${empty}</div>`));
}

export function goalForm({ overview }, goal) {
  return `<form data-form="goal">
    <div class="fields three">
      <label>乡镇<input name="town" maxlength="80" required value="${esc(goal?.town)}" ${goal ? 'readonly' : ''}></label>
      <label>负责人<input name="manager" maxlength="80" required value="${esc(goal?.manager)}"></label>
      ${numberField('branchScore', '分公司分（选填）', goal?.branchScore, 0, 30, true)}
    </div>
    <div class="fields four">${overview.metrics.map(name =>
      numberField('target-' + name, name, goal?.targets[name], 0.01)).join('')}</div>
    <p class="muted">八项目标均须大于 0，最多两位小数。分公司分填 0–30，留空可后补，已有分数将保留。</p>
    ${goal ? formActions('保存修改') : `${feedback}<div class="row actions"><button class="primary">保存目标</button>
      <button type="reset">重置</button></div>`}
  </form>`;
}

export function goalPayload(page, values) {
  const targets = Object.fromEntries(page.overview.metrics.map(name => [name, Number(values['target-' + name])]));
  return { unit: page.user.unit, town: values.town.trim(), manager: values.manager.trim(), targets,
    branchScore: values.branchScore === '' ? null : Number(values.branchScore) };
}

export function scoreForm(goal) {
  return `<form data-form="score">
    <p>${esc(goal.town)} · ${esc(goal.manager)}</p>
    <div class="fields">${numberField('branchScore', '分公司分（0–30 分）', goal.branchScore, 0, 30)}</div>
    <p class="muted">直接填报分数，最多两位小数。0 分也视为已上报。</p>
    ${formActions('保存分数')}</form>`;
}

function goalsView(page) {
  const { user, overview } = page;
  const { metrics, entries } = overview;
  const branch = user.kind === 'BRANCH';
  const input = branch ? `<div class="input-grid">
    ${panel('手工填报 · ' + page.period, '', goalForm(page))}
    ${uploadPanel('导入目标', '本单位样例含 1 个乡镇，八项目标各 10，分公司分 30。支持多个乡镇，按当月乡镇覆盖目标，分公司分留空保留原值。')}
    </div><div id="preview" aria-live="polite"></div>` : '';
  const rows = entries.map((entry, i) => {
    const { goal } = entry;
    const actions = branch ? button('edit-goal', '编辑目标', i, 'link') + scoreAction(goal, i) : button('detail', '详情', i, 'link');
    return [townCell(entry), esc(goal.manager), fmt(goal.branchScore), actions, ...metrics.map(name => qty(goal.targets[name]))];
  });
  return input + panel(`已报目标 · ${rows.length} 个乡镇`, '', table(
    ['乡镇 / 分公司', '负责人', '分公司分', '操作', ...metrics], rows, '当期暂无已报目标'));
}

function factsView({ user, overview }) {
  const help = '先填报对应乡镇目标。按办理工号逐行导入，每个工号每月仅属一个乡镇，同一乡镇的 V网功能率（0–100）和整笔否决标记须一致。V网未达门槛只扣本项，整笔否决单独填写。再次导入将替换该乡镇当月人员明细。';
  const upload = user.kind === 'CITY' ? `${uploadPanel('导入完成值 · 人员明细', help)}<div id="preview" aria-live="polite"></div>` : '';
  const rows = overview.entries.map((entry, i) => {
    const { facts } = entry;
    return [townCell(entry), esc(entry.goal.manager), qty(facts?.employees.length),
      facts ? qty(facts.vRate) + '%' : '—', facts ? yesNo(facts.veto) : '—',
      facts ? tag('已导入') : tag('待导入', 'warn'), button('detail', '查看明细', i, 'link')];
  });
  return upload + panel('乡镇完成值', '', table(
    ['乡镇 / 分公司', '负责人', '工号数', 'V网功能率', '整笔否决', '状态', '操作'], rows, '当期暂无已报目标'));
}

export function performanceView(page) {
  if (page.tab === 'goals') return goalsView(page);
  if (page.tab === 'facts') return factsView(page);
  return resultsView(page);
}

function volumeList(volumes, weights) {
  const values = Object.entries(volumes).map(([name, amount]) => {
    const weight = weights?.[name];
    const factor = weight ? ` × ${qty(weight)}` : '';
    return `<span>${esc(name)} ${qty(amount)}${factor}</span>`;
  });
  return values.length ? `<div class="volumes">${values.join('')}</div>` : '无业务量';
}

export function performancePreview(page, file, { mapping, items }) {
  const { metrics } = page.overview;
  let summary = `${items.length} 个乡镇`;
  let content;
  if (page.user.kind === 'BRANCH') {
    content = table(['单位编码', '乡镇', '负责人', '分公司分', ...metrics], items.map(goal => [
      esc(goal.unit), esc(goal.town), esc(goal.manager), fmt(goal.branchScore), ...metrics.map(name => qty(goal.targets[name])),
    ]));
  } else {
    const rows = items.flatMap(facts => facts.employees.map(employee => [
      esc(facts.unit), esc(facts.town), qty(facts.vRate) + '%', yesNo(facts.veto),
      esc(employee.id), esc(employee.kind), volumeList(employee.volumes),
    ]));
    summary += ` · ${rows.length} 个办理工号`;
    content = table(['单位编码', '乡镇', 'V网功能率', '整笔否决', '办理工号', '人员类型', '业务量'], rows);
  }
  const impact = page.user.kind === 'BRANCH' ? '按乡镇更新当月目标，分公司分留空时保留已有分数。'
    : '确认后将替换以上文件所含乡镇的当月全部工号明细并更新测算。';
  return previewPanel(file, page.period, mapping, summary, `<p class="hint">${impact}</p>${content}`);
}

function metricsDetail(entry, { metrics, rule }) {
  const { result, goal } = entry;
  const breakdown = entry.status === '待重算' ? null : result?.breakdown;
  if (!breakdown) {
    const reason = entry.status === '待重算' ? '规则已变更，请联系市管理员或系统管理员进行当期重算。' : '市管理员导入完成值后可查看逐项得分。';
    return `<p class="notice">${reason}</p>${table(metrics, [metrics.map(name => qty(goal.targets[name]))])}`;
  }
  const rows = breakdown.items.map(item => [esc(item.name), qty(item.target), qty(item.actual),
    qty(item.rate) + '%', qty(item.max), `<strong>${fmt(item.score)}</strong>`, esc(item.note)]);
  return `<h3>八项指标 · 满分 65 分</h3>
    ${table(['指标', '目标', '完成值', '完成率', '满分', '得分', '判定'], rows)}
    <p class="muted">宽带新增 = 竣工 − 续约，泛屏 = 云电脑 + 灵犀屏 + 投影仪。V网功能率低于 ${qty(rule.settings.vMinPct)}% 时，仅 V网项归零。</p>`;
}

function salesDetail({ facts, result, status }, settings) {
  if (!facts) return '';
  const breakdown = status === '待重算' ? null : result?.breakdown;
  const people = new Map(facts.employees.map(person => [person.id, person]));
  let summary = '';
  let rows;
  let headings = ['办理工号', '人员类型', '业务量'];
  if (breakdown) {
    const { existing, recruited, highSellers, teamScore, teamNote } = breakdown;
    summary = `<div class="between"><h3>微格直销 · ${fmt(teamScore)} / 5 分</h3>${tag(teamNote)}</div>
      <p>原有直销 ${qty(existing)} 人　新招有销 ${qty(recruited)} 人　直销高销 ${qty(highSellers)} 人</p>
      <p class="muted">原有直销不足 2 人时按新招有销人数计分，达到 2 人时按直销高销人数计分。每人 2.5 分，最高 5 分。</p>
      <p class="muted">直销人员加权量达到 ${qty(settings.salesThreshold)} 即为高销。明细列展示业务量 × 权重，零权重只列业务量。</p>`;
    headings = ['办理工号', '人员类型', '有销', '加权量', '高销', '微格计入', '业务量与高销贡献'];
    rows = breakdown.sales.map(person => {
      const contributes = existing < 2 ? person.kind === '新招直销' && person.sold : person.high;
      const volumes = people.get(person.id)?.volumes ?? {};
      return [esc(person.id), esc(person.kind), yesNo(person.sold), `<b>${qty(person.weighted)}</b>`,
        person.high ? tag('高销') : '否', contributes ? tag('计入') : '—', volumeList(volumes, settings.weights)];
    });
  } else {
    rows = facts.employees.map(person => [esc(person.id), esc(person.kind), volumeList(person.volumes)]);
  }
  return `<section class="detail-section">${summary}<h3>办理工号明细 · ${facts.employees.length} 人</h3>
    ${table(headings, rows)}</section>`;
}

export function entryDetail({ period, overview }, entry) {
  const { goal, facts, status, title, batch } = entry;
  const result = status === '待重算' ? null : entry.result;
  const amountReason = result?.breakdown.reason === '否决' ? '整笔否决' : result?.breakdown.reason;
  return `<div class="between"><p>${esc(period)} · ${esc(title)} · ${esc(goal.manager)}</p>${statusTag(status)}</div>
    <div class="detail-stats">
      <div><small>统一分 / 70</small><b>${fmt(result?.uniformScore)}</b></div>
      <div><small>分公司分 / 30</small><b>${fmt(goal.branchScore)}</b></div>
      <div><small>总分 / 100</small><b>${fmt(result?.totalScore)}</b></div>
      <div><small>计提金额（元）</small><b>${fmt(result?.payout)}</b></div>
    </div>
    <div class="row"><span>当期规则 V${esc(overview.rule.version)}</span>
      ${facts ? `<span>V网功能率 ${qty(facts.vRate)}%</span><span>整笔否决 ${yesNo(facts.veto)}</span>` : ''}
      ${result?.payout != null ? tag(amountReason, amountReason === '整笔否决' ? 'danger' : '') : ''}
    </div>
    ${metricsDetail(entry, overview)}${salesDetail(entry, overview.rule.settings)}
    ${batch ? `<p class="muted batch">批次编号 ${esc(batch)}</p>` : ''}`;
}
