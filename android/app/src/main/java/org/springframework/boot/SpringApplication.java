package org.springframework.boot;

/** Android 端不提供 Spring 容器；保留签名仅为让共享源码（ArknightsApplication.main）编译通过。 */
public class SpringApplication {
    public SpringApplication(Class<?>... primarySources) {
    }

    public static void run(Class<?> primarySource, String... args) {
        run(new Class<?>[]{primarySource}, args);
    }

    public static void run(Class<?>[] primarySources, String[] args) {
        throw new UnsupportedOperationException(
                "Spring Boot 容器在 Android 运行时不可用：请使用 com.hypergryph.arknights.server.ServerBootstrap 启动");
    }

    public void setBannerMode(Banner.Mode bannerMode) {
    }

    public void run(String... args) {
        throw new UnsupportedOperationException(
                "Spring Boot 容器在 Android 运行时不可用：请使用 com.hypergryph.arknights.server.ServerBootstrap 启动");
    }
}
