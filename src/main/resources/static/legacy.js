import { button, cards, esc, feedback, fmt, formActions, monthField, numberField,
  panel, previewPanel, qty, selectField, table, tag, uploadPanel, yesNo } from './ui.js';

export function legacyCards({ units, legacyData }) {
  const { goals, facts, results, stale } = legacyData;
  const total = stale ? '—' : fmt(results.reduce((sum, row) => sum + Number(row.payout), 0));
  return cards([
    ['计提合计（元）', total, stale ? '规则已变更，请当期重算' : '单指标阶梯计提'],
    ['目标已报单位', `${goals.length} / ${units.length}`],
    ['完成值已报单位', `${facts.length} / ${units.length}`],
    ['已测算 / 否决', `${results.length} / ${results.filter(row => row.reason === '否决').length}`],
  ]);
}

function resultsView({ user, legacyData }) {
  const { results, stale, rule } = legacyData;
  let actions = user.kind === 'ADMIN' ? '' : button('input', '录入数据', '', 'primary');
  if (user.kind !== 'BRANCH') actions += button('recalc', '当期重算');
  actions += button('export', '导出 Excel', '', '', stale);
  const parameters = rule ? `<p class="hint"><b>旧版当期参数 V${esc(rule.ver)}</b>　基数 ${qty(rule.base_amt)} 元，
    阈值 ${qty(rule.low_pct)}% / ${qty(rule.high_pct)}%，低中高系数 ${qty(rule.low_mult)} / ${qty(rule.mid_mult)} / ${qty(rule.high_mult)}，
    保底 ${qty(rule.min_amt)} 元，封顶 ${qty(rule.max_amt)} 元，${Number(rule.veto_on) ? '启用' : '关闭'}否决。</p>`
    : '<p class="notice">旧版本月暂无生效的阶梯参数，请联系系统管理员。</p>';
  const notice = stale ? `<p class="notice">当前结果仍沿用变更前的参数。请${user.kind === 'BRANCH' ? '联系市管理员或系统管理员' : ''}执行当期重算，重算后可查看合计并导出。</p>` : '';
  const rows = results.map(row => [esc(row.title), qty(row.goal_amt), qty(row.actual_amt), qty(row.rate_pct) + '%',
    qty(row.factor), `<strong>${fmt(row.payout)}</strong>`, tag(row.reason, row.reason === '否决' ? 'warn' : ''),
    esc(row.ver), yesNo(row.veto_flag), esc(row.unit_code), esc(row.period_key), esc(row.batch_id)]);
  return panel(`单指标测算结果 · ${results.length} 条`, actions, parameters + notice + table(
    ['单位名称', '目标值', '完成值', '完成率', '系数', '计提金额（元）', '判定', '版本', '否决标记', '单位编码', '期间', '批次编号'],
    rows, '暂无测算结果，请先录入当期目标和完成值'));
}

function inputView({ user, legacyData, period }) {
  const branch = user.kind === 'BRANCH';
  const manual = branch ? panel('本单位目标 · ' + period, '', `<form data-form="legacy-goal">
    ${numberField('amount', '目标值', legacyData.goals[0]?.goal_amt, 0.01, '99999999999999.99')}
    ${feedback}<div class="actions"><button class="primary">保存目标</button></div></form>`) : '';
  const help = branch ? '仅限本单位，目标须为正数。' : '请先录入对应单位的目标，否决列可填是或否。';
  const upload = uploadPanel(branch ? '导入目标值' : '导入完成值', help + '同单位同月的新值将覆盖原值并重新测算。');
  return `<div class="${branch ? 'input-grid' : ''}">${manual}${upload}</div><div id="preview" aria-live="polite"></div>`;
}

export function legacyPreview(page, file, { mapping, items }) {
  const goal = page.user.kind === 'BRANCH';
  const headers = goal ? ['单位编码', '目标值'] : ['单位编码', '完成值', '否决'];
  const rows = items.map(row => [esc(row.code), qty(row.amount), ...(goal ? [] : [yesNo(row.veto)])]);
  return previewPanel(file, page.period, mapping, items.length + ' 个单位', table(headers, rows));
}

const fields = {
  base_amt: '计提基数', low_pct: '下阶阈值（%）', high_pct: '上阶阈值（%）',
  low_mult: '低阶系数', mid_mult: '中阶系数', high_mult: '高阶系数',
  min_amt: '保底金额', max_amt: '封顶金额',
};

function rulesView({ user, list }) {
  const admin = user.kind === 'ADMIN';
  const headers = ['版本', '生效首月', '截止月份', ...Object.values(fields), '启用否决'];
  if (admin) headers.unshift('操作');
  const rows = list.map((item, i) => {
    const row = [esc(item.ver), esc(item.since_month), esc(item.until_month),
      ...Object.keys(fields).map(key => qty(item[key])), yesNo(item.veto_on)];
    if (admin) row.unshift(button('edit-rule', '编辑', i, 'link'));
    return row;
  });
  return panel('单指标规则版本', admin ? button('new-rule', '新增版本', '', 'primary') : '', `
    <div class="hint">重叠期间优先采用生效首月最晚的版本。完成率低于下阶、介于两阶、达到上阶时依次套用低、中、高系数。
    基数 × 系数后保底封顶，否决优先归零。修改后请在测算结果页重算相关月份。</div>${table(headers, rows)}`);
}

export function legacyRuleForm({ list, period }, rule) {
  const values = rule ?? { ...list[0], since_month: period, until_month: '9999-12', ver: '' };
  return `<form data-form="legacy-rule">
    <input type="hidden" name="ver" value="${esc(values.ver)}">
    <div class="fields three">
      ${monthField('since_month', '生效首月', values.since_month)}
      ${monthField('until_month', '截止月份', values.until_month)}
      ${selectField('veto_on', '启用否决', { 1: '是', 0: '否' }, Number(values.veto_on))}
      ${Object.entries(fields).map(([key, title]) =>
        numberField(key, title, values[key], 0, key.endsWith('amt') ? '99999999999999.99' : 10000)).join('')}
    </div>${formActions('保存规则')}</form>`;
}

export function legacyView(page) {
  const { tab, legacyData } = page;
  if (tab === 'input') return inputView(page);
  if (tab === 'rules') return rulesView(page);
  if (tab === 'results') return resultsView(page);
  const goal = tab === 'goals';
  const headers = ['期间', '单位编码', '单位名称', goal ? '目标值' : '完成值'];
  if (!goal) headers.push('否决标记');
  headers.push('批次编号');
  const rows = legacyData[tab].map(item => {
    const row = [esc(item.period_key), esc(item.unit_code), esc(item.title), qty(goal ? item.goal_amt : item.actual_amt)];
    if (!goal) row.push(yesNo(item.veto_flag));
    row.push(esc(item.batch_id));
    return row;
  });
  return panel(`${page.tabs[tab]} · ${rows.length} 条`, '', table(headers, rows));
}
