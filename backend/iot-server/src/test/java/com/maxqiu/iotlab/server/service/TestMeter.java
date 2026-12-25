package com.maxqiu.iotlab.server.service;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import lombok.extern.slf4j.Slf4j;

/** 只支持示例电表用到的 FC03。每条 TCP 连接由独立线程处理，允许测试暴露重复建连。 */
@Slf4j
final class TestMeter implements AutoCloseable {
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
    private final Set<Socket> sockets = ConcurrentHashMap.newKeySet();
    private final AtomicReference<Throwable> error = new AtomicReference<>();
    private final AtomicBoolean interruptNext = new AtomicBoolean();
    private final CountDownLatch interrupted = new CountDownLatch(1);
    private ServerSocket listener;
    private int port;

    int start() throws IOException {
        ServerSocket server = new ServerSocket(port, 8, InetAddress.getByName("127.0.0.1"));
        listener = server;
        port = server.getLocalPort();
        executor.execute(() -> {
            try {
                while (!server.isClosed()) {
                    Socket socket = server.accept();
                    sockets.add(socket);
                    executor.execute(() -> serve(socket, server));
                }
            } catch (IOException exception) {
                if (!server.isClosed()) {
                    error.compareAndSet(null, exception);
                }
            }
        });
        return port;
    }

    void dropNextRead() {
        interruptNext.set(true);
    }

    void interruptNextRead() throws InterruptedException {
        dropNextRead();
        if (!interrupted.await(5, TimeUnit.SECONDS)) {
            throw new IllegalStateException("未等到自动采集请求");
        }
    }

    private void serve(Socket socket, ServerSocket server) {
        try (socket) {
            DataInputStream input = new DataInputStream(socket.getInputStream());
            DataOutputStream output = new DataOutputStream(socket.getOutputStream());
            while (!server.isClosed()) {
                int transaction = input.readUnsignedShort();
                if (input.readUnsignedShort() != 0 || input.readUnsignedShort() != 6
                        || input.readUnsignedByte() != 1 || input.readUnsignedByte() != 3) {
                    throw new IllegalArgumentException("预期 Unit ID 1 的 FC03 请求");
                }
                int address = input.readUnsignedShort();
                int quantity = input.readUnsignedShort();
                if (quantity < 1 || address + quantity > 2) {
                    throw new IllegalArgumentException("读取范围超出示例寄存器");
                }
                boolean drop = interruptNext.getAndSet(false);
                log.info("电表请求,{},{},{},{},{}", port, System.currentTimeMillis(), address, quantity, drop);
                if (drop) {
                    // 拒绝新连接，已收到的请求保持静默直到客户端超时并主动断开。
                    server.close();
                    interrupted.countDown();
                    socket.setSoTimeout(6000);
                    if (input.read() != -1) {
                        throw new IllegalStateException("超时前出现了并发请求");
                    }
                    return;
                }
                output.writeShort(transaction);
                output.writeShort(0);
                output.writeShort(3 + quantity * 2);
                output.writeByte(1);
                output.writeByte(3);
                output.writeByte(quantity * 2);
                for (int offset = 0; offset < quantity; offset++) {
                    output.writeShort(address + offset == 0 ? 2205 : 523);
                }
                output.flush();
            }
        } catch (EOFException ignored) {
            // 客户端正常结束长连接。
        } catch (Exception exception) {
            if (!socket.isClosed() || !server.isClosed() || exception instanceof IllegalStateException) {
                error.compareAndSet(null, exception);
            }
        } finally {
            sockets.remove(socket);
        }
    }

    @Override
    public void close() throws IOException {
        listener.close();
        for (Socket socket : sockets) {
            socket.close();
        }
        executor.shutdownNow();
        if (error.get() != null) {
            throw new IllegalStateException("模拟电表处理请求失败", error.get());
        }
    }
}
