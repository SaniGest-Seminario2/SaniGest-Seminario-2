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
 * Proxy TCP local (127.0.0.1) hacia el SMTP de Mailpit de la prueba, para simular su caída y su recuperación sin detener
 * el contenedor. Con {@link #down()} acepta y cierra cada conexión de inmediato: el cliente SMTP falla al leer el saludo,
 * antes de transmitir nada (fase de conexión). Nunca reenvía a otro destino que el indicado.
 */
public final class SmtpOutageProxy implements AutoCloseable {

    private final ServerSocket server;
    private final String targetHost;
    private final int targetPort;
    private final ExecutorService pool = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "smtp-outage-proxy");
        t.setDaemon(true);
        return t;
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
            } catch (IOException e) {
                // servidor cerrado o conexión fallida: el cliente lo verá como fallo de conexión
            }
        }
    }

    private static void pump(Socket from, Socket to) {
        try (InputStream in = from.getInputStream(); OutputStream out = to.getOutputStream()) {
            in.transferTo(out);
        } catch (IOException e) {
            // fin de la conexión
        } finally {
            closeQuietly(from);
            closeQuietly(to);
        }
    }

    private static void closeQuietly(Socket socket) {
        try {
            socket.close();
        } catch (IOException e) {
            // ya cerrado
        }
    }

    @Override
    public void close() throws IOException {
        server.close();
        pool.shutdownNow();
    }
}
