package com.unify.querystudio.server.browser;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.microsoft.playwright.Locator;
import com.microsoft.playwright.assertions.LocatorAssertions;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * UI concept specification, "Automated demo" (D1–D10, D15, D18): as Unify's mockup has one, a panel that drives the designer
 * with a visible pointer, narrates each step, checks what the designer shows, and afterwards puts back what was open.
 */
public abstract class DemoCases extends BrowserTest {

    static final List<String> SCENARIOS = List.of(
            "Add tables and see their relationships",
            "Choose fields and read the SQL",
            "Switch databases and keep your edits",
            "Filter with criteria and run",
            "Sort, and keep the top values",
            "Group and total",
            "Turn it into a crosstab",
            "Choose a crosstab's columns",
            "Ask for a value when it runs",
            "Write a calculated field",
            "Edit the SQL, and the design follows",
            "Save, rename and delete a query",
            "Open a table read-only",
            "Protect an unfinished SQL draft",
            "Import a SQL file and explore results",
            "Calculate without a table",
            "Build a manual outer join",
            "Fix criteria and combine filters",
            "Choose distinct values and a percentage",
            "Build and format an expression",
            "Declare and supply parameters",
            "Run a SQL-only query",
            "Reopen and restore a saved version",
            "Use a saved query as a source",
            "Navigate the grid and shortcut menus",
            "Explore the workspace and options");

    static final String INSTANT = "0.03";
    static final LocatorAssertions.HasTextOptions A_RUN = new LocatorAssertions.HasTextOptions().setTimeout(240_000);

    Locator panel() {
        return page.locator(".demo-panel");
    }

    Locator demoButton(String name) {
        return panel().locator("[data-demo='" + name + "']");
    }

    Locator caption() {
        return page.locator("#demo-caption");
    }

    void finished() {
        assertThat(caption()).hasText("Finished. The designer is back as you left it.", A_RUN);
    }

    /** The results the demo publishes on its results element. */
    JsonArray results() {
        return JsonParser.parseString(page.locator("#demo-results").getAttribute("data-results")).getAsJsonArray();
    }

    /** Each scenario's failed checks and error, as "title: what failed", none when all passed. */
    static List<String> failures(JsonArray results) {
        List<String> failed = new ArrayList<>();
        for (JsonElement r : results) {
            JsonObject scenario = r.getAsJsonObject();
            String title = scenario.get("title").getAsString();
            if (!scenario.get("error").getAsString().isEmpty()) failed.add(title + ": " + scenario.get("error").getAsString());
            if (scenario.getAsJsonArray("checks").isEmpty()) failed.add(title + ": no checks");
            for (JsonElement c : scenario.getAsJsonArray("checks")) {
                JsonObject check = c.getAsJsonObject();
                if (!check.get("pass").getAsBoolean()) failed.add(title + ": " + check.get("label").getAsString() + " " + check.get("note").getAsString());
            }
        }
        return failed;
    }

    /** The names of the saved queries the server has for this user. */
    @SuppressWarnings("unchecked")
    List<String> savedNames() {
        return (List<String>) page.evaluate("() => fetch('api/queries').then(r => r.json()).then(qs => qs.map(q => q.name))");
    }

    @Test
    protected void d1_everyScenarioPasses_andTheDesignerIsBackAsItWas_unsavedChangesOptionsAndPaneIncluded() {
        page.addInitScript("sessionStorage.setItem('qs.parameters', JSON.stringify({Mine: '7'}))"); // a value the user gave earlier
        emptyDesign();
        // The user's own state, which the demo changes for itself and must put back.
        fromFile("optionsButton");
        page.locator("#optAutoJoin").uncheck();
        page.locator("#saveOptions").click();
        addTable("Customers");
        addField("Customers", "name");
        page.locator("#shutter").click();

        page.locator("#demoButton").click();
        assertThat(panel()).isVisible();
        assertThat(panel().locator(".demo-list label")).hasText(SCENARIOS.toArray(String[]::new));
        page.locator("#demo-speed").selectOption(INSTANT);
        demoButton("run").click();
        finished();

        JsonArray results = results();
        assertThat(results.size()).isEqualTo(SCENARIOS.size());
        assertThat(failures(results)).isEmpty();
        assertThat(page.locator(".demo-results .sum")).hasText(java.util.regex.Pattern.compile("^(\\d+) of \\1 checks passed\\."));
        assertThat(page.locator(".demo-shield")).hasCount(0);
        assertThat(page.locator(".demo-pointer")).hasCount(0);

        // Back as it was: the query with its unsaved changes, the shut pane, the options and the parameter values.
        assertThat(card("Customers")).isVisible();
        assertThat(page.locator(".grid-column:not(.blank)")).hasCount(1);
        assertThat(page.locator(".nav-pane")).hasClass(java.util.regex.Pattern.compile("\\bshut\\b"));
        assertThat(page.evaluate("() => sessionStorage.getItem('qs.parameters')")).isEqualTo("{\"Mine\":\"7\"}");
        assertThat(savedNames()).noneMatch(name -> name.endsWith("(demo)"));
        newDesignFromFile();
        assertThat(page.locator("#dialogTitle")).hasText("Unsaved changes"); // the changes are still unsaved
        page.locator("#dialogFoot [data-close]").click();
        page.locator("#shutter").click();
        com.microsoft.playwright.Request added = page.waitForRequest("**/edits", () -> addSourceFromPane("Orders"));
        assertThat(added.postData()).contains("\"autoJoin\":false"); // AutoJoin is still off
    }

