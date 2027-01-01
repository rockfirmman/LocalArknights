package org.springframework.core.io;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;

/**
 * 类路径资源。桌面端从 classpath 读取；Android 端由
 * {@link com.hypergryph.arknights.compat.ClassPathResources} 注入 assets 读取器
 * （例如 gm/index.html 打在 APK assets 里）。
 */
public class ClassPathResource implements Resource {

    /** 由平台方注入的资源打开器：path 为相对 classpath 根的路径（如 "gm/index.html"）。 */
    public interface Opener {
        InputStream open(String path) throws IOException;
    }

    private static volatile Opener opener;

    public static void setOpener(Opener o) {
        opener = o;
    }

    private final String path;

    public ClassPathResource(String path) {
        String p = path;
        while (p.startsWith("/")) {
            p = p.substring(1);
        }
        this.path = p;
    }

    private InputStream open() throws IOException {
        Opener o = opener;
        if (o != null) {
            InputStream in = o.open(path);
            if (in != null) {
                return in;
            }
        }
        // 回退：从 classpath（JAR/APK 根）读取
        ClassLoader cl = Thread.currentThread().getContextClassLoader();
        if (cl == null) {
            cl = ClassPathResource.class.getClassLoader();
        }
        InputStream in = cl == null ? null : cl.getResourceAsStream(path);
        if (in == null) {
            in = ClassPathResource.class.getResourceAsStream("/" + path);
        }
        if (in == null) {
            // 再回退到工作目录下的同名文件
            File f = new File(System.getProperty("user.dir", "."), path);
            if (f.isFile()) {
                in = new FileInputStream(f);
            }
        }
        if (in == null) {
            throw new IOException("class path resource [" + path + "] cannot be opened");
        }
        return in;
    }

    @Override
    public boolean exists() {
        try (InputStream in = open()) {
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    @Override
    public InputStream getInputStream() throws IOException {
        return open();
    }

    @Override
    public String getFilename() {
        int i = path.lastIndexOf('/');
        return i >= 0 ? path.substring(i + 1) : path;
    }

    @Override
    public String getDescription() {
        return "class path resource [" + path + "]";
    }
}
