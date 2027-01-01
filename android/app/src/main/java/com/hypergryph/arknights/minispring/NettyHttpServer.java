package com.hypergryph.arknights.minispring;

import io.netty.bootstrap.ServerBootstrap;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.Channel;
import io.netty.channel.ChannelFutureListener;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInitializer;
import io.netty.channel.ChannelOption;
import io.netty.channel.EventLoopGroup;
import io.netty.channel.SimpleChannelInboundHandler;
import io.netty.channel.group.ChannelGroup;
import io.netty.channel.group.DefaultChannelGroup;
import io.netty.channel.nio.NioEventLoopGroup;
import io.netty.channel.socket.SocketChannel;
import io.netty.channel.socket.nio.NioServerSocketChannel;
import io.netty.handler.codec.http.DefaultFullHttpResponse;
import io.netty.handler.codec.http.FullHttpRequest;
import io.netty.handler.codec.http.FullHttpResponse;
import io.netty.handler.codec.http.HttpHeaderNames;
import io.netty.handler.codec.http.HttpHeaderValues;
import io.netty.handler.codec.http.HttpObjectAggregator;
import io.netty.handler.codec.http.HttpResponseStatus;
import io.netty.handler.codec.http.HttpServerCodec;
import io.netty.handler.codec.http.HttpUtil;
import io.netty.handler.codec.http.HttpVersion;
import io.netty.util.concurrent.GlobalEventExecutor;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 内嵌 HTTP 服务器（Netty，替代桌面端的 Tomcat）：
 * 监听配置里的 http / https 两个明文端口，请求聚合后交给独立线程池执行 MiniSpring 分发。
 */
public final class NettyHttpServer implements AutoCloseable {

    private static final Logger LOGGER = LogManager.getLogger(NettyHttpServer.class);

    /** 请求体聚合上限（账号存档 JSON 数 MB；留足余量）。 */
    public static final int MAX_CONTENT_LENGTH = 128 * 1024 * 1024;

    private final MiniSpring miniSpring;
    private final EventLoopGroup boss;
    private final EventLoopGroup worker;
    private final ExecutorService executor;
    private final ChannelGroup serverChannels = new DefaultChannelGroup(GlobalEventExecutor.INSTANCE);
    private final List<Integer> boundPorts = new ArrayList<>();
    private volatile boolean closed;

    public NettyHttpServer(MiniSpring miniSpring) {
        this.miniSpring = miniSpring;
        this.boss = new NioEventLoopGroup(1, threadFactory("la-http-boss"));
        this.worker = new NioEventLoopGroup(0, threadFactory("la-http-io"));
        AtomicInteger n = new AtomicInteger();
        this.executor = Executors.newFixedThreadPool(24, r -> {
            Thread t = new Thread(r, "la-http-exec-" + n.incrementAndGet());
            t.setDaemon(true);
            return t;
        });
    }

    private static ThreadFactory threadFactory(String prefix) {
        AtomicInteger n = new AtomicInteger();
        return r -> {
            Thread t = new Thread(r, prefix + "-" + n.incrementAndGet());
            t.setDaemon(true);
            return t;
        };
    }

    public List<Integer> getBoundPorts() {
        return boundPorts;
    }

    public void start(int port) throws Exception {
        if (closed) {
            throw new IllegalStateException("server closed");
        }
        ServerBootstrap b = new ServerBootstrap();
        b.group(boss, worker)
                .channel(NioServerSocketChannel.class)
                .option(ChannelOption.SO_BACKLOG, 256)
                .option(ChannelOption.SO_REUSEADDR, true)
                .childOption(ChannelOption.TCP_NODELAY, true)
                .childOption(ChannelOption.SO_KEEPALIVE, true)
                .childHandler(new ChannelInitializer<SocketChannel>() {
                    @Override
                    protected void initChannel(SocketChannel ch) {
                        ch.pipeline()
                                .addLast("http-codec", new HttpServerCodec(65536, 65536, 65536))
                                .addLast("http-aggregator", new HttpObjectAggregator(MAX_CONTENT_LENGTH))
                                .addLast("http-handler", new ShimHttpHandler(miniSpring, executor));
                    }
                });
        Channel ch = b.bind(port).sync().channel();
        serverChannels.add(ch);
        boundPorts.add(port);
        LOGGER.info("[http] listening on 0.0.0.0:{}", port);
    }

    @Override
    public void close() {
        if (closed) {
            return;
        }
        closed = true;
        try {
            serverChannels.close().await(2, TimeUnit.SECONDS);
        } catch (Exception ignore) {
        }
        executor.shutdownNow();
        boss.shutdownGracefully(0, 1, TimeUnit.SECONDS);
        worker.shutdownGracefully(0, 1, TimeUnit.SECONDS);
    }

    /** 每个连接一个实例：在 IO 线程上把请求完整拷贝出来，再丢给业务线程池同步分发。 */
    private static final class ShimHttpHandler extends SimpleChannelInboundHandler<FullHttpRequest> {
        private final MiniSpring miniSpring;
        private final ExecutorService executor;

        ShimHttpHandler(MiniSpring miniSpring, ExecutorService executor) {
            this.miniSpring = miniSpring;
            this.executor = executor;
        }

