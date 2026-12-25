import { button, esc, fmt, formActions, monthField, numberField, panel, qty, selectField, table, tag, yesNo } from './ui.js';

export function rulesView({ overview, list, user }) {
  const admin = user.kind === 'ADMIN';
  const latest = new Map();
  for (const rule of list) {
    latest.set(rule.since, Math.max(latest.get(rule.since) ?? 0, rule.version));
  }
  const rows = list.map(({ version, since, until, settings }, i) => {
    const current = version === overview.rule.version;
    const historical = version !== latest.get(since);
    const badge = current ? tag('当期生效') : historical ? tag('历史', 'neutral') : '';
    const edit = admin && !historical ? button('edit-rule', '编辑', i, 'link') : '';
    return [`<b>V${esc(version)}</b> ${badge}`, `${esc(since)} 至 ${esc(until)}`, fmt(settings.fullAmount),
      qty(settings.passPct) + '%', qty(settings.vMinPct) + '%', qty(settings.salesThreshold),
      `${qty(settings.minAmount)} / ${settings.maxAmount == null ? '不限' : qty(settings.maxAmount)}`,
      yesNo(settings.vetoEnabled), button('view-rule', '查看', i, 'link') + edit];
  });
  const settings = overview.rule.settings;
  return panel('规则版本', admin ? button('new-rule', '新增版本', '', 'primary') : '', `
    <div class="hint">
      <b>当期 V${esc(overview.rule.version)}</b>　八项指标 65 分 + 微格直销 5 分 + 分公司 30 分。
      完成率达到 ${qty(settings.passPct)}% 后按比例计分，单项以满分为限。仅 V网项另要求功能率达到 ${qty(settings.vMinPct)}%。
      <br>计提金额 = 总分 × ${qty(settings.fullAmount / 100)} 元，按规则保底、封顶。${settings.vetoEnabled ? '单独标记整笔否决时金额归零。' : '当期已关闭整笔否决。'}
    </div>
    <p class="muted">同一生效首月以最新版本为准，区间重叠时采用首月最晚的规则。保存后请对受影响月份执行当期重算。</p>
    ${table(['版本', '生效期间', '满分金额（元）', '起分线', 'V网门槛', '高销门槛', '保底 / 封顶（元）', '启用整笔否决', '操作'], rows)}`);
}

export function ruleForm({ period, overview }, original, readOnly) {
  const { settings, since, until, version } = original ?? {
    settings: overview.rule.settings, since: period, until: '9999-12', version: 0,
  };
  const dateFields = monthField('since', '生效首月', since, !!original)
    + monthField('until', '截止月份', until, !!original && since === '1000-01');
  const hint = original ? '保存将生成新版本并保留历史，生效首月固定。' : '已带入当期参数。生效首月已有规则时，请编辑该版本。';
  return `<form data-form="rule" data-version="${esc(version)}">
    ${readOnly ? '' : `<p class="hint">${hint}</p>`}
    <fieldset ${readOnly ? 'disabled' : ''}>
      <div class="fields three">
        ${dateFields}
        ${selectField('vetoEnabled', '启用整笔否决', { 1: '是', 0: '否' }, Number(settings.vetoEnabled))}
        ${numberField('fullAmount', '满分金额（元）', settings.fullAmount, 0.01)}
        ${numberField('minAmount', '保底金额（元）', settings.minAmount)}
        ${numberField('maxAmount', '封顶金额（空为不限）', settings.maxAmount, 0.01, 999999999999, true)}
        ${numberField('passPct', '起分线（%）', settings.passPct, 0, 100)}
        ${numberField('vMinPct', 'V网功能率门槛（%）', settings.vMinPct, 0, 100)}
        ${numberField('salesThreshold', '高销门槛（加权量）', settings.salesThreshold, 0.01)}
      </div>
      <div class="between"><h3>八项指标分值</h3><output id="point-sum" class="tag">合计 65 / 65 分</output></div>
      <div class="fields four">${overview.metrics.map(name =>
        numberField('points-' + name, name, settings.points[name], 0, 10000)).join('')}</div>
      <h3>高销权重</h3>
      <p class="muted">按工号累计各业务量 × 权重，权重填 0 时该项不计入加权量。</p>
      <div class="fields weights">${overview.volumes.map(name =>
        numberField('weights-' + name, name, settings.weights[name], 0, 10000)).join('')}</div>
    </fieldset>
    ${readOnly ? '' : formActions('保存规则')}
  </form>`;
}

// 按百分之一分累加，避免浮点误差导致合计 65 分的配置无法保存。
export function pointTotal(metrics, values) {
  return metrics.reduce((sum, name) => sum + Math.round(Number(values['points-' + name]) * 100), 0) / 100;
}

export function rulePayload({ overview, list }, version, values) {
  const { since, until } = values;
  if (since > until) throw Error('生效首月不能晚于截止月份');
  if (!version && list.some(rule => rule.since === since)) throw Error('该首月已有规则，请编辑已有版本');
  if (pointTotal(overview.metrics, values) !== 65) throw Error('八项指标分值合计必须为 65 分');
  const settings = {
    fullAmount: Number(values.fullAmount), minAmount: Number(values.minAmount),
    maxAmount: values.maxAmount === '' ? null : Number(values.maxAmount),
    passPct: Number(values.passPct), vMinPct: Number(values.vMinPct),
    salesThreshold: Number(values.salesThreshold), vetoEnabled: values.vetoEnabled === '1',
    points: Object.fromEntries(overview.metrics.map(name => [name, Number(values['points-' + name])])),
    weights: Object.fromEntries(overview.volumes.map(name => [name, Number(values['weights-' + name])])),
  };
  if (settings.maxAmount != null && settings.minAmount > settings.maxAmount) throw Error('保底金额不能高于封顶金额');
  return { version, since, until, settings };
}
