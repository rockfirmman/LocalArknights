package org.springframework.core.io;

import java.io.IOException;
import java.io.InputStream;

public interface Resource {
    boolean exists();

    InputStream getInputStream() throws IOException;

    String getFilename();

    String getDescription();

    default long contentLength() throws IOException {
        try (InputStream in = getInputStream()) {
            long n = 0;
            byte[] buf = new byte[8192];
            int r;
            while ((r = in.read(buf)) > 0) {
                n += r;
            }
            return n;
        }
    }
}