        @Override
        protected void channelRead0(ChannelHandlerContext ctx, FullHttpRequest req) {
            if (!req.decoderResult().isSuccess()) {
                sendSimple(ctx, HttpResponseStatus.BAD_REQUEST, "text/plain;charset=UTF-8", "bad request".getBytes());
                return;
            }
            // 在 IO 线程内完成拷贝（FullHttpRequest 离开本方法即释放）
            final String method = req.method().name();
            final String uri = req.uri();
            final Map<String, List<String>> headers = new LinkedHashMap<>();
            for (Map.Entry<String, String> e : req.headers()) {
                headers.computeIfAbsent(e.getKey(), k -> new ArrayList<>()).add(e.getValue());
            }
            ByteBuf content = req.content();
            final byte[] body = new byte[content.readableBytes()];
            content.getBytes(content.readerIndex(), body);
            final boolean keepAlive = HttpUtil.isKeepAlive(req);
            InetSocketAddress remote = ctx.channel().remoteAddress() instanceof InetSocketAddress
                    ? (InetSocketAddress) ctx.channel().remoteAddress() : null;
            InetSocketAddress local = ctx.channel().localAddress() instanceof InetSocketAddress
                    ? (InetSocketAddress) ctx.channel().localAddress() : null;
            final String remoteAddr = remote == null || remote.getAddress() == null ? null : remote.getAddress().getHostAddress();
            final int remotePort = remote == null ? 0 : remote.getPort();
            final String localAddr = local == null || local.getAddress() == null ? null : local.getAddress().getHostAddress();
            final int localPort = local == null ? 0 : local.getPort();

            Runnable task = () -> {
                RawHttpServletRequest shimReq;
                RawHttpServletResponse shimResp = new RawHttpServletResponse();
                try {
                    shimReq = new RawHttpServletRequest(method, uri, headers, body, remoteAddr, remotePort, localAddr, localPort);
                    shimResp.setKeepAlive(keepAlive);
                    miniSpring.handle(shimReq, shimResp);
                } catch (Throwable t) {
                    LOGGER.error("[http] 处理 {} {} 异常: {}", method, uri, t.toString(), t);
                    shimResp = null;
                    sendError(ctx, 500, "Internal Server Error");
                    return;
                }
                try {
                    sendResponse(ctx, shimResp, keepAlive);
                } catch (Throwable t) {
                    LOGGER.error("[http] 写回 {} {} 响应异常: {}", method, uri, t.toString(), t);
                    sendError(ctx, 500, "Internal Server Error");
                }
            };
            try {
                executor.execute(task);
            } catch (Exception rejected) {
                sendError(ctx, 503, "Service Unavailable");
            }
        }

        private static void sendResponse(ChannelHandlerContext ctx, RawHttpServletResponse resp, boolean keepAlive) {
            byte[] body = resp.getBodyBytes();
            FullHttpResponse response = new DefaultFullHttpResponse(
                    HttpVersion.HTTP_1_1, statusOf(resp.getStatus()), Unpooled.wrappedBuffer(body));
            for (Map.Entry<String, List<String>> e : resp.getHeadersMap().entrySet()) {
                if (e.getKey() == null || "Content-Length".equalsIgnoreCase(e.getKey())) {
                    continue; // Content-Length 以实际 body 长度为准
                }
                if (e.getValue() == null) {
                    continue;
                }
                for (String v : e.getValue()) {
                    if (v != null) {
                        response.headers().add(e.getKey(), v);
                    }
                }
            }
            HttpUtil.setContentLength(response, body.length);
            if (keepAlive) {
                response.headers().set(HttpHeaderNames.CONNECTION, HttpHeaderValues.KEEP_ALIVE);
                ctx.writeAndFlush(response);
            } else {
                ctx.writeAndFlush(response).addListener(ChannelFutureListener.CLOSE);
            }
        }

        private static HttpResponseStatus statusOf(int code) {
            try {
                return HttpResponseStatus.valueOf(code);
            } catch (Exception e) {
                return new HttpResponseStatus(code, "");
            }
        }

        private static void sendSimple(ChannelHandlerContext ctx, HttpResponseStatus status, String contentType, byte[] body) {
            FullHttpResponse response = new DefaultFullHttpResponse(HttpVersion.HTTP_1_1, status, Unpooled.wrappedBuffer(body));
            response.headers().set(HttpHeaderNames.CONTENT_TYPE, contentType);
            HttpUtil.setContentLength(response, body.length);
            ctx.writeAndFlush(response).addListener(ChannelFutureListener.CLOSE);
        }

        private static void sendError(ChannelHandlerContext ctx, int code, String reason) {
            String json = "{\"statusCode\":" + code + ",\"error\":\"" + reason + "\",\"message\":\"internal error\"}";
            sendSimple(ctx, statusOf(code), "application/json;charset=UTF-8", json.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }

        @Override
        public void exceptionCaught(ChannelHandlerContext ctx, Throwable cause) {
            String msg = cause == null ? "" : String.valueOf(cause.getMessage());
            if (!msg.contains("Connection reset")) {
                LOGGER.debug("[http] channel 异常: {}", String.valueOf(cause));
            }
            ctx.close();
        }
    }
}
