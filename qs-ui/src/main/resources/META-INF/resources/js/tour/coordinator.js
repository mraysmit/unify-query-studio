export const STOP = new Error('Demo stopped');

export async function play({page,chosen,demo,northstar,stopped,helpers,renderResults,caption}) {
  const {wait} = helpers;
  await page.keep();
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
    const failures = await page.restore();
    for (const error of failures) demo.results.push({id: 'cleanup', title: 'Cleanup', checks: [], error});
    demo.running = false;
  }
}
