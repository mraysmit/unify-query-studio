package com.unify.querystudio.server.http;

import com.unify.querystudio.server.application.Problem;
import com.unify.querystudio.server.application.connections.DatabaseUnavailable;
import com.unify.querystudio.server.application.design.DiagnosticJson;
import com.unify.querystudio.server.application.library.QueryData;
import com.unify.querystudio.server.application.library.QueryData.QueryView;
import com.unify.querystudio.server.application.preview.PreviewService;
import com.unify.querystudio.server.application.queries.SavedQueries;
import com.unify.querystudio.server.application.workspace.Editors;
import com.unify.querystudio.server.http.Contract.Code;
import com.unify.querystudio.server.http.Contract.Diagnostic;
import com.unify.querystudio.server.http.Contract.Failure;
import com.unify.querystudio.server.http.Contract.Newer;
import io.vertx.ext.web.RoutingContext;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import jakarta.ws.rs.WebApplicationException;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import org.jboss.logging.Logger;
import org.jboss.resteasy.reactive.server.ServerExceptionMapper;
import tools.jackson.databind.exc.MismatchedInputException;

import java.util.List;

import static com.unify.querystudio.server.http.Contract.Code.*;

/** Answers every refusal and failure with the one error body, and logs it under the request's ID. */
@Singleton
public class Errors {
    private static final Logger LOG = Logger.getLogger(Errors.class);

    @Inject RoutingContext context;

    Response of(Code code, String message) {
        return of(code, code.status, message, List.of(), null, null, null);
    }

    /** @param cause logged and never sent: driver messages can carry file paths and host names */
    private Response of(Code code, int status, String message, List<DiagnosticJson> diagnostics, String parameter,
                        QueryView current, Throwable cause) {
        LOG.logf(status >= 500 ? Logger.Level.WARN : Logger.Level.INFO, cause, "%s %s refused: %s %s",
                context.request().method(), context.normalizedPath(), status, code);
        return Response.status(status).type(MediaType.APPLICATION_JSON_TYPE).entity(new Failure(code, message, RequestIds.of(context),
                diagnostics.stream().map(Diagnostic::of).toList(), code.retryable, parameter, Contract.map(current, Newer::of))).build();
    }

    Response of(PreviewService.Result run) {
        Code code = switch (run.outcome()) {
            case INVALID -> INVALID_SQL;
            case ALREADY_RUNNING -> ALREADY_RUNNING;
            case BUSY -> BUSY;
            case CANCELLED -> CANCELLED;
            case TIMED_OUT -> TIMED_OUT;
            case FAILED -> QUERY_FAILED;
            case COMPLETED -> throw new IllegalArgumentException("The run completed");
        };
        return of(code, code.status, run.message(), run.diagnostics(), run.parameter(), null, null);
    }

    @ServerExceptionMapper
    public Response refused(Problem e) {
        return of(switch (e.reason) {
            case INVALID_INPUT -> INVALID_INPUT;
            case NOT_FOUND -> NOT_FOUND;
            case FORBIDDEN -> FORBIDDEN;
            case CONFLICT -> CONFLICT;
        }, e.getMessage());
    }

    @ServerExceptionMapper
    public Response missing(SavedQueries.Missing e) {
        return of(NOT_FOUND, "Query unavailable.");
    }

    @ServerExceptionMapper
    public Response invalid(SavedQueries.Invalid e) {
        return of(INVALID_INPUT, e.getMessage());
    }

    @ServerExceptionMapper
    public Response invalidSql(SavedQueries.InvalidSql e) {
        return of(INVALID_SQL, INVALID_SQL.status, e.getMessage(), e.diagnostics, null, null, null);
    }

    @ServerExceptionMapper
    public Response invalidDesign(Editors.InvalidDesign e) {
        return of(INVALID_SQL, INVALID_SQL.status, e.getMessage(), e.diagnostics, null, null, null);
    }

    @ServerExceptionMapper
    public Response newer(Editors.VersionConflict e) {
        return of(VERSION_CONFLICT, VERSION_CONFLICT.status, "Someone saved a newer version since you opened this query.",
                List.of(), null, e.current, null);
    }

    @ServerExceptionMapper
    public Response reused(QueryData.Conflict e) {
        return of(CONFLICT, "The saved queries changed. Reload and try again.");
    }

    @ServerExceptionMapper
    public Response unreachable(DatabaseUnavailable e) {
        return of(DATABASE_UNAVAILABLE, DATABASE_UNAVAILABLE.status, "The database could not be reached.", List.of(), null, null, e);
    }

    @ServerExceptionMapper
    public Response unreadable(MismatchedInputException e) {
        return of(INVALID_INPUT, "The request body does not have the expected form.");
    }

    /** What the HTTP layer itself refuses: an ID or body it cannot read, a wrong method or content type. */
    @ServerExceptionMapper
    public Response transport(WebApplicationException e) {
        int status = e.getResponse().getStatus();
        if (status < 400) return e.getResponse();
        if (status >= 500) return unexpected(e);
        return status == NOT_FOUND.status ? of(NOT_FOUND, "Not found.")
                : of(INVALID_INPUT, status, "The request could not be read.", List.of(), null, null, null);
    }

    @ServerExceptionMapper
    public Response unexpected(Throwable e) {
        return of(INTERNAL, INTERNAL.status, "Something went wrong. Try again, and quote the request ID if it continues.",
                List.of(), null, null, e);
    }
}
