package com.unify.querystudio.server.application.workspace;

import com.unify.querystudio.server.application.library.RequestScope;
import com.unify.querystudio.server.application.preview.PreviewService;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;

import java.util.Map;

/** Previews an open query as the server holds it. The caller supplies no SQL. */
@Singleton
public final class EditorRuns {
    /** @param revision the editor's revision that the caller wants to see the rows of */
    public record Run(String runId, long revision, Map<String, Object> parameterValues) {}

    private final Editors editors;
    private final PreviewService previews;

    @Inject
    public EditorRuns(Editors editors, PreviewService previews) {
        this.editors = editors;
        this.previews = previews;
    }

    public PreviewService.Result run(RequestScope scope, Editors.Address at, Run run) {
        var query = editors.executable(scope, at, run.revision());
        return previews.run(query.connectionId(), new PreviewService.RunRequest(run.runId(), query.sql(), null, null,
                PreviewService.PREVIEW_ROWS, run.parameterValues(), query.parameterTypes()), scope, at.editor());
    }
}
