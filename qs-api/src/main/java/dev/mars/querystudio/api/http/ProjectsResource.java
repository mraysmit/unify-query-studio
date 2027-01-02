package dev.mars.querystudio.api.http;

import dev.mars.querystudio.server.application.library.QueryData.QueryView;
import dev.mars.querystudio.server.application.queries.ProjectFiles;
import dev.mars.querystudio.server.application.queries.ProjectFiles.Document;
import dev.mars.querystudio.server.application.queries.ProjectFiles.Header;
import jakarta.inject.Inject;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;

/** V1 file transfers. A version fits one ordinary request, independently of the size of its history. */
@Path("/api/v1/projects")
public class ProjectsResource {
    @Inject LibraryRequest request;
    @Inject ProjectFiles files;

    @POST
    @Path("versions/{position}")
    public void stage(@PathParam("position") int position, QueryView version) {
        files.stage(request.scope(), position, version);
    }

    @POST
    @Path("publish/{count}")
    public void publish(@PathParam("count") int count, Header header) {
        files.publish(request.scope(), header, count);
    }

    @POST
    @Path("export")
    public Document export(Header header) {
        return files.snapshot(request.scope(), header);
    }
}
