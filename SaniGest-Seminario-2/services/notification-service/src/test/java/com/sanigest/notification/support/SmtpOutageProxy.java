package com.sanigest.notification.support;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Local TCP proxy (127.0.0.1) to the test's Mailpit SMTP, to simulate it going down and recovering without stopping the
 * container. With {@link #down()} it accepts and closes each connection immediately: the SMTP client fails when reading
 * the greeting, before transmitting anything (connection phase). It never forwards to a target other than the given one.
 */
public final class SmtpOutageProxy implements AutoCloseable {

    private final ServerSocket server;
    private final String targetHost;
    private final int targetPort;
    private final ExecutorService pool = Executors.newCachedThreadPool(runnable -> {
        Thread thread = new Thread(runnable, "smtp-outage-proxy");
        thread.setDaemon(true);
        return thread;
    });
    private volatile boolean up = true;

    public SmtpOutageProxy(String targetHost, int targetPort) throws IOException {
        this.server = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
        this.targetHost = targetHost;
        this.targetPort = targetPort;
        pool.execute(this::acceptLoop);
    }

    public int port() {
        return server.getLocalPort();
    }

    public void down() {
        up = false;
    }

    public void up() {
        up = true;
    }

    private void acceptLoop() {
        while (!server.isClosed()) {
            try {
                Socket client = server.accept();
                if (!up) {
                    client.close();
                    continue;
                }
                Socket target = new Socket(targetHost, targetPort);
                pool.execute(() -> pump(client, target));
                pool.execute(() -> pump(target, client));
            } catch (IOException exception) {
                // server closed or connection failed: the client will see it as a connection failure
            }
        }
    }

    private static void pump(Socket from, Socket to) {
        try (InputStream input = from.getInputStream(); OutputStream out = to.getOutputStream()) {
            input.transferTo(out);
        } catch (IOException exception) {
            // end of the connection
        } finally {
            closeQuietly(from);
            closeQuietly(to);
        }
    }

    private static void closeQuietly(Socket socket) {
        try {
            socket.close();
        } catch (IOException exception) {
            // already closed
        }
    }

    @Override
    public void close() throws IOException {
        server.close();
        pool.shutdownNow();
    }
}