    @Test
    protected void d18_eachNewWalkthroughChecksTheOutcomeAndReleasesItsSavedQueries() {
        emptyDesign();
        List<String> before = savedNames();
        List<String> ids = List.of("databases", "draft", "import", "expression", "joins", "grid", "properties",
                "builder", "typed", "union", "history", "sources", "keyboard", "workspace");
        page.evaluate("ids => QueryStudioDemo.run({speed: 0.03, ids})", ids);
        assertThat(page.locator("#demo-results .sc")).hasCount(ids.size());
        JsonArray runs = results();
        assertThat(failures(runs)).isEmpty();
        assertThat(runs.size()).isEqualTo(ids.size());
        for (int i = 0; i < runs.size(); i++) {
            JsonObject scenario = runs.get(i).getAsJsonObject();
            assertThat(scenario.get("id").getAsString()).isEqualTo(ids.get(i));
            assertThat(scenario.getAsJsonArray("checks").size()).as(ids.get(i)).isGreaterThanOrEqualTo(2);
        }
        assertThat(savedNames()).containsExactlyInAnyOrderElementsOf(before);
    }

    @Test
    protected void d15_oneSampleClosesAndReopensWithoutForgettingTheUsersDatabase() {
        emptyDesign();
        List<String> opened = new ArrayList<>();
        page.onRequest(r -> { if (r.url().endsWith("/catalog")) opened.add(r.url()); });
        page.evaluate("() => QueryStudioDemo.run({speed:0.03, ids:['databases']})");
        assertThat(failures(results())).isEmpty();
        assertThat(opened).hasSize(2).allMatch(url -> url.endsWith("/northstar/catalog"));
        assertThat(page.locator("#demo-results")).containsText("The saved query includes the new city field");
        page.evaluate("() => QueryStudioDemo.run({speed:0.03, ids:['draft']})");
        assertThat(failures(results())).isEmpty();
        assertThat(page.locator("#demo-results")).containsText("Cancel keeps the entire draft");
        assertThat(page.evaluate("localStorage.getItem('qs.connection')")).isEqualTo("northstar");
        fromFile("changeConnection");
        assertThat(page.locator("#startCard")).isVisible();
        assertThat(page.evaluate("localStorage.getItem('qs.connection')")).isNull();
    }

    @Test
    protected void d2_thePanelOpensFromTheTitleBar_choosesScenarios_asksForOne_minimisesAndCloses() {
        emptyDesign();
        assertThat(page.locator("header.title-bar #demoButton")).hasText("Run demo");
        page.locator("#demoButton").click();
        assertThat(panel().locator(".demo-list input:checked")).hasCount(SCENARIOS.size());
        assertThat(panel().locator(".demo-pick span")).hasText(SCENARIOS.size() + " scenarios");
        demoButton("none").click();
        assertThat(panel().locator(".demo-list input:checked")).hasCount(0);
        demoButton("run").click();
        assertThat(caption()).hasText("Tick at least one scenario.");
        assertThat(page.locator(".demo-shield")).hasCount(0);
        demoButton("all").click();
        assertThat(panel().locator(".demo-list input:checked")).hasCount(SCENARIOS.size());
        demoButton("min").click();
        assertThat(panel().locator(".demo-body")).isHidden();
        page.locator("#demoButton").click(); // opening it again shows it whole
        assertThat(panel().locator(".demo-body")).isVisible();
        demoButton("close").click();
        assertThat(panel()).hasCount(0);
    }

