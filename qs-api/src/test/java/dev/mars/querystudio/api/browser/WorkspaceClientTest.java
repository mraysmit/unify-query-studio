package dev.mars.querystudio.api.browser;

import dev.mars.querystudio.api.NorthstarConnection;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.oidc.server.OidcWiremockTestResource;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** Exercise the shipped workspace client, HTTP adapter and authenticated server together. */
@QuarkusTest
@QuarkusTestResource(NorthstarConnection.class)
@QuarkusTestResource(OidcWiremockTestResource.class)
class WorkspaceClientTest extends BrowserTest {
    private String path;

    @Override
    String designerPath() {
        return path;
    }

    @ParameterizedTest
    @ValueSource(strings = {"/", "/unify.html"})
    void independentChangesSurviveReloadAndPreventPartialClose(String entry) {
        path = entry;
        signIn();
        String client = """
                const {createServer} = await import('/js/adapters/http.js')
                const {createEditor,createWorkspaceClient} = window.QueryStudioFile
                const uuid = () => crypto.randomUUID()
                let group
                const server = createServer(fetch, {}, (db,request) => {
                  group ??= createWorkspaceClient(db,request,uuid)
                  return createEditor(db,request,uuid,false,group)
                })
                const editor = () => server.editor('northstar',uuid)
                const checked = result => {
                  if (!result.ok) throw Error(result.status + ' ' + result.data.message)
                  return result.data
                }
                """;
        Object token = page.evaluate("async () => {" + client + """
                const first = editor(), second = editor(), third = editor()
                ;(await Promise.all([first.ensure(), second.ensure(), third.ensure()])).forEach(checked)
                checked(await first.edit({sql:'SELECT "city" FROM "Customers"'}))
                checked(await second.edit({pendingSql:'SELECT unfinished'}))
                checked(await first.send({action:'SAVE_AS',name:'Cities ' + uuid()}))
                return second.token()
                }""");
        reload();
        Object result = page.evaluate("async token => {" + client + """
                const second = editor()
                const {editors} = checked(await group.restore(token.split('/')[0]))
                if (!await second.resume(token)) throw Error('Cannot resume pending SQL')
                const closing = editors.map(({id,revision}) => ({id,revision}))
                const {unsaved,workspace} = checked(await group.close(closing))
                const confirmed = closing.map(e => ({...e,discard:e.id === second.current().id}))
                const closed = checked(await group.close(confirmed))
                return {saved: !!editors[0].queryId && !editors[0].dirty,
                  text: second.current().pendingSql.text,
                  onlySecond: unsaved.length === 1 && unsaved[0].id === second.current().id,
                  before: workspace.editors.length, after: closed.workspace.editors.length}
                }""", token);
        assertThat(result).isEqualTo(Map.of("saved", true, "text", "SELECT unfinished",
                "onlySecond", true, "before", 3, "after", 0));
    }
}
