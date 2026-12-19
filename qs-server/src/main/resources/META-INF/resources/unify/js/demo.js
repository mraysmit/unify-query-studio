// The automated demo, as Unify's mockup has one: a panel whose scenarios drive the designer through its own controls
// with a visible pointer, narrate each step, and check what the designer shows against answers known from the
// Northstar sample's data. Each scenario starts from a new query on the sample; afterwards the page puts back what
// was open. The page is asked only for that (`page`: connections, busy, keep, fresh and restore); every step is a
// click, double-click, right-click, key or typing on the page's own controls.

const STOP = new Error('Demo stopped');
const KNOWN_STATUSES = ['Cancelled', 'Completed', 'Processing', 'Shipped'];

export function installDemo(page) {
  const demo = {running: false, paused: false, stop: false, speed: 1, results: []};
  let panel = null, pointer = null, shield = null, raisedOver = null;
  const $ = s => document.querySelector(s), $$ = s => [...document.querySelectorAll(s)];
  const esc = s => String(s).replace(/[&<>"']/g, c => ({'&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;'})[c]);

  // ---- Pointer, narration and actions.
  /** One step of waiting, of at most 40 ms: Stop ends it, and it counts as no time while the demo is paused. */
  async function tick(ms) {
    if (demo.stop) throw STOP;
    await new Promise(r => setTimeout(r, Math.min(40, ms)));
    return demo.paused ? 0 : Math.min(40, ms);
  }
  /** Waits ms at the chosen speed. */
  async function wait(ms) {
    for (let left = ms * demo.speed; left > 0;) left -= await tick(left);
  }
  /** Waits until test passes, failing after ms that were not paused. */
  async function within(test, ms, failure) {
    for (let waited = 0; !test(); waited += await tick(40)) if (waited > ms) throw new Error(failure);
  }
  const until = (test, what, ms = 10000) => within(test, ms, 'Timed out waiting for ' + what);
  const shown = e => !!e && e.isConnected && e.getClientRects().length > 0;
  /** The element a selector or function names, once it is shown. */
  async function find(target, what) {
    const get = typeof target === 'function' ? target : () => $$(target).find(shown);
    await within(() => shown(get()), 8000, 'Couldn\'t find ' + what);
    return get();
  }
  function caption(text) {
    panel.querySelector('#demo-caption').textContent = text;
    pointer.querySelector('.demo-bubble').textContent = text;
  }
  /** The pointer, the panel and the layer that takes clicks go above a dialog the designer has opened since. */
  function overDialogs() {
    const modal = $('dialog:modal');
    if (modal === raisedOver) return;
    raisedOver = modal;
    if (modal) raise();
  }
  function raise() {
    for (const el of [shield, panel, pointer]) { el.togglePopover(false); el.togglePopover(true); }
  }
  /** Moves the pointer to the element, naming the action in its bubble, and marks the element. */
  async function point(target, what, action) {
    const e = await find(target, what);
    overDialogs();
    pointer.querySelector('.demo-bubble').textContent = action;
    e.scrollIntoView({block: 'nearest', inline: 'nearest'});
    await wait(60);
    const r = e.getBoundingClientRect(), x = r.left + Math.min(r.width / 2, 36), y = r.top + Math.min(r.height / 2, 18),
      duration = Math.max(40, 450 * demo.speed);
    pointer.style.transition = `left ${duration}ms ease, top ${duration}ms ease`;
    pointer.classList.toggle('flip', x > window.innerWidth - 320);
    pointer.style.left = x + 'px';
    pointer.style.top = y + 'px';
    await wait(duration / demo.speed + 40);
    const now = await find(target, what); // drawn again while the pointer moved, it is the new one that is acted on
    now.classList.add('demo-target');
    setTimeout(() => now.classList.remove('demo-target'), Math.max(250, 900 * demo.speed));
    pointer.classList.remove('clicking');
    void pointer.offsetWidth; // restarts the click's ring
    pointer.classList.add('clicking');
    return now;
  }
  /** A click, which moves the focus as a user's does. */
  async function click(target, what) {
    const e = await point(target, what, 'Click: ' + what);
    e.focus({preventScroll: true});
    e.click();
    await wait(380);
  }
  async function dblclick(target, what) {
    const e = await point(target, what, 'Double-click: ' + what);
    e.dispatchEvent(new MouseEvent('dblclick', {bubbles: true, cancelable: true, detail: 2}));
    await wait(380);
  }
  async function rightClick(target, what) {
    const e = await point(target, what, 'Right-click: ' + what);
    const r = e.getBoundingClientRect();
    e.dispatchEvent(new MouseEvent('contextmenu', {bubbles: true, cancelable: true, button: 2, clientX: r.left + 8, clientY: r.top + 8}));
    await wait(380);
  }
  /** Shows the text being typed into a field or an element edited in place, then fires one input and one change event. */
  async function type(target, text, what) {
    const e = await point(target, what, `Type ${what}: ${text}`);
    e.focus({preventScroll: true});
    const into = 'value' in e ? 'value' : 'textContent';
    e[into] = '';
    for (const ch of String(text)) {
      e[into] += ch;
      await wait(35);
    }
    e.dispatchEvent(new Event('input', {bubbles: true}));
    e.dispatchEvent(new Event('change', {bubbles: true}));
    await wait(250);
  }
  async function press(target, key, what) {
    const e = await point(target, what, 'Press ' + key);
    e.dispatchEvent(new KeyboardEvent('keydown', {key, bubbles: true, cancelable: true}));
    await wait(380);
  }
  async function choose(target, value, what) {
    const e = await point(target, what, '');
    const label = [...e.options].find(o => o.value === value).textContent;
    pointer.querySelector('.demo-bubble').textContent = `Choose ${what}: ${label}`;
    e.value = value;
    e.dispatchEvent(new Event('change', {bubbles: true}));
    await wait(380);
  }
  async function say(text) {
    caption(text);
    await wait(1100);
  }
  /** Holds on what the designer shows (results above all), saying what it is, long enough to read before moving on. */
  async function look(text) {
    caption(text);
    await wait(4000);
  }
  function check(label, test) {
    let pass = false, note = '';
    try {
      pass = !!test();
    } catch (error) {
      note = error.message;
    }
    demo.results.at(-1).checks.push({label, pass, note});
    renderResults();
  }

  // ---- What the designer shows.
  const card = alias => `#cards .table-card[data-alias='${alias}']`;
  const columns = () => $$('#designGrid .grid-column:not(.blank)');
  const cell = (i, row) => () => columns()[i]?.querySelector(`[data-row='${row}'] input, [data-row='${row}'] select`);
  const fields = () => columns().map(c => c.querySelector('[data-prop=field]').value);
  const rows = () => $$('#resultsView tbody tr');
  const heads = () => $$('#resultsView thead th[data-name]').map(th => th.dataset.name);
  /** The text in a result row's column (0-based, the row number aside). */
  const value = (row, i) => row.children[i + 1].textContent;
  const number = text => Number(text.replace(/[^\d.-]/g, ''));
  // The designer exposes only this run's own rows. Keep the same ID through the rename.
  const savedRow = id => () => $(`#savedQueries [data-query="${CSS.escape(id)}"]`);
  async function saveAs(name) {
    await click('#saveQuery', 'Save');
    await type('#saveName', name, 'Query name');
    await click('#confirmSave', 'Save');
    await until(() => $('#savedQueries .active[data-query]'), 'the saved query');
    return $('#savedQueries .active').dataset.query;
  }

  async function addTables(...names) {
    await click('#addTable', 'Add Tables');
    for (const name of names) {
      await dblclick(() => $(`#pickList input[data-pick='${name}']`)?.closest('.pick'), name);
      await until(() => $(card(name)), `the ${name} field list`);
    }
    await click('#addTables [data-close-pane]', 'Close Add Tables');
  }
  async function addFields(alias, ...names) {
    for (const name of names) {
      const before = columns().length;
      await dblclick(`${card(alias)} .table-field[data-field='${name}']`, `${alias}.${name}`);
      await until(() => columns().length > before, `the ${name} column`);
    }
  }
  async function runQuery() {
    await click('#runQuery', 'Run');
    await until(() => /^(\d+\+?|!)$/.test($('#resultCount').textContent), 'the results');
  }
  async function view(name) {
    await click(`footer.statusbar [aria-label='${name}']`, name);
  }
  const sql = () => $('#sqlCode').textContent;
  /**
   * Before a query the demo built runs, SQL view shows the SQL it will run: once the SQL has caught up with the
   * design's last change (ready), it is checked against what the design asks for and held on screen, the caption
   * saying what it does. Run is then pressed from SQL view.
   */
  async function showSql(ready, label, test, text) {
    await say('Before it runs, SQL view shows the SQL the design is turned into.');
    await view('SQL View');
    await until(() => ready.test(sql()), 'the SQL');
    check('SQL view shows ' + label, () => test(sql()));
    await look(text);
  }

  /** Orders' totals by country and status. */
  async function buildCrosstab() {
    await addTables('Customers', 'Orders');
    await addFields('Customers', 'country');
    await addFields('Orders', 'status', 'total');
    await say('A crosstab makes a row for each country, a column for each status, and sums the totals where they meet.');
    await click('#toggleCrosstab', 'Crosstab');
    await choose(cell(0, 'crosstab'), 'ROW_HEADING', 'Crosstab for country');
    await choose(cell(1, 'crosstab'), 'COLUMN_HEADING', 'Crosstab for status');
    await choose(cell(2, 'total'), 'SUM', 'Total for total');
    await choose(cell(2, 'crosstab'), 'VALUE', 'Crosstab for total');
  }

  // ---- Scenarios: each starts from a new, empty query on the Northstar sample.
  const SCENARIOS = [
    {
      id: 'tables', title: 'Add tables and see their relationships', run: async () => {
        await say('A new query opens in Design view on the Northstar sample. Add Tables lists its tables.');
        await addTables('Customers', 'Orders');
        check('Customers and Orders have field lists in the upper pane', () => $$('#cards .table-card').length === 2);
        check('AutoJoin joined them on the foreign key', () => $$('#connections .join').length === 1);
        await say('Database Tools shows the foreign keys between the query\'s tables.');
        await click('#toolsTab', 'Database Tools');
        await click('#toolsRibbon [data-command=relationships]', 'Relationships');
        check('Relationships lists Customers to Orders, one to many',
          () => /Customers\.customer_id → Orders\.customer_id, one to many/.test($('#dialogBody').textContent));
        await look('One foreign key joins them: a customer has many orders.');
        await click('#dialogFoot [data-close]', 'OK');
      },
    },
    {
      id: 'fields', title: 'Choose fields and read the SQL', run: async () => {
        await addTables('Customers', 'Orders');
        await say('A double-click on a field adds it to the grid.');
        await addFields('Customers', 'name', 'city');
        await addFields('Orders', 'total');
        check('The grid has the three fields', () => fields().join() === 'name,city,total');
        await say('SQL view shows the standard SQL the design means.');
        await view('SQL View');
        await until(() => /JOIN/.test($('#sqlCode').textContent), 'the SQL');
        check('The SQL selects the three fields from the two tables, joined',
          () => /^SELECT\b.*"name".*"city".*"total".*\bFROM\b.*"Customers".*\bJOIN\b.*"Orders"/s.test($('#sqlCode').textContent));
        await look('The three fields, from Customers joined to Orders on the foreign key.');
        await view('Design View');
      },
    },
    {
      id: 'criteria', title: 'Filter with criteria and run', run: async () => {
        await addTables('Customers', 'Orders');
        await addFields('Customers', 'name');
        await addFields('Orders', 'status', 'total');
        await say('Criteria keep the rows that meet them: here, completed orders.');
        await type(cell(1, 'c0'), '\'Completed\'', 'Criteria for status');
        await showSql(/'Completed'/, 'the criteria as WHERE "status" = \'Completed\'',
          s => /\bWHERE\b[^\n]*"status" = 'Completed'/.test(s), 'The criteria become a WHERE clause: only orders whose status is Completed.');
        await say('Run shows the rows in Datasheet view.');
        await runQuery();
        check('12 orders are completed', () => rows().length === 12);
        check('Every row\'s status is Completed', () => rows().every(r => value(r, 1) === 'Completed'));
        await look('The 12 completed orders, in Datasheet view.');
      },
    },
    {
      id: 'top', title: 'Sort, and keep the top values', run: async () => {
        await addTables('Customers', 'Orders');
        await addFields('Customers', 'name');
        await addFields('Orders', 'total');
        await say('Sort the orders largest first, and keep the top five.');
        await choose(cell(1, 'sort'), 'DESC', 'Sort for total');
        await choose('#topValues', '5', 'Top Values');
        await showSql(/\b(LIMIT 5|FETCH NEXT 5 ROWS ONLY)\b/, 'the sort as ORDER BY total DESC, keeping 5 rows',
          s => /\bORDER BY "Orders"\."total" DESC\b/.test(s) && /\b(LIMIT 5|FETCH NEXT 5 ROWS ONLY)\s*$/.test(s),
          'The sort becomes ORDER BY … DESC, and Top Values keeps only the first five rows.');
        await runQuery();
        check('Five rows', () => rows().length === 5);
        check('The largest order, 437, comes first, and each is no larger than the one before', () => {
          const totals = rows().map(r => number(value(r, 1)));
          return totals[0] === 437 && totals.every((t, i) => i === 0 || t <= totals[i - 1]);
        });
        await look('The five largest orders, largest first.');
      },
    },
    {
      id: 'totals', title: 'Group and total', run: async () => {
        await addTables('Customers', 'Orders');
        await addFields('Customers', 'country');
        await addFields('Orders', 'total');
        await say('Totals groups the rows: one for each country, with its orders\' total.');
        await click('#toggleTotals', 'Totals');
        await choose(cell(1, 'total'), 'SUM', 'Total for total');
        await choose(cell(0, 'sort'), 'ASC', 'Sort for country');
        await showSql(/\bORDER BY "Customers"\."country"/, 'the totals as SUM of total, grouped by country',
          s => /\bSUM\("Orders"\."total"\)/.test(s) && /\bGROUP BY "Customers"\."country"/.test(s),
          'Totals become GROUP BY country, with the SUM of each country\'s order totals.');
        await runQuery();
        check('One row for each of the 5 countries with orders', () => rows().length === 5);
        check('The USA\'s orders total 1806', () => rows().some(r => value(r, 0) === 'USA' && number(value(r, 1)) === 1806));
        await look('Each country with its orders\' total.');
      },
    },
    {
      id: 'crosstab', title: 'Turn it into a crosstab', run: async () => {
        await buildCrosstab();
        await showSql(/\bCASE WHEN\b/, 'a SUM(CASE WHEN …) column for each status, grouped by country',
          s => KNOWN_STATUSES.every(status => s.includes(`"Orders"."status" = '${status}' THEN "Orders"."total"`))
            && /\bGROUP BY "Customers"\."country"/.test(s),
          'Each status becomes a column, SUM(CASE WHEN status = … THEN total END), in a row for each country.');
        await runQuery();
        check('A column for each status', () => KNOWN_STATUSES.every(s => heads().includes(s)));
        check('A row for each of the 5 countries with orders', () => rows().length === 5);
        await look('A row for each country, a column for each status, and the totals where they meet.');
      },
    },
    {
      id: 'headings', title: 'Choose a crosstab\'s columns', run: async () => {
        await buildCrosstab();
        const property = () => $('#propColumnHeadings'), inData = KNOWN_STATUSES.map(s => `'${s}'`).join(', ');
        await say('Which columns does it have? The Property Sheet\'s Column Headings says.');
        await click('#propertiesButton', 'Property Sheet');
        await until(() => property().placeholder === inData, 'the headings read from the data');
        check('Column Headings is empty, and shows the statuses in the data greyed', () => property().value === '' && property().placeholder === inData);
        await look('Column Headings is empty, so the columns are the statuses found in the data, shown greyed.');
        await click('#fillHeadings', 'Fill from data');
        await until(() => property().value, 'Column Headings to be filled');
        check('Fill from data puts the statuses in Column Headings', () => property().value === inData);
        await look('Fill from data puts them in the property, to be edited.');
        await type('#propColumnHeadings', '\'Shipped\', \'Completed\'', 'Column Headings');
        await click('#closeSheet', 'Close the Property Sheet');
        await showSql(/^(?![^]*'Processing')[^]*'Completed'/, 'only the two headings typed, in the order typed',
          s => /AS "Shipped"[^]*AS "Completed"/.test(s) && !/Processing|Cancelled/.test(s),
          'Typed headings fix the columns and their order: Shipped, then Completed, and no others.');
        await runQuery();
        check('The columns are country, Shipped and Completed', () => heads().join() === 'country,Shipped,Completed');
        await look('Only the two columns asked for, in that order.');
      },
    },
    {
      id: 'parameters', title: 'Ask for a value when it runs', run: async () => {
        await addTables('Orders');
        await addFields('Orders', 'order_id', 'total');
        await say('A parameter in the criteria is asked for each time the query runs.');
        await type(cell(1, 'c0'), '>= :MinTotal', 'Criteria for total');
        await showSql(/:MinTotal\b/, 'the parameter in the WHERE clause',
          s => /\bWHERE\b[^\n]*"total" >= :MinTotal\b/.test(s), 'The criteria keep the parameter, :MinTotal, whose value is asked for when it runs.');
        await click('#runQuery', 'Run');
        await find('#dialog [data-param]', 'Enter Parameter Value');
        check('Run asks for MinTotal', () => $('#dialogTitle').textContent === 'Enter Parameter Value' && /MinTotal/.test($('#dialogBody').textContent));
        await type('#dialog [data-param]', '200', 'MinTotal');
        await click('#confirmParameter', 'OK');
        await until(() => /^\d+$/.test($('#resultCount').textContent), 'the results');
        check('9 orders are of 200 or more', () => rows().length === 9 && rows().every(r => number(value(r, 1)) >= 200));
        await look('The 9 orders of 200 or more.');
      },
    },
    {
      id: 'calculated', title: 'Write a calculated field', run: async () => {
        await addTables('Orders');
        await addFields('Orders', 'order_id', 'total');
        await say('Typing Name: expression in the grid\'s empty column adds a calculated field.');
        await type('#designGrid .grid-column.blank [data-blank]', 'With tax: "Orders"."total" * 1.2', 'Field');
        await until(() => columns().length === 3, 'the calculated column');
        await showSql(/"With tax"/, 'the calculated field as an expression named With tax',
          s => /"total" \* 1\.2 AS "With tax"/.test(s), 'The calculated field is an expression in the SELECT list, named With tax.');
        await runQuery();
        check('The results have a With tax column', () => heads().includes('With tax'));
        check('Each With tax is its total times 1.2', () => rows().every(r => Math.abs(number(value(r, 2)) - 1.2 * number(value(r, 1))) < 0.01));
        await look('Each order\'s total, and its total with tax.');
      },
    },
    {
      id: 'sql', title: 'Edit the SQL, and the design follows', run: async () => {
        await addTables('Customers');
        await addFields('Customers', 'name', 'city');
        await say('SQL view\'s text can be edited; the design is rebuilt from it.');
        await view('SQL View');
        await until(() => /"city"/.test($('#sqlCode').textContent), 'the SQL');
        await click('#sqlCode', 'The SQL');
        await type('#sqlEditor', $('#sqlEditor').value.replaceAll('"city"', '"country"'), 'SQL');
        await view('Design View');
        await until(() => fields().includes('country'), 'the grid to follow the SQL');
        check('The grid shows country where city was', () => fields().join() === 'name,country');
        await look('The grid now shows country where city was.');
      },
    },
    {
      id: 'saving', title: 'Save, rename and delete a query', run: async () => {
        await addTables('Customers');
        await addFields('Customers', 'name', 'city');
        await say('Save keeps the query on the server, with each version.');
        const row = savedRow(await saveAs('Customer cities (demo)'));
        check('The query is listed under Queries in the Navigation Pane', () => row().textContent.trim() === 'Customer cities (demo)');
        await say('A new query closes it; then its menu in the Navigation Pane renames it and deletes it.');
        await click('#createTab', 'Create');
        await click('#createRibbon [data-command=new]', 'Query Design');
        await click('#addTables [data-close-pane]', 'Close Add Tables');
        await rightClick(row, 'Customer cities (demo)');
        await click('#contextMenu [aria-label=Rename]', 'Rename');
        await type(() => $('#savedQueries [contenteditable]'), 'City list (demo)', 'Name');
        await press(() => $('#savedQueries [contenteditable]'), 'Enter', 'Name');
        await until(() => row().textContent.trim() === 'City list (demo)' && !$('#savedQueries [contenteditable]'), 'the new name to be saved');
        check('It is renamed', () => row().textContent.trim() === 'City list (demo)');
        await rightClick(row, 'City list (demo)');
        await click('#contextMenu [aria-label=Delete]', 'Delete');
        await click('#confirmDelete', 'Yes');
        await until(() => !row(), 'the query to go');
        check('It is deleted', () => !row());
      },
    },
    {
      id: 'table', title: 'Open a table read-only', run: async () => {
        await say('A double-click on a table in the Navigation Pane opens it: its rows, read-only, under its own tab.');
        await dblclick('#catalog [data-table=Products]', 'Products');
        await until(() => !$('#tableView').hidden && $('#tableTabs .active .doc-name')?.textContent.trim() === 'Products'
          && $$('#tableRows tbody tr').length, 'the new Products preview');
        check('Products opens under its own tab', () => /Products/.test($('#tableTabs').textContent) && !$('#tableView').hidden);
        check('All 10 products show', () => $$('#tableRows tbody tr').length === 10);
        await look('The 10 products, read-only.');
        await click('#tableTabs .doc-close', 'Close Products');
        check('Closing it returns to the query', () => $('#tableView').hidden && !$('#designView').hidden);
      },
    },
    {
      id: 'databases', title: 'Open a database and switch samples', run: async () => {
        await say('File → Open lists sample databases above your saved queries. The current one is marked.');
        await type('#tableSearch', 'Cust', 'Search tables');
        await click('#fileTab', 'File');
        await click('#openItem', 'Open');
        check('Open identifies Northstar above Queries', () => $('#openDatabases [aria-current=true]')?.dataset.connection === 'northstar'
          && ($('#openDatabases').compareDocumentPosition($('#openList')) & Node.DOCUMENT_POSITION_FOLLOWING));
        await press('#openItem', 'Escape', 'Return to File');
        check('Escape returns focus to File', () => document.activeElement === $('#fileTab'));
        await click('#databaseName', 'Open from the database name');
        check('The title opens the same database list', () => document.activeElement === $('#openItem'));
        const other = $('#openDatabases [data-connection="northstar-secondary"]');
        if (!other) {
          await say('Only one demo database is available. Choosing it keeps your search and query.');
          await click('#openDatabases [aria-current=true]', 'Keep Northstar');
          check('The current database keeps its search', () => $('#backstage').hidden && $('#tableSearch').value === 'Cust');
          return;
        }
        const name = other.querySelector('strong').textContent;
        await say('Switching samples opens a new query and clears the previous search.');
        await click('#openDatabases [data-connection="northstar-secondary"]', name);
        await until(() => !$('#openingDatabase').open, 'the second sample to finish opening');
        check('The named sample opened', () => $('#openingName').textContent === name && $('#databaseName').textContent === name);
        check('A fresh catalog includes Orders again', () => !$('#tableSearch').value && $('#catalog [data-table=Orders]'));
        await look('The second sample is open. Add Tables is ready for a new design.');
      },
    },
    {
      id: 'sources', title: 'Use a saved query as a source', run: async () => {
        await addTables('Customers');
        await addFields('Customers', 'name', 'city');
        const id = await saveAs('City source (demo)');
        await click('#fileTab', 'File');
        await click('#newQuery', 'New');
        await click('[data-pick-tab=queries]', 'Queries');
        await say('A saved design can supply fields to another query.');
        await dblclick(() => $(`#pickList input[data-pick-query="${id}"]`)?.closest('.pick'), 'City source');
        await click('#addTables [data-close-pane]', 'Close Add Tables');
        const source = await find('#cards .table-card', 'the saved source');
        check('The saved source supplies both fields', () => source.querySelector('[data-field=name]') && source.querySelector('[data-field=city]'));
        await addFields(source.dataset.alias, 'city');
        await showSql(/SELECT[^]*"city"/, 'the city from the saved design', s => /FROM/.test(s), 'The new query takes just the city from the saved source.');
        await runQuery();
        check('Each customer supplies a city', () => heads().join() === 'city' && rows().length === 12);
        await look('Twelve cities from the saved query.');
      },
    },
  ];

  // ---- Panel and runner.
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
        if (action === 'stop') Object.assign(demo, {stop: true, paused: false});
        if (action === 'min') panel.classList.toggle('min');
        if ((action === 'all' || action === 'none') && !demo.running) panel.querySelectorAll('.demo-list input').forEach(i => { i.checked = action === 'all'; });
        if (action === 'close') closePanel();
      });
    }
    panel.classList.remove('min');
    panel.togglePopover(true);
    return panel;
  }
  /** The panel stays while a demo runs: the run reports into it. */
  function closePanel() {
    if (demo.running) return;
    panel.remove();
    panel = null;
  }
  async function run(options = {}) {
    if (demo.running) return demo.results;
    openPanel();
    const ids = options.ids || [...panel.querySelectorAll('.demo-list input:checked')].map(i => i.value);
    // options.scenarios adds scenarios to the built-in ones (the tests' own).
    const chosen = [...SCENARIOS, ...(options.scenarios || [])].filter(s => ids.includes(s.id));
    if (!chosen.length) {
      caption('Tick at least one scenario.');
      return [];
    }
    if (options.speed) panel.querySelector('#demo-speed').value = String(options.speed);
    const northstar = page.connections().find(c => c.id === 'northstar');
    if (!northstar) {
      caption('The demo runs on the Northstar sample database, and this server has no connection to it for you.');
      return [];
    }
    // A run of the user's would be cut off by the demo's first scenario, so the demo waits for it instead.
    if (page.busy()) {
      caption('Wait for your query to finish running, then run the demo.');
      return [];
    }
    Object.assign(demo, {running: true, paused: false, stop: false, results: [], speed: Number(panel.querySelector('#demo-speed').value)});
    const kept = await page.keep();
    shield = document.createElement('div');
    shield.className = 'demo-shield';
    shield.popover = 'manual';
    document.body.append(shield, pointer);
    raisedOver = null;
    raise();
    panel.querySelectorAll('[data-demo=pause], [data-demo=stop]').forEach(b => { b.disabled = false; });
    panel.querySelector('[data-demo=run]').disabled = true;
    const helpers = {check, click, dblclick, rightClick, type, press, choose, say, until, wait};
    try {
      for (const scenario of chosen) {
        demo.results.push({id: scenario.id, title: scenario.title, checks: [], error: ''});
        renderResults();
        try {
          if (!await page.fresh(northstar.id)) {
            demo.results.at(-1).error = 'Northstar could not be opened. Check the sample connection and press Run to retry.';
            break;
          }
          caption(scenario.title);
          await wait(400);
          await scenario.run(helpers);
        } catch (error) {
          demo.results.at(-1).error = error === STOP ? 'Stopped by you' : 'Step failed: ' + error.message;
          if (error === STOP) break;
        }
      }
    } finally {
      const failures = await page.restore(kept);
      for (const error of failures) demo.results.push({id: 'cleanup', title: 'Cleanup', checks: [], error});
      demo.running = false;
      shield.remove();
      pointer.remove();
      pointer.style.left = '-100px';
    }
    panel.querySelector('[data-demo=run]').disabled = false;
    panel.querySelectorAll('[data-demo=pause], [data-demo=stop]').forEach(b => {
      b.disabled = true;
      b.textContent = b.dataset.demo === 'pause' ? 'Pause' : 'Stop';
    });
    caption('Finished. The designer is back as you left it.');
    renderResults();
    return demo.results;
  }
  // The title bar's Run demo, and the start screen's, which covers the title bar.
  document.addEventListener('click', event => { if (event.target.closest('[data-open-demo]')) openPanel(); });
  // While the demo drives the page, the keyboard belongs to the panel: keys elsewhere do nothing (the shield takes clicks).
  // The demo's own keys are not the user's, so they pass.
  for (const type of ['keydown', 'keypress', 'keyup', 'beforeinput', 'paste', 'drop']) {
    window.addEventListener(type, event => {
      if (!demo.running || !event.isTrusted || panel.contains(event.target)) return;
      event.preventDefault();
      event.stopImmediatePropagation();
    }, true);
  }
  window.QueryStudioDemo = {open: openPanel, close: closePanel, run, scenarios: SCENARIOS.map(({id, title}) => ({id, title}))};
}
