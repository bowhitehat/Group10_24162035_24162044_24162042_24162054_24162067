package vn.edu.course.helloworld;

import org.json.JSONObject;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import io.socket.client.Ack;
import io.socket.client.AckWithTimeout;
import io.socket.client.Manager;
import io.socket.client.Socket;
import io.socket.emitter.Emitter;

import static org.junit.Assert.*;

public class SocketMessageSenderTest {
    @Test public void successIsReportedOnceEvenIfAckIsRepeated() throws Exception {
        FakeSocket socket = new FakeSocket();
        List<JSONObject> replies = new ArrayList<>();
        SocketMessageSender.send(socket, true, new JSONObject(), replies::add);
        JSONObject success = new JSONObject().put("success", true);
        socket.ack.call(success);
        socket.ack.call(success);
        assertEquals(1, replies.size());
        assertTrue(replies.get(0).getBoolean("success"));
    }

    @Test public void timeoutStaysFailedUntilAnExplicitRetry() throws Exception {
        FakeSocket socket = new FakeSocket();
        List<JSONObject> replies = new ArrayList<>();
        SocketMessageSender.send(socket, true, new JSONObject(), replies::add);
        socket.ack.cancelTimer();
        socket.ack.onTimeout();
        socket.ack.call(new JSONObject().put("success", true));
        assertEquals(1, replies.size());
        assertEquals("ACK_TIMEOUT", replies.get(0).getJSONObject("error").getString("code"));
    }

    @Test public void permissionErrorIsForwardedWithoutInventingSuccess() throws Exception {
        FakeSocket socket = new FakeSocket();
        List<JSONObject> replies = new ArrayList<>();
        SocketMessageSender.send(socket, true, new JSONObject(), replies::add);
        socket.ack.call(new JSONObject().put("success", false)
                .put("error", new JSONObject().put("code", "NOT_A_MEMBER")));
        assertFalse(replies.get(0).getBoolean("success"));
        assertEquals("NOT_A_MEMBER", replies.get(0).getJSONObject("error").getString("code"));
    }

    @Test public void retryAfterReconnectKeepsTheClientMessageId() throws Exception {
        FakeSocket socket = new FakeSocket();
        List<JSONObject> replies = new ArrayList<>();
        JSONObject payload = new JSONObject().put("clientMessageId", "stable-sticker-id");
        SocketMessageSender.send(socket, false, payload, replies::add);
        assertNull(socket.ack);
        assertEquals("DISCONNECTED", replies.get(0).getJSONObject("error").getString("code"));
        SocketMessageSender.send(socket, true, payload, replies::add);
        assertEquals("stable-sticker-id", socket.message.getString("clientMessageId"));
        socket.ack.call(new JSONObject().put("success", true));
        assertTrue(replies.get(1).getBoolean("success"));
    }

    private static final class FakeSocket extends Socket {
        AckWithTimeout ack;
        JSONObject message;
        FakeSocket() { super(new Manager(), "/", new Manager.Options()); }
        @Override public Emitter emit(String event, Object[] args, Ack callback) {
            assertEquals("send_message", event);
            message = (JSONObject) args[0];
            ack = (AckWithTimeout) callback;
            return this;
        }
    }
}
