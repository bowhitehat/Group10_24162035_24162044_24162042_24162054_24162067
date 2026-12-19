package vn.edu.course.helloworld;

import org.junit.Test;
import org.json.JSONObject;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class ZoloLogicTest {

    @Test
    public void acceptsVietnamesePhoneAndEmailAccounts() {
        assertTrue(AccountValidator.isValid("0912345678"));
        assertTrue(AccountValidator.isValid("+84 912 345 678"));
        assertTrue(AccountValidator.isValid("minh.nguyen@gmail.com"));
    }

    @Test
    public void rejectsMalformedAccounts() {
        assertFalse(AccountValidator.isValid("1234"));
        assertFalse(AccountValidator.isValid("minh@"));
        assertFalse(AccountValidator.isValid(null));
    }

    @Test
    public void buildsStableAvatarInitials() {
        assertEquals("MN", ProfileFormatter.initials("Minh Nguyễn"));
        assertEquals("ZO", ProfileFormatter.initials("Zolo"));
        assertEquals("Z", ProfileFormatter.initials("  "));
    }

    @Test
    public void normalizesVietnameseSearchWithoutDiacritics() {
        assertEquals("nguyen thi ha linh", SearchNormalizer.normalize("Nguyễn Thị Hà Linh"));
        assertEquals("tran", SearchNormalizer.normalize("Trần"));
    }

    @Test
    public void readsUniSpaceIdFromAConversation() throws Exception {
        ChatApi.ConversationDto conversation = ChatApi.ConversationDto.from(
                new JSONObject().put("id", 9).put("spaceId", 42));
        assertEquals(42, conversation.spaceId);
    }

    @Test
    public void hidesRawSocketErrorsBehindNetworkSignalMessage() {
        String fallback = "Không có tín hiệu mạng";
        java.net.ConnectException connectError =
                new java.net.ConnectException("Failed to connect to /127.0.0.1:3000");
        assertEquals(fallback, UiUtils.resolveUserMessage(connectError, fallback));
        assertEquals(fallback, UiUtils.resolveUserMessage(null, fallback));

        ZoloApi.ApiException apiError = new ZoloApi.ApiException(401, "INVALID_PASSWORD", "Sai mật khẩu");
        assertEquals("Sai mật khẩu", UiUtils.resolveUserMessage(apiError, fallback));

        ZoloApi.ApiException emptyApiError = new ZoloApi.ApiException(500, "SERVER_ERROR", "  ");
        assertEquals(fallback, UiUtils.resolveUserMessage(emptyApiError, fallback));
    }
}
