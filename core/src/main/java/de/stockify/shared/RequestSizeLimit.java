package de.stockify.shared;

import com.fasterxml.jackson.core.JsonProcessingException;
import jakarta.ws.rs.WebApplicationException;
import jakarta.ws.rs.container.ResourceInfo;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.ext.Provider;
import jakarta.ws.rs.ext.ReaderInterceptor;
import jakarta.ws.rs.ext.ReaderInterceptorContext;
import java.io.FilterInputStream;
import java.io.IOException;

/** Keep the regular API limit when the HTTP server admits larger admin data uploads. */
@Provider
public class RequestSizeLimit implements ReaderInterceptor {
    private static final long DEFAULT_LIMIT = 20L * 1024 * 1024;
    @Context ResourceInfo resource;

    @Override
    public Object aroundReadFrom(ReaderInterceptorContext context) throws IOException {
        if (resource.getResourceMethod().isAnnotationPresent(AdminFileUpload.class))
            return context.proceed();
        String length = context.getHeaders().getFirst("Content-Length");
        if (length != null && Long.parseLong(length) > DEFAULT_LIMIT) throw new WebApplicationException(413);
        context.setInputStream(new FilterInputStream(context.getInputStream()) {
            long remaining = DEFAULT_LIMIT;
            private void count(long n) {
                if (n > 0 && (remaining -= n) < 0) throw new WebApplicationException(413);
            }
            public int read() throws IOException {
                int value = super.read();
                if (value >= 0) count(1);
                return value;
            }
            public int read(byte[] b, int off, int len) throws IOException {
                int n = super.read(b, off, len);
                count(n);
                return n;
            }
            public long skip(long n) throws IOException {
                long skipped = super.skip(n);
                count(skipped);
                return skipped;
            }
        });
        try {
            return context.proceed();
        } catch (JsonProcessingException malformed) {
            // Jackson diagnostics may contain credentials or other input values.
            throw ApiProblem.badRequest("Invalid JSON or field type.");
        }
    }
}
