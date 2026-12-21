package vn.edu.course.helloworld;

import org.json.JSONArray;
import org.json.JSONObject;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Loopback-only REST double. No production login, database, email or remote backend. */
final class CollaborationDialogFixture implements AutoCloseable {
    private final ServerSocket server = new ServerSocket(38888, 20, InetAddress.getByName("127.0.0.1"));
    private final ExecutorService threads = Executors.newCachedThreadPool();
    final Map<String, AtomicInteger> writes = new ConcurrentHashMap<>();
    long owner = 7;
    private boolean listed = true;
    private JSONObject poll, task;
    private int vote = 0;
    CollaborationDialogFixture() throws Exception {
        poll = new JSONObject().put("id", 11).put("question", "Rotation poll").put("status", "OPEN").put("canClose", true);
        threads.execute(() -> {
            while (!server.isClosed()) {
                try { Socket socket = server.accept(); threads.execute(() -> serve(socket)); }
                catch (IOException stopped) { break; }
            }
        });
    }
    int count(String method, String path) { AtomicInteger count = writes.get(method + " " + path); return count == null ? 0 : count.get(); }
    int totalWrites() { return writes.values().stream().mapToInt(AtomicInteger::get).sum(); }
    private void serve(Socket socket) {
        try (Socket connection = socket) {
            connection.setSoTimeout(5000);
            InputStream input = connection.getInputStream();
            String request = line(input); if (request.isEmpty()) return;
            String[] first = request.split(" "); int length = 0;
            for (String header = line(input); !header.isEmpty(); header = line(input))
                if (header.toLowerCase(java.util.Locale.ROOT).startsWith("content-length:")) length = Integer.parseInt(header.substring(15).trim());
            byte[] body = new byte[length]; int received = 0;
            while (received < length) { int n = input.read(body, received, length - received); if (n < 0) throw new EOFException(); received += n; }
            String path = first[1].split("\\?")[0].replaceFirst("^/api/v1", "");
            boolean supported = path.startsWith("/collaboration/") || path.equals("/friends");
            Object data = supported ? route(first[0], path, length == 0 ? new JSONObject() : new JSONObject(new String(body, StandardCharsets.UTF_8))) : null;
            byte[] response = new JSONObject().put("success", supported).put("data", data).toString().getBytes(StandardCharsets.UTF_8);
            OutputStream output = connection.getOutputStream();
            output.write(("HTTP/1.1 " + (supported ? "200 OK" : "404 Not Found") + "\r\nContent-Type: application/json\r\nConnection: close\r\nContent-Length: " + response.length + "\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
            output.write(response); output.flush();
        } catch (Exception error) { if (!server.isClosed()) android.util.Log.e("TV4DialogFixture", "Fixture request failed", error); }
    }
    private static String line(InputStream input) throws IOException {
        ByteArrayOutputStream line = new ByteArrayOutputStream(); int c;
        while ((c = input.read()) != -1 && c != '\n') if (c != '\r') line.write(c);
        return line.toString(StandardCharsets.US_ASCII.name());
    }
    private synchronized Object route(String method, String path, JSONObject body) throws Exception {
        if (!method.equals("GET")) writes.computeIfAbsent(method + " " + path, key -> new AtomicInteger()).incrementAndGet();
        if (path.endsWith("/capabilities")) return new JSONObject().put("unispaceEnabled", false).put("realtimeEnabled", false);
        if (path.equals("/collaboration/groups")) return listed ? new JSONArray().put(new JSONObject().put("id", 42).put("name", "Rotation Space").put("enabled", true)) : new JSONArray();
        if (path.equals("/friends")) return new JSONArray();
        if (path.endsWith("/source-messages/9")) return new JSONObject().put("id", 9).put("content", "Source task").put("conversationId", 50).put("channelName", "General");
        if (method.equals("POST") && path.endsWith("/polls")) poll = new JSONObject(body.toString()).put("id", 11).put("status", "OPEN").put("canClose", true);
        if (path.endsWith("/vote")) vote = body.getInt("optionId");
        if (path.endsWith("/close")) poll.put("status", "CLOSED").put("canClose", false);
        if (method.equals("DELETE") && path.endsWith("/members/7")) listed = false;
        if (path.endsWith("/tasks") || path.endsWith("/tasks/from-message") || (method.equals("PUT") && path.endsWith("/tasks/22"))) {
            if (!method.equals("GET")) {
                task = new JSONObject(body.toString()).put("id", 22).put("status", "TODO").put("canEdit", true).put("canUpdateStatus", true);
                if (path.endsWith("/from-message")) task.put("sourceMessageId", 9);
            }
        }
        if (!method.equals("GET")) return new JSONObject().put("id", path.contains("/polls") ? 11 : 22);
        JSONArray options = new JSONArray();
        for (int id = 1; id <= 2; id++) options.put(new JSONObject().put("id", id).put("label", "Option " + id).put("votes", vote == id ? 1 : 0).put("selected", vote == id));
        poll.put("options", options);
        return new JSONObject().put("id", 42).put("name", "Rotation Space").put("userId", 7).put("ownerId", owner)
                .put("role", "OWNER").put("legacyManagement", true).put("canManage", true).put("canCreatePoll", true).put("canCreateTask", true)
                .put("members", new JSONArray().put(new JSONObject().put("id", 7).put("displayName", "Owner Seven").put("role", "OWNER"))
                        .put(new JSONObject().put("id", 8).put("displayName", "Member Eight").put("role", "MEMBER")))
                .put("polls", new JSONArray().put(poll)).put("tasks", task == null ? new JSONArray() : new JSONArray().put(task));
    }
    @Override public void close() throws IOException { server.close(); threads.shutdownNow(); }
}
