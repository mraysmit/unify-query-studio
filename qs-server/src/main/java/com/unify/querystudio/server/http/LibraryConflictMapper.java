package com.unify.querystudio.server.http;

import com.unify.querystudio.server.application.library.QueryLibrary;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.ext.ExceptionMapper;
import jakarta.ws.rs.ext.Provider;

@Provider
public class LibraryConflictMapper implements ExceptionMapper<QueryLibrary.Conflict> {
    @Override
    public Response toResponse(QueryLibrary.Conflict exception) {
        return Response.status(409).build();
    }
}
