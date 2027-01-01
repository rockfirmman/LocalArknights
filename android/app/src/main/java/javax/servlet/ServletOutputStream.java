package javax.servlet;

import java.io.IOException;
import java.io.OutputStream;

public abstract class ServletOutputStream extends OutputStream {
    protected ServletOutputStream() {
    }

    public abstract boolean isReady();

    @Override
    public abstract void write(int b) throws IOException;
}
