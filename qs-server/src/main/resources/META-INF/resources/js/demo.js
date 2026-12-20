// The automated demo, as Unify's mockup has one: a panel whose scenarios drive the designer through its own controls
// with a visible pointer, narrate each step, and check what the designer shows against answers known from the
// Northstar sample's data. Each scenario starts from a new query on the sample; afterwards the page puts back what
// was open. The page is asked only for that (`page`: connections, busy, keep, fresh and restore); every step is a
// click, double-click, right-click, key or typing on the page's own controls.

const STOP = new Error('Demo stopped');
const KNOWN_STATUSES = ['Cancelled', 'Completed', 'Processing', 'Shipped'];

export function createDemo(page) {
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
  async function press(target, key, what, shiftKey = false) {
    const e = await point(target, what, 'Press ' + (shiftKey ? 'Shift+' : '') + key);
    e.dispatchEvent(new KeyboardEvent('keydown', {key, shiftKey, bubbles: true, cancelable: true}));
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
  const tableName = name => [$(`#catalog [data-table="${name}"]`).dataset.schema, name]
    .filter(Boolean).map(part => '"' + part.replaceAll('"', '""') + '"').join('.');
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

  async function openSample(id, from = '#openPage') {
    await click(from + ' [data-new-connection]', 'Open database');
    await choose('#connectionType', id, 'Demo database');
    await click('#connectDatabase', 'Open');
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
      id: 'databases', title: 'Switch databases and keep your edits', run: async () => {
        const home = $('#databaseName').textContent;
        await say('Save a list of customer names, then add City without saving again.');
        await addTables('Customers');
        await addFields('Customers', 'name');
        const directory = savedRow(await saveAs('Customer directory (demo)'));
        await addFields('Customers', 'city');
        await type('#tableSearch', 'Cust', 'Search tables');
        await say('In File → Open, choose Open database to find the demo databases.');
        await click('#fileTab', 'File');
        await click('#openItem', 'Open');
        check('Open database appears above Queries without sample shortcuts', () => shown($('#openPage [data-new-connection]'))
          && !$('#openDatabases [data-connection]') && ($('#openDatabases').compareDocumentPosition($('#openList')) & Node.DOCUMENT_POSITION_FOLLOWING));
        if ($('#connectionType option[value=sqlite]')) {
          await say('Open database offers your own files and the available demo databases.');
          await click('#openPage [data-new-connection]', 'Open database');
          await look('Choose a SQLite file to open a read-only copy. The demo leaves your files untouched.');
          await choose('#connectionType', 'postgresql', 'Database type');
          check('Open database offers SQLite and PostgreSQL', () => $('#connectionFile').disabled
            && shown($('#connectionHost')) && $('#connectionPort').value === '5432' && $('#connectDatabase').disabled);
          await look('For PostgreSQL, enter the host, port, database and login. We will continue with the samples.');
          await click('#cancelConnection', 'Return to Open');
        }
        const last = () => $$('#backstage button:enabled').filter(shown).at(-1);
        await press('#backstageBack', 'Tab', 'Last action', true);
        check('Shift+Tab stays inside File', () => document.activeElement === last());
        await press(last, 'Tab', 'Back');
        check('Tab wraps to Back', () => document.activeElement === $('#backstageBack'));
        await press('#backstageBack', 'Escape', 'Return to File');
        check('Escape returns focus to File', () => document.activeElement === $('#fileTab'));
        await say('You can also click the database name in the title bar.');
        await click('#databaseName', 'Open from the database name');
        check('The title opens the same database list', () => document.activeElement === $('#openItem'));
        const other = page.connections().find(c => c.id === 'northstar-secondary')?.name;
        if (!other) {
          await look('Only one sample is available. Selecting it keeps the design. We’ll close and reopen it to show how to keep edits.');
          await openSample('northstar');
          check('The current database keeps its search', () => $('#backstage').hidden && $('#tableSearch').value === 'Cust');
          await click('#fileTab', 'File');
        }
        const leave = () => other ? openSample('northstar-secondary')
          : click('#changeConnection', 'Close');
        await leave();
        await find('#saveContinue', 'Unsaved changes');
        await look('City is still unsaved. You can save it, discard it, or cancel to keep editing. Let’s cancel first.');
        await click('#dialogFoot [data-close]', 'Cancel');
        check('Cancel keeps both fields and the search', () => $('#databaseName').textContent === home
          && fields().join() === 'name,city' && $('#tableSearch').value === 'Cust');

        await say('This time, save the change before leaving ' + home + '.');
        await click('#databaseName', 'Open databases');
        await leave();
        await click('#saveContinue', 'Save & continue');
        if (other) {
          await until(() => shown($('#addTables')), 'the second sample to open');
          check('The second sample opens without the first sample’s query', () => $('#openingName').textContent === other
            && $('#databaseName').textContent === other && !columns().length && !directory());
          check('A fresh catalog includes Orders again', () => !$('#tableSearch').value && $('#catalog [data-table=Orders]'));
          await look(other + ' has its own tables and saved queries. Add Tables is ready for a new design.');
          await click('#databaseName', 'Switch back to ' + home);
          check('The samples stay out of the shortcut list after switching', () => !$('#openDatabases [data-connection]'));
          await openSample('northstar');
        } else {
          await openSample('northstar', '#startCard');
        }
        await until(() => shown($('#addTables')) && directory(), 'the original sample and its saved query');
        await click('#addTables [data-close-pane]', 'Close Add Tables');
        await click(directory, 'Reopen Customer directory');
        await until(() => columns().length === 2, 'the saved fields');
        check('The saved query includes the new city field', () => $('#databaseName').textContent === home
          && directory().classList.contains('active') && fields().join() === 'name,city');
        await look('Back in ' + home + ', the saved query now has both Name and City.');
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
      id: 'draft', title: 'Protect an unfinished SQL draft', run: async () => {
        await view('SQL View');
        await click('#sqlCode', 'Edit SQL');
        const draft = 'SELECT name FROM Customers WHERE';
        await type('#sqlEditor', draft, 'Unfinished SQL');
        await until(() => shown($('#sqlNotice')), 'the SQL diagnostic');
        await say('Leaving with incomplete SQL offers a way back to the editor.');
        await click('#databaseName', 'Open databases');
        const other = page.connections().some(c => c.id === 'northstar-secondary');
        if (other) await openSample('northstar-secondary');
        else await click('#changeConnection', 'Close');
        await find('#discardContinue', 'Unsaved changes');
        check('An unfinished query cannot be saved', () => $('#saveContinue').disabled);
        await click('#dialogFoot [data-close]', 'Cancel');
        check('Cancel keeps the entire draft', () => shown($('#sqlEditor')) && $('#sqlEditor').value === draft);
        await say('Fix the SQL in place. The grid follows as you type.');
        await type('#sqlEditor', 'SELECT "name" FROM ' + tableName('Customers'), 'Corrected SQL');
        await until(() => fields().join() === 'name' && $('#sqlNotice').hidden, 'the repaired query');
        await view('Design View');
        check('The corrected field appears in the grid', () => shown(cell(0, 'field')()) && fields()[0] === 'name');
        await click('#fileTab', 'File');
        await click('#newQuery', 'New query');
        await click('#startDesign', 'Design view');
        await click('#discardContinue', 'Discard this demonstration query');
        check('Discard starts an empty query', () => !columns().length && shown($('#addTables')));
      },
    },
    {
      id: 'import', title: 'Import a SQL file and explore results', run: async () => {
        await say('Import SQL reads a local file. The demo supplies Product list.sql with SELECT * FROM "Products".');
        await click('#importSql', 'Import SQL');
        await until(() => columns().length === 1, 'the imported design');
        check('The file supplies the query name and all product fields', () => $('#queryName').textContent === 'Product list' && fields()[0].includes('*'));
        await showSql(/FROM[^]*"Products"/, 'all product fields', s => s.includes('*'), 'The asterisk selects every product field.');
        await runQuery();
        check('The import returns ten products', () => rows().length === 10 && heads().length > 1);
        await press('#resultsView th[data-name] .col-resize', 'ArrowRight', 'Widen a column');
        await rightClick('#resultsView th[data-name]', 'Result heading');
        await click('#contextMenu [aria-label="Hide Fields"]', 'Hide Fields');
        check('The first field is hidden', () => $('#resultsView th[data-name]').hidden);
        await rightClick('#resultsView th[data-name]:not([hidden])', 'Another heading');
        await click('#contextMenu [aria-label="Unhide Fields"]', 'Unhide Fields');
        await click('#dialog [data-unhide]:not(:checked)', 'Show the first field');
        await click('#dialogFoot [data-close]', 'Close');
        check('The result columns are visible again', () => !$('#resultsView th[hidden]'));
        await look('These changes affect only the preview.');
      },
    },
    {
      id: 'expression', title: 'Calculate without a table', run: async () => {
        await say('Start in the empty Field cell. A calculation can run without a table.');
        await type('#designGrid [data-blank]', 'Answer: 6 * 7', 'Field');
        await showSql(/"Answer"/, 'a calculation without FROM', s => /6 \* 7/.test(s) && !/FROM/.test(s), 'Six times seven gives a single value named Answer.');
        await runQuery();
        check('One row contains the answer 42', () => rows().length === 1 && heads()[0] === 'Answer' && number(value(rows()[0], 0)) === 42);
        await look('One expression, one row.');
      },
    },
    {
      id: 'joins', title: 'Build a manual outer join', run: async () => {
        await addTables('Customers', 'Orders');
        await say('Replace the automatic relationship by choosing both fields yourself.');
        await dblclick('#connections .join-label', 'Join Properties');
        await click('#removeJoin', 'Remove join');
        await click('#addJoin', 'Join');
        await choose('#joinLeftField', 'customer_id', 'Customer key');
        await choose('#joinRightField', 'customer_id', 'Order customer');
        await click('#createJoin', 'Create join');
        await dblclick('#connections .join-label', 'Join Properties');
        await click('#dialog [name=joinType][value=LEFT]', 'Keep every customer');
        await click('#applyJoin', 'Apply');
        check('An arrow marks the outer join', () => $('#connections .join-arrow'));
        await addFields('Customers', 'name');
        await addFields('Orders', 'order_id');
        await showSql(/"order_id"[^]*LEFT JOIN/, 'an outer join on customer IDs',
          s => /LEFT JOIN[^]*"customer_id" = [^]*"customer_id"/.test(s), 'A left join keeps customers even if they have no orders.');
        await runQuery();
        check('The preview includes all twenty orders', () => rows().filter(r => number(value(r, 1)) > 0).length === 20);
        await look('Each order is shown beside its customer.');
      },
    },
    {
      id: 'grid', title: 'Fix criteria and combine filters', run: async () => {
        await addTables('Orders');
        await addFields('Orders', 'order_id', 'status', 'total');
        await type(cell(2, 'c0'), '>= (', 'Incomplete criterion');
        await until(() => cell(2, 'c0')().getAttribute('aria-invalid') === 'true', 'the marked criterion');
        await say('Zoom gives a longer expression more room. Correct the marked value here.');
        await rightClick(cell(2, 'c0'), 'Criteria');
        await click('#contextMenu [aria-label="Zoom…"]', 'Zoom');
        await type('#zoomText', '>= 100', 'Minimum');
        await click('#zoomOk', 'OK');
        await type(cell(1, 'c0'), "'Completed'", 'Status on the same row');
        await type(cell(1, 'c1'), "'Shipped'", 'Alternative status');
        await click(cell(2, 'show'), 'Hide the filter column');
        await showSql(/Shipped/, 'AND on one row and OR between rows', s => /AND/.test(s) && /OR/.test(s) && /100/.test(s), 'Completed orders must reach 100. Shipped orders qualify at any total.');
        await runQuery();
        check('Only the two visible fields and matching statuses remain', () => heads().join() === 'order_id,status' && rows().length > 0
          && rows().every(r => ['Completed', 'Shipped'].includes(value(r, 1))));
        await look('The total filters rows without appearing in the results.');
      },
    },
    {
      id: 'properties', title: 'Choose distinct values and a percentage', run: async () => {
        await addTables('Orders');
        await addFields('Orders', 'order_id', 'total');
        await choose(cell(1, 'sort'), 'DESC', 'Largest first');
        await click('#canvasViewport', 'Query background');
        await click('#propertiesButton', 'Query Properties');
        await choose('#propUniqueRecords', 'yes', 'Unique Records');
        await choose('#propUnique', 'yes', 'Unique Values');
        check('Unique Values turns off Unique Records', () => $('#propUniqueRecords').value === 'no');
        await click('#closeSheet', 'Close properties');
        await choose('#topValues', '25%', 'Return');
        await showSql(/QualifyExpression/, 'distinct rows with a percentage limit', s => /DENSE_RANK/i.test(s) && /25/.test(s) && /DESC/.test(s), 'After sorting by total, return the highest quarter of the distinct orders.');
        await runQuery();
        check('A quarter of twenty orders gives five rows', () => rows().length === 5);
        await look('The five highest totals.');
      },
    },
    {
      id: 'builder', title: 'Build and format an expression', run: async () => {
        await addTables('Orders');
        await say('Use Builder to write a formula, then format its results in Field Properties.');
        await click('#designGrid [data-blank]', 'Empty Field');
        await click('#builderButton', 'Expression Builder');
        await type('#builderText', 'Gross: "Orders"."total" * 1.2', 'Expression');
        await click('#builderOk', 'OK');
        await click('#designGrid .grid-column[data-column] .column-name', 'Select Gross');
        await click('#propertiesButton', 'Field Properties');
        await click('#lookupTab', 'Lookup');
        await click('#generalTab', 'General');
        await type('#propCaption', 'Including tax', 'Caption');
        await choose('#propFormat', 'Fixed', 'Format');
        await choose('#propDecimals', '2', 'Decimal places');
        await click('#closeSheet', 'Close properties');
        await showSql(/"Gross"/, 'the calculated field under its SQL name', s => /\* 1\.2 AS "Gross"/.test(s), 'The caption changes the heading in the preview. SQL keeps the name Gross.');
        await runQuery();
        check('The heading displays the caption', () => $('#resultsView th[data-name=Gross]').textContent === 'Including tax');
        check('Twenty amounts have two decimal places', () => rows().length === 20 && rows().every(r => /[.,]\d{2}$/.test(value(r, 0))));
        await look('The datasheet uses the chosen caption and number format.');
      },
    },
    {
      id: 'typed', title: 'Declare and supply parameters', run: async () => {
        await addTables('Orders');
        await addFields('Orders', 'order_id', 'total');
        await type(cell(1, 'c0'), '>= :Low AND <= :High', 'Range');
        await click('#parametersButton', 'Query Parameters');
        await choose('[data-param-type=Low]', 'DECIMAL', 'Minimum amount');
        await choose('[data-param-type=High]', 'DECIMAL', 'Maximum amount');
        check('Both parameter types are declared', () => $$('#dialog [data-param-type]').filter(e => e.value === 'DECIMAL').length === 2);
        await click('#dialogFoot [data-close]', 'OK');
        await showSql(/:High/, 'both bounds', s => /:Low[^]*:High/.test(s), 'Enter the lower bound first, then the upper bound.');
        await click('#runQuery', 'Run');
        await type('#dialog [data-param=Low]', '100', 'Low');
        await click('#confirmParameter', 'OK');
        await type('#dialog [data-param=High]', '300', 'High');
        await click('#confirmParameter', 'OK');
        await until(() => rows().length, 'the matching orders');
        check('All shown totals are between 100 and 300', () => rows().every(r => number(value(r, 1)) >= 100 && number(value(r, 1)) <= 300));
        await look('Only orders in the requested range appear.');
      },
    },
    {
      id: 'union', title: 'Run a SQL-only query', run: async () => {
        await view('SQL View');
        await click('#sqlCode', 'Edit SQL');
        await type('#sqlEditor', 'SELECT "name" FROM ' + tableName('Customers') + ' UNION SELECT "name" FROM ' + tableName('Products'), 'Union');
        await view('Design View');
        await until(() => shown($('#sqlOnlyNotice')), 'the SQL-only notice');
        check('The design explains why the grid is unavailable', () => $('#gridSection').hidden && /SQL only/i.test($('#sqlOnlyNotice').textContent));
        await showSql(/UNION/, 'the complete union', s => /Customers[^]*UNION[^]*Products/.test(s), 'A UNION combines the two name lists. Edit this query directly in SQL view.');
        await runQuery();
        check('Customer and product names share one column', () => heads().join() === 'name' && rows().length === 22);
        await look('One list contains all twelve customers and ten products.');
      },
    },
    {
      id: 'history', title: 'Reopen and restore a saved version', run: async () => {
        await addTables('Customers');
        await addFields('Customers', 'name');
        await click('#canvasViewport', 'Query background');
        await click('#propertiesButton', 'Query Properties');
        await type('#propDescription', 'Original list of names', 'Description');
        await click('#closeSheet', 'Close properties');
        const id = await saveAs('Version example (demo)');
        await addFields('Customers', 'country');
        await click('#saveQuery', 'Save version two');
        await until(() => /Saved version 2/.test($('#toast').textContent), 'the second version');
        await click('#fileTab', 'File');
        await click('#newQuery', 'New query');
        await click('#startDesign', 'Design view');
        await click('#addTables [data-close-pane]', 'Close Add Tables');
        await click('#fileTab', 'File');
        await click('#openItem', 'Open');
        await click(`#openList [data-query="${id}"] button`, 'Reopen the saved design');
        await until(() => columns().length === 2, 'the saved fields');
        check('Reopening shows the latest design and description', () => fields().join() === 'name,country' && $('#propDescription').value === 'Original list of names');
        await click('#fileTab', 'File');
        await click('#historyButton', 'History');
        await say('Opening a version lets you inspect it before deciding whether to restore it.');
        await click('#dialog [data-version="1"]', 'Version 1');
        await until(() => columns().length === 1, 'the original field list');
        check('The first version has only the name', () => fields().join() === 'name');
        await click('#saveQuery', 'Restore as a new version');
        await until(() => /Saved version 3/.test($('#toast').textContent), 'the restored version');
        await click('#fileTab', 'File');
        await click('#historyButton', 'History');
        await find('#dialog [data-version="3"]', 'Version 3');
        check('All three versions are available', () => $$('#dialog [data-version]').length === 3);
        await look('Saving the old design created version three and kept both earlier versions.');
        await click('#dialogFoot [data-close]', 'Close History');
      },
    },
    {
      id: 'sources', title: 'Use a saved query as a source', run: async () => {
        await addTables('Customers');
        await addFields('Customers', 'name', 'city');
        const id = await saveAs('City source (demo)');
        await click('#fileTab', 'File');
        await click('#newQuery', 'New query');
        await click('#startDesign', 'Design view');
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
    {
      id: 'keyboard', title: 'Navigate the grid and shortcut menus', run: async () => {
        await addTables('Customers');
        await addFields('Customers', 'name', 'city');
        await say('F2 switches between editing and moving. Arrow keys then change cells.');
        await click(cell(0, 'field'), 'First Field');
        await press(cell(0, 'field'), 'F2', 'Move between cells');
        await press(cell(0, 'field'), 'ArrowRight', 'Next field');
        check('The second Field has focus', () => document.activeElement === cell(1, 'field')());
        await press(cell(1, 'field'), 'F6', 'Other pane');
        check('F6 moves to the canvas', () => $('#canvasSection').contains(document.activeElement));
        await press(() => document.activeElement, 'F6', 'Return to the grid');
        await rightClick(cell(1, 'field'), 'Column menu');
        await click('#contextMenu [aria-label="Move Column Left"]', 'Move Column Left');
        check('City comes first', () => fields().join() === 'city,name');
        await rightClick('.pane-group-head', 'Navigation Pane group');
        await press('#contextMenu [aria-label="Sort By"]', 'ArrowRight', 'Open the sort submenu');
        await click('#contextSubmenu [aria-label="Sort Ascending"]', 'Sort Ascending');
        check('The table list is in alphabetical order', () => {
          const names = $$('#catalog [data-table]').map(t => t.dataset.table);
          return names.length > 1 && names.every((n, i) => !i || names[i - 1].localeCompare(n) <= 0);
        });
      },
    },
    {
      id: 'workspace', title: 'Explore the workspace and options', run: async () => {
        await click('#helpButton', 'Quick guide');
        await say('The guide summarises the steps from adding a source to saving a query.');
        await click('#dialogFoot [data-close]', 'OK');
        await click('#fileTab', 'File');
        await click('#optionsButton', 'Options');
        check('Options show the defaults for new queries', () => $('#optAutoJoin').checked && $('#optShowTableNames').checked && !$('#optOutputAll').checked);
        await click('#dialogFoot [data-close]', 'Cancel');
        await click('.pane-group-head', 'Fold Tables');
        check('The table group folds', () => $('.pane-group-head').getAttribute('aria-expanded') === 'false');
        await click('.pane-group-head', 'Expand Tables');
        await click('#shutter', 'Shut the Navigation Pane');
        await click('#shutter', 'Reopen the Navigation Pane');
        await addTables('Customers');
        await click('#resetLayout', 'Arrange field lists');
        await addFields('Customers', 'name');
        await click('#toggleTableNames', 'Hide the Table row');
        check('The Table row is hidden', () => !$('#designGrid [data-row=table]'));
        await click('#toggleTableNames', 'Show the Table row');
        await click('#viewMenu', 'View options');
        await click('#contextMenu [aria-label="SQL View"]', 'SQL View');
        check('The split View button opens SQL', () => shown($('#sqlView')));
        await look('The View menu switches between design, SQL and results.');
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
    return panel;
  }
  /** The panel stays while a demo runs: the run reports into it. */
  function closePanel() {
    if (demo.running || !panel) return;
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
    const stopped = new Promise(resolve => { demo.interrupt = resolve; });
    shield = document.createElement('div');
    shield.className = 'demo-shield';
    shield.popover = 'manual';
    document.body.append(shield, pointer);
    raisedOver = null;
    raise();
    panel.querySelectorAll('[data-demo=pause], [data-demo=stop]').forEach(b => { b.disabled = false; });
    panel.querySelector('[data-demo=run]').disabled = true;
    const helpers = {check, click, dblclick, rightClick, type, press, choose, say, until, wait};
    const kept = await page.keep();
    try {
      for (const scenario of chosen) {
        demo.results.push({id: scenario.id, title: scenario.title, checks: [], error: ''});
        renderResults();
        try {
          if (!await Promise.race([page.fresh(northstar.id), stopped])) {
            if (demo.stop) throw STOP;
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
  function intercept(event) {
    if (!demo.running || !event.isTrusted || panel.contains(event.target)) return;
    event.preventDefault();
    event.stopImmediatePropagation();
  }
  return {open: openPanel, close: closePanel, run, scenarios: SCENARIOS, intercept};
}

export function installDemo(page, signal) {
  const {open, close, run, scenarios, intercept} = createDemo(page);
  document.querySelector('#demoButton').onclick = open;
  // While the demo drives the page, the keyboard belongs to the panel: keys elsewhere do nothing (the shield takes clicks).
  // The demo's own keys are not the user's, so they pass.
  for (const type of ['keydown', 'keypress', 'keyup', 'beforeinput', 'paste', 'drop']) {
    window.addEventListener(type, intercept, {capture: true, signal});
  }
  window.QueryStudioDemo = {open, close, run, scenarios: scenarios.map(({id, title}) => ({id, title}))};
}