    @Test
    protected void d3_pauseHoldsTheDemoAndKeysOutsideThePanelDoNothing_stopEndsIt_andRunOrCloseWhileRunningDoNothing() {
        emptyDesign();
        page.locator("#demoButton").click();
        demoButton("run").click(); // at Normal speed
        assertThat(page.locator(".demo-shield")).hasCount(1);
        assertThat(page.locator(".demo-pointer .demo-bubble")).not().isEmpty();
        demoButton("pause").click();
        assertThat(demoButton("pause")).hasText("Resume");
        String said = caption().textContent();
        page.waitForTimeout(1500);
        assertThat(caption()).hasText(said); // nothing moves while paused
        page.evaluate("() => document.activeElement.blur()");
        page.keyboard().press("F4"); // the Property Sheet's key, outside the panel: the demo keeps the keyboard
        assertThat(page.locator("#propertySheet")).isHidden();
        demoButton("pause").focus();
        page.keyboard().press("Space"); // a key in the panel still works: Resume
        assertThat(demoButton("pause")).hasText("Pause");
        assertThat(demoButton("run")).isDisabled();
        Object again = page.evaluate("() => QueryStudioDemo.run().then(r => r.length)");
        assertThat(again).isEqualTo(1); // the run under way, not another
        demoButton("close").click();
        assertThat(panel()).isVisible(); // it reports into the panel, so the panel stays
        demoButton("stop").click();
        finished();
        assertThat(results().get(0).getAsJsonObject().get("error").getAsString()).isEqualTo("Stopped by you");
        assertThat(page.locator(".demo-results .sc").first()).containsText("(stopped)");
        assertThat(demoButton("run")).isEnabled();
        assertThat(demoButton("pause")).isDisabled();
        assertThat(page.locator(".demo-shield")).hasCount(0);
        assertThat(page.locator("#queryName")).hasText("Untitled query");
    }

    @Test
    protected void d4_theStartScreenHasNoDemoLinkAndIsRestoredAfterAProgrammaticRun() {
        signIn();
        assertThat(page.locator("#startCard [data-open-demo]")).hasCount(0);
        page.evaluate("() => QueryStudioDemo.run({speed:0.03, ids:['table']})");
        finished();
        assertThat(failures(results())).isEmpty();
        assertThat(page.locator("#startCard")).isVisible();
        assertThat(page.evaluate("() => localStorage.getItem('qs.connection')")).isNull();
    }

    @Test
    protected void d5_withoutTheNorthstarSample_theDemoSaysSoAndDoesNotStart() {
        answer("**/api/connections", 200, "[]");
        signIn();
        page.evaluate("() => QueryStudioDemo.open()");
        demoButton("run").click();
        assertThat(caption()).hasText("The demo runs on the Northstar sample database, and this server has no connection to it for you.");
        assertThat(page.locator(".demo-shield")).hasCount(0);
    }

    @Test
    protected void d6_whileAQueryRuns_theDemoWaitsForIt() {
        emptyDesign();
        addTable("Customers");
        addField("Customers", "name");
        hold("/runs");
        page.locator("#runQuery").click();
        waitUntilHeld();
        page.locator("#demoButton").click();
        demoButton("run").click();
        assertThat(caption()).hasText("Wait for your query to finish running, then run the demo.");
        assertThat(page.locator(".demo-shield")).hasCount(0);
        release();
        assertThat(page.locator("#resultCount")).hasText("12");
    }

    @Test
    protected void d7_aStepThatFails_endsItsScenarioWithTheReason_checksShowWhatFailed_andAQueryItSavedIsDeleted() {
        emptyDesign();
        Object failed = page.evaluate("""
                () => QueryStudioDemo.run({speed: 0.03, ids: ['leaves', 'stuck'], scenarios: [
                  {id: 'leaves', title: 'Saves a query, then fails', run: async ({check, click, dblclick, type, until}) => {
                    check('A check that is false', () => false);
                    check('A check that throws', () => { throw new Error('Boom'); });
                    await click('#addTable', 'Add Tables');
                    await dblclick(() => document.querySelector("#pickList input[data-pick='Customers']")?.closest('.pick'), 'Customers');
                    await dblclick(() => document.querySelector(".table-card[data-alias='Customers'] .table-field[data-field='name']"), 'name');
                    await click('#saveQuery', 'Save');
                    await type('#saveName', 'Left behind (demo)', 'Query name');
                    await click('#confirmSave', 'Save');
                    await until(() => /Left behind/.test(document.getElementById('savedQueries').textContent), 'the saved query');
                    await click('#nothingHere', 'Nothing here');
                  }},
                  {id: 'stuck', title: 'Waits for what never comes', run: async ({until}) => { await until(() => false, 'what never comes', 200); }}
                ]}).then(r => r.map(s => s.error))""");
        assertThat(failed).isEqualTo(List.of("Step failed: Couldn't find Nothing here", "Step failed: Timed out waiting for what never comes"));
        assertThat(page.locator(".demo-results .fail")).containsText(new String[]{"✗ A check that is false", "✗ A check that throws (Boom)"});
        assertThat(page.locator(".demo-results .sum")).hasClass(java.util.regex.Pattern.compile("\\bfail\\b"));
        assertThat(savedNames()).doesNotContain("Left behind (demo)");
        assertThat(page.locator("#savedQueries")).not().containsText("Left behind");
    }

