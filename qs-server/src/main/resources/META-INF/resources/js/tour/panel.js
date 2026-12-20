export function mountPanel(SCENARIOS,demo,run) {
  let panel, pointer;
  const esc = s => String(s).replace(/[&<>"']/g, c => ({'&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;'})[c]);
  function renderResults() {
    const box = panel.querySelector('#demo-results');
    const total = demo.results.reduce((n, r) => n + r.checks.length, 0),
      passed = demo.results.reduce((n, r) => n + r.checks.filter(c => c.pass).length, 0);
    box.dataset.results = JSON.stringify(demo.results);
    box.innerHTML = demo.results.map(r => `<div class="sc">${esc(r.title)}${r.error ? ' <span class="fail">(stopped)</span>' : ''}</div>${r.checks
      .map(c => `<div class="${c.pass ? 'pass' : 'fail'}">${c.pass ? '✓' : '✗'} ${esc(c.label)}${c.note ? ' (' + esc(c.note) + ')' : ''}</div>`).join('')}${r.error ? `<div class="fail">✗ ${esc(r.error)}</div>` : ''}`).join('')
      + (demo.running ? '' : `<div class="sum ${passed === total && !demo.results.some(r => r.error) ? 'pass' : 'fail'}">${passed} of ${total} checks passed. The designer is back as you left it.</div>`);
  }
  function openPanel() {
    if (!panel) {
      panel = document.createElement('div');
      panel.className = 'demo-panel';
      panel.popover = 'manual';
      panel.setAttribute('role', 'dialog');
      panel.setAttribute('aria-label', 'Automated demo');
      panel.innerHTML = `<div class="demo-head"><strong>▶ Automated demo</strong><button type="button" data-demo="min" title="Minimise">–</button><button type="button" data-demo="close" title="Close">✕</button></div>
<div class="demo-body"><div class="demo-pick"><span>${SCENARIOS.length} scenarios</span><button type="button" data-demo="all">All</button><button type="button" data-demo="none">None</button></div>
<div class="demo-list">${SCENARIOS.map(s => `<label><input type="checkbox" value="${s.id}" checked> ${esc(s.title)}</label>`).join('')}</div>
<div class="demo-controls"><select id="demo-speed" aria-label="Speed"><option value="1.6">Slow</option><option value="1" selected>Normal</option><option value="0.4">Fast</option><option value="0.03">Instant (test run)</option></select><button type="button" class="primary" data-demo="run">Run</button><button type="button" data-demo="pause" disabled>Pause</button><button type="button" data-demo="stop" disabled>Stop</button></div>
<div class="demo-caption" id="demo-caption">Choose scenarios and press Run. Each starts from a new query on the Northstar sample, and what you have open is put back afterwards.</div>
<div class="demo-results" id="demo-results"></div></div>`;
      document.body.appendChild(panel);
      pointer = document.createElement('div');
      pointer.className = 'demo-pointer';
      pointer.popover = 'manual';
      pointer.innerHTML = '<svg viewBox="0 0 24 24" width="24" height="24" aria-hidden="true"><path d="M3 2l7 19 2.6-7.4L20 11z" fill="#fff" stroke="#16181d" stroke-width="1.6" stroke-linejoin="round"/></svg><div class="demo-bubble"></div>';
      panel.addEventListener('click', event => {
        const action = event.target.closest('[data-demo]')?.dataset.demo;
        if (action === 'run') run();
        if (action === 'pause') {
          demo.paused = !demo.paused;
          event.target.textContent = demo.paused ? 'Resume' : 'Pause';
        }
        if (action === 'stop') {
          Object.assign(demo, {stop: true, paused: false});
          demo.interrupt(false);
        }
        if (action === 'min') panel.classList.toggle('min');
        if ((action === 'all' || action === 'none') && !demo.running) panel.querySelectorAll('.demo-list input').forEach(i => { i.checked = action === 'all'; });
        if (action === 'close') closePanel();
      });
    }
    panel.classList.remove('min');
    panel.togglePopover(true);
    return {panel,pointer};
  }
  /** The panel stays while a demo runs: the run reports into it. */
  function closePanel() {
    if (demo.running || !panel) return;
    panel.remove();
    panel = null;
  }
  return {open:openPanel,close:closePanel,renderResults};
}
