package vn.edu.course.helloworld;

import org.json.JSONObject;

import java.util.Collections;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

import io.socket.client.AckWithTimeout;
import io.socket.client.Socket;

final class SocketMessageSender {
    static void send(Socket socket, boolean authenticated, JSONObject message, Consumer<JSONObject> completion) {
        if (socket == null || !authenticated) {
            completion.accept(failure("DISCONNECTED"));
            return;
        }
        AtomicBoolean completed = new AtomicBoolean();
        socket.emit("send_message", new Object[]{message}, new AckWithTimeout(8_000) {
            private void finish(JSONObject result) {
                if (completed.compareAndSet(false, true)) completion.accept(result);
            }

            @Override public void onSuccess(Object... args) {
                finish(args.length > 0 && args[0] instanceof JSONObject
                        ? (JSONObject) args[0] : failure("INVALID_ACK"));
            }

            @Override public void onTimeout() {
                finish(failure("ACK_TIMEOUT"));
            }
        });
    }

    private static JSONObject failure(String code) {
        return new JSONObject(Collections.singletonMap("error",
                new JSONObject(Collections.singletonMap("code", code))));
    }
}