    @Test
    protected void d8_resultsStayOnScreenLongEnoughToRead_withTheCaptionSayingWhatTheyAre() {
        emptyDesign();
        page.locator("#demoButton").click();
        demoButton("none").click();
        panel().locator(".demo-list input[value='criteria']").check();
        demoButton("run").click(); // at Normal speed
        Locator rows = page.locator("#resultsView tbody tr");
        assertThat(rows).hasCount(12, new LocatorAssertions.HasCountOptions().setTimeout(60_000));
        page.waitForTimeout(2500);
        assertThat(rows).hasCount(12); // still there to be read
        assertThat(caption()).hasText("The 12 completed orders, in Datasheet view.");
        finished();
        assertThat(failures(results())).isEmpty();
    }

    @Test
    protected void d23_editsThatTheServerAnswersSlowlyDoNotFailAnyStep() {
        emptyDesign();
        // Once the server has compiled this design, it answers with the SQL of one edit before it answers the next edit.
        page.evaluate("() => QueryStudioDemo.run({speed: 0.03, ids: ['fields']})");
        assertThat(failures(results())).isEmpty();
        page.evaluate("""
                () => { const send = window.fetch; window.fetch = async (path, options) => {
                  const reply = await send(path, options);
                  if (/\\/(edits|choices)$/.test(path)) await new Promise(r => setTimeout(r, 250));
                  return reply;
                }; }""");
        var editing = new ArrayList<>(RUNNING);
        editing.addAll(List.of("fields", "sql", "keyboard", "workspace"));
        page.evaluate("ids => QueryStudioDemo.run({speed: 0.03, ids})", editing);
        assertThat(results().size()).isEqualTo(editing.size());
        assertThat(failures(results())).isEmpty();
    }

    /** The scenarios that build a query in the designer and run it. */
    static final List<String> RUNNING = List.of("criteria", "top", "totals", "crosstab", "headings", "parameters", "calculated",
            "import", "expression", "joins", "grid", "properties", "builder", "typed", "union", "sources");

    @Test
    protected void d9_everyQueryTheDemoBuildsIsShownInSqlViewBeforeItRuns_checkedAndPressedRunFromThere() {
        emptyDesign();
        // What the query window shows each time Run is pressed, and each run the server is asked for.
        page.evaluate("""
                () => { window.runPressed = []; document.addEventListener('click', e => {
                  if (!e.target.closest('#runQuery')) return;
                  const view = ['designView', 'sqlView', 'datasheetView'].find(id => !document.getElementById(id).hidden);
                  window.runPressed.push({view, sql: document.getElementById('sqlCode').textContent});
                }, true); }""");
        List<String> runs = new ArrayList<>();
        page.onRequest(r -> { if (r.method().equals("POST") && r.url().endsWith("/runs")) runs.add(r.url()); });
        page.evaluate("ids => QueryStudioDemo.run({speed: 0.03, ids})", RUNNING);

        JsonArray results = results();
        assertThat(results.size()).isEqualTo(RUNNING.size());
        assertThat(failures(results)).isEmpty();
        for (JsonElement r : results) { // each checked the SQL it showed
            assertThat(r.getAsJsonObject().getAsJsonArray("checks"))
                    .as(r.getAsJsonObject().get("title").getAsString())
                    .anyMatch(c -> c.getAsJsonObject().get("label").getAsString().startsWith("SQL view shows "));
        }
        @SuppressWarnings("unchecked")
        List<java.util.Map<String, String>> pressed = (List<java.util.Map<String, String>>) page.evaluate("() => window.runPressed");
        assertThat(pressed).hasSize(RUNNING.size());
        assertThat(pressed).allSatisfy(p -> {
            assertThat(p.get("view")).isEqualTo("sqlView");
            assertThat(p.get("sql")).startsWith("SELECT"); // the query's SQL, not SQL view's hint for an empty design
        });
        assertThat(runs).hasSize(RUNNING.size()); // one run each, and none but those pressed in SQL view
    }
}
