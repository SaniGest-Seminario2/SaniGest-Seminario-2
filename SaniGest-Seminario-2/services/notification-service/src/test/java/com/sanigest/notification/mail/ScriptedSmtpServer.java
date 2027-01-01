package com.sanigest.notification.mail;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Minimal, scripted SMTP server ONLY for tests, on loopback: it reproduces responses Mailpit does not emit
 * (4xx/5xx, missing greeting, response lost after DATA) to verify the classification with real Jakarta Mail
 * exceptions. It forwards nothing.
 */
final class ScriptedSmtpServer implements AutoCloseable {

    enum Script { ACCEPT, SILENT_GREETING, REJECT_RCPT_451, REJECT_RCPT_550, REJECT_DATA_452, REJECT_DATA_554, HANG_AFTER_DATA }

    private final Script script;
    private final ServerSocket server;
    private final Thread thread;
    final AtomicInteger connections = new AtomicInteger();
    final List<String> recipients = new CopyOnWriteArrayList<>();
    final List<String> messages = new CopyOnWriteArrayList<>();

    ScriptedSmtpServer(Script script) throws IOException {
        this.script = script;
        this.server = new ServerSocket(0, 10, InetAddress.getLoopbackAddress());
        this.thread = new Thread(this::serve, "scripted-smtp");
        thread.setDaemon(true);
        thread.start();
    }

    int port() {
        return server.getLocalPort();
    }

    /** Local port without a listening server (connection refused). */
    static int closedPort() throws IOException {
        try (var serverSocket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            return serverSocket.getLocalPort();
        }
    }

    private void serve() {
        while (!server.isClosed()) {
            try (Socket socket = server.accept()) {
                connections.incrementAndGet();
                socket.setSoTimeout(15_000);
                handle(socket);
            } catch (IOException exception) {
                // the server or the client closed
            }
        }
    }

    private void handle(Socket socket) throws IOException {
        var input = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.ISO_8859_1));
        OutputStream out = socket.getOutputStream();
        if (script == Script.SILENT_GREETING) {
            hold(input);
            return;
        }
        reply(out, "220 scripted.local ESMTP");
        String line;
        while ((line = input.readLine()) != null) {
            String command = line.toUpperCase(Locale.ROOT);
            if (command.startsWith("EHLO") || command.startsWith("HELO")) {
                reply(out, "250 scripted.local");
            } else if (command.startsWith("MAIL FROM")) {
                reply(out, "250 2.1.0 Ok");
            } else if (command.startsWith("RCPT TO")) {
                recipients.add(line.substring(8).strip());
                reply(out, switch (script) {
                    case REJECT_RCPT_451 -> "451 4.3.0 Try again later";
                    case REJECT_RCPT_550 -> "550 5.1.1 Mailbox unavailable";
                    default -> "250 2.1.5 Ok";
                });
            } else if (command.equals("DATA")) {
                reply(out, "354 End data with <CR><LF>.<CR><LF>");
                var data = new StringBuilder();
                String dataLine;
                while ((dataLine = input.readLine()) != null && !dataLine.equals(".")) {
                    data.append(dataLine).append('\n');
                }
                messages.add(data.toString());
                switch (script) {
                    case HANG_AFTER_DATA -> {
                        hold(input);
                        return;
                    }
                    case REJECT_DATA_452 -> reply(out, "452 4.3.1 Insufficient system storage");
                    case REJECT_DATA_554 -> reply(out, "554 5.7.1 Message rejected");
                    default -> reply(out, "250 2.0.0 Ok: queued");
                }
            } else if (command.startsWith("RSET") || command.startsWith("NOOP")) {
                reply(out, "250 2.0.0 Ok");
            } else if (command.startsWith("QUIT")) {
                reply(out, "221 2.0.0 Bye");
                return;
            } else {
                reply(out, "502 5.5.2 Command not recognized");
            }
        }
    }

    /** It does not respond: it waits for the client to close by timeout. */
    private static void hold(BufferedReader input) {
        try {
            while (input.read() >= 0) {
                // discard
            }
        } catch (IOException exception) {
            // the client closed
        }
    }

    private static void reply(OutputStream out, String line) throws IOException {
        out.write((line + "\r\n").getBytes(StandardCharsets.US_ASCII));
        out.flush();
    }

    @Override
    public void close() throws IOException {
        server.close();
    }
}
