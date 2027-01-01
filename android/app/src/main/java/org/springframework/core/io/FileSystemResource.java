package org.springframework.core.io;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;

public class FileSystemResource implements Resource {
    private final File file;

    public FileSystemResource(File file) {
        this.file = file;
    }

    public FileSystemResource(String path) {
        this.file = new File(path);
    }

    public FileSystemResource(Path path) {
        this.file = path.toFile();
    }

    public File getFile() {
        return file;
    }

    @Override
    public boolean exists() {
        return file != null && file.isFile();
    }

    @Override
    public InputStream getInputStream() throws IOException {
        return new FileInputStream(file);
    }

    @Override
    public String getFilename() {
        return file == null ? null : file.getName();
    }

    @Override
    public String getDescription() {
        return "file [" + file + "]";
    }
}
